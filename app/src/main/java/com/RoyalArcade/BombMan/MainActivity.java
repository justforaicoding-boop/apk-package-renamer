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
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_PICK_FILE = 1001;
    private static final int REQ_STORAGE_PERM = 1002;
    private static final String ACTION_INSTALL_COMMIT = "com.RoyalArcade.BombMan.INSTALL_COMMIT";

    private static final int COL_BG = Color.parseColor("#F1F5F9");
    private static final int COL_SURFACE = Color.WHITE;
    private static final int COL_NAVY = Color.parseColor("#0F172A");
    private static final int COL_INDIGO = Color.parseColor("#1E3A8A");
    private static final int COL_PRIMARY = Color.parseColor("#2563EB");
    private static final int COL_PRIMARY_LIGHT = Color.parseColor("#EFF6FF");
    private static final int COL_PRIMARY_BORDER = Color.parseColor("#BFDBFE");
    private static final int COL_SUCCESS = Color.parseColor("#059669");
    private static final int COL_SUCCESS_BG = Color.parseColor("#ECFDF5");
    private static final int COL_SUCCESS_BORDER = Color.parseColor("#A7F3D0");
    private static final int COL_WARN = Color.parseColor("#D97706");
    private static final int COL_WARN_BG = Color.parseColor("#FFFBEB");
    private static final int COL_ERROR = Color.parseColor("#DC2626");
    private static final int COL_ERROR_BG = Color.parseColor("#FEF2F2");
    private static final int COL_ERROR_BORDER = Color.parseColor("#FECACA");
    private static final int COL_TEXT_DARK = Color.parseColor("#0F172A");
    private static final int COL_TEXT_MUTED = Color.parseColor("#64748B");
    private static final int COL_BORDER = Color.parseColor("#E2E8F0");
    private static final int COL_INPUT_BG = Color.parseColor("#F8FAFC");
    private static final int COL_DISABLED = Color.parseColor("#94A3B8");
    private static final int COL_LOG_TEXT = Color.parseColor("#E2E8F0");

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private LinearLayout infoBox;
    private View statusDot;
    private TextView statusTitle;
    private TextView infoText;
    private EditText newPkgInput;
    private TextView pkgHintText;
    private EditText newLabelInput;
    private CheckBox chkRefs;
    private CheckBox chkArsc;
    private Button pickFileBtn;
    private Button pickAppBtn;
    private Button runBtn;
    private ProgressBar progressBar;
    private Button installBtn;
    private TextView logText;

    private ApkRenamer.InputPackage currentInput;
    private ApkRenamer.OutputResult lastResult;
    private boolean isBusy = false;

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

        Window window = getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(COL_NAVY);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COL_BG);
        scroll.setFillViewport(true);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Hero Header
        page.addView(buildHeroHeader(), matchWrap(0, 0));

        // Content container overlapping hero bottom slightly
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(14), dp(16), dp(24));
        LinearLayout.LayoutParams contentLp = matchWrap(dp(-22), 0);
        page.addView(content, contentLp);

        // Card 1: Select Source
        LinearLayout sourceCard = makeCard();
        sourceCard.addView(makeStepHeader("1", "Select Source"), matchWrap(0, dp(12)));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        pickFileBtn = makeSoftButton("Pick File", COL_PRIMARY_LIGHT, COL_PRIMARY_BORDER, COL_PRIMARY);
        pickFileBtn.setOnClickListener(v -> openFilePicker());
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        leftLp.rightMargin = dp(6);
        btnRow.addView(pickFileBtn, leftLp);

        pickAppBtn = makeSoftButton("Installed App", COL_INPUT_BG, COL_BORDER, COL_TEXT_DARK);
        pickAppBtn.setOnClickListener(v -> showInstalledAppPicker());
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        rightLp.leftMargin = dp(6);
        btnRow.addView(pickAppBtn, rightLp);

        sourceCard.addView(btnRow, matchWrap(0, dp(12)));

        // Tinted status/info box
        infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        infoBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        infoBox.setBackground(roundRect(COL_INPUT_BG, 10, COL_BORDER, 1));

        LinearLayout statusHeader = new LinearLayout(this);
        statusHeader.setOrientation(LinearLayout.HORIZONTAL);
        statusHeader.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = new View(this);
        statusDot.setBackground(circle(COL_DISABLED));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(8);
        statusHeader.addView(statusDot, dotLp);

        statusTitle = new TextView(this);
        statusTitle.setText("No source selected");
        statusTitle.setTextColor(COL_TEXT_DARK);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        statusHeader.addView(statusTitle);
        infoBox.addView(statusHeader, matchWrap(0, dp(4)));

        infoText = new TextView(this);
        infoText.setText("Choose an APK, ZIP, APKS, XAPK, APKM file or pick an installed app.");
        infoText.setTextColor(COL_TEXT_MUTED);
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        infoText.setLineSpacing(dp(2), 1f);
        infoBox.addView(infoText);

        sourceCard.addView(infoBox, matchWrap(0, 0));
        content.addView(sourceCard, matchWrap(0, dp(12)));

        // Card 2: New Identity
        LinearLayout idCard = makeCard();
        idCard.addView(makeStepHeader("2", "New Identity"), matchWrap(0, dp(12)));

        idCard.addView(makeFieldLabel("New package name"), matchWrap(0, dp(5)));
        newPkgInput = makeInput("com.example.myapp", true);
        idCard.addView(newPkgInput, matchWrap(0, dp(4)));

        pkgHintText = new TextView(this);
        pkgHintText.setText("Use lowercase dot separated format (e.g. com.example.app)");
        pkgHintText.setTextColor(COL_TEXT_MUTED);
        pkgHintText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        idCard.addView(pkgHintText, matchWrap(0, dp(12)));

        newPkgInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                updatePkgValidation(s.toString().trim());
            }
        });

        idCard.addView(makeFieldLabel("New app name (optional)"), matchWrap(0, dp(5)));
        newLabelInput = makeInput("Leave empty to keep original", false);
        idCard.addView(newLabelInput, matchWrap(0, dp(12)));

        View divider = new View(this);
        divider.setBackgroundColor(COL_BORDER);
        idCard.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        chkRefs = makeCheckBox("Update authorities, permissions, intents & process", true);
        idCard.addView(chkRefs, matchWrap(dp(8), dp(2)));

        chkArsc = makeCheckBox("Replace pkg & provider strings in resources.arsc", true);
        idCard.addView(chkArsc, matchWrap(0, 0));

        content.addView(idCard, matchWrap(0, dp(14)));

        // Action Buttons + Progress
        runBtn = makeSolidButton("Rename & Save to Downloads", COL_PRIMARY, COL_DISABLED);
        runBtn.setEnabled(false);
        runBtn.setOnClickListener(v -> startRename());
        LinearLayout.LayoutParams runLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        runLp.bottomMargin = dp(8);
        content.addView(runBtn, runLp);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(COL_PRIMARY));
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        progLp.bottomMargin = dp(8);
        content.addView(progressBar, progLp);

        installBtn = makeSolidButton("Install Output APK", COL_SUCCESS, COL_DISABLED);
        installBtn.setVisibility(View.GONE);
        installBtn.setOnClickListener(v -> installOutput());
        LinearLayout.LayoutParams instLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        instLp.bottomMargin = dp(14);
        content.addView(installBtn, instLp);

        // Dark Terminal Activity Log Card
        LinearLayout logCard = new LinearLayout(this);
        logCard.setOrientation(LinearLayout.VERTICAL);
        logCard.setBackground(roundRect(COL_NAVY, 14, Color.parseColor("#1E293B"), 1));
        logCard.setPadding(dp(14), dp(12), dp(14), dp(14));
        logCard.setElevation(dp(2));

        LinearLayout logHeader = new LinearLayout(this);
        logHeader.setOrientation(LinearLayout.HORIZONTAL);
        logHeader.setGravity(Gravity.CENTER_VERTICAL);

        View termDot = new View(this);
        termDot.setBackground(circle(Color.parseColor("#10B981")));
        LinearLayout.LayoutParams termDotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        termDotLp.rightMargin = dp(8);
        logHeader.addView(termDot, termDotLp);

        TextView logTitle = new TextView(this);
        logTitle.setText("Activity Log");
        logTitle.setTextColor(Color.parseColor("#CBD5E1"));
        logTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams logTitleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        logHeader.addView(logTitle, logTitleLp);

        TextView clearBtn = new TextView(this);
        clearBtn.setText("Clear");
        clearBtn.setTextColor(Color.parseColor("#93C5FD"));
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearBtn.setPadding(dp(8), dp(2), dp(4), dp(2));
        clearBtn.setOnClickListener(v -> logText.setText("Ready.\n"));
        logHeader.addView(clearBtn);

        logCard.addView(logHeader, matchWrap(0, dp(8)));

        View logDivider = new View(this);
        logDivider.setBackgroundColor(Color.parseColor("#1E293B"));
        logCard.addView(logDivider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        logText = new TextView(this);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logText.setTextColor(COL_LOG_TEXT);
        logText.setLineSpacing(dp(2), 1f);
        logText.setPadding(0, dp(8), 0, 0);
        logText.setText("Ready.\n");
        logCard.addView(logText, matchWrap(0, 0));

        content.addView(logCard, matchWrap(0, 0));

        IntentFilter filter = new IntentFilter(ACTION_INSTALL_COMMIT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, filter);
        }

        setContentView(scroll);
    }

    private View buildHeroHeader() {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(22), dp(20), dp(40));
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{COL_NAVY, COL_INDIGO});
        hero.setBackground(grad);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(this);
        badge.setText("PK");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundRect(Color.parseColor("#2563EB"), 12, Color.parseColor("#60A5FA"), 1));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        badgeLp.rightMargin = dp(12);
        topRow.addView(badge, badgeLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("APK Renamer");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        nameRow.addView(title);

        TextView verPill = new TextView(this);
        verPill.setText("v2.2");
        verPill.setTextColor(Color.parseColor("#DBEAFE"));
        verPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        verPill.setTypeface(Typeface.DEFAULT_BOLD);
        verPill.setPadding(dp(8), dp(2), dp(8), dp(2));
        verPill.setBackground(roundRect(Color.parseColor("#3360A5FA"), 99, Color.parseColor("#5593C5FD"), 1));
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        verLp.leftMargin = dp(8);
        nameRow.addView(verPill, verLp);

        titleCol.addView(nameRow);

        TextView sub = new TextView(this);
        sub.setText("Offline renamer & signer for Android packages");
        sub.setTextColor(Color.parseColor("#CBD5E1"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        titleCol.addView(sub, matchWrap(dp(2), 0));

        topRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hero.addView(topRow, matchWrap(0, dp(12)));

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(makeHeroChip("v1 + v2 + v3"), chipLp());
        chips.addView(makeHeroChip("Split Bundles"), chipLp());
        chips.addView(makeHeroChip("Offline"), chipLp());
        hero.addView(chips);

        return hero;
    }

    private TextView makeHeroChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#E2E8F0"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(9), dp(3), dp(9), dp(3));
        tv.setBackground(roundRect(Color.parseColor("#22FFFFFF"), 99, Color.parseColor("#33FFFFFF"), 1));
        return tv;
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        return lp;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(COL_SURFACE, 14, COL_BORDER, 1));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setElevation(dp(2));
        return card;
    }

    private LinearLayout makeStepHeader(String num, String titleText) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView numView = new TextView(this);
        numView.setText(num);
        numView.setTextColor(COL_PRIMARY);
        numView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        numView.setTypeface(Typeface.DEFAULT_BOLD);
        numView.setGravity(Gravity.CENTER);
        numView.setBackground(roundRect(COL_PRIMARY_LIGHT, 99, COL_PRIMARY_BORDER, 1));
        LinearLayout.LayoutParams numLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        numLp.rightMargin = dp(9);
        row.addView(numView, numLp);

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(COL_TEXT_DARK);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(title);
        return row;
    }

    private TextView makeFieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(COL_TEXT_DARK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private EditText makeInput(String hint, boolean noSuggestions) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#94A3B8"));
        et.setTextColor(COL_TEXT_DARK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(11), dp(12), dp(11));
        if (noSuggestions) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused},
                roundRect(Color.WHITE, 10, COL_PRIMARY, 2));
        bg.addState(new int[]{},
                roundRect(COL_INPUT_BG, 10, COL_BORDER, 1));
        et.setBackground(bg);
        return et;
    }

    private CheckBox makeCheckBox(String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(COL_TEXT_DARK);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cb.setChecked(checked);
        cb.setButtonTintList(ColorStateList.valueOf(COL_PRIMARY));
        return cb;
    }

    private Button makeSoftButton(String text, int bgCol, int borderCol, int textCol) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(textCol);
        btn.setElevation(0);
        btn.setStateListAnimator(null);
        Drawable base = roundRect(bgCol, 10, borderCol, 1);
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#222563EB")), base, null));
        return btn;
    }

    private Button makeSolidButton(String text, int activeCol, int disabledCol) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setElevation(dp(1));
        btn.setStateListAnimator(null);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{-android.R.attr.state_enabled}, roundRect(disabledCol, 12, 0, 0));
        bg.addState(new int[]{}, new RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#33FFFFFF")),
                roundRect(activeCol, 12, 0, 0),
                null));
        btn.setBackground(bg);
        return btn;
    }

    private GradientDrawable roundRect(int fill, int radiusDp, int strokeCol, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0 && strokeCol != 0) {
            d.setStroke(dp(strokeDp), strokeCol);
        }
        return d;
    }

    private GradientDrawable circle(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        return d;
    }

    private void setInfoState(int dotCol, int bgCol, int borderCol, String title, String body) {
        statusDot.setBackground(circle(dotCol));
        infoBox.setBackground(roundRect(bgCol, 10, borderCol, 1));
        statusTitle.setText(title);
        statusTitle.setTextColor(COL_TEXT_DARK);
        infoText.setText(body);
        infoText.setTextColor(COL_TEXT_MUTED);
    }

    private void setBusy(boolean busy) {
        isBusy = busy;
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        pickFileBtn.setEnabled(!busy);
        pickAppBtn.setEnabled(!busy);
        runBtn.setEnabled(!busy && currentInput != null && currentInput.info.packageName != null);
    }

    private void updatePkgValidation(String pkg) {
        if (pkg.isEmpty()) {
            pkgHintText.setText("Use lowercase dot separated format (e.g. com.example.app)");
            pkgHintText.setTextColor(COL_TEXT_MUTED);
        } else if (ApkRenamer.isValidPackageName(pkg)) {
            pkgHintText.setText("Valid package name");
            pkgHintText.setTextColor(COL_SUCCESS);
        } else {
            pkgHintText.setText("Invalid format. Example: com.example.myapp");
            pkgHintText.setTextColor(COL_ERROR);
        }
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_PICK_FILE);
    }

    private void showInstalledAppPicker() {
        setBusy(true);
        executor.execute(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            List<ApplicationInfo> readableApps = new ArrayList<>();
            for (ApplicationInfo ai : apps) {
                if (ai.sourceDir != null && new File(ai.sourceDir).canRead()) {
                    readableApps.add(ai);
                }
            }
            Collections.sort(readableApps, Comparator.comparing(
                    a -> pm.getApplicationLabel(a).toString().toLowerCase(Locale.ROOT)));

            final List<String> allLabels = new ArrayList<>();
            final List<String> allDisplay = new ArrayList<>();
            for (ApplicationInfo ai : readableApps) {
                String lbl = pm.getApplicationLabel(ai).toString();
                allLabels.add(lbl);
                allDisplay.add(lbl + "\n" + ai.packageName);
            }

            runOnUiThread(() -> {
                setBusy(false);
                if (readableApps.isEmpty()) {
                    toast("No readable installed apps found");
                    return;
                }

                LinearLayout container = new LinearLayout(this);
                container.setOrientation(LinearLayout.VERTICAL);
                container.setPadding(dp(16), dp(10), dp(16), dp(4));

                EditText search = makeInput("Search app or package name...", true);
                container.addView(search, matchWrap(0, dp(8)));

                List<ApplicationInfo> filteredApps = new ArrayList<>(readableApps);
                List<String> filteredLabels = new ArrayList<>(allLabels);
                List<String> filteredDisplay = new ArrayList<>(allDisplay);

                ListView listView = new ListView(this);
                ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                        this, android.R.layout.simple_list_item_1, filteredDisplay) {
                    @Override
                    public View getView(int position, View convertView, ViewGroup parent) {
                        TextView tv = (TextView) super.getView(position, convertView, parent);
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                        tv.setTextColor(COL_TEXT_DARK);
                        tv.setPadding(dp(8), dp(10), dp(8), dp(10));
                        return tv;
                    }
                };
                listView.setAdapter(adapter);
                LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
                container.addView(listView, lvLp);

                AlertDialog dialog = new AlertDialog.Builder(this)
                        .setTitle("Pick Installed App")
                        .setView(container)
                        .setNegativeButton("Cancel", null)
                        .create();

                listView.setOnItemClickListener((parent, view, position, id) -> {
                    dialog.dismiss();
                    ApplicationInfo chosen = filteredApps.get(position);
                    loadInstalledApp(chosen, filteredLabels.get(position));
                });

                search.addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    @Override
                    public void afterTextChanged(Editable s) {
                        String q = s.toString().trim().toLowerCase(Locale.ROOT);
                        filteredApps.clear();
                        filteredLabels.clear();
                        filteredDisplay.clear();
                        for (int i = 0; i < readableApps.size(); i++) {
                            String d = allDisplay.get(i);
                            if (q.isEmpty() || d.toLowerCase(Locale.ROOT).contains(q)) {
                                filteredApps.add(readableApps.get(i));
                                filteredLabels.add(allLabels.get(i));
                                filteredDisplay.add(d);
                            }
                        }
                        adapter.notifyDataSetChanged();
                    }
                });

                dialog.show();
            });
        });
    }

    private void loadInstalledApp(ApplicationInfo ai, String label) {
        setInfoState(COL_WARN, COL_WARN_BG, COL_BORDER, "Reading app...", label);
        installBtn.setVisibility(View.GONE);
        setBusy(true);
        executor.execute(() -> {
            try {
                ApkRenamer.InputPackage pkg = ApkRenamer.loadInstalledApp(ai.sourceDir, ai.splitSourceDirs, label);
                runOnUiThread(() -> showLoadedPackage(label, pkg));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    currentInput = null;
                    setBusy(false);
                    setInfoState(COL_ERROR, COL_ERROR_BG, COL_ERROR_BORDER,
                            "Failed to read app", String.valueOf(e.getMessage()));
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
        setInfoState(COL_WARN, COL_WARN_BG, COL_BORDER, "Reading file...", "Inspecting archive contents...");
        installBtn.setVisibility(View.GONE);
        setBusy(true);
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
                    setBusy(false);
                    setInfoState(COL_ERROR, COL_ERROR_BG, COL_ERROR_BORDER,
                            "Failed to read file", String.valueOf(e.getMessage()));
                    appendLog("ERROR: " + e.getMessage());
                });
            }
        });
    }

    private void showLoadedPackage(String name, ApkRenamer.InputPackage pkg) {
        currentInput = pkg;
        StringBuilder details = new StringBuilder();
        details.append("Size: ").append(ApkRenamer.formatSize(pkg.totalSize))
                .append("  •  ").append(pkg.sourceNote)
                .append("\nPackage: ").append(pkg.info.packageName != null ? pkg.info.packageName : "unknown");
        if (pkg.info.versionName != null) {
            details.append("\nVersion: ").append(pkg.info.versionName);
        }
        if (pkg.info.hasSharedUserId) {
            details.append("\nWarning: sharedUserId present");
        }
        setInfoState(COL_SUCCESS, COL_SUCCESS_BG, COL_SUCCESS_BORDER, name, details.toString());
        setBusy(false);
        appendLog("Loaded: " + name + " [" + pkg.info.packageName + "] " + pkg.sourceNote);
    }

    private void startRename() {
        if (isBusy) return;
        if (currentInput == null) {
            toast("Select a file or app first");
            return;
        }
        String newPkg = newPkgInput.getText().toString().trim();
        if (!ApkRenamer.isValidPackageName(newPkg)) {
            toast("Invalid package name (example: com.example.app)");
            updatePkgValidation(newPkg);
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

        installBtn.setVisibility(View.GONE);
        setBusy(true);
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
                    setBusy(false);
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
                    setBusy(false);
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
