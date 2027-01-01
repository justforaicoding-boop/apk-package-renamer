package com.RoyalArcade.BombMan;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_PICK_APK = 1001;
    private static final int REQ_STORAGE_PERM = 1002;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TextView infoText;
    private EditText newPkgInput;
    private EditText newLabelInput;
    private CheckBox chkAuthorities;
    private CheckBox chkArsc;
    private Button runBtn;
    private Button installBtn;
    private TextView logText;

    private File pickedApkFile;
    private String pickedDisplayName;
    private File lastOutputFile;
    private boolean pendingRunAfterPerm = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("APK Renamer");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F5F6F8"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView subtitle = new TextView(this);
        subtitle.setText("Offline package name changer (v1 + v2 sign)");
        subtitle.setTextColor(Color.parseColor("#555555"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setPadding(0, 0, 0, dp(12));
        root.addView(subtitle);

        Button pickBtn = new Button(this);
        pickBtn.setText("Select APK File");
        pickBtn.setAllCaps(false);
        pickBtn.setOnClickListener(v -> openFilePicker());
        root.addView(pickBtn, matchWrap(0, dp(8)));

        infoText = new TextView(this);
        infoText.setText("No APK selected");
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

        chkAuthorities = new CheckBox(this);
        chkAuthorities.setText("Update authorities & custom permissions");
        chkAuthorities.setChecked(true);
        root.addView(chkAuthorities, matchWrap(0, dp(4)));

        chkArsc = new CheckBox(this);
        chkArsc.setText("Replace exact pkg in resources.arsc");
        chkArsc.setChecked(false);
        root.addView(chkArsc, matchWrap(0, dp(12)));

        runBtn = new Button(this);
        runBtn.setText("Rename & Save to Downloads");
        runBtn.setAllCaps(false);
        runBtn.setEnabled(false);
        runBtn.setOnClickListener(v -> startRename());
        root.addView(runBtn, matchWrap(0, dp(8)));

        installBtn = new Button(this);
        installBtn.setText("Install Output APK");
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

        setContentView(scroll);
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_PICK_APK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_APK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            loadPickedUri(uri);
        }
    }

    private void loadPickedUri(Uri uri) {
        infoText.setText("Reading APK...");
        runBtn.setEnabled(false);
        installBtn.setVisibility(View.GONE);
        executor.execute(() -> {
            try {
                String name = getDisplayName(uri);
                File tmp = new File(getCacheDir(), "input_tmp.apk");
                try (InputStream is = getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    if (is == null) throw new Exception("Could not open selected file");
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) != -1) fos.write(buf, 0, n);
                }
                ManifestEditor.ManifestInfo info = ApkRenamer.inspectApk(tmp);
                runOnUiThread(() -> {
                    pickedApkFile = tmp;
                    pickedDisplayName = name;
                    String summary = "File: " + name + " (" + ApkRenamer.formatSize(tmp.length()) + ")\n"
                            + "Current package: " + (info.packageName != null ? info.packageName : "unknown");
                    if (info.versionName != null) {
                        summary += "\nVersion: " + info.versionName;
                    }
                    infoText.setText(summary);
                    runBtn.setEnabled(info.packageName != null);
                    appendLog("Loaded: " + name + " [" + info.packageName + "]");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    infoText.setText("Failed to read APK: " + e.getMessage());
                    appendLog("ERROR: " + e.getMessage());
                });
            }
        });
    }

    private void startRename() {
        if (pickedApkFile == null || !pickedApkFile.exists()) {
            toast("Select an APK first");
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
        boolean updAuth = chkAuthorities.isChecked();
        boolean updArsc = chkArsc.isChecked();

        runBtn.setEnabled(false);
        installBtn.setVisibility(View.GONE);
        logText.setText("Working...\n");

        executor.execute(() -> {
            StringBuilder sb = new StringBuilder();
            try {
                File outDir = new File(getCacheDir(), "out");
                if (!outDir.exists()) outDir.mkdirs();
                String outName = newPkg + ".apk";
                File outCacheFile = new File(outDir, outName);

                ApkRenamer.renameAndSign(this, pickedApkFile, outCacheFile, newPkg, newLabel, updAuth, updArsc, sb);
                String savedPath = saveToDownloads(outCacheFile, outName);
                sb.append("Saved to: ").append(savedPath).append("\nDONE!");

                runOnUiThread(() -> {
                    lastOutputFile = outCacheFile;
                    logText.setText(sb.toString());
                    runBtn.setEnabled(true);
                    installBtn.setVisibility(View.VISIBLE);
                    toast("Saved " + outName);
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

    private String saveToDownloads(File src, String filename) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, filename);
            values.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("Could not create file in Downloads");
            try (InputStream is = new FileInputStream(src);
                 OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("Could not open Downloads stream");
                byte[] buf = new byte[16384];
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
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
            }
            return dst.getAbsolutePath();
        }
    }

    private void installOutput() {
        if (lastOutputFile == null || !lastOutputFile.exists()) return;
        try {
            Uri uri = ApkFileProvider.getUriForFile(lastOutputFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toast("Open it from Downloads: " + e.getMessage());
        }
    }

    private String getDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return "selected.apk";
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
        super.onDestroy();
        executor.shutdown();
    }
}
