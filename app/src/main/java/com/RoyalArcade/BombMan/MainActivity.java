package com.RoyalArcade.BombMan;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_PICK_FILE = 1001;
    private static final int REQ_STORAGE_PERM = 1002;
    private static final String ACTION_INSTALL_COMMIT = "com.RoyalArcade.BombMan.INSTALL_COMMIT";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TextView infoText;
    private EditText newPkgInput;
    private EditText newLabelInput;
    private CheckBox chkRefs;
    private CheckBox chkArsc;
    private Button runBtn;
    private Button installBtn;
    private TextView logText;

    private ApkRenamer.InputPackage currentInput;
    private ApkRenamer.OutputResult lastResult;

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(confirm);
                }
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                appendLog("Install succeeded!");
                toast("Installed!");
            } else {
                appendLog("Install failed (" + status + "): " + (msg != null ? msg : "unknown"));
                toast("Install failed: " + (msg != null ? msg : String.valueOf(status)));
            }
        }
    };

    private boolean pendingRunAfterPerm = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("APK Renamer v2");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F5F6F8"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView subtitle = new TextView(this);
        subtitle.setText("Offline renamer: APK, ZIP, APKS, XAPK, APKM & installed apps (v1+v2+v3)");
        subtitle.setTextColor(Color.parseColor("#555555"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setPadding(0, 0, 0, dp(12));
        root.addView(subtitle);

        Button pickFileBtn = new Button(this);
        pickFileBtn.setText("Select File (APK / ZIP / APKS / XAPK / APKM)");
        pickFileBtn.setAllCaps(false);
        pickFileBtn.setOnClickListener(v -> openFilePicker());
        root.addView(pickFileBtn, matchWrap(0, dp(6)));

        Button pickAppBtn = new Button(this);
        pickAppBtn.setText("Pick Installed App");
        pickAppBtn.setAllCaps(false);
        pickAppBtn.setOnClickListener(v -> showInstalledAppPicker());
        root.addView(pickAppBtn, matchWrap(0, dp(8)));

        infoText = new TextView(this);
        infoText.setText("No file selected");
        infoText.setTextColor(Color.parseColor("#222222"));
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        infoText.setBackgroundColor(Color.WHITE);
        infoText.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(infoText, matchWrap(0, dp(12)));

        root.addView(makeLabel("New package name:"));
        newPkgInput = new EditText(this);
        newPkgInput.setHint("com.example.myapp");
        newPkgInput.setSingleLine(true);
        newPkgInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(newPkgInput, matchWrap(0, dp(10)));

        root.addView(makeLabel("New app name (optional):"));
        newLabelInput = new EditText(this);
        newLabelInput.setHint("Leave empty to keep original");
        newLabelInput.setSingleLine(true);
        root.addView(newLabelInput, matchWrap(0, dp(10)));

        chkRefs = new CheckBox(this);
        chkRefs.setText("Update authorities, permissions, intents & process");
        chkRefs.setChecked(true);
        root.addView(chkRefs, matchWrap(0, dp(4)));

        chkArsc = new CheckBox(this);
        chkArsc.setText("Replace pkg & provider strings in resources.arsc");
        chkArsc.setChecked(true);
        root.addView(chkArsc, matchWrap(0, dp(12)));

        runBtn = new Button(this);
        runBtn.setText("Rename & Save to Downloads");
        runBtn.setAllCaps(false);
        runBtn.setEnabled(false);
        runBtn.setOnClickListener(v -> startRename());
        root.addView(runBtn, matchWrap(0, dp(8)));

        installBtn = new Button(this);
        installBtn.setText("Install Output");
        installBtn.setAllCaps(false);
        installBtn.setVisibility(View.GONE);
        installBtn.setOnClickListener(v -> installOutput());
        root.addView(installBtn, matchWrap(0, dp(12)));

        root.addView(makeLabel("Log:"));
        logText = new TextView(this);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logText.setTextColor(Color.parseColor("#111111"));
        logText.setBackgroundColor(Color.WHITE);
        logText.setPadding(dp(10), dp(10), dp(10), dp(10));
        logText.setText("Ready.\n");
        root.addView(logText, matchWrap(0, dp(16)));

        IntentFilter filter = new IntentFilter(ACTION_INSTALL_COMMIT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, filter);
        }

        setContentView(scroll);
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_PICK_FILE);
    }

    private void showInstalledAppPicker() {
        executor.execute(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            List<ApplicationInfo> userApps = new ArrayList<>();
            for (ApplicationInfo ai : apps) {
                if (ai.sourceDir != null && new File(ai.sourceDir).canRead()) {
                    userApps.add(ai);
                }
            }
            Collections.sort(userApps, Comparator.comparing(a -> pm.getApplicationLabel(a).toString().toLowerCase()));
            String[] labels = new String[userApps.size()];
            for (int i = 0; i < userApps.size(); i++) {
                ApplicationInfo ai = userApps.get(i);
                labels[i] = pm.getApplicationLabel(ai) + "\n" + ai.packageName;
            }
            runOnUiThread(() -> {
                if (userApps.isEmpty()) {
                    toast("No readable installed apps found");
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle("Pick Installed App")
                        .setItems(labels, (d, which) -> {
                            ApplicationInfo chosen = userApps.get(which);
                            loadInstalledApp(chosen, pm.getApplicationLabel(chosen).toString());
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            });
        });
    }

    private void loadInstalledApp(ApplicationInfo ai, String label) {
        infoText.setText("Reading " + label + "...");
        runBtn.setEnabled(false);
        installBtn.setVisibility(View.GONE);
        executor.execute(() -> {
            try {
                ApkRenamer.InputPackage pkg = ApkRenamer.loadInstalledApp(ai.sourceDir, ai.splitSourceDirs, label);
                runOnUiThread(() -> showLoadedPackage(label, pkg));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    infoText.setText("Failed to read app: " + e.getMessage());
                    appendLog("ERROR: " + e.getMessage());
                });
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            loadPickedUri(data.getData());
        }
    }

    private void loadPickedUri(Uri uri) {
        infoText.setText("Reading file...");
        runBtn.setEnabled(false);
        installBtn.setVisibility(View.GONE);
        executor.execute(() -> {
            try {
                String name = getDisplayName(uri);
                File tmp = new File(getCacheDir(), "input_tmp.bin");
                try (InputStream is = getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    if (is == null) throw new Exception("Could not open selected file");
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = is.read(buf)) != -1) fos.write(buf, 0, n);
                }
                ApkRenamer.InputPackage pkg = ApkRenamer.loadInputFile(this, tmp, name);
                runOnUiThread(() -> showLoadedPackage(name, pkg));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    currentInput = null;
                    infoText.setText("Failed to read file: " + e.getMessage());
                    appendLog("ERROR: " + e.getMessage());
                });
            }
        });
    }

    private void showLoadedPackage(String name, ApkRenamer.InputPackage pkg) {
        currentInput = pkg;
        String summary = "File: " + name + " (" + ApkRenamer.formatSize(pkg.totalSize) + ")\n"
                + "Type: " + pkg.sourceNote + "\n"
                + "Current package: " + (pkg.info.packageName != null ? pkg.info.packageName : "unknown");
        if (pkg.info.versionName != null) {
            summary += "\nVersion: " + pkg.info.versionName;
        }
        if (pkg.info.hasSharedUserId) {
            summary += "\nNote: sharedUserId present";
        }
        infoText.setText(summary);
        runBtn.setEnabled(pkg.info.packageName != null);
        appendLog("Loaded: " + name + " [" + pkg.info.packageName + "] " + pkg.sourceNote);
    }

    private void startRename() {
        if (currentInput == null) {
            toast("Select a file or app first");
            return;
        }
        String newPkg = newPkgInput.getText().toString().trim();
        if (!ApkRenamer.isValidPackageName(newPkg)) {
            toast("Invalid package name (example: com.example.app)");
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                pendingRunAfterPerm = true;
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_PERM);
                return;
            }
        }
        doRenameWork(newPkg);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE_PERM && pendingRunAfterPerm) {
            pendingRunAfterPerm = false;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                doRenameWork(newPkgInput.getText().toString().trim());
            } else {
                toast("Storage permission is needed to save to Downloads");
            }
        }
    }

    private void doRenameWork(String newPkg) {
        String newLabel = newLabelInput.getText().toString().trim();
        boolean updRefs = chkRefs.isChecked();
        boolean updArsc = chkArsc.isChecked();

        runBtn.setEnabled(false);
        installBtn.setVisibility(View.GONE);
        logText.setText("Working...\n");

        executor.execute(() -> {
            StringBuilder sb = new StringBuilder();
            try {
                ApkRenamer.OutputResult res = ApkRenamer.processAndSign(
                        this, currentInput, newPkg, newLabel, updRefs, updArsc, sb);
                String mime = (res.type == ApkRenamer.InputType.SINGLE_APK)
                        ? "application/vnd.android.package-archive"
                        : "application/octet-stream";
                String savedPath = saveToDownloads(res.savedFile, res.savedFile.getName(), mime);
                sb.append("Saved to: ").append(savedPath).append("\nDONE!");

                runOnUiThread(() -> {
                    lastResult = res;
                    logText.setText(sb.toString());
                    runBtn.setEnabled(true);
                    installBtn.setText(res.type == ApkRenamer.InputType.SINGLE_APK
                            ? "Install Output APK"
                            : "Install Split Bundle (" + res.signedApks.size() + " APKs)");
                    installBtn.setVisibility(View.VISIBLE);
                    toast("Saved " + res.savedFile.getName());
                });
            } catch (Exception e) {
                sb.append("ERROR: ").append(e.getClass().getSimpleName()).append(": ").append(e.getMessage());
                runOnUiThread(() -> {
                    logText.setText(sb.toString());
                    runBtn.setEnabled(true);
                    toast("Failed: " + e.getMessage());
                });
            }
        });
    }

    private String saveToDownloads(File src, String filename, String mimeType) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, filename);
            values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("Could not create file in Downloads");
            try (InputStream is = new FileInputStream(src);
                 OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("Could not open Downloads stream");
                byte[] buf = new byte[32768];
                int n;
                while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
            }
            return "Downloads/" + filename;
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, filename);
            try (InputStream is = new FileInputStream(src);
                 OutputStream os = new FileOutputStream(dst)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
            }
            return dst.getAbsolutePath();
        }
    }

    private void installOutput() {
        if (lastResult == null || lastResult.signedApks.isEmpty()) return;
        if (lastResult.type == ApkRenamer.InputType.SINGLE_APK) {
            File apk = lastResult.signedApks.get(0);
            try {
                Uri uri = ApkFileProvider.getUriForFile(apk);
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(uri, "application/vnd.android.package-archive");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception e) {
                toast("Open it from Downloads: " + e.getMessage());
            }
        } else {
            installSplitSession(lastResult.signedApks);
        }
    }

    private void installSplitSession(List<File> apks) {
        executor.execute(() -> {
            try {
                PackageInstaller installer = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = installer.createSession(params);
                PackageInstaller.Session session = installer.openSession(sessionId);
                byte[] buf = new byte[32768];
                for (File apk : apks) {
                    try (InputStream in = new FileInputStream(apk);
                         OutputStream out = session.openWrite(apk.getName(), 0, apk.length())) {
                        int n;
                        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                        session.fsync(out);
                    }
                }
                Intent callbackIntent = new Intent(ACTION_INSTALL_COMMIT);
                callbackIntent.setPackage(getPackageName());
                int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        ? PendingIntent.FLAG_MUTABLE
                        : PendingIntent.FLAG_UPDATE_CURRENT;
                PendingIntent pi = PendingIntent.getBroadcast(this, sessionId, callbackIntent, flags);
                session.commit(pi.getIntentSender());
                session.close();
                runOnUiThread(() -> appendLog("Install session started for " + apks.size() + " APKs."));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    appendLog("Install error: " + e.getMessage());
                    toast("Install failed: " + e.getMessage());
                });
            }
        });
    }

    private String getDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return "selected_file";
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#333333"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private LinearLayout.LayoutParams matchWrap(int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        lp.bottomMargin = bottom;
        return lp;
    }

    private void appendLog(String line) {
        logText.append(line + "\n");
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(installReceiver);
        } catch (Exception ignored) {}
        super.onDestroy();
        executor.shutdown();
    }
}
