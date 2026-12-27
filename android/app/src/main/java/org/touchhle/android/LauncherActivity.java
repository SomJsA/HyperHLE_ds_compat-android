package org.touchhle.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.EditText;
import android.text.util.Linkify;
import android.text.method.LinkMovementMethod;

import java.io.File;
import java.io.IOException;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Dead Space launch settings. Kept separate from SDLActivity so native audio /
 * GL startup does not begin until the player has chosen optional diagnostics.
 */
public class LauncherActivity extends Activity {
    private final DiagnosticExport diagnosticExport = new DiagnosticExport();
    private TextView saveNodeStatus;
    private EditText saveNodeSession;
    static final String PREFS = "dead_space_launch";
    static final String KEY_FPS = "show_fps";
    static final String KEY_LOGS = "debug_logs";
    static final String KEY_DUMPS = "dump_frames";
    static final String KEY_COMPAT = "pc_compat";
    static final String KEY_SCALE = "scale_hack";
    static final String KEY_RESOLUTION_MODE = "resolution_mode";
    static final String KEY_CAP = "fps_cap";
    static final String KEY_SUPERSAMPLE = "supersample";
    static final String KEY_SHORT_EDGE = "render_short_edge";
    static final String KEY_AUDIO_BLOCKS = "audio_buffer_blocks";
    static final String KEY_CLASSIC_HD = "classic_hd_subtitles";
    static final String KEY_AIM_GYRO = "aim_gyro";
    private static final int[] EDGE_CHOICES = {0, 480, 540, 720, 900, 1080, 1440};
    private static final int[] BLOCK_CHOICES = {6, 4, 3};
    static final String KEY_MSAA = "msaa_samples";
    static final String KEY_STRETCH = "viewport_stretch";
    /** R7 automatic full-frame (default on): the guest frame follows the real
     *  drawable instead of the emulated 3:2 panel. Rollback is this key = false
     *  or {@code TOUCHHLE_DS_FULLFRAME=0}. */
    static final String KEY_FULLFRAME = "fullframe";
    static final String KEY_FAST_PRESENT = "fast_present";
    static final String KEY_SKIP_READBACK = "skip_readback";
    static final String KEY_GPU_COPY = "gpu_present_copy";
    static final String KEY_TEXTURES = "bundled_textures";
    static final String KEY_FSR = "present_fsr";
    static final String KEY_AA = "aa_mode";
    static final String KEY_SHARPEN = "present_sharpen";
    static final String KEY_SHADOW_BOOST = "shadow_boost";
    static final String KEY_SAFE_BLACK_FLOOR = "safe_black_floor";
    static final String KEY_SAFE_BLACK_GRAY = "safe_black_gray";
    static final String KEY_TILT_PULSE = "tilt_pulse";
    static final String KEY_TILT_THRESHOLD = "tilt_threshold_mg";
    static final String LEGACY_TILT_THRESHOLD = "tilt_threshold_g100";
    static final String KEY_TILT_COOLDOWN = "tilt_cooldown_ms";
    static final String KEY_FSR3_AHB = "fsr3_ahb_probe";
    static final String KEY_FSR3_FG = "fsr3_frame_generation";
    static final String KEY_FSR3_DEPTH = "fsr3_real_depth";
    static final String KEY_FSR3_GPU_DEPTH = "fsr3_gpu_depth";
    static final String KEY_FSR3_ASYNC = "fsr3_async";
    static final String KEY_FSR3_DIRECT_OUTPUT = "fsr3_direct_output";
    static final String KEY_FSR3_FORCE = "fsr3_force_unsupported";
    static final String KEY_PRESET = "quality_preset";

    static final String PRESET_RECOMMENDED = "recommended";
    static final String PRESET_PERFORMANCE = "performance";
    static final String PRESET_COMPATIBILITY = "compatibility";
    static final String PRESET_FSR3 = "fsr3_experimental";
    static final String PRESET_CUSTOM = "custom";

    private static final String[] PRESET_KEYS = {
            PRESET_RECOMMENDED,
            PRESET_PERFORMANCE,
            PRESET_COMPATIBILITY,
            PRESET_FSR3,
            PRESET_CUSTOM
    };
    private static final String[] PRESET_LABELS = {
            "推荐画质",
            "性能优先",
            "兼容优先",
            "FSR3 实验",
            "自定义"
    };

    private static final int COLOR_BG = Color.rgb(7, 11, 17);
    private static final int COLOR_PANEL = Color.rgb(12, 21, 30);
    private static final int COLOR_PANEL_ALT = Color.rgb(17, 32, 43);
    private static final int COLOR_LINE = Color.rgb(39, 65, 79);
    private static final int COLOR_ACCENT = Color.rgb(102, 224, 232);
    private static final int COLOR_TEXT = Color.rgb(235, 247, 249);
    private static final int COLOR_MUTED = Color.rgb(132, 158, 168);
    private static final int COLOR_WARN = Color.rgb(238, 168, 91);
    private static final int REQUEST_IMPORT_SAVE_ZIP = 41;
    private static final int REQUEST_EXPORT_SAVE_ZIP = 42;

    private SharedPreferences prefs;
    private CheckBox fpsToggle;
    private CheckBox logsToggle;
    private CheckBox dumpsToggle;
    private CheckBox compatToggle;
    private CheckBox fastPresentToggle;
    private CheckBox skipReadbackToggle;
    private CheckBox gpuCopyToggle;
    private Button textureSource;
    private int markerTier;
    private static final int REQUEST_MARKER = 85;
    private static final int REQUEST_OLD_APK = 86;
    private TextView resourceStatusLabel;
    private volatile boolean resourceMaintenanceDone;
    private ResourceRecovery.Status lastResourceStatus;
    private int resourceStatusGeneration;
    private CheckBox fsr3AhbToggle;
    private CheckBox fsr3ForceToggle;
    private CheckBox fsr3FgToggle;
    private CheckBox fsr3DepthToggle;
    private CheckBox fsr3GpuDepthToggle;
    private CheckBox fsr3AsyncToggle;
    private CheckBox fsr3DirectOutputToggle;
    private CheckBox safeBlackFloorToggle;
    private CheckBox tiltPulseToggle;
    private SeekBar tiltThresholdSeek;
    private SeekBar tiltCooldownSeek;
    private TextView tiltThresholdValue;
    private TextView tiltCooldownValue;
    private SeekBar safeBlackGraySeek;
    private TextView safeBlackGrayValue;
    private TextView fsr3SelectionStatus;
    private TextView presetSummary;
    private TextView saveImportStatus;
    private int launcherPage = 2;
    private LinearLayout advancedContainer;
    private final Button[] presetButtons = new Button[PRESET_KEYS.length];
    private boolean fsr3Supported;
    private Button scaleButton;
    private Button resolutionButton;
    private int resolutionMode;
    private int customScale;
    private boolean customFull, customStretch;
    private Button capButton;
    private Button msaaButton;
    private CheckBox lightingToggle;
    private int msaaSamples;
    private Button supersampleButton;
    private int renderPercent;
    private int renderEdge;
    private int audioBlocks;
    private CheckBox classicHD;
    private Button shortEdgeButton;
    private Button audioButton;
    private static final int[] RENDER_STEPS = {100, 125, 150, 175, 200};
    private Button stretchButton;
    private Button fsrButton;
    private Button aaButton;
    private Button sharpenButton;
    private Button shadowBoostButton;
    private int scaleHack;
    private TextView primaryResolution;
    private int fpsCap;
    private boolean stretchViewport;
    private boolean fullFrame;
    private Button fullFrameButton;
    private int fsrMode;
    private boolean aaEnabled;
    private int sharpenTenths;
    private int shadowBoostPercent;
    private boolean safeBlackFloor;
    private int safeBlackGray;
    private boolean tiltPulseEnabled;
    private int tiltPulseThresholdMilliG;
    private int tiltPulseCooldownMs;
    private String qualityPreset;

    private boolean applyingPreset;
    private java.util.Locale displayedSystemLocale;
    private boolean showFps;
    private boolean debugLogs;
    private boolean dumpFrames;
    private boolean pcCompat;
    private boolean fastPresent;
    private boolean skipReadback;
    private boolean gpuPresentCopy;
    private boolean bundledTextures;
    private boolean fsr3AhbEnabled;
    private boolean fsr3ForceEnabled;
    private boolean fsr3FgEnabled;
    private boolean fsr3DepthEnabled;
    private boolean fsr3GpuDepthEnabled;
    private boolean fsr3AsyncEnabled;
    private boolean fsr3DirectOutputEnabled;

    @Override
    public void onBackPressed() {
        new AlertDialog.Builder(this)
                .setTitle(L("离开启动器？"))
                .setMessage(L("关闭启动器后，如果游戏仍在运行，你会回到游戏。要结束游戏，请在游戏内退出。"))
                .setPositiveButton(L("关闭启动器"), (d, which) -> finish())
                .setNegativeButton(L("取消"), null)
                .show();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        fsr3Supported = Fsr3Capabilities.supportsBasicVulkanPath(this);
        boolean freshInstall = prefs.getAll().isEmpty();
        LauncherLanguage.initialize(this);
        HdTextLanguage.initialize(this);
        try {
            File root = RuntimeStorage.initialize(this);
            new Thread(() -> {
                try {
                    BundledTextureStore.prunePending(root);
                } catch (IOException error) {
                    android.util.Log.w("touchHLE", "HD texture staging cleanup deferred", error);
                }
                ResourceRecovery.maintain(getApplicationContext());
                runOnUiThread(() -> {
                    resourceMaintenanceDone = true;
                    refreshResourceStatusAsync();
                });
            }, "hd-texture-maintenance").start();
        }
        catch (IOException error) { new AlertDialog.Builder(this).setTitle(L("资料位置无法使用")).setMessage(error.getMessage()).setPositiveButton(L("查看设置"),null).show(); }
        freshInstall = freshInstall && !prefs.contains(KEY_SCALE) && !prefs.contains(KEY_PRESET);
        scaleHack = prefs.getInt(KEY_SCALE, LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3));
        fpsCap = GameRefreshPolicy.cap(prefs.getAll().get(KEY_CAP));
        renderPercent = ResolutionPolicy.renderPercent(prefs.getAll().get(KEY_SUPERSAMPLE));
        renderEdge = EDGE_CHOICES[choiceIndex(EDGE_CHOICES, prefs.getAll().get(KEY_SHORT_EDGE))];
        audioBlocks = BLOCK_CHOICES[choiceIndex(BLOCK_CHOICES, prefs.getAll().get(KEY_AUDIO_BLOCKS))];
        msaaSamples = ResolutionPolicy.msaaSamples(prefs.getAll().get(KEY_MSAA));
        stretchViewport = prefs.getBoolean(KEY_STRETCH, false);
        fullFrame = LaunchReview.fullFrame(prefs);
        resolutionMode = ResolutionPolicy.migrate(prefs.getInt(KEY_RESOLUTION_MODE, -1),
                prefs.contains(KEY_SCALE), PRESET_RECOMMENDED.equals(prefs.getString(KEY_PRESET,"")),
                scaleHack, fullFrame, stretchViewport);
        customScale = prefs.getInt("custom_scale", scaleHack);
        customFull = prefs.getBoolean("custom_fullframe", fullFrame);
        customStretch = prefs.getBoolean("custom_stretch", stretchViewport);
        applyResolution(resolutionMode);
        fsrMode = prefs.getInt(KEY_FSR, 0);
        aaEnabled = prefs.getBoolean(KEY_AA, false);
        sharpenTenths = prefs.getInt(KEY_SHARPEN, 0);
        shadowBoostPercent = Math.max(0, Math.min(100, prefs.getInt(KEY_SHADOW_BOOST, 0)));
        safeBlackFloor = prefs.getBoolean(KEY_SAFE_BLACK_FLOOR, false);
        safeBlackGray = Math.max(0, Math.min(160, prefs.getInt(KEY_SAFE_BLACK_GRAY, 75)));
        tiltPulseEnabled = prefs.getBoolean(KEY_TILT_PULSE, false);
        tiltPulseThresholdMilliG = TiltGestureSettings.clamp(prefs.getInt(KEY_TILT_THRESHOLD, TiltGestureSettings.upgradeLegacy(prefs.getInt(LEGACY_TILT_THRESHOLD, 32))));
        tiltPulseCooldownMs = Math.max(100, Math.min(1000, prefs.getInt(KEY_TILT_COOLDOWN, 380)));
        // Match the PC launcher contract: diagnostics are opt-in, while the
        // performance/rendering path remains enabled by the selected preset.
        showFps = prefs.getBoolean(KEY_FPS, false);
        debugLogs = prefs.getBoolean(KEY_LOGS, false);
        dumpFrames = prefs.getBoolean(KEY_DUMPS, false);
        pcCompat = prefs.getBoolean(KEY_COMPAT, true);
        fastPresent = prefs.getBoolean(KEY_FAST_PRESENT, true);
        skipReadback = prefs.getBoolean(KEY_SKIP_READBACK, true);
        gpuPresentCopy = prefs.getBoolean(KEY_GPU_COPY, true);
        // This is the user's texture-source choice (managed verified HD vs
        // original). It is no longer tied to the physical package variant:
        // DATA/UPDATEONLY can reuse migrated or imported 4x textures.
        bundledTextures = prefs.getBoolean(KEY_TEXTURES, BuildConfig.BUNDLED_TEXTURES);
        markerTier = prefs.getInt(MarkerTextures.KEY, 0);
        if (MarkerTextures.tier(getFilesDir(), markerTier) == null) markerTier = 0;
        fsr3AhbEnabled = prefs.getBoolean(KEY_FSR3_AHB, false);
        fsr3ForceEnabled = prefs.getBoolean(KEY_FSR3_FORCE, false);
        fsr3FgEnabled = false;
        fsr3DepthEnabled = prefs.getBoolean(KEY_FSR3_DEPTH, false);
        fsr3GpuDepthEnabled = prefs.getBoolean(KEY_FSR3_GPU_DEPTH, false);
        fsr3AsyncEnabled = prefs.getBoolean(KEY_FSR3_ASYNC, false);
        fsr3DirectOutputEnabled = prefs.getBoolean(KEY_FSR3_DIRECT_OUTPUT, false);

        if (freshInstall) {
            qualityPreset = PRESET_RECOMMENDED;
            applyPresetValues(PRESET_RECOMMENDED);
            saveCurrentSettings();
        } else {
            qualityPreset = prefs.getString(KEY_PRESET, "");
            if (qualityPreset == null || qualityPreset.isEmpty()) {
                qualityPreset = detectCurrentPreset();
            }
            // Preserve an explicit preset. Unsupported paths are reported as
            // fallback at runtime rather than rewriting the user's settings.
        }

        // Automated real-device runs launch the exported launcher directly with
        // explicit extras. This avoids screenshot-driven UI control while still
        // exercising the same MainActivity startup path as an interactive run.
        Intent launchIntent = getIntent();
        if (launchIntent.getBooleanExtra("autorun", false)) {
            qualityPreset = PRESET_CUSTOM;
            tiltPulseEnabled = launchIntent.getBooleanExtra("tilt_pulse", tiltPulseEnabled);
            tiltPulseThresholdMilliG = TiltGestureSettings.clamp(launchIntent.getIntExtra("tilt_threshold_mg", launchIntent.hasExtra("tilt_threshold_g100") ? launchIntent.getIntExtra("tilt_threshold_g100", 32) * 10 : tiltPulseThresholdMilliG));
            tiltPulseCooldownMs = Math.max(100, Math.min(1000, launchIntent.getIntExtra("tilt_cooldown_ms", tiltPulseCooldownMs)));
            startGameWithConfig(
                    launchIntent.getBooleanExtra("show_fps", false),
                    launchIntent.getBooleanExtra("debug_logs", false),
                    launchIntent.getBooleanExtra("dump_frames", false),
                    launchIntent.getBooleanExtra("pc_compat", true),
                    launchIntent.getBooleanExtra("fast_present", true),
                    launchIntent.getBooleanExtra("skip_readback", true),
                    launchIntent.getBooleanExtra("gpu_present_copy", false),
                    Math.max(1, Math.min(8, launchIntent.getIntExtra("scale_hack", LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3)))),
                    GameRefreshPolicy.cap(launchIntent.getIntExtra(KEY_CAP, fpsCap)),
                    launchIntent.getBooleanExtra("viewport_stretch", false),
                    launchIntent.getIntExtra("present_fsr", 0),
                    launchIntent.getBooleanExtra("aa", false),
                    launchIntent.getIntExtra("present_sharpen", 0),
                    launchIntent.getBooleanExtra("safe_black_floor", false),
                    launchIntent.getIntExtra("safe_black_gray", 75),
                    launchIntent.getBooleanExtra("stats_log", false),
                    launchIntent.getBooleanExtra("fsr3_ahb_probe", false),
                    launchIntent.getBooleanExtra("fsr3_fg", false),
                    launchIntent.getBooleanExtra("fsr3_real_depth", false),
                    launchIntent.getBooleanExtra("fsr3_gpu_depth", false),
                    launchIntent.getBooleanExtra("fsr3_async", false),
                    launchIntent.getBooleanExtra("fsr3_direct_output", false),
                    launchIntent.getBooleanExtra("fsr3_diag_readback", false),
                    launchIntent.getBooleanExtra("fsr3_trace", false),
                    launchIntent.getBooleanExtra("fsr3_fg_synthetic", false),
                    launchIntent.getBooleanExtra("fsr3_fg_probe", false),
                    launchIntent.getStringExtra("ipa_path"));
            return;
        }

        setContentView(buildUi());
        applyImmersiveMode();
        getWindow().getDecorView().post(this::applyImmersiveMode);
        getWindow().getDecorView().post(() -> showGraphicsGuide(true));
        if (BuildConfig.SAVE_LAB && launchIntent.getBooleanExtra("save_lab_import", false)) {
            runSaveLabImportProbe();
        }
    }

    /** Fixed app-private fixture hook, available only in the isolated lab APK. */
    private void runSaveLabImportProbe() {
        new Thread(() -> {
            File base = new File(getFilesDir(), "save-lab");
            org.json.JSONObject result = new org.json.JSONObject();
            try {
                SaveArchiveCore.Result imported = SaveArchiveImporter.importZip(this,
                        Uri.fromFile(new File(base, "import-test.zip")));
                result.put("status", "ok"); result.put("sbin_files", imported.importedFiles);
                result.put("total_files", imported.totalFiles);
                result.put("backup", imported.backup == null ? org.json.JSONObject.NULL : imported.backup.getName());
            } catch (Exception error) {
                try { result.put("status", "error"); result.put("error", error.toString()); }
                catch (org.json.JSONException ignored) { }
            }
            try (FileOutputStream output = new FileOutputStream(new File(base, "import-test-result.json"))) {
                output.write(result.toString().getBytes(StandardCharsets.UTF_8)); output.getFD().sync();
            } catch (Exception error) { android.util.Log.e("SaveLab", "Could not record import probe", error); }
            String message = result.optString("status").equals("ok") ? L("存档导入测试完成") : L("存档导入被拒绝：") + result.optString("error");
            runOnUiThread(() -> updateSaveImportStatus(message, COLOR_TEXT));
        }, "save-lab-import-probe").start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == DiagnosticExport.REQUEST) {
            diagnosticExport.finish(this, resultCode, data);
            return;
        }
        if (requestCode == REQUEST_MARKER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) importMarker(data.getData());
            return;
        }
        if (requestCode == REQUEST_OLD_APK) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) importOldApk(data.getData());
            return;
        }
        if (requestCode != REQUEST_IMPORT_SAVE_ZIP && requestCode != REQUEST_EXPORT_SAVE_ZIP) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            updateSaveImportStatus(requestCode == REQUEST_EXPORT_SAVE_ZIP ? L("已取消 ZIP 导出。") : L("已取消 ZIP 导入。"), COLOR_MUTED);
            return;
        }
        if (requestCode == REQUEST_EXPORT_SAVE_ZIP) exportSaveZip(data.getData());
        else importSaveZip(data.getData());
    }

    private void chooseExportZip() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("application/zip");
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
        intent.putExtra(Intent.EXTRA_TITLE, "DeadSpace-Three-Slots-" + stamp + ".zip");
        try { startActivityForResult(intent, REQUEST_EXPORT_SAVE_ZIP); }
        catch (ActivityNotFoundException error) { updateSaveImportStatus(L("当前设备没有可用的文件选择器。"), COLOR_WARN); }
    }

    private void exportSaveZip(Uri uri) {
        updateSaveImportStatus(L("正在校验并导出三个槽位……"), COLOR_ACCENT);
        new Thread(() -> {
            try { SaveArchiveImporter.exportZip(this, uri);
                runOnUiThread(() -> updateSaveImportStatus(L("已导出一个 ZIP，包含全部现有槽位和公共设置。可用 ZIP 导入恢复。"), COLOR_ACCENT));
            } catch (Exception error) { runOnUiThread(() -> updateSaveImportStatus(L("导出失败：") + error.getMessage(), COLOR_WARN)); }
        }, "save-archive-export").start();
    }

    private void chooseSaveZip() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Some Android file providers classify ZIPs as octet-stream or expose
        // no MIME type at all. Accept any selectable file and validate the ZIP
        // plus its .sb contents in SaveArchiveImporter.
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_IMPORT_SAVE_ZIP);
        } catch (ActivityNotFoundException error) {
            updateSaveImportStatus(L("当前设备没有可用的文件选择器。"), COLOR_WARN);
        }
    }

    private void chooseSaveBackup() {
        new Thread(() -> {
            try {
                File[] files = SaveArchiveImporter.backups(this);
                runOnUiThread(() -> {
                    if (files.length == 0) { updateSaveImportStatus(L("尚无自动备份。导入或编辑存档时会自动生成。"), COLOR_MUTED); return; }
                    String[] labels = new String[files.length];
                    java.text.DateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault());
                    for (int i = 0; i < files.length; i++) labels[i] = format.format(new java.util.Date(files[i].lastModified())) + "\n" + files[i].getName();
                    new AlertDialog.Builder(this).setTitle(L("恢复自动备份 · 三个槽位"))
                        .setItems(labels, (dialog, index) -> new AlertDialog.Builder(this).setTitle(L("恢复三个槽位？"))
                            .setMessage(L("将恢复此备份内的全部槽位和公共设置。当前存档会再次自动备份。\n") + files[index].getName())
                            .setNegativeButton(L("取消"), null).setPositiveButton(L("恢复"), (confirm, which) -> {
                                updateSaveImportStatus(L("正在校验并恢复备份……"), COLOR_ACCENT);
                                new Thread(() -> {
                                    try { SaveArchiveImporter.restoreBackup(this, files[index].getName());
                                        runOnUiThread(() -> updateSaveImportStatus(L("已恢复三个槽位；恢复前的存档已另行备份。"), COLOR_ACCENT));
                                    } catch (Exception error) { runOnUiThread(() -> updateSaveImportStatus(L("恢复失败：") + error.getMessage(), COLOR_WARN)); }
                                }, "save-backup-restore").start();
                            }).show()).setNegativeButton(L("关闭"), null).show();
                });
            } catch (Exception error) { runOnUiThread(() -> updateSaveImportStatus(L("无法读取备份：") + error.getMessage(), COLOR_WARN)); }
        }, "save-backup-list").start();
    }

    private void importSaveZip(Uri uri) {
        updateSaveImportStatus(L("正在校验并导入 ZIP，请勿关闭启动器……"), COLOR_ACCENT);
        new Thread(() -> {
            try {
                SaveArchiveCore.Result result = SaveArchiveImporter.importZip(this, uri);
                String message = L("已导入 ") + result.importedFiles + L(" 个 .sb 存档。");
                message += L("\n依赖文件：") + (result.totalFiles - result.importedFiles) + L(" 个。");
                if (result.backup != null) {
                    message += L("\n导入前备份：") + result.backup.getName();
                }
                String finalMessage = message;
                runOnUiThread(() -> updateSaveImportStatus(finalMessage, COLOR_TEXT));
            } catch (Exception error) {
                String message = L("导入失败：")
                        + (error.getMessage() == null ? error.getClass().getSimpleName()
                        : error.getMessage());
                runOnUiThread(() -> {
                    updateSaveImportStatus(message, COLOR_WARN);
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                });
            }
        }, "save-import").start();
    }

    private void updateSaveImportStatus(String message, int color) {
        if (saveImportStatus == null) {
            return;
        }
        saveImportStatus.setText(message);
        saveImportStatus.setTextColor(color);
    }

    private static String L(String value) { return LauncherLanguage.text(value); }

    private View buildUi() {
        displayedSystemLocale = LauncherLanguage.deviceLocale();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BG);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(28), dp(24), dp(28), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));


        TextView eyebrow = text(BuildConfig.VERSION_NAME + "  /  ANDROID  /  1.3.34", 11, COLOR_ACCENT, true);
        eyebrow.setLetterSpacing(0.22f);
        eyebrow.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        content.addView(eyebrow);

        TextView title = text("DeadSpaceMobile-Restored", 30, COLOR_TEXT, true);
        title.setPadding(0, dp(7), 0, dp(3));
        content.addView(title);

        TextView subtitle = text(
                L("快行动，破坏者！\n让我们把泰坦空间站烧成灰！"),
                14, COLOR_MUTED, false);
        subtitle.setPadding(0, 0, 0, dp(16));
        content.addView(subtitle);

        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(panelBackground(COLOR_PANEL, COLOR_LINE));
        LauncherBackdropView backdrop = new LauncherBackdropView(this);
        hero.addView(backdrop, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout heroRow = new LinearLayout(this);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);
        heroRow.setPadding(dp(18), dp(16), dp(18), dp(16));

        ImageView gameIcon = new ImageView(this);
        gameIcon.setImageResource(R.drawable.icon);
        gameIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        gameIcon.setBackground(panelBackground(COLOR_BG, COLOR_LINE));
        gameIcon.setClipToOutline(true);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(112), dp(112));
        iconParams.rightMargin = dp(18);
        heroRow.addView(gameIcon, iconParams);

        LinearLayout heroCopy = new LinearLayout(this);
        heroCopy.setOrientation(LinearLayout.VERTICAL);
        TextView heroKicker = text("ISHIMURA / USG / 02", 10, COLOR_ACCENT, true);
        heroKicker.setLetterSpacing(0.2f);
        heroKicker.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        heroCopy.addView(heroKicker);
        TextView heroTitle = text("DeadSpaceMobile-Restored", 22, COLOR_TEXT, true);
        heroTitle.setLetterSpacing(0.01f);
        heroTitle.setPadding(0, dp(2), 0, 0);
        heroCopy.addView(heroTitle);
        TextView heroBody = text(
                L("原版 1.3.34 内容 · PC 主线修复 · Android 触摸与横屏适配"),
                12, COLOR_MUTED, false);
        heroBody.setPadding(0, dp(5), 0, dp(8));
        heroCopy.addView(heroBody);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(chip(L("原生 3×")));
        chips.addView(chip("FXAA + CAS"));
        chips.addView(chip("PC FIX"));
        heroCopy.addView(chips);
        heroRow.addView(heroCopy, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        LinearLayout credits = new LinearLayout(this);
        credits.setOrientation(LinearLayout.VERTICAL);
        credits.setGravity(Gravity.END);
        credits.setPadding(dp(16), 0, 0, 0);
        TextView creditsLabel = text("CREW / CREDITS", 9, COLOR_ACCENT, true);
        creditsLabel.setLetterSpacing(0.18f);
        creditsLabel.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        creditsLabel.setGravity(Gravity.END);
        credits.addView(creditsLabel);
        TextView projectCredit = text("DeadSpaceMobile-Restored" + " · SomJs", 10, COLOR_TEXT, false);
        projectCredit.setGravity(Gravity.END);
        projectCredit.setPadding(0, dp(5), 0, 0);
        credits.addView(projectCredit);
        heroRow.addView(credits, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        hero.addView(heroRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        content.addView(hero, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView creditsPanel = text(
                "DeadSpaceMobile-Restored" + "\n" +
                        L("基于 touchHLE 与 HyperHLE\n") +
                        L("本项目链接当前可能暂时处于私有状态\n") +
                        L("SomJs：项目主要开发、手柄游玩测试、骁龙 Android 设备游玩测试\n") +
                        L("lxyun_2（腹黑小喵）：超级校对、超级测试\n") +
                        L("MisakaCharlotte（是的呀啊）：超级校对、超级测试\n") +
                        L("特洛克·洛克莱斯：超级检查测试\n") +
                        L("天雷本雷：键鼠游玩测试、天玑 Android 设备游玩测试\n") +
                        L("豆沙包里有磁：键鼠测试（顶着极低的全转储帧率）\n") +
                        L("问题反馈：https://github.com/SomJsA/DeadSpaceMobile-Restored/issues\n") +
                        L("项目 / Project：https://github.com/SomJsA/HyperHLE_ds_compat-android\n") +
                        L("上游 / Upstream：https://github.com/touchHLE/touchHLE · https://github.com/HyperHLE/HyperHLE\n") +
                        L("SomJs 渠道：Bilibili https://space.bilibili.com/34237026 · Reddit https://www.reddit.com/user/SomJs/ · GitHub https://github.com/SomJsA\n") +
                        L("死亡空间贴吧汉化组：https://tieba.baidu.com/wxf/341915?kw=%E6%AD%BB%E4%BA%A1%E7%A9%BA%E9%97%B4&fr=sharewise"),
                11, COLOR_TEXT, false);
        creditsPanel.setAutoLinkMask(Linkify.WEB_URLS);
        creditsPanel.setLinksClickable(true);
        creditsPanel.setMovementMethod(LinkMovementMethod.getInstance());
        creditsPanel.setLinkTextColor(COLOR_ACCENT);
        creditsPanel.setBackground(panelBackground(COLOR_PANEL, COLOR_LINE));
        creditsPanel.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams creditsPanelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        creditsPanelParams.topMargin = dp(12);
        creditsPanelParams.bottomMargin = dp(10);
        content.addView(creditsPanel, creditsPanelParams);
        GithubUpdates.add(this, content);
        PackageIntegrity.add(this, content);
        Button importOldApk = button(LauncherLanguage.text("导入旧版 APK 恢复资源…", "Import old APK to restore resources…"), false);
        importOldApk.setOnClickListener(v -> beginOldApkImport());
        LinearLayout.LayoutParams importOldParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        importOldParams.topMargin = dp(8);
        content.addView(importOldApk, importOldParams);
        Button installComplete = button(LauncherLanguage.text("安装 DATA / FULL 完整包", "Install DATA / FULL"), false);
        installComplete.setOnClickListener(v -> ResourceRecovery.openReleases(this));
        content.addView(installComplete, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
        TextView resourceHelp = text(LauncherLanguage.text(
                "UPDATEONLY 只含程序壳：会校验并复用旧版已提取的原版游戏数据和 4× 纹理。若旧 APK 已被系统更新替换且旧版本从未提取过资源，则无法从被替换的 APK 中恢复；请导入仍保留的旧版 DATA/HD APK，或安装 DATA/FULL。存档与偏好设置不受导入影响，vandal.marker 路径和选择保持不变。",
                "UPDATEONLY is a shell: it verifies and reuses the original game data and 4x textures already extracted by an older version. If the system replaced the old APK and it never extracted resources, recovery from that replaced APK is impossible: import a retained old DATA/HD APK or install DATA/FULL. Saves, preferences and vandal.marker stay intact."),
                12, COLOR_MUTED, false);
        resourceHelp.setLineSpacing(0f, 1.08f);
        resourceHelp.setPadding(dp(6), dp(6), dp(6), dp(10));
        content.addView(resourceHelp);

        LinearLayout qualityBlock = pageColumn();
        CheckBox overlayToggle = addToggle(qualityBlock, L("高清文字组件（章节 / 任务 / 字幕）"), L("章节、任务追踪与字幕的总开关；语言在下面选择，样式在外部预览器调整。"),
                prefs.getBoolean("overlay_enabled", true));
        overlayToggle.setOnCheckedChangeListener((button, checked) -> {classicHD.setEnabled(checked);prefs.edit().putBoolean("overlay_enabled", checked).apply();saveCurrentSettings();});

        classicHD = addToggle(qualityBlock,
                LauncherLanguage.text("仿原版高清字幕", "Classic HD subtitles"),
                LauncherLanguage.text("沿用游戏的原始断行、时间和字幕开关。关闭时使用当前高清样式。",
                                      "Use the original line breaks, timing and in-game subtitle switch. Turn off for the current HD style."),
                prefs.getBoolean(KEY_CLASSIC_HD, false));
        classicHD.setEnabled(overlayToggle.isChecked());
        classicHD.setOnCheckedChangeListener((button,checked) -> saveCurrentSettings());
        TextView hdLanguageLabel=text(L("游戏与高清文字语言"),13,COLOR_TEXT,true);
        hdLanguageLabel.setPadding(0,dp(8),0,dp(2));qualityBlock.addView(hdLanguageLabel);
        Spinner hdLanguagePicker=new Spinner(this);
        ArrayAdapter<String> hdLanguages=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,
                HdTextLanguage.labels(this));
        hdLanguages.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        hdLanguagePicker.setAdapter(hdLanguages);
        hdLanguagePicker.setSelection(HdTextLanguage.index(this));
        hdLanguagePicker.setContentDescription(L("游戏与高清文字语言"));
        hdLanguagePicker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id){
                // Compare picker choices, not resolved values (Auto can also mean English).
                if (position != HdTextLanguage.index(LauncherActivity.this)) {
                    HdTextLanguage.set(LauncherActivity.this, HdTextLanguage.codeAt(position));
                    saveCurrentSettings();
                }
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        qualityBlock.addView(hdLanguagePicker,new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,dp(48)));

        LinearLayout displayBlock=pageColumn();
        resolutionButton = addCycleButton(displayBlock, "", v -> new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("分辨率模式", "Resolution mode"))
                .setSingleChoiceItems(LaunchReview.modeNames(), resolutionMode, (dialog, selected) -> {
                    applyResolution(selected);
                    updateChoiceLabels();
                    onQualitySettingChanged();
                    dialog.dismiss();
                }).setNegativeButton(L("取消"), null).show());
        scaleButton = addCycleButton(displayBlock, "", v -> {
            customScale = scaleHack >= 8 ? 1 : scaleHack + 1;
            applyResolution(ResolutionPolicy.CUSTOM);
            updateChoiceLabels();onQualitySettingChanged();
        });
        primaryResolution=text(LaunchReview.resolution(this,scaleHack,stretchViewport,fullFrame),13,COLOR_TEXT,false);
        displayBlock.addView(primaryResolution);
        capButton = addCycleButton(displayBlock, "", view -> chooseFrameLimit());
        Button guide = addCycleButton(displayBlock, "", v -> showGraphicsGuide(false));
        guide.setText(LauncherLanguage.text("查看画质说明", "Graphics guide") + "   ›");
        textureSource = addCycleButton(displayBlock, "", v -> chooseTextures());
        shortEdgeButton = addCycleButton(displayBlock, "", view -> chooseQueueOrEdge(false));
        supersampleButton = addCycleButton(displayBlock, "", view -> chooseSupersampling());
        msaaButton = addCycleButton(displayBlock, "", view -> chooseMsaa());
        lightingToggle=addToggle(displayBlock,L("高级光影"),
                L("恢复护甲与环境反光、动态灯光等原生高档效果；普通版默认关闭，HD版默认开启。"),LaunchReview.lighting(prefs));
        lightingToggle.setOnCheckedChangeListener((button,checked)-> {
            prefs.edit().putBoolean(LaunchReview.LIGHTING,checked).apply();
            updateMsaaLabel();
            saveCurrentSettings();
        });
        TextView languageNote=text(L("可选中文、English、法语、德语、意大利语、韩语和西班牙语；日语原包只有占位文本，使用 English 回退。启动时同步原生语言；关闭高清文字组件仍保留选择。"),12,COLOR_MUTED,false);
        languageNote.setPadding(0,dp(8),0,dp(16));displayBlock.addView(languageNote);
        addSection(displayBlock,LauncherLanguage.text("其他画面选项","More graphics options"));

        shadowBoostButton = addCycleButton(displayBlock, "", v -> {
            shadowBoostPercent = shadowBoostPercent == 0 ? 30
                    : (shadowBoostPercent <= 30 ? 60 : (shadowBoostPercent <= 60 ? 100 : 0));
            updateChoiceLabels();
            prefs.edit().putInt(KEY_SHADOW_BOOST, shadowBoostPercent).apply();
        });
        TextView shadowHint = text(L("已弃用，默认 0%；会放大暗部色阶和色偏，无法恢复纯黑细节。仅保留作对照。"), 12, COLOR_MUTED, false);
        shadowHint.setPadding(dp(8), 0, dp(8), dp(8));
        displayBlock.addView(shadowHint);

        addSection(displayBlock, L("护眼模式（实验性）"));
        safeBlackFloorToggle = addToggle(displayBlock,
                L("将接近黑色替换为灰色"),
                L("原游戏存在大量整屏明暗跳变；不调节时可能难以忍受，灰度过高会把黑场抬成发白。")
                        + L("默认关闭，不改变深度、排序或输入。"),
                safeBlackFloor);
        safeBlackFloorToggle.setOnCheckedChangeListener((button, checked) -> {
            safeBlackFloor = checked;
            updateSafeBlackGrayUi();
            onQualitySettingChanged();
        });
        LinearLayout grayRow = new LinearLayout(this);
        grayRow.setOrientation(LinearLayout.HORIZONTAL);
        grayRow.setGravity(Gravity.CENTER_VERTICAL);
        grayRow.setPadding(dp(8), dp(2), dp(8), dp(8));
        TextView grayLabel = text(L("黑色替换灰度（推荐 / 默认 75 / 255）"), 13, COLOR_TEXT, true);
        grayRow.addView(grayLabel, new LinearLayout.LayoutParams(0, dp(44), 1.0f));
        safeBlackGrayValue = text(safeBlackGray + " / 255", 13, COLOR_ACCENT, true);
        safeBlackGrayValue.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        grayRow.addView(safeBlackGrayValue, new LinearLayout.LayoutParams(dp(90), dp(44)));
        displayBlock.addView(grayRow);
        safeBlackGraySeek = new SeekBar(this);
        safeBlackGraySeek.setMax(160);
        safeBlackGraySeek.setProgress(safeBlackGray);
        safeBlackGraySeek.setContentDescription(L("黑色替换灰度"));
        safeBlackGraySeek.setPadding(dp(8), 0, dp(8), dp(8));
        displayBlock.addView(safeBlackGraySeek, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        TextView grayHint = text(L("0 = 黑色；160 = 较亮灰色。建议从 75 附近逐步调整。只在最终 GPU 显示层处理，不回读整帧。"), 12, COLOR_MUTED, false);
        grayHint.setPadding(dp(8), 0, dp(8), dp(8));
        displayBlock.addView(grayHint);
        safeBlackGraySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                safeBlackGray = Math.max(0, Math.min(160, progress));
                if (safeBlackGrayValue != null) safeBlackGrayValue.setText(safeBlackGray + " / 255");
            }
            public void onStartTrackingTouch(SeekBar seekBar) { }
            public void onStopTrackingTouch(SeekBar seekBar) { onQualitySettingChanged(); }
        });
        updateSafeBlackGrayUi();

        LinearLayout controlsBlock=pageColumn();
        addSection(controlsBlock, LauncherLanguage.text("游戏音频", "Game audio"));
        audioButton = addCycleButton(controlsBlock, "", view -> chooseQueueOrEdge(true));
        controlsBlock.addView(text(LauncherLanguage.text(
                "缩短缓冲可减少声音延迟。若出现杂音或断音，请恢复标准 6 块。",
                "A shorter buffer may reduce delay. If sound breaks up, restore the standard six blocks."), 13, COLOR_TEXT, false));
        addSection(controlsBlock, L("Android 输入"));
        tiltPulseToggle = addToggle(controlsBlock,
                L("侧向切换模式冷却（Android）"),
                L("开启：一次较强侧向偏转只触发一次主/副模式切换，设备回正后才可再次触发；")
                        + L("关闭：回到原生连续加速度输入语义。与护眼模式和横屏确认独立。"),
                tiltPulseEnabled);
        tiltPulseToggle.setOnCheckedChangeListener((button, checked) -> {
            tiltPulseEnabled = checked;
            saveCurrentSettings();
        });
        LinearLayout tiltThresholdRow = new LinearLayout(this);
        tiltThresholdRow.setOrientation(LinearLayout.HORIZONTAL);
        tiltThresholdRow.setGravity(Gravity.CENTER_VERTICAL);
        tiltThresholdRow.setPadding(dp(8), dp(2), dp(8), 0);
        tiltThresholdRow.addView(text(L("侧向强度阈值"), 13, COLOR_TEXT, true), new LinearLayout.LayoutParams(0, dp(40), 1.0f));
        tiltThresholdValue = text("", 13, COLOR_ACCENT, true);
        tiltThresholdValue.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        tiltThresholdRow.addView(tiltThresholdValue, new LinearLayout.LayoutParams(dp(105), dp(40)));
        controlsBlock.addView(tiltThresholdRow);
        tiltThresholdSeek = new SeekBar(this);
        tiltThresholdSeek.setMax(720);
        tiltThresholdSeek.setProgress(tiltPulseThresholdMilliG - 80);
        tiltThresholdSeek.setContentDescription(L("侧向切换强度阈值"));
        tiltThresholdSeek.setPadding(dp(8), 0, dp(8), 0);
        controlsBlock.addView(tiltThresholdSeek, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
        LinearLayout tiltCooldownRow = new LinearLayout(this);
        tiltCooldownRow.setOrientation(LinearLayout.HORIZONTAL);
        tiltCooldownRow.setGravity(Gravity.CENTER_VERTICAL);
        tiltCooldownRow.setPadding(dp(8), dp(2), dp(8), 0);
        tiltCooldownRow.addView(text(L("侧向切换冷却时间"), 13, COLOR_TEXT, true), new LinearLayout.LayoutParams(0, dp(40), 1.0f));
        tiltCooldownValue = text("", 13, COLOR_ACCENT, true);
        tiltCooldownValue.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        tiltCooldownRow.addView(tiltCooldownValue, new LinearLayout.LayoutParams(dp(105), dp(40)));
        controlsBlock.addView(tiltCooldownRow);
        tiltCooldownSeek = new SeekBar(this);
        tiltCooldownSeek.setMax(900);
        tiltCooldownSeek.setProgress(tiltPulseCooldownMs - 100);
        tiltCooldownSeek.setContentDescription(L("侧向切换冷却时间"));
        tiltCooldownSeek.setPadding(dp(8), 0, dp(8), 0);
        controlsBlock.addView(tiltCooldownSeek, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
        TextView tiltHint = text(L("强度越高越不易误触；冷却越长，连续侧向偏转越不容易重复切换。默认 0.128G / 380ms。"), 12, COLOR_MUTED, false);
        tiltHint.setPadding(dp(8), 0, dp(8), dp(8));
        controlsBlock.addView(tiltHint);
        updateTiltPulseUi();
        tiltThresholdSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tiltPulseThresholdMilliG = TiltGestureSettings.clamp(progress + 80);
                updateTiltPulseUi();
            }
            public void onStartTrackingTouch(SeekBar seekBar) { }
            public void onStopTrackingTouch(SeekBar seekBar) { saveCurrentSettings(); }
        });
        tiltCooldownSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tiltPulseCooldownMs = Math.max(100, Math.min(1000, progress + 100));
                updateTiltPulseUi();
            }
            public void onStartTrackingTouch(SeekBar seekBar) { }
            public void onStopTrackingTouch(SeekBar seekBar) { saveCurrentSettings(); }
        });

        advancedContainer = pageColumn();
        LinearLayout vulkanPanel=advancedGroup(advancedContainer,"FSR3 / Vulkan");
        TextView fsr3Status = text(Fsr3Capabilities.summary(this), 13, COLOR_MUTED, false);
        fsr3Status.setPadding(0, dp(4), 0, dp(8));
        vulkanPanel.addView(fsr3Status);
        addInfoCard(vulkanPanel,
                L("当前是什么状态"),
                L("这是带真实 D16 深度、异步一帧流水线的 FSR3.1 实验路径，仍不是完整时间超分。\n")
                        + L("已接通：RGBA8 颜色、游戏深度、AHB/EGLImage、Vulkan 外部内存和超分输出。\n")
                        + L("仍缺失：真实运动向量、相机 jitter、有效历史帧和 HUD/UI 分层。\n")
                        + L("异步模式会固定增加约 1 帧显示延迟；它不是帧生成，也不能对外宣称完整 FSR3。"),
                COLOR_WARN);
        addInfoCard(vulkanPanel,
                L("Adreno 740 实机基线与优化结果"),
                L("固定第 8 章、2376x1080 Surface、录像后段中位数：\n")
                        + L("原生 960x1440：60.2 FPS / 16.56 ms / 1% low 41.8。\n")
                        + L("同步 FSR 640x960：21.1 FPS / 49.26 ms / 1% low 5.7。\n")
                        + L("异步 FSR 640x960：50.5 FPS / 19.84 ms / 1% low 38.1。\n")
                        + L("异步 FSR 960x1440：44.8 FPS / 22.17 ms / 1% low 35.4。\n")
                        + L("PSS 约 2.8 GB；直写 2× 曾异常到 4.37 GB。")
                        + L("仅 Adreno 740 有这组证据，未知 GPU 必须回退原生。"),
                COLOR_WARN);
        addInfoCard(vulkanPanel,
                L("兼容门槛"),
                L("要求 Android 12+、arm64-v8a、Vulkan 1.2+ Compute、AHB 外部内存、")
                        + L("EGL 外部图像和 EGL_KHR_gl_renderbuffer_image。\n")
                        + L("当前只有 Adreno 740 有真实深度和 gameplay 证据；未知 GPU 应回退原生。\n")
                        + L("游戏固定横屏，用户旋转不属于验收需求。"),
                COLOR_ACCENT);
        fsr3ForceToggle = addToggle(vulkanPanel,
                L("强制启用 FSR3（高风险）"),
                L("即使 Vulkan 1.2 / AHB / EGLImage 预检失败也把开关传给原生层。")
                        + L("用于收集驱动实测证据，不保证可运行；出现黑屏或闪退请关闭。"),
                fsr3ForceEnabled);
        fsr3AhbToggle = addToggle(vulkanPanel,
                L("FSR3.1 Vulkan 超分（实验）"),
                L("总开关。把游戏 GLES 颜色通过共享 AHB 送入 FSR3.1 Vulkan。")
                        + L("关闭后立即回到原生呈现；只有同时开启下面的真实深度，")
                        + L("FSR 才会收到 depth=true。"),
                fsr3AhbEnabled);
        fsr3FgToggle = addToggle(vulkanPanel,
                L("FSR3 帧生成（暂不可用）"),
                L("没有真实 per-pixel motion、低延迟呈现和 UI 分层。")
                        + L("普通开关会安全拒绝，不能用它冒充帧数提升。"),
                false);
        fsr3DepthToggle = addToggle(vulkanPanel,
                L("真实深度输入 D16（实验）"),
                L("通过 EGLImage 读取游戏深度并上传给 FSR3。")
                        + L("该路径每帧有 CPU 读回开销，但缺少它时 depth=false，")
                        + L("只能验证呈现链路，不能算完整超分输入。"),
                fsr3DepthEnabled);
        fsr3GpuDepthToggle = addToggle(vulkanPanel,
                L("GPU 深度直通（实验）"),
                L("通过 EGLImage 和 glBlitFramebuffer 将 D16 深度写入 AHardwareBuffer，")
                        + L("避免每帧 CPU glReadPixels。仅 Adreno 740 已验证；失败时回退 CPU。"),
                fsr3GpuDepthEnabled);
        fsr3AsyncToggle = addToggle(vulkanPanel,
                L("异步 FSR 流水线（实验）"),
                L("在 CPU 侧不等当前 FSR GPU 完成：提交当前帧后显示上一帧已完成的 FSR 输出，")
                        + L("让当前游戏渲染与上一帧超分重叠。代价是固定增加约 1 帧显示延迟；")
                        + L("首帧和异常时自动回退原生。默认关闭，帧生成/诊断读回开启时也不使用。"),
                fsr3AsyncEnabled);
        fsr3DirectOutputToggle = addToggle(vulkanPanel,
                L("FSR 直接写输出 AHB（实验）"),
                L("让 FSR3 直接写入用于 GLES 呈现的 AHardwareBuffer，")
                        + L("省掉 1620×1080 中间纹理到输出 AHB 的全画面复制。")
                        + L("依赖异步流水线；驱动不支持外部存储图像时自动回退。默认关闭。"),
                fsr3DirectOutputEnabled);
        fsr3SelectionStatus = text("", 13, COLOR_WARN, false);
        fsr3SelectionStatus.setLineSpacing(0f, 1.08f);
        fsr3SelectionStatus.setPadding(dp(16), dp(12), dp(16), dp(12));
        fsr3SelectionStatus.setBackground(
                panelBackground(COLOR_PANEL_ALT, COLOR_LINE));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.bottomMargin = dp(8);
        vulkanPanel.addView(fsr3SelectionStatus, statusParams);
        updateFsr3ControlEnablement();
        fsr3FgToggle.setEnabled(false);
        fsr3ForceToggle.setOnCheckedChangeListener((button, checked) -> {
            fsr3ForceEnabled = checked;
            if (checked && !fsr3Supported) {
                Toast.makeText(this,
                        L("已允许 FSR3 强开：此路径仅用于实验，可能黑屏或闪退。"),
                        Toast.LENGTH_LONG).show();
            }
            if (!checked && !fsr3Supported) {
                fsr3AhbEnabled = false;
                setChecked(fsr3AhbToggle, false);
            }
            onQualitySettingChanged();
            updateFsr3SelectionStatus();
        });
        fsr3AhbToggle.setOnCheckedChangeListener((button, checked) -> {
            fsr3AhbEnabled = checked;
            onQualitySettingChanged();
            updateFsr3SelectionStatus();
        });
        fsr3DepthToggle.setOnCheckedChangeListener((button, checked) -> {
            fsr3DepthEnabled = checked;
            onQualitySettingChanged();
            updateFsr3SelectionStatus();
        });
        fsr3GpuDepthToggle.setOnCheckedChangeListener((button, checked) -> {
            fsr3GpuDepthEnabled = checked;
            onQualitySettingChanged();
            updateFsr3SelectionStatus();
        });
        fsr3AsyncToggle.setOnCheckedChangeListener((button, checked) -> {
            fsr3AsyncEnabled = checked;
            onQualitySettingChanged();
            updateFsr3SelectionStatus();
        });
        fsr3DirectOutputToggle.setOnCheckedChangeListener((button, checked) -> {
            fsr3DirectOutputEnabled = checked;
            onQualitySettingChanged();
            updateFsr3SelectionStatus();
        });
        updateFsr3SelectionStatus();

        LinearLayout perfPanel=advancedGroup(advancedContainer,L("性能"));
        fpsToggle = addToggle(perfPanel,
                L("显示游戏 FPS"),
                L("显示游戏每秒提交的帧数、平均帧时间和累计帧号。屏幕刷新率由系统决定。"),
                showFps);
        fpsToggle.setOnCheckedChangeListener((button, checked) -> {
            showFps = checked;
            saveCurrentSettings();
        });
        fullFrameButton = addCycleButton(perfPanel, "", v -> {
            customFull = !fullFrame;
            customStretch = false;
            applyResolution(ResolutionPolicy.CUSTOM);
            updateChoiceLabels();
            onQualitySettingChanged();
        });
        stretchButton = addCycleButton(perfPanel, "", v -> {
            customStretch = !stretchViewport;
            customFull = false;
            applyResolution(ResolutionPolicy.CUSTOM);
            updateChoiceLabels();
            onQualitySettingChanged();
        });
        fastPresentToggle = addToggle(perfPanel,
                L("快速呈现"),
                L("绕过 glReadPixels 合成路径；当前 OnePlus 设备已验证稳定，若其他设备闪烁请关闭。"),
                fastPresent);
        fastPresentToggle.setOnCheckedChangeListener((button, checked) -> {
            fastPresent = checked;
            onQualitySettingChanged();
        });
        skipReadbackToggle = addToggle(perfPanel,
                L("跳过读回 Finish"),
                L("省掉每帧 glFinish；当前设备已验证画面正常，若出现黑帧请关闭。"),
                skipReadback);
        skipReadbackToggle.setOnCheckedChangeListener((button, checked) -> {
            skipReadback = checked;
            onQualitySettingChanged();
        });
        gpuCopyToggle = addToggle(perfPanel,
                L("GPU 复制呈现（实验）"),
                L("用 GPU 复制 renderbuffer 代替每帧 CPU 读回；失败时关闭并回退。"),
                gpuPresentCopy);
        gpuCopyToggle.setOnCheckedChangeListener((button, checked) -> {
            gpuPresentCopy = checked;
            onQualitySettingChanged();
        });
        LinearLayout filtersPanel=advancedGroup(advancedContainer,L("FSR / 抗锯齿"));
        fsrButton = addCycleButton(filtersPanel, "", v -> {
            fsrMode = fsrMode >= 2 ? 0 : fsrMode + 1;
            updateChoiceLabels();
            onQualitySettingChanged();
        });
        aaButton = addCycleButton(filtersPanel, "", v -> {
            aaEnabled = !aaEnabled;
            updateChoiceLabels();
            onQualitySettingChanged();
        });
        sharpenButton = addCycleButton(filtersPanel, "", v -> {
            sharpenTenths = sharpenTenths == 0 ? 5 : (sharpenTenths == 5 ? 10 : 0);
            updateChoiceLabels();
            onQualitySettingChanged();
        });
        TextView qualityHint = text(
                L("FSR、FXAA 与 CAS 会提升清晰度，但会增加 GPU 负载；速度优先时请保持关闭。"),
                13, COLOR_MUTED, false);
        qualityHint.setPadding(0, dp(4), 0, dp(8));
        filtersPanel.addView(qualityHint);

        LinearLayout diagnosticPanel=advancedGroup(advancedContainer,L("诊断"));
        addLogExport(diagnosticPanel);
        TextView textureCacheWarning = text(
                LauncherLanguage.text(
                        "只清理可再生的 PVRTC 解码缓存和旧式展开缓存。已校验并迁入持久目录的 4× 高清纹理、原版 IPA、存档、vandal.marker 和画质设置都会保留。请先退出游戏；未缓存纹理会在需要时重新生成。",
                        "Only regenerable PVRTC decode caches and legacy extraction caches are removed. Verified 4x HD textures in the protected store, the original IPA, saves, vandal.marker and graphics settings are kept. Exit the game first; uncached textures are rebuilt on demand."),
                13, COLOR_MUTED, false);
        textureCacheWarning.setLineSpacing(0f, 1.08f);
        textureCacheWarning.setPadding(0, dp(4), 0, dp(6));
        diagnosticPanel.addView(textureCacheWarning);
        Button clearTextureCaches = addCycleButton(diagnosticPanel, "", v -> confirmClearTextureCaches());
        clearTextureCaches.setText(LauncherLanguage.text("完全清理纹理缓存", "Clear all generated texture caches"));
        logsToggle = addToggle(diagnosticPanel,
                L("详细调试日志"),
                L("开启投影、雾、draw、纹理和 FPS 日志；会增加 CPU 与 logcat 负载。"),
                debugLogs);
        logsToggle.setOnCheckedChangeListener((button, checked) -> {
            debugLogs = checked;
            saveCurrentSettings();
        });
        dumpsToggle = addToggle(diagnosticPanel,
                L("帧转储"),
                L("点按右上角帧率框，连续抓取 32 帧到应用目录 diagnostics/frames，含帧号、时间和尺寸。每次启动最多 1 GiB，抓取会影响帧率。默认关闭。"),
                dumpFrames);
        dumpsToggle.setOnCheckedChangeListener((button, checked) -> {
            dumpFrames = checked;
            saveCurrentSettings();
        });

        LinearLayout compatibilityPanel=advancedGroup(advancedContainer,L("兼容"));
        compatToggle = addToggle(compatibilityPanel,
                L("PC 渲染兼容修复"),
                L("投影 z、深度 LEQUAL、no-fog、ScreenScale=2 和字体缩放。建议保持开启。"),
                pcCompat);
        compatToggle.setOnCheckedChangeListener((button, checked) -> {
            pcCompat = checked;
            onQualitySettingChanged();
        });

        TextView pathHint = text(
                L("诊断文件目录：") + new File(RuntimeStorage.dataBase(this), "diagnostics").getAbsolutePath(),
                13, COLOR_MUTED, false);
        pathHint.setPadding(0, dp(14), 0, dp(16));
        compatibilityPanel.addView(pathHint);

        LinearLayout saveBlock=pageColumn();
        TextView storage=text(L("资料位置：")+RuntimeStorage.dataBase(this).getAbsolutePath()+L("\n布局 v1；配置与存档分区保存。somjs与旧包独立，旧进度可导出三槽ZIP后导入。"),13,COLOR_MUTED,false);
        saveBlock.addView(storage);
        Button storageChoice=button(L("资料位置 · 文档目录 / 旧版位置"),false);
        storageChoice.setOnClickListener(v->new AlertDialog.Builder(this).setTitle(L("选择资料位置"))
            .setMessage(L("新安装默认使用应用专属Documents，可从系统文件选择器的本应用入口访问。卸载前请导出存档。切换只选择该位置，不会搬移或合并进度。"))
            .setPositiveButton(L("文档目录"),(d,w)->selectStorage(RuntimeStorage.DOCUMENTS))
            .setNeutralButton(L("旧版位置"),(d,w)->selectStorage(RuntimeStorage.LEGACY)).setNegativeButton(L("取消"),null).show());
        saveBlock.addView(storageChoice,new LinearLayout.LayoutParams(-1,dp(48)));
        addInfoCard(
                saveBlock,
                L("三个槽位，一个 ZIP"),
                L("导出包含全部现有档案和公共设置；导入可整组恢复。也兼容 Documents/var 和直接包含 .sb 的存档包。")
                        + L("导入前会先把当前 Documents 备份到 save-backups；")
                        + L("请先关闭正在运行的游戏。"),
                COLOR_ACCENT);
        Button exportSave = button(L("导出三槽位 ZIP"), false);
        exportSave.setOnClickListener(v -> chooseExportZip());
        saveBlock.addView(exportSave, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
        Button importSave = button(L("选择 ZIP 存档并导入"), false);
        importSave.setOnClickListener(v -> chooseSaveZip());
        LinearLayout.LayoutParams importParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        importParams.bottomMargin = dp(8);
        saveBlock.addView(importSave, importParams);
        saveImportStatus = text(
                L("尚未导入。支持 SBIN、版本文件和已知存档依赖，ZIP 解压上限 256 MB。"),
                12, COLOR_MUTED, false);
        saveImportStatus.setPadding(dp(14), dp(12), dp(14), dp(12));
        saveImportStatus.setBackground(panelBackground(COLOR_PANEL, COLOR_LINE));
        LinearLayout.LayoutParams saveStatusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        saveStatusParams.bottomMargin = dp(8);
        saveBlock.addView(saveImportStatus, saveStatusParams);
        Button editor = button(L("存档编辑与内购模块"), false);
        editor.setOnClickListener(v -> SaveEditorDialog.show(this));
        saveBlock.addView(editor, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
        Button restoreBackup = button(L("恢复自动备份"), false);
        restoreBackup.setOnClickListener(v -> chooseSaveBackup());
        saveBlock.addView(restoreBackup, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
        Button saveAdvanced=button(L("高级 · 自动采集存档节点  ▾"),false);
        saveBlock.addView(saveAdvanced,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,dp(50)));
        LinearLayout nodeOptions=new LinearLayout(this);nodeOptions.setOrientation(LinearLayout.VERTICAL);
        saveBlock.addView(nodeOptions);addSaveNodeControls(nodeOptions);nodeOptions.setVisibility(View.GONE);
        saveAdvanced.setOnClickListener(v->{boolean open=nodeOptions.getVisibility()!=View.VISIBLE;
            nodeOptions.setVisibility(open?View.VISIBLE:View.GONE);saveAdvanced.setText(open?L("高级 · 自动采集存档节点  ▴"):L("高级 · 自动采集存档节点  ▾"));});

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        Button reset = button(L("恢复默认"), false);
        reset.setOnClickListener(v -> resetDefaults());
        actions.addView(reset, new LinearLayout.LayoutParams(0, dp(54), 1.0f));

        View gap = new View(this);
        actions.addView(gap, new LinearLayout.LayoutParams(dp(12), dp(1)));

        Button start = button(L("启动游戏"), true);
        start.setOnClickListener(v -> startGame());
        actions.addView(start, new LinearLayout.LayoutParams(0, dp(54), 1.7f));
        updateChoiceLabels();
        updatePresetUi();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.HORIZONTAL);
        page.setBackgroundColor(COLOR_BG);
        boolean english=LauncherLanguage.english();
        String[] sections=english
                ? new String[]{"About","HD text","Display & lighting","Gestures","Advanced","Saves & files","Gamepad & sticks"}
                : new String[]{"关于","高清文字","显示与光影","操作手势","详细设置","存档与文件","手柄与摇杆"};
        FrameLayout pages=new FrameLayout(this);
        View[] panels={scroll,scrollPage(qualityBlock),scrollPage(displayBlock),scrollPage(controlsBlock),
                scrollPage(advancedContainer),scrollPage(saveBlock),gamepadPage()};
        for(View panel:panels)pages.addView(panel,new FrameLayout.LayoutParams(-1,-1));
        TextView heading=text("",17,COLOR_ACCENT,true);
        View rail=buildNavigationRail(panels,sections,heading,actions);
        int railDp=Math.min(191, Math.max(142,getResources().getConfiguration().screenWidthDp/4));
        page.addView(rail, new LinearLayout.LayoutParams(dp(railDp),-1));

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setBackgroundColor(COLOR_BG);
        LinearLayout languageRow = new LinearLayout(this);
        languageRow.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        languageRow.setPadding(dp(28), dp(4), dp(28), 0);
        languageRow.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        Button language = button("中文 / English", false);
        language.setContentDescription("中文 / English");
        language.setOnClickListener(view -> {
            AndroidLanguage[] choices = {AndroidLanguage.AUTO, AndroidLanguage.ZH, AndroidLanguage.EN};
            String[] names = {L("跟随系统"), "中文", "English"};
            int selected = java.util.Arrays.asList(choices).indexOf(LauncherLanguage.choice(this));
            new AlertDialog.Builder(this).setTitle(L("启动器语言"))
                    .setSingleChoiceItems(names, selected, (dialog, which) -> {
                        dialog.dismiss();
                        saveCurrentSettings();
                        LauncherLanguage.set(this, choices[which]);
                        HdTextLanguage.initialize(this);
                        setContentView(buildUi());
                    }).setNegativeButton(L("取消"), null).show();
        });
        languageRow.addView(language, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)));
        main.addView(languageRow);
        main.addView(pages, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));
        resourceStatusLabel = text(LauncherLanguage.text("正在检查本地资源…", "Checking local resources…"), 12, COLOR_MUTED, false);
        resourceStatusLabel.setLineSpacing(0f, 1.05f);
        resourceStatusLabel.setPadding(dp(20), dp(8), dp(20), dp(8));
        resourceStatusLabel.setBackground(panelBackground(COLOR_PANEL, COLOR_LINE));
        resourceStatusLabel.setOnClickListener(v -> showResourceOptions());
        main.addView(resourceStatusLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        actions.setPadding(dp(20), dp(5), dp(20), dp(8));
        main.addView(actions, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(main, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.0f));
        return page;
    }

private LinearLayout pageColumn(){
        LinearLayout column=new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20),dp(8),dp(20),dp(20));
        return column;
    }

    private ScrollView scrollPage(LinearLayout items){
        ScrollView view=new ScrollView(this);
        view.setFillViewport(true);
        view.setVerticalScrollBarEnabled(true);
        view.addView(items,new ScrollView.LayoutParams(-1,-2));
        return view;
    }

    private LinearLayout advancedGroup(LinearLayout parent,String title){
        Button toggle=button("＋    "+title,false);
        toggle.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams margin=new LinearLayout.LayoutParams(-1,dp(48));
        margin.bottomMargin=dp(6);
        parent.addView(toggle,margin);
        LinearLayout items=new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(0,0,0,dp(14));
        items.setVisibility(View.GONE);
        parent.addView(items,new LinearLayout.LayoutParams(-1,-2));
        toggle.setOnClickListener(v->{
            boolean open=items.getVisibility()!=View.VISIBLE;
            items.setVisibility(open?View.VISIBLE:View.GONE);
            toggle.setText((open?"−    ":"＋    ")+title);
            if(open)toggle.post(()->{
                android.graphics.Rect rect=new android.graphics.Rect(0,0,toggle.getWidth(),toggle.getHeight()+dp(68));
                toggle.requestRectangleOnScreen(rect,true);
            });
        });
        return items;
    }

    private View buildNavigationRail(View[] panels,String[] sections,TextView heading,LinearLayout actions){
        LinearLayout rail=new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(dp(8),dp(8),dp(8),dp(10));
        rail.setBackground(panelBackground(COLOR_BG,COLOR_LINE));
        ScrollView outer=scrollPage(rail);
        outer.setScrollbarFadingEnabled(false);
        TextView brand=text("DeadSpaceMobile\nRestored",15,COLOR_TEXT,true);
        brand.setPadding(dp(8),dp(4),dp(6),dp(8));
        rail.addView(brand);
        Button[] tabs=new Button[sections.length];
        for(int i=0;i<sections.length;i++){
            final int index=i;
            Button tab=button("0"+i+"   "+sections[i],false);
            tabs[i]=tab;
            tab.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            tab.setTextSize(13);
            tab.setMinHeight(dp(46));
            tab.setPadding(dp(9),dp(5),dp(6),dp(5));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.bottomMargin=dp(4);
            rail.addView(tab,params);
            tab.setOnClickListener(v->{
                launcherPage=index;
                for(int k=0;k<panels.length;k++){
                    boolean on=index==k;
                    panels[k].setVisibility(on?View.VISIBLE:View.GONE);
                    tabs[k].setSelected(on);
                    tabs[k].setTextColor(on?COLOR_BG:COLOR_TEXT);
                    tabs[k].setBackground(panelBackground(on?COLOR_ACCENT:COLOR_PANEL_ALT,on?COLOR_ACCENT:COLOR_LINE));
                }
                actions.setVisibility(index==6?View.GONE:View.VISIBLE);
                heading.setText(sections[index]);
                if(panels[index] instanceof ScrollView)panels[index].scrollTo(0,0);
                tab.post(()->tab.requestRectangleOnScreen(new android.graphics.Rect(0,0,tab.getWidth(),tab.getHeight()),true));
            });
        }
        TextView footer=text(BuildConfig.VERSION_NAME+"\n"+LauncherLanguage.text(
                "FULL".equals(BuildConfig.PACKAGE_VARIANT) ? "FULL · 内置游戏与4×纹理"
                        : "DATA".equals(BuildConfig.PACKAGE_VARIANT) ? "DATA · 内置游戏 · 原版纹理"
                        : "UPDATEONLY · 仅程序壳 · 复用已校验资源",
                "FULL".equals(BuildConfig.PACKAGE_VARIANT) ? "FULL · game + 4x textures"
                        : "DATA".equals(BuildConfig.PACKAGE_VARIANT) ? "DATA · game · original textures"
                        : "UPDATEONLY · shell only · reuse verified resources"),11,COLOR_MUTED,false);
        footer.setPadding(dp(8),dp(8),dp(4),dp(4));
        rail.addView(footer);
        tabs[launcherPage].performClick();
        return outer;
    }

    private TextView chip(String label) {
        TextView chip = text(label, 10, COLOR_ACCENT, true);
        chip.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        chip.setLetterSpacing(0.08f);
        chip.setPadding(dp(8), dp(4), dp(8), dp(4));
        chip.setBackground(panelBackground(COLOR_PANEL_ALT, COLOR_LINE));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(6);
        chip.setLayoutParams(params);
        return chip;
    }

    private String frameLimitName(int limit) {
        return limit == 0 ? L("不限制") : limit + " FPS";
    }

    private String msaaName(int samples) {
        return samples == 1 ? LauncherLanguage.text("关闭", "Off") : samples + "×";
    }

    private String[] samplingNames() {
        return new String[]{LauncherLanguage.text("1×（默认）","1× (default)"),
                LauncherLanguage.text("1.25×（推荐）","1.25× (recommended)"), "1.5×", "1.75×", "2×"};
    }


    private static final String GRAPHICS_GUIDE_VERSION = "R8.5";
    private static final String GUIDE_SEEN = "graphics_guide_seen";
    private boolean guideOpen;
    private void showGraphicsGuide(boolean auto) {
        if (isFinishing() || isDestroyed() || guideOpen) return;
        if (auto && GRAPHICS_GUIDE_VERSION.equals(prefs.getString(GUIDE_SEEN, ""))) return;
        final String html;
        try (java.io.InputStream in = getAssets().open("graphics-guide.html");
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) != -1;) bytes.write(buf,0,n);
            String doc = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            html = LauncherLanguage.english() ? doc : doc.replace("lang=\"en\"", "lang=\"zh\"");
        } catch (IOException e) {
            android.util.Log.w("touchHLE", "Missing graphics guide", e);
            return;
        }
        try {
            android.webkit.WebView page = new android.webkit.WebView(this);
            page.getSettings().setJavaScriptEnabled(false);
            page.getSettings().setBlockNetworkLoads(true);
            page.getSettings().setAllowFileAccess(false);
            page.getSettings().setAllowContentAccess(false);
            page.getSettings().setSupportZoom(true);
            page.getSettings().setBuiltInZoomControls(true);
            page.getSettings().setDisplayZoomControls(false);
            page.setBackgroundColor(Color.rgb(7,18,28));
            AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(page).setPositiveButton(LauncherLanguage.text("关闭","Close"),null).create();
            dialog.setOnDismissListener(d -> {
                guideOpen = false;
                if (page.getParent() instanceof android.view.ViewGroup)
                    ((android.view.ViewGroup)page.getParent()).removeView(page);
                page.destroy();
            });
            dialog.show();
            guideOpen = true;
            Window window = dialog.getWindow();
            if (window != null) window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            page.loadDataWithBaseURL("about:blank",html,"text/html","UTF-8",null);
            if (auto) prefs.edit().putString(GUIDE_SEEN, GRAPHICS_GUIDE_VERSION).apply();
        } catch (RuntimeException error) {
            android.util.Log.w("touchHLE", "Graphics guide unavailable", error);
            final String zh = "R8.5 新增超采样等画质选项。默认 1×，推荐先试 1.25×。强烈推荐开启高级光影。对比图需要系统 WebView。";
            final String en = "R8.5 adds supersampling and more graphics options. Try 1.25× or keep the 1× default. Advanced Lighting is strongly recommended. The comparisons require Android System WebView.";
            new AlertDialog.Builder(this).setTitle(LauncherLanguage.text("请关注画面设置","Check your graphics settings"))
                .setMessage(LauncherLanguage.text(zh + "\n\n" + en, en + "\n\n" + zh))
                .setPositiveButton(LauncherLanguage.text("关闭","Close"),null).show();
            if (auto) prefs.edit().putString(GUIDE_SEEN, GRAPHICS_GUIDE_VERSION).apply();
        }
    }

    private static int choiceIndex(int[] choices, Object value) {
        if (value instanceof Integer) {
            for (int i=0; i<choices.length; i++) if (choices[i] == (Integer)value) return i;
        }
        return 0;
    }

    private String[] edgeOrQueueNames(boolean audio) {
        if (audio) return new String[] {
                LauncherLanguage.text("标准（6 块）","Standard (6 blocks)"),
                LauncherLanguage.text("较短（4 块）","Short (4 blocks)"),
                LauncherLanguage.text("最短（3 块）","Shortest (3 blocks)") };
        String[] labels = new String[EDGE_CHOICES.length];
        labels[0] = LauncherLanguage.text("沿用超采样设置","Use supersampling");
        for (int i=1; i<labels.length; i++) labels[i] = EDGE_CHOICES[i] + " px";
        return labels;
    }

    private void chooseQueueOrEdge(boolean audio) {
        int[] choices = audio ? BLOCK_CHOICES : EDGE_CHOICES;
        new AlertDialog.Builder(this)
                .setTitle(audio ? LauncherLanguage.text("音频缓冲", "Audio buffer")
                        : LauncherLanguage.text("固定渲染短边 · 不叠加超采样", "Fixed short edge · overrides supersampling"))
                .setSingleChoiceItems(edgeOrQueueNames(audio), choiceIndex(choices, audio ? audioBlocks : renderEdge),
                        (dialog, which) -> {
                            dialog.dismiss();
                            if (audio) audioBlocks = choices[which]; else renderEdge = choices[which];
                            updateChoiceLabels();
                            saveCurrentSettings();
                        }).setNegativeButton(L("取消"), null).show();
    }

    private void chooseSupersampling() {
        new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("超采样 · 渲染分辨率", "Supersampling · render resolution"))
                .setSingleChoiceItems(samplingNames(), (renderPercent - 100) / 25, (dialog, which) -> {
                    dialog.dismiss();
                    renderPercent = RENDER_STEPS[which];
                    updateChoiceLabels();
                    saveCurrentSettings();
                }).setNegativeButton(L("取消"), null).show();
    }

    private void updateMsaaLabel() {
        if (msaaButton == null) return;
        boolean available = getIntent().getBooleanExtra(LaunchReview.LIGHTING, LaunchReview.lighting(prefs));
        msaaButton.setEnabled(available);
        msaaButton.setTextColor(available ? COLOR_TEXT : COLOR_MUTED);
        msaaButton.setText(available
                ? LauncherLanguage.text("多重采样抗锯齿", "Multisample anti-aliasing")
                    + "  " + msaaName(msaaSamples) + "   ›"
                : LauncherLanguage.text("MSAA 已关闭 · 需开启高级光影", "MSAA off · Needs advanced lighting"));
    }

    private void chooseMsaa() {
        int[] levels = {1, 2, 4};
        String[] names = new String[levels.length];
        int selected = 2;
        for (int i = 0; i < levels.length; i++) {
            names[i] = msaaName(levels[i]);
            if (msaaSamples == levels[i]) selected = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("多重采样抗锯齿（以设备支持为准）", "MSAA (subject to device support)"))
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    dialog.dismiss();
                    if (msaaSamples == levels[which]) return;
                    msaaSamples = levels[which];
                    updateChoiceLabels();
                    saveCurrentSettings();
                }).setNegativeButton(L("取消"), null).show();
    }

    private void chooseFrameLimit() {
        int[] limits = GameRefreshPolicy.choices(fpsCap);
        String[] names = new String[limits.length];
        int selected = -1;
        for (int i = 0; i < limits.length; i++) {
            names[i] = frameLimitName(limits[i]);
            if (limits[i] == fpsCap) selected = i;
        }
        new AlertDialog.Builder(this).setTitle(L("游戏帧率上限"))
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    dialog.dismiss();
                    if (fpsCap == limits[which]) return;
                    fpsCap = limits[which];
                    updateChoiceLabels();
                    saveCurrentSettings();
                }).setNegativeButton(L("取消"), null).show();
    }

    private void applyResolution(int mode) {
        int recommended = LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3);
        ResolutionPolicy policy = new ResolutionPolicy(mode, recommended, customScale, customFull, customStretch);
        resolutionMode = policy.mode;
        scaleHack = policy.scale;
        fullFrame = policy.fullFrame;
        stretchViewport = policy.stretch;
    }

    private void updateChoiceLabels() {
        resolutionButton.setText(LauncherLanguage.text("分辨率模式", "Resolution mode")
                + "  " + LaunchReview.modeNames()[resolutionMode] + "   ›");
        boolean custom = resolutionMode == ResolutionPolicy.CUSTOM;
        scaleButton.setVisibility(custom ? View.VISIBLE : View.GONE);
        fullFrameButton.setVisibility(custom ? View.VISIBLE : View.GONE);
        stretchButton.setVisibility(custom && !fullFrame ? View.VISIBLE : View.GONE);
        if (primaryResolution!=null) primaryResolution.setText(LaunchReview.resolution(this,scaleHack,stretchViewport,fullFrame));
        String scaleText;
        if (scaleHack <= 1) {
            scaleText = L("内部渲染：1× 性能");
        } else if (scaleHack == 2) {
            scaleText = L("内部渲染：2× 平衡");
        } else if (scaleHack == 3) {
            scaleText = L("内部渲染：3× 清晰");
        } else {
            scaleText = scaleHack + "× " + L("高解析");
        }
        scaleButton.setText(scaleText + "   ›");

        updateTextureLabel();
        shortEdgeButton.setText(LauncherLanguage.text("渲染短边","Render short edge")
                + "  " + edgeOrQueueNames(false)[choiceIndex(EDGE_CHOICES, renderEdge)] + "   ›");
        if (audioButton != null) audioButton.setText(LauncherLanguage.text("音频缓冲","Audio buffer")
                + "  " + edgeOrQueueNames(true)[choiceIndex(BLOCK_CHOICES, audioBlocks)] + "   ›");
        supersampleButton.setEnabled(renderEdge == 0);
        supersampleButton.setText(LauncherLanguage.text("超采样", "Supersampling")
                + "  " + samplingNames()[(renderPercent - 100) / 25] + "   ›");
        updateMsaaLabel();
        capButton.setText(L("游戏帧率上限") + "  " + frameLimitName(fpsCap) + "   ›");
        stretchButton.setText((stretchViewport
                ? L("画面比例：拉伸铺满（会变形）")
                : L("画面比例：保持 3:2")) + "   ›");
        if (fullFrameButton != null) {
            fullFrameButton.setText((fullFrame
                    ? LauncherLanguage.text("全画幅：自动（跟随实际屏幕）",
                            "Full frame: auto (follows the real display)")
                    : LauncherLanguage.text("全画幅：关闭（原味 3:2）",
                            "Full frame: off (original 3:2)")) + "   ›");
        }

        String fsrText;
        if (fsrMode == 1) {
            fsrText = "FSR：EASU + RCAS";
        } else if (fsrMode == 2) {
            fsrText = L("FSR：EASU 快速");
        } else {
            fsrText = L("FSR：关闭");
        }
        fsrButton.setText(fsrText + "   ›");

        aaButton.setText((aaEnabled ? L("抗锯齿：FXAA") : L("抗锯齿：关闭")) + "   ›");

        String sharpenText;
        if (sharpenTenths >= 10) {
            sharpenText = L("CAS 锐化：1.0");
        } else if (sharpenTenths >= 5) {
            sharpenText = L("CAS 锐化：0.5");
        } else {
            sharpenText = L("CAS 锐化：关闭");
        }
        sharpenButton.setText(sharpenText + "   ›");
        String shadowText = shadowBoostPercent == 0 ? L("关闭 0%（原始）")
                : (shadowBoostPercent <= 30 ? "30%"
                : (shadowBoostPercent <= 60 ? "60%" : "100%"));
        shadowBoostButton.setText(L("暗部增强（已弃用）：") + shadowText + "   ›");
    }

    private void addPresetRow(LinearLayout root, int start, int count) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int index = start; index < start + count; index++) {
            final String preset = PRESET_KEYS[index];
            Button presetButton = button(L(PRESET_LABELS[index]), false);
            presetButton.setOnClickListener(v -> applyPreset(preset, true));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, dp(54), 1.0f);
            if (index > start) {
                params.leftMargin = dp(8);
            }
            row.addView(presetButton, params);
            presetButtons[index] = presetButton;
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(8);
        root.addView(row, rowParams);
    }

    private void applyPreset(String preset, boolean userInitiated) {
        if (PRESET_FSR3.equals(preset) && !fsr3Usable()) {
            preset = PRESET_COMPATIBILITY;
        }
        applyingPreset = true;
        applyPresetValues(preset);
        syncPresetControls();
        applyingPreset = false;
        qualityPreset = preset;
        updateChoiceLabels();
        updatePresetUi();
        updateFsr3SelectionStatus();
        saveCurrentSettings();
        if (userInitiated) {
        }
    }

    private void applyPresetValues(String preset) {
        if (PRESET_CUSTOM.equals(preset)) return;
        if (PRESET_RECOMMENDED.equals(preset)) {
            scaleHack = LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3);
            stretchViewport = false;
            fsrMode = 0;
            aaEnabled = true;
            sharpenTenths = 5;
            fastPresent = true;
            skipReadback = true;
            gpuPresentCopy = true;
            pcCompat = true;
            clearFsr3PresetValues();
        } else if (PRESET_PERFORMANCE.equals(preset)) {
            scaleHack = 1;
            stretchViewport = false;
            fsrMode = 0;
            aaEnabled = false;
            sharpenTenths = 0;
            fastPresent = true;
            skipReadback = true;
            gpuPresentCopy = true;
            pcCompat = true;
            clearFsr3PresetValues();
        } else if (PRESET_COMPATIBILITY.equals(preset)) {
            scaleHack = 1;
            stretchViewport = false;
            fsrMode = 0;
            aaEnabled = false;
            sharpenTenths = 0;
            fastPresent = false;
            skipReadback = false;
            gpuPresentCopy = false;
            pcCompat = true;
            clearFsr3PresetValues();
        } else if (PRESET_FSR3.equals(preset)) {
            scaleHack = 2;
            stretchViewport = false;
            fsrMode = 0;
            aaEnabled = false;
            sharpenTenths = 0;
            fastPresent = true;
            skipReadback = true;
            gpuPresentCopy = true;
            pcCompat = true;
            fsr3AhbEnabled = true;
            fsr3FgEnabled = false;
            fsr3DepthEnabled = true;
            fsr3GpuDepthEnabled = true;
            fsr3AsyncEnabled = true;
            fsr3DirectOutputEnabled = false;
        }
        if (PRESET_RECOMMENDED.equals(preset)) {
            applyResolution(ResolutionPolicy.SMART);
        } else {
            customScale = scaleHack;
            customFull = fullFrame;
            customStretch = stretchViewport;
            applyResolution(ResolutionPolicy.CUSTOM);
        }
    }

    private void clearFsr3PresetValues() {
        fsr3AhbEnabled = false;
        fsr3FgEnabled = false;
        fsr3DepthEnabled = false;
        fsr3GpuDepthEnabled = false;
        fsr3AsyncEnabled = false;
        fsr3DirectOutputEnabled = false;
    }

    private void syncPresetControls() {
        setChecked(fastPresentToggle, fastPresent);
        setChecked(skipReadbackToggle, skipReadback);
        setChecked(gpuCopyToggle, gpuPresentCopy);
        setChecked(compatToggle, pcCompat);
        setChecked(fsr3AhbToggle, fsr3AhbEnabled);
        setChecked(fsr3FgToggle, fsr3FgEnabled);
        setChecked(fsr3DepthToggle, fsr3DepthEnabled);
        setChecked(fsr3GpuDepthToggle, fsr3GpuDepthEnabled);
        setChecked(fsr3AsyncToggle, fsr3AsyncEnabled);
        setChecked(fsr3DirectOutputToggle, fsr3DirectOutputEnabled);
    }

    private void setChecked(CheckBox box, boolean checked) {
        if (box != null && box.isChecked() != checked) {
            box.setChecked(checked);
        }
    }

    private void updateSafeBlackGrayUi() {
        if (safeBlackGraySeek != null) safeBlackGraySeek.setEnabled(safeBlackFloor);
        if (safeBlackGrayValue != null) {
            safeBlackGrayValue.setEnabled(safeBlackFloor);
            safeBlackGrayValue.setText(safeBlackGray + " / 255");
        }
    }

    private void addLogExport(LinearLayout rows) {
        Button export = addCycleButton(rows, "", view -> diagnosticExport.show(this));
        export.setText(LauncherLanguage.text("导出游戏日志 (.txt)", "Export game log (.txt)"));
    }

    private void confirmClearTextureCaches() {
        new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("完全清理纹理缓存？", "Clear all generated texture caches?"))
                .setMessage(LauncherLanguage.text(
                        "此操作会删除已生成的 PVRTC 解码缓存和旧式展开缓存。已验证并纳入持久资源目录的 4× 高清纹理与原版 IPA 不会被删除；存档、vandal.marker 和画质设置也会保留。请先退出游戏，下一次使用尚未缓存的纹理时可能暂时变慢。操作不可撤销。",
                        "This removes generated PVRTC decode and legacy extraction caches. Verified 4x HD textures and the original IPA in the protected resource store are not removed; saves, vandal.marker and graphics settings are also kept. Exit the game first; uncached textures may be slower temporarily on next use. This cannot be undone."))
                .setNegativeButton(LauncherLanguage.text("取消", "Cancel"), null)
                .setPositiveButton(LauncherLanguage.text("清理", "Clear"), (dialog, which) -> clearTextureCaches())
                .show();
    }

    private void clearTextureCaches() {
        try {
            RuntimeStorage.requireGameStopped(this);
            TextureCacheMaintenance.Summary summary =
                    TextureCacheMaintenance.clearGeneratedCaches(RuntimeStorage.requireCompatible(this));
            String message = LauncherLanguage.text(
                    "已清理 " + summary.files + " 个缓存文件（" + summary.bytes + " 字节）。",
                    "Cleared " + summary.files + " cache files (" + summary.bytes + " bytes).");
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        } catch (IOException error) {
            new AlertDialog.Builder(this)
                    .setTitle(LauncherLanguage.text("未清理纹理缓存", "Texture caches were not cleared"))
                    .setMessage(error.getMessage())
                    .setPositiveButton(LauncherLanguage.text("确定", "OK"), null)
                    .show();
        }
    }

    private View gamepadPage() {
        final boolean en = LauncherLanguage.english();
        final int[] mapping = GamepadBindings.parse(prefs.getString(GamepadBindings.KEY, null));
        final int[] values = GamepadBindings.options(prefs.getString(GamepadBindings.STICKS, null), mapping);
        final String[] labels = en
                ? new String[]{"Interact / QTE", "Kinesis", "Reload", "Stasis", "On-screen prompt / saw",
                        "", "", "Pause / Resume", "Locator", "Quick turn"}
                : new String[]{"交互 / 挣脱", "念力", "装弹", "静滞", "屏幕提示 / 锯击", "",
                        "", "暂停 / 继续", "定位器", "快速转身"};
        final String[] keys = {"A","B","X","Y","LB","RB","Start","Select / Back","L3","R3"};
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBackgroundColor(COLOR_BG);
        ScrollView scroll = new ScrollView(this);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(20),dp(4),dp(20),dp(20));
        scroll.addView(rows);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        StringBuilder devices = new StringBuilder();
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice device = android.view.InputDevice.getDevice(id);
            if (GamepadInput.isGamepad(device)) {
                if (devices.length() > 0) devices.append(" · ");
                devices.append(device.getName());
            }
        }
        rows.addView(text(devices.length()==0 ? (en ? "Connect a USB or Bluetooth gamepad." : "请连接 USB 或蓝牙手柄。")
                : devices.toString(), 14, COLOR_ACCENT, true));
        rows.addView(text(en ? "Changes apply the next time you start the game." : "保存后，下次启动游戏生效。",13,COLOR_MUTED,false));
        Button test = addCycleButton(rows,"",v -> testGamepad());
        test.setText(en ? "Test buttons and axes" : "测试按键和摇杆");
        addLogExport(rows);
        addSection(rows, en ? "Aiming and firing" : "瞄准与射击");
        Button aim = button("",false), fire = button("",false);
        TextView hint = text("",13,COLOR_MUTED,false);
        Button[] bindings = new Button[labels.length];
        String[] aimChoices = en ? new String[]{"Hold to aim, release to lower", "Press once to aim, again to lower"}
                                 : new String[]{"按住瞄准，松开收枪", "按下举枪，再按收枪"};
        String[] fireChoices = new String[2];
        Runnable refresh = () -> {
            String key=keys[mapping[5]];
            labels[5] = values[1]==1 ? (en ? "Saw / switch fire mode" : "锯击 / 切换主副模式")
                    : (en ? "Saw / primary fire" : "锯击 / 主射击");
            fireChoices[0]=key+(en ? " primary / RT secondary" : " 主射击 / RT 副射击");
            fireChoices[1]=key+(en ? " switches mode, RT fires" : " 切换主副模式，RT 射击");
            aim.setText(aimChoices[values[0]]);
            fire.setText(fireChoices[values[1]]);
            String aimedHint = values[1]==1 ? (en ?
                    "While aiming, use "+key+" to switch modes without firing. RT fires in the selected mode after the weapon finishes switching."
                    : "瞄准时，"+key+" 只切换模式。武器完成切换后，RT 按当前模式射击。")
                    : (en ? "While aiming, each fire button selects its own mode before firing."
                    : "瞄准时，每个射击键先切换到对应模式，再射击。");
            String unarmedHint = en
                    ? "With the weapon lowered, press " + key + " to saw or RT to stomp without waiting for a prompt. "
                            + keys[mapping[4]] + " follows on-screen prompts (such as stomp or interact), and otherwise saws while holstered. "
                            + "RT throws a held kinesis object."
                    : "收枪后，" + key + " 锯击、RT 踩踏，无需等提示。按 " + keys[mapping[4]]
                            + " 优先执行屏幕提示（例如踩踏或交互），无提示时收枪锯击。用念力抓着物体时，RT 投掷。";
            hint.setText(unarmedHint + "\n" + aimedHint);
            for(int i=0;i<bindings.length;i++) {
                if(bindings[i]!=null) bindings[i].setText(labels[i]+"    ·    "+keys[mapping[i]]);
            }
        };
        for(int i=0;i<2;i++) {
            final int slot=i;
            String label=i==0 ? (en?"LT aim mode":"LT 瞄准方式") : (en?"Fire mode":"射击方式");
            String[] choices=i==0?aimChoices:fireChoices;
            Button choose=i==0?aim:fire;
            rows.addView(text(label,14,COLOR_TEXT,true));
            choose.setMinHeight(dp(50));
            choose.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(label)
                    .setSingleChoiceItems(choices,values[slot],(dialog,selected)->{
                        values[slot]=selected;
                        refresh.run();
                        dialog.dismiss();
                    }).setNegativeButton(L("取消"),null).show());
            rows.addView(choose,new LinearLayout.LayoutParams(-1,-2));
        }
        hint.setPadding(0,dp(8),0,0);
        rows.addView(hint);
        addSection(rows,en?"Sticks":"摇杆");
        CheckBox aimGyro = addToggle(rows, en ? "Gyro aiming" : "陀螺仪瞄准",
                en ? "Fine-tune aim by tilting the phone. Compatible controllers take priority on Android 12 or later."
                   : "仅在瞄准时生效。倾斜手机微调，Android 12 及以上优先使用受支持手柄的陀螺仪。",
                prefs.getBoolean(KEY_AIM_GYRO, false));
        CheckBox vibration = addToggle(rows, en ? "Controller vibration" : "手柄振动",
                en ? "Short pulses when firing or taking damage. Requires a compatible controller."
                        : "开火或受伤时短暂振动。仅对支持振动的手柄生效。",
                prefs.getBoolean(GamepadBindings.VIBRATION, false));
        CheckBox manualSprint = addToggle(rows, en ? "Click L3 to toggle sprint" : "按下 L3 切换冲刺",
                en ? "While enabled, L3 controls forward sprinting and replaces its assigned action."
                        : "开启后，L3 控制向前冲刺，并接管原来的 L3 按键动作。",
                prefs.getBoolean(GamepadBindings.MANUAL_SPRINT, false));
        CheckBox invertX=addToggle(rows,en?"Invert horizontal look":"右摇杆横向反转","",values[4]==1);
        CheckBox invertY=addToggle(rows,en?"Invert vertical look":"右摇杆纵向反转","",values[5]==1);
        invertX.setOnCheckedChangeListener((v,on)->values[4]=on?1:0);
        invertY.setOnCheckedChangeListener((v,on)->values[5]=on?1:0);
        SeekBar gain=padSlider(rows,en?"Look sensitivity":"镜头灵敏度",values,2,5,500,5);
        SeekBar right=padSlider(rows,en?"Right stick deadzone":"右摇杆死区",values,3,0,50,1);
        SeekBar left=padSlider(rows,en?"Left stick deadzone":"左摇杆死区",values,6,0,50,1);
        rows.addView(text(en?"Increase the deadzone if the character or camera drifts." : "角色或镜头自己移动时，调高对应摇杆的死区。",13,COLOR_MUTED,false));
        addSection(rows,en?"Menu and weapon controls":"菜单与武器");
        rows.addView(text(en ?
                "Menus • D-pad or left stick to move, A to confirm, B to go back. Start pauses/resumes; Android has no cursor mode.\nIn game • Left stick to move, right stick to look. LT aims, RT fires, and RB switches the firing mode when enabled.\nD-pad • ↑ Plasma Cutter   → Ripper   ↓ Line Gun   ← Core Extractor\nHold any direction for 0.45 s for the Heavy Pulse Rifle. Requires unlocked weapons."
                : "菜单中用十字键或左摇杆选择，A 确认，B 返回，Start 暂停/继续。安卓不使用光标模式。\n局内左摇杆移动，右摇杆转视角。LT 瞄准，RT 射击，启用时 RB 切换射击模式。\n十字键 ↑ 等离子切割器　→ 切割锯　↓ 线性枪　← 岩石取芯器\n任一方向长按 0.45 秒切换大脉冲。需已获得相应武器。",14,COLOR_TEXT,false));
        rows.addView(text(en
                ? "Zero-G • Aim at a surface until the reticle turns green. Hold LT and press R3 (default mapping) or D-pad Up."
                : "无重力跳跃：瞄准可落脚的表面，等准星变绿后，按住 LT 再按右摇杆（默认映射）或十字键上。",14,COLOR_TEXT,false));
        addSection(rows,en?"In-game button mapping":"局内按键映射");
        rows.addView(text(en?"Occupied buttons swap automatically." : "选择已占用的按键会自动交换。",13,COLOR_MUTED,false));
        for(int i=0;i<bindings.length;i++){
            // Cursor mode is deliberately absent on Android. Keep its serialized
            // slot for migration, but never expose it as an editable action.
            if(i==5 || i==6) continue;
            final int action=i;
            Button item=button("",false);
            bindings[i]=item;
            item.setMinHeight(dp(48));
            item.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(labels[action])
                    .setSingleChoiceItems(keys,mapping[action],(d,choice)->{
                        GamepadBindings.assign(mapping,action,choice);
                        refresh.run();d.dismiss();
                    }).setNegativeButton(L("取消"),null).show());
            rows.addView(item,new LinearLayout.LayoutParams(-1,-2));
        }
        refresh.run();
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(dp(12),dp(6),dp(12),dp(10));
        Button cancel=button(L("取消"),false), reset=button(en?"Reset":"恢复默认",false), save=button(en?"Save":"保存",true);
        for(Button item:new Button[]{cancel,reset,save}) {
            item.setPadding(dp(4),0,dp(4),0);
            actions.addView(item,new LinearLayout.LayoutParams(0,dp(48),1));
        }
        Runnable applyValues=()->{
            invertX.setChecked(values[4]==1);invertY.setChecked(values[5]==1);
            gain.setProgress(values[2]/5-1);right.setProgress(values[3]);left.setProgress(values[6]);
            refresh.run();
        };
        cancel.setText(en?"Revert":"撤销更改");
        cancel.setOnClickListener(v->{
            System.arraycopy(GamepadBindings.parse(prefs.getString(GamepadBindings.KEY,null)),0,mapping,0,mapping.length);
            System.arraycopy(GamepadBindings.options(prefs.getString(GamepadBindings.STICKS,null),mapping),0,values,0,values.length);
            aimGyro.setChecked(prefs.getBoolean(KEY_AIM_GYRO, false));
            vibration.setChecked(prefs.getBoolean(GamepadBindings.VIBRATION, false));
            manualSprint.setChecked(prefs.getBoolean(GamepadBindings.MANUAL_SPRINT, false));
            applyValues.run();
        });
        reset.setOnClickListener(v->{
            System.arraycopy(GamepadBindings.defaults(),0,mapping,0,mapping.length);
            System.arraycopy(GamepadBindings.options(null,mapping),0,values,0,values.length);
            aimGyro.setChecked(false);
            vibration.setChecked(false);
            manualSprint.setChecked(false);
            applyValues.run();
        });
        save.setOnClickListener(v->{
            if(prefs.edit().putString(GamepadBindings.KEY, GamepadBindings.serialize(mapping))
                    .putString(GamepadBindings.STICKS,GamepadBindings.encode(values))
                    .putBoolean(KEY_AIM_GYRO, aimGyro.isChecked())
                    .putBoolean(GamepadBindings.VIBRATION, vibration.isChecked())
                    .putBoolean(GamepadBindings.MANUAL_SPRINT, manualSprint.isChecked()).commit()) Toast.makeText(this,en?"Saved for the next game launch.":"已保存，下次启动游戏生效。",Toast.LENGTH_SHORT).show();
            else Toast.makeText(this,en?"Could not save gamepad settings.":"手柄设置保存失败。",Toast.LENGTH_LONG).show();
        });
        body.addView(actions);
        return body;
    }

    private SeekBar padSlider(LinearLayout rows,String label,int[] values,int index,int min,int max,int step) {
        TextView caption=text(label+"    "+values[index]+"%",14,COLOR_TEXT,true);
        rows.addView(caption);
        SeekBar bar=new SeekBar(this);
        bar.setMax((max-min)/step);
        bar.setProgress((values[index]-min)/step);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean fromUser){
                values[index]=min+p*step;
                caption.setText(label+"    "+values[index]+"%");
            }
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        rows.addView(bar,new LinearLayout.LayoutParams(-1,dp(44)));
        return bar;
    }

    private void testGamepad(){
        boolean en=LauncherLanguage.english();
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20),dp(12),dp(20),dp(16));
        panel.setBackgroundColor(COLOR_BG);
        TextView key=text(en?"Press a button":"请按下手柄按键",16,COLOR_ACCENT,true);
        TextView axes=text("LT 0%   RT 0%\nL 0 / 0    R 0 / 0",15,COLOR_TEXT,false);
        panel.addView(key);
        panel.addView(axes);
        panel.addView(text(en?"Move only the left stick. LT and RT should stay at 0%. Then try LT, RT and RB separately."
                :"只推左摇杆时，LT 和 RT 应保持 0%。再分别按 LT、RT 和 RB 进行对照。",13,COLOR_MUTED,false));
        android.app.Dialog test=new android.app.Dialog(this){
            private int deviceId = -1;
            private GamepadTriggers triggers;
            private String sticks = "";

            private void select(android.view.InputDevice device) {
                if (triggers == null || device.getId() != deviceId) {
                    deviceId = device.getId();
                    triggers = new GamepadTriggers(device);
                    sticks = "";
                }
            }

            private void display() {
                axes.setText(String.format(java.util.Locale.US, "LT %.0f%%   RT %.0f%%",
                        triggers.left() * 100f, triggers.right() * 100f) + sticks);
            }

            @Override public boolean dispatchKeyEvent(android.view.KeyEvent e){
                if(!GamepadInput.isGamepad(e.getDevice()))return super.dispatchKeyEvent(e);
                boolean lt = e.getKeyCode() == android.view.KeyEvent.KEYCODE_BUTTON_L2;
                boolean rt = e.getKeyCode() == android.view.KeyEvent.KEYCODE_BUTTON_R2;
                boolean down = e.getAction() == android.view.KeyEvent.ACTION_DOWN;
                if ((lt || rt) && ((down && e.getRepeatCount() == 0)
                        || e.getAction() == android.view.KeyEvent.ACTION_UP)) {
                    select(e.getDevice());
                    triggers.key(rt, down);
                    display();
                }
                int n=GamepadInput.button(e);
                String s=n>=0?GamepadBindings.BUTTONS[n]:e.getKeyCode()==android.view.KeyEvent.KEYCODE_BUTTON_R2?"RT":
                        e.getKeyCode()==android.view.KeyEvent.KEYCODE_BUTTON_L2?"LT":android.view.KeyEvent.keyCodeToString(e.getKeyCode());
                key.setText(s+(e.getAction()==android.view.KeyEvent.ACTION_DOWN?"   ●":"   ○"));
                return true;
            }
            @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e){
                if(!GamepadInput.isGamepad(e.getDevice()))return super.dispatchGenericMotionEvent(e);
                if (e.getActionMasked() != android.view.MotionEvent.ACTION_MOVE) return false;
                select(e.getDevice());
                triggers.sample(e);
                boolean z = GamepadTriggers.range(e.getDevice(), android.view.MotionEvent.AXIS_Z) != null
                        && GamepadTriggers.range(e.getDevice(), android.view.MotionEvent.AXIS_RZ) != null;
                sticks = String.format(java.util.Locale.US, "\nL %.2f / %.2f    R %.2f / %.2f\nD-pad %.0f / %.0f",
                        e.getAxisValue(android.view.MotionEvent.AXIS_X), e.getAxisValue(android.view.MotionEvent.AXIS_Y),
                        e.getAxisValue(z ? android.view.MotionEvent.AXIS_Z : android.view.MotionEvent.AXIS_RX),
                        e.getAxisValue(z ? android.view.MotionEvent.AXIS_RZ : android.view.MotionEvent.AXIS_RY),
                        e.getAxisValue(android.view.MotionEvent.AXIS_HAT_X), e.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y));
                display();
                return true;
            }
        };
        Button done=button(en?"Close":"关闭",true);
        done.setOnClickListener(v->test.dismiss());
        panel.addView(done,new LinearLayout.LayoutParams(-1,dp(48)));
        test.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        test.setContentView(panel);
        test.show();
    }

    private void updateTiltPulseUi() {
        if (tiltThresholdValue != null) {
            tiltThresholdValue.setText(String.format(java.util.Locale.US, "%.3f G", tiltPulseThresholdMilliG / 1000.0));
        }
        if (tiltCooldownValue != null) tiltCooldownValue.setText(tiltPulseCooldownMs + " ms");
        if (tiltThresholdSeek != null && tiltThresholdSeek.getProgress() != tiltPulseThresholdMilliG - 80) {
            tiltThresholdSeek.setProgress(tiltPulseThresholdMilliG - 80);
        }
        if (tiltCooldownSeek != null && tiltCooldownSeek.getProgress() != tiltPulseCooldownMs - 100) {
            tiltCooldownSeek.setProgress(tiltPulseCooldownMs - 100);
        }
    }

    private void onQualitySettingChanged() {
        if (applyingPreset) return;
        qualityPreset = PRESET_CUSTOM;
        saveCurrentSettings();
        updatePresetUi();
    }

    private void saveCurrentSettings() {
        try {RuntimeStorage.checkConfiguration(this);}
        catch(IOException error){Toast.makeText(this,L("设置未保存：")+error.getMessage(),Toast.LENGTH_LONG).show();return;}
        prefs.edit()
                .putBoolean(KEY_FPS, showFps)
                .putBoolean(KEY_LOGS, debugLogs)
                .putBoolean(KEY_DUMPS, dumpFrames)
                .putBoolean(KEY_COMPAT, pcCompat)
                .putBoolean(KEY_FAST_PRESENT, fastPresent)
                .putBoolean(KEY_SKIP_READBACK, skipReadback)
                .putBoolean(KEY_GPU_COPY, gpuPresentCopy)
                .putBoolean(KEY_SAFE_BLACK_FLOOR, safeBlackFloor)
                .putInt(KEY_SAFE_BLACK_GRAY, safeBlackGray)
                .putBoolean(KEY_TILT_PULSE, tiltPulseEnabled)
                .putInt(KEY_TILT_THRESHOLD, tiltPulseThresholdMilliG)
                .putInt(KEY_TILT_COOLDOWN, tiltPulseCooldownMs)
                .putInt(MarkerTextures.KEY, markerTier)
                .putBoolean(KEY_TEXTURES, bundledTextures)
                .putInt(KEY_RESOLUTION_MODE, resolutionMode)
                .putInt("custom_scale", customScale)
                .putBoolean("custom_fullframe", customFull)
                .putBoolean("custom_stretch", customStretch)
                .putInt(KEY_SCALE, scaleHack)
                .putInt(KEY_CAP, fpsCap)
                .putInt(KEY_SUPERSAMPLE, renderPercent)
                .putInt(KEY_SHORT_EDGE, renderEdge)
                .putInt(KEY_AUDIO_BLOCKS, audioBlocks)
                .putBoolean(KEY_CLASSIC_HD, classicHD != null && classicHD.isChecked())
                .putInt(KEY_MSAA, msaaSamples)
                .putBoolean(KEY_STRETCH, stretchViewport)
                .putBoolean(KEY_FULLFRAME, fullFrame)
                .putInt(KEY_FSR, fsrMode)
                .putBoolean(KEY_AA, aaEnabled)
                .putInt(KEY_SHARPEN, sharpenTenths)
                .putInt(KEY_SHADOW_BOOST, shadowBoostPercent)
                .putBoolean(KEY_FSR3_AHB, fsr3AhbEnabled)
                .putBoolean(KEY_FSR3_FG, fsr3FgEnabled)
                .putBoolean(KEY_FSR3_DEPTH, fsr3DepthEnabled)
                .putBoolean(KEY_FSR3_GPU_DEPTH, fsr3GpuDepthEnabled)
                .putBoolean(KEY_FSR3_ASYNC, fsr3AsyncEnabled)
                .putBoolean(KEY_FSR3_DIRECT_OUTPUT, fsr3DirectOutputEnabled)
                .putBoolean(KEY_FSR3_FORCE, fsr3ForceEnabled)
                .putString(KEY_PRESET, qualityPreset)
                .apply();
        try {RuntimeStorage.saveConfiguration(this);}
        catch(IOException error){Toast.makeText(this,L("配置文件未保存：")+error.getMessage(),Toast.LENGTH_LONG).show();}
    }

    private String detectCurrentPreset() {
        if (matchesRecommendedPreset()) return PRESET_RECOMMENDED;
        if (matchesPerformancePreset()) return PRESET_PERFORMANCE;
        if (matchesCompatibilityPreset()) return PRESET_COMPATIBILITY;
        if (matchesFsr3Preset()) return PRESET_FSR3;
        return PRESET_CUSTOM;
    }

    private boolean matchesRecommendedPreset() {
        return resolutionMode == ResolutionPolicy.SMART && scaleHack == LaunchReview.recommendedScale(this, BuildConfig.BUNDLED_TEXTURES ? 8 : 3)
                && !stretchViewport
                && fsrMode == 0
                && aaEnabled
                && sharpenTenths == 5
                && fastPresent
                && skipReadback
                && gpuPresentCopy
                && pcCompat
                && noFsr3Preset();
    }

    private boolean matchesPerformancePreset() {
        return scaleHack == 1
                && !stretchViewport
                && fsrMode == 0
                && !aaEnabled
                && sharpenTenths == 0
                && fastPresent
                && skipReadback
                && gpuPresentCopy
                && pcCompat
                && noFsr3Preset();
    }

    private boolean matchesCompatibilityPreset() {
        return scaleHack == 1
                && !stretchViewport
                && fsrMode == 0
                && !aaEnabled
                && sharpenTenths == 0
                && !fastPresent
                && !skipReadback
                && !gpuPresentCopy
                && pcCompat
                && noFsr3Preset();
    }

    private boolean matchesFsr3Preset() {
        return scaleHack == 2
                && !stretchViewport
                && fsrMode == 0
                && !aaEnabled
                && sharpenTenths == 0
                && fastPresent
                && skipReadback
                && gpuPresentCopy
                && pcCompat
                && fsr3AhbEnabled
                && !fsr3FgEnabled
                && fsr3DepthEnabled
                && fsr3GpuDepthEnabled
                && fsr3AsyncEnabled
                && !fsr3DirectOutputEnabled;
    }

    private boolean noFsr3Preset() {
        return !fsr3AhbEnabled
                && !fsr3FgEnabled
                && !fsr3DepthEnabled
                && !fsr3GpuDepthEnabled
                && !fsr3AsyncEnabled
                && !fsr3DirectOutputEnabled;
    }

    private void updatePresetUi() {
        if (presetSummary == null) return;
        for (int index = 0; index < presetButtons.length; index++) {
            Button presetButton = presetButtons[index];
            if (presetButton == null) continue;
            boolean selected = PRESET_KEYS[index].equals(qualityPreset);
            presetButton.setTextColor(selected ? COLOR_BG : COLOR_TEXT);
            presetButton.setBackground(panelBackground(
                    selected ? COLOR_ACCENT : COLOR_PANEL_ALT,
                    selected ? Color.rgb(169, 245, 247) : COLOR_LINE));
            if (PRESET_FSR3.equals(PRESET_KEYS[index])) {
                presetButton.setEnabled(fsr3Usable());
                presetButton.setAlpha(fsr3Usable() ? 1.0f : 0.45f);
                if (!fsr3Usable()) {
                    presetButton.setText(L("FSR3 实验（不可用）"));
                } else {
                    presetButton.setText(L(PRESET_LABELS[index]));
                }
            }
        }

        String scale = scaleHack + "×";
        String fxaa = aaEnabled ? L("FXAA 开") : L("FXAA 关");
        String cas = sharpenTenths == 0 ? L("CAS 关")
                : String.format(java.util.Locale.US, "CAS %.1f", sharpenTenths / 10.0);
        if (PRESET_RECOMMENDED.equals(qualityPreset)) {
            presetSummary.setTextColor(COLOR_TEXT);
            presetSummary.setText(
                    L("推荐配置总览\n")
                            + L("原生 3× · FSR 关闭 · FXAA 开 · CAS 0.5 · 保持 3:2\n")
                            + L("3× 基线约 60 FPS；FXAA/CAS 组合尚需分设备复测。"));
            presetSummary.setBackground(
                    panelBackground(COLOR_PANEL_ALT, COLOR_LINE));
        } else if (PRESET_PERFORMANCE.equals(qualityPreset)) {
            presetSummary.setTextColor(COLOR_TEXT);
            presetSummary.setText(
                    L("性能优先\n")
                            + L("原生 1× · FSR/FXAA/CAS 关闭 · 快速呈现开启\n")
                            + L("画质更软，优先保证帧时间和发热。"));
            presetSummary.setBackground(
                    panelBackground(COLOR_PANEL_ALT, COLOR_LINE));
        } else if (PRESET_COMPATIBILITY.equals(qualityPreset)) {
            presetSummary.setTextColor(COLOR_TEXT);
            presetSummary.setText(
                    L("兼容优先\n")
                            + L("原生 1× · 关闭快速呈现/跳读回/GPU 复制 · PC 修复开启\n")
                            + L("用于未知 GPU 或出现闪烁、黑帧的设备。"));
            presetSummary.setBackground(
                    panelBackground(COLOR_PANEL_ALT, COLOR_LINE));
        } else if (PRESET_FSR3.equals(qualityPreset)) {
            presetSummary.setTextColor(COLOR_WARN);
            presetSummary.setText(
                    L("FSR3 实验\n")
                            + L("内部 2× · FSR3.1 + 真实 D16 + 异步一帧 · 直写关闭\n")
                            + L("多约一帧延迟；缺 motion/jitter/history，不是完整时间超分或帧生成。"));
            presetSummary.setBackground(
                    panelBackground(COLOR_PANEL, COLOR_WARN));
        } else {
            presetSummary.setTextColor(COLOR_TEXT);
            presetSummary.setText(
                    L("自定义配置\n")
                            + L("内部 ") + scale + " · " + fxaa + " · " + cas
                            + " · " + (fsr3AhbEnabled ? L("FSR3 开") : L("FSR3 关"))
                            + L("\n展开高级参数可继续逐项调整。"));
            presetSummary.setBackground(
                    panelBackground(COLOR_PANEL_ALT, COLOR_LINE));
        }
    }

    private void resetDefaults() {
        fpsCap = GameRefreshPolicy.cap(null);
        renderPercent = 100;
        renderEdge = 0;
        audioBlocks = 6;
        setChecked(classicHD, false);
        msaaSamples = ResolutionPolicy.msaaSamples(null);
        shadowBoostPercent = 0;
        tiltPulseEnabled = false;
        tiltPulseThresholdMilliG = TiltGestureSettings.DEFAULT_MILLI_G;
        tiltPulseCooldownMs = 380;
        showFps = false;
        debugLogs = false;
        dumpFrames = false;
        setChecked(fpsToggle, showFps);
        setChecked(logsToggle, debugLogs);
        setChecked(dumpsToggle, dumpFrames);
        bundledTextures = BuildConfig.BUNDLED_TEXTURES;
        markerTier = 0;
        setChecked(tiltPulseToggle, tiltPulseEnabled);
        updateTiltPulseUi();
        applyPreset(PRESET_RECOMMENDED, true);
    }

    private void selectStorage(String mode) {
        try {RuntimeStorage.select(this,mode);recreate();}
        catch(IOException error){new AlertDialog.Builder(this).setTitle(L("未切换资料位置")).setMessage(error.getMessage()).setPositiveButton(L("确定"),null).show();}
    }

    private void updateTextureLabel() {
        if (textureSource == null) return;
        boolean busy = MarkerTextures.BUSY.get();
        String source = markerTier > 0 ? "vandal.marker · " + markerTier + "×"
                : bundledTextures ? LauncherLanguage.text(
                        BuildConfig.BUNDLED_TEXTURES ? "内置高清纹理 4×" : "已验证高清纹理 4×",
                        BuildConfig.BUNDLED_TEXTURES ? "Bundled HD 4×" : "Verified HD 4×")
                : LauncherLanguage.text("原版", "Original");
        textureSource.setText(busy ? LauncherLanguage.text("正在校验并导入纹理…", "Verifying textures…")
                : LauncherLanguage.text("纹理", "Textures") + "   " + source + "   ›");
        textureSource.setEnabled(!busy);
    }

    private void chooseTextures() {
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> tiers = new java.util.ArrayList<>();
        labels.add(LauncherLanguage.text("原版", "Original")); tiers.add(0);
        if (BuildConfig.BUNDLED_TEXTURES || bundledTextures || BundledGameResources.hasPublishedTextures(this)) {
            labels.add(LauncherLanguage.text(
                    BuildConfig.BUNDLED_TEXTURES ? "内置高清纹理 · 4×" : "已验证 4× 高清纹理（迁移/导入）",
                    BuildConfig.BUNDLED_TEXTURES ? "Bundled HD · 4×" : "Verified 4× HD (migrated/imported)"));
            tiers.add(-1);
        }
        for (int tier : MarkerTextures.TIERS) {
            if (MarkerTextures.tier(getFilesDir(), tier) != null) {
                labels.add("vandal.marker · " + tier + "×"); tiers.add(tier);
            }
        }
        labels.add(LauncherLanguage.text("导入 vandal.marker…", "Import vandal.marker…"));
        int selection = markerTier > 0 ? markerTier : bundledTextures ? -1 : 0;
        new AlertDialog.Builder(this).setTitle(LauncherLanguage.text("纹理来源", "Texture source"))
                .setSingleChoiceItems(labels.toArray(new String[0]), tiers.indexOf(selection), (dialog, index) -> {
                    dialog.dismiss();
                    if (index == tiers.size()) {
                        new AlertDialog.Builder(this).setTitle("vandal.marker")
                            .setMessage(LauncherLanguage.text("导入 2×、4× 和 6× 纹理约需 1.9 GB 空间。游戏数据和存档保持不变。请保持启动器打开，导入完成后再选择倍率。",
                                "Allow 1.9 GB for 2×, 4× and 6× textures. Your game data and saves stay in place. Keep the launcher open and choose a tier when import finishes."))
                            .setNegativeButton(L("取消"), null)
                            .setPositiveButton(LauncherLanguage.text("选择文件", "Choose file"), (d, w) -> {
                                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                                try { startActivityForResult(pick, REQUEST_MARKER); }
                                catch (ActivityNotFoundException e) { Toast.makeText(this,L("当前设备没有可用的文件选择器。"),Toast.LENGTH_LONG).show(); }
                            }).show();
                        return;
                    }
                    markerTier = Math.max(0, tiers.get(index));
                    bundledTextures = tiers.get(index) == -1;
                    updateTextureLabel();
                    saveCurrentSettings();
                }).setNegativeButton(L("取消"), null).show();
    }

    private void importMarker(Uri uri) {
        if (!"content".equals(uri.getScheme()) || !MarkerTextures.BUSY.compareAndSet(false, true)) return;
        updateTextureLabel();
        new Thread(() -> {
            boolean complete = false;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                MarkerTextures.install(getFilesDir(), in);
                complete = true;
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("touchHLE","Marker validation failed", error);
            } finally { MarkerTextures.BUSY.set(false); }
            final boolean ok = complete;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                updateTextureLabel();
                if (ok && hasWindowFocus()) chooseTextures();
                else Toast.makeText(this, ok ? LauncherLanguage.text("纹理已导入，请选择倍率。", "Textures imported. Choose a tier.")
                        : LauncherLanguage.text("导入失败。请检查原版 vandal.marker 和可用空间。原设置已保留。",
                                "Import failed. Check the original vandal.marker and free space. Settings are unchanged."),Toast.LENGTH_LONG).show();
            });
        }, "marker-import").start();
    }

    private void refreshResourceStatusAsync() {
        final int generation = ++resourceStatusGeneration;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            ResourceRecovery.Status status = null;
            String error = null;
            try { status = ResourceRecovery.status(app); }
            catch (Exception failure) { error = failure.getMessage() == null ? failure.toString() : failure.getMessage(); }
            final ResourceRecovery.Status resolved = status;
            final String problem = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != resourceStatusGeneration) return;
                lastResourceStatus = resolved;
                if (resourceStatusLabel == null) return;
                if (resolved != null) {
                    resourceStatusLabel.setText(ResourceRecovery.banner(resolved));
                    resourceStatusLabel.setTextColor(resolved.ready ? COLOR_ACCENT : COLOR_WARN);
                } else {
                    resourceStatusLabel.setText(LauncherLanguage.text("资源状态读取失败：", "Could not read resource status: ") + problem);
                    resourceStatusLabel.setTextColor(COLOR_WARN);
                }
            });
        }, "resource-status").start();
    }

    private void showResourceOptions() {
        String state = lastResourceStatus != null
                ? ResourceRecovery.banner(lastResourceStatus)
                : LauncherLanguage.text("资源状态仍在检查中。", "Resource status is still being checked.");
        String guidance = LauncherLanguage.text(
                "可恢复方式：\n1. 导入仍保留的旧版 DATA 或 HD APK，只校验并导入原 IPA 和合规 4× 纹理；不会安装该 APK，也不会改动存档、设置或 vandal.marker。\n2. 覆盖安装 DATA（推荐新用户，内置游戏、原版纹理）或 FULL（内置游戏与 4× 纹理）完整包；同签名可保留资料。\n3. 若当前选择 4× 但纹理缺失/损坏，可在“纹理”菜单改用原版。\n\n若旧版 APK 已被系统更新替换，且旧版本从未提取过游戏数据或纹理，则无法从已被替换的 APK 中恢复。",
                "Recovery options:\n1. Import a retained old DATA or HD APK to verify and import only the original IPA and the canonical 4x textures; the APK is not installed and saves, settings and vandal.marker are untouched.\n2. Install DATA (recommended for new users: bundled game, original textures) or FULL (bundled game + 4x textures) over this app; the same signature keeps app data.\n3. If 4x is selected but missing/damaged, choose Original in the Textures menu.\n\nIf the system already replaced the old APK and it never extracted the game data or textures, recovery from that replaced APK is impossible.");
        new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("资源状态与恢复", "Resource status and recovery"))
                .setMessage(state + "\n\n" + guidance)
                .setPositiveButton(LauncherLanguage.text("导入旧版 APK…", "Import old APK…"), (dialog, which) -> beginOldApkImport())
                .setNeutralButton(LauncherLanguage.text("安装 DATA / FULL", "Install DATA / FULL"), (dialog, which) -> ResourceRecovery.openReleases(this))
                .setNegativeButton(LauncherLanguage.text("关闭", "Close"), null)
                .show();
    }

    void beginOldApkImport() {
        if (ResourceRecovery.BUSY.get()) {
            Toast.makeText(this, LauncherLanguage.text("旧版 APK 正在校验导入，请稍候。",
                    "An old APK is already being verified and imported."), Toast.LENGTH_SHORT).show();
            return;
        }
        if (PackageIntegrity.isBusy() || MarkerTextures.BUSY.get()) {
            Toast.makeText(this, LauncherLanguage.text("正在校验或导入其他资源，请完成后再试。",
                    "Another resource check or import is running. Please wait."), Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(LauncherLanguage.text("导入旧版 APK 恢复资源", "Import an old APK to restore resources"))
                .setMessage(LauncherLanguage.text(
                        "请选择仍保留在设备或下载目录中的官方旧版 DATA 或 HD APK。应用只读取其中合规的原版游戏数据（IPA）和/或经清单核实的 4× 纹理，不会安装所选 APK，也不会改动存档、设置或 vandal.marker。旧 HD 包约 1.22 GB，导入前请留出足够空间。\n若旧版 APK 已被系统更新替换且旧版本从未提取过资源，则无法从被替换的 APK 中恢复；可改选保留的旧 APK 文件，或安装 DATA/FULL。",
                        "Choose an official old DATA or HD APK you still have on the device or in Downloads. Only the canonical original game data (IPA) and/or manifest-verified 4x textures are read; the selected APK is never installed and saves, settings and vandal.marker stay untouched. An old HD APK is about 1.22 GB, so leave enough free space.\nIf the system replaced the old APK and it never extracted resources, recovery from that replaced APK is impossible: choose an old APK file you retained, or install DATA/FULL."))
                .setNegativeButton(LauncherLanguage.text("取消", "Cancel"), null)
                .setPositiveButton(LauncherLanguage.text("选择旧版 APK", "Choose old APK"), (dialog, which) -> {
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    try { startActivityForResult(pick, REQUEST_OLD_APK); }
                    catch (ActivityNotFoundException error) {
                        Toast.makeText(this, LauncherLanguage.text("当前设备没有可用的文件选择器。",
                                "No system document picker is available."), Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private void importOldApk(Uri uri) {
        if (!"content".equals(uri.getScheme()) || !ResourceRecovery.BUSY.compareAndSet(false, true)) return;
        final android.content.Context app = getApplicationContext();
        if (resourceStatusLabel != null) {
            resourceStatusLabel.setTextColor(COLOR_ACCENT);
            resourceStatusLabel.setText(LauncherLanguage.text("正在校验所选旧版 APK 并导入合规资源，请保持启动器打开…",
                    "Verifying the selected old APK and importing compliant resources; keep the launcher open…"));
        }
        android.util.Log.i("touchHLE", "[DSresources] old APK import started variant=" + BuildConfig.PACKAGE_VARIANT);
        new Thread(() -> {
            ResourceImportCore.Result result = null;
            Exception failure = null;
            try { result = ResourceRecovery.importApkFromUri(app, uri); }
            catch (Exception error) { failure = error; android.util.Log.w("touchHLE", "[DSresources] old APK import failed", error); }
            finally { ResourceRecovery.BUSY.set(false); }
            final ResourceImportCore.Result imported = result;
            final Exception problem = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (problem != null) {
                    refreshResourceStatusAsync();
                    IOException visible = problem instanceof IOException ? (IOException) problem
                            : new IOException(problem.getClass().getSimpleName() + ": " + problem.getMessage(), problem);
                    ResourceRecovery.showFailure(this, visible, null);
                    return;
                }
                if ((imported.texturesImported || imported.texturesReused) && markerTier == 0 && !bundledTextures) {
                    bundledTextures = true;
                    prefs.edit().putBoolean(KEY_TEXTURES, true).apply();
                }
                updateTextureLabel();
                refreshResourceStatusAsync();
                android.util.Log.i("touchHLE", "[DSresources] old APK import result " + imported.describe());
                new AlertDialog.Builder(this)
                        .setTitle(imported.complete()
                                ? LauncherLanguage.text("旧版资源导入完成", "Old APK resources imported")
                                : LauncherLanguage.text("旧版资源部分导入", "Old APK resources partially imported"))
                        .setMessage(ResourceRecovery.localizedImportResult(imported))
                        .setPositiveButton(LauncherLanguage.text("确定", "OK"), null)
                        .show();
            });
        }, "legacy-apk-import").start();
    }

    private void startGame() {
        if (MarkerTextures.BUSY.get()) {
            Toast.makeText(this, LauncherLanguage.text("请等待纹理导入完成。", "Please wait for texture import."), Toast.LENGTH_SHORT).show();
            return;
        }
        if (ResourceRecovery.BUSY.get() || PackageIntegrity.isBusy()) {
            Toast.makeText(this, LauncherLanguage.text("正在校验、导入或准备资源，请稍候再启动。",
                    "Resources are being verified, imported or prepared. Please wait before starting."), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!prefs.getBoolean(LaunchReview.REVIEWED,false)) {
            LaunchReview.show(this,prefs,resolutionMode,customScale,customStretch,customFull,(text,lighting,textures,mode,scale,language)-> {
                customScale=scale;
                applyResolution(mode);
                if (mode != ResolutionPolicy.SMART) qualityPreset = PRESET_CUSTOM;
                bundledTextures=markerTier == 0 && textures;
                prefs.edit().putBoolean("overlay_enabled",text).putBoolean(LaunchReview.LIGHTING,lighting)
                        .putBoolean(KEY_TEXTURES,textures)
                        .putBoolean(LaunchReview.REVIEWED,true).apply();
                HdTextLanguage.set(this,language);
                if (lightingToggle != null) lightingToggle.setChecked(lighting);
                updateMsaaLabel();
                saveCurrentSettings();
                startGameConfirmed();
            });
            return;
        }
        startGameConfirmed();
    }
    private void startGameConfirmed() {
        PackageIntegrity.run(this,false,markerTier == 0 && bundledTextures,this::startGamePrepared);
    }
    private void startGamePrepared(File preparedIpa) {
        // A fold or window resize can happen during the review dialog.
        applyResolution(resolutionMode);
        startGameWithConfig(
                showFps,
                debugLogs,
                dumpFrames,
                pcCompat,
                fastPresent,
                skipReadback,
                gpuPresentCopy,
                scaleHack,
                fpsCap,
                stretchViewport,
                fsrMode,
                aaEnabled,
                sharpenTenths,
                safeBlackFloor,
                safeBlackGray,
                false,
                fsr3AhbEnabled,
                fsr3FgEnabled && fsr3AhbEnabled,
                fsr3DepthEnabled && fsr3AhbEnabled,
                fsr3GpuDepthEnabled && fsr3AhbEnabled && fsr3DepthEnabled,
                fsr3AsyncEnabled && fsr3AhbEnabled,
                fsr3DirectOutputEnabled && fsr3AhbEnabled && fsr3AsyncEnabled,
                false,
                false,
                false,
                false,
                preparedIpa.getAbsolutePath());
    }

    private void startGameWithConfig(
            boolean showFps,
            boolean debugLogs,
            boolean dumpFrames,
            boolean pcCompat,
            boolean fastPresent,
            boolean skipReadback,
            boolean gpuPresentCopy,
            int scale,
            int cap,
            boolean stretch,
            int fsr,
            boolean aa,
            int sharpen,
            boolean safeBlackFloor,
            int safeBlackGray,
            boolean statsLog,
            boolean fsr3AhbProbe,
            boolean fsr3FrameGeneration,
            boolean fsr3RealDepth,
            boolean fsr3GpuDepth,
            boolean fsr3Async,
            boolean fsr3DirectOutput,
            boolean fsr3DiagReadback,
            boolean fsr3Trace,
            boolean fsr3FgSynthetic,
            boolean fsr3FgProbe,
            String ipaPath) {
        File dataBase;
        try {RuntimeStorage.requireGameStopped(this);RuntimeStorage.checkConfiguration(this);dataBase=RuntimeStorage.requireCompatible(this);}
        catch(IOException error){new AlertDialog.Builder(this).setTitle(L("无法启动游戏")).setMessage(error.getMessage()).setPositiveButton(L("确定"),null).show();return;}
        if (new File(dataBase, ".save-lab-adb-lock").exists() || SaveArchiveImporter.isBusy()) {
            Toast.makeText(this, L("正在切换存档，请完成后再启动游戏。"), Toast.LENGTH_LONG).show();
            return;
        }
        prefs.edit()
                .putBoolean(KEY_FPS, showFps)
                .putBoolean(KEY_LOGS, debugLogs)
                .putBoolean(KEY_DUMPS, dumpFrames)
                .putBoolean(KEY_COMPAT, pcCompat)
                .putBoolean(KEY_FAST_PRESENT, fastPresent)
                .putBoolean(KEY_SKIP_READBACK, skipReadback)
                .putBoolean(KEY_GPU_COPY, gpuPresentCopy)
                .putBoolean(KEY_SAFE_BLACK_FLOOR, safeBlackFloor)
                .putInt(KEY_SAFE_BLACK_GRAY, safeBlackGray)
                .putBoolean(KEY_TILT_PULSE, tiltPulseEnabled)
                .putInt(KEY_TILT_THRESHOLD, tiltPulseThresholdMilliG)
                .putInt(KEY_TILT_COOLDOWN, tiltPulseCooldownMs)
                .putInt(KEY_SCALE, scale)
                .putInt(KEY_CAP, cap)
                .putInt(KEY_SUPERSAMPLE, renderPercent)
                .putInt(KEY_SHORT_EDGE, renderEdge)
                .putInt(KEY_AUDIO_BLOCKS, audioBlocks)
                .putBoolean(KEY_CLASSIC_HD, classicHD != null && classicHD.isChecked())
                .putInt(KEY_MSAA, msaaSamples)
                .putBoolean(KEY_STRETCH, stretch)
                .putInt(KEY_FSR, fsr)
                .putBoolean(KEY_AA, aa)
                .putInt(KEY_SHARPEN, sharpen)
                .putInt(KEY_SHADOW_BOOST, shadowBoostPercent)
                .putBoolean(KEY_FSR3_AHB, fsr3AhbProbe)
                .putBoolean(KEY_FSR3_FG, fsr3FrameGeneration)
                .putBoolean(KEY_FSR3_DEPTH, fsr3RealDepth)
                .putBoolean(KEY_FSR3_GPU_DEPTH, fsr3GpuDepth)
                .putBoolean(KEY_FSR3_ASYNC, fsr3Async)
                .putBoolean(KEY_FSR3_DIRECT_OUTPUT, fsr3DirectOutput)
                .putBoolean(KEY_FSR3_FORCE, fsr3ForceEnabled)
                .putString(KEY_PRESET, qualityPreset)
                .apply();

        try {RuntimeStorage.saveConfiguration(this);}
        catch(IOException error){new AlertDialog.Builder(this).setTitle(L("配置未保存")).setMessage(error.getMessage()).setPositiveButton(L("确定"),null).show();return;}
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("ui_language",LauncherLanguage.english()?"en":"zh");
        intent.putExtra("overlay_enabled", getIntent().getBooleanExtra("overlay_enabled",prefs.getBoolean("overlay_enabled", true)));
        intent.putExtra("hd_text_language", HdTextLanguage.get(this));
        intent.putExtra(SaveNodeMonitor.KEY_ENABLED, prefs.getBoolean(SaveNodeMonitor.KEY_ENABLED, false));
        intent.putExtra(SaveNodeMonitor.KEY_IMAGES, prefs.getBoolean(SaveNodeMonitor.KEY_IMAGES, true));
        String nodeSession = saveNodeSession == null ? prefs.getString(SaveNodeMonitor.KEY_SESSION, L("一周目采集"))
                : saveNodeSession.getText().toString().trim();
        if (nodeSession == null || nodeSession.isEmpty()) nodeSession = L("一周目采集");
        prefs.edit().putString(SaveNodeMonitor.KEY_SESSION, nodeSession).apply();
        intent.putExtra(SaveNodeMonitor.KEY_SESSION, nodeSession);
        intent.putExtra("show_fps", showFps);
        intent.putExtra("stats_log", statsLog);
        intent.putExtra("debug_logs", debugLogs);
        intent.putExtra("dump_frames", dumpFrames);
        intent.putExtra("pc_compat", pcCompat);
        intent.putExtra("fast_present", fastPresent);
        intent.putExtra("skip_readback", skipReadback);
        intent.putExtra("gpu_present_copy", gpuPresentCopy);
        intent.putExtra(MarkerTextures.KEY, markerTier);
        intent.putExtra("bundled_textures", markerTier == 0 && bundledTextures);
        intent.putExtra("advanced_lighting",getIntent().getBooleanExtra("advanced_lighting",LaunchReview.lighting(prefs)));
        intent.putExtra(KEY_FULLFRAME, !stretch && getIntent().getBooleanExtra(KEY_FULLFRAME,fullFrame));
        intent.putExtra("scale_hack", scale);
        intent.putExtra("fps_cap", cap);
        intent.putExtra(KEY_SUPERSAMPLE, renderPercent);
        intent.putExtra(KEY_SHORT_EDGE, renderEdge);
        intent.putExtra(KEY_AUDIO_BLOCKS, audioBlocks);
        intent.putExtra(KEY_CLASSIC_HD, classicHD.isChecked());
        intent.putExtra(KEY_AIM_GYRO, prefs.getBoolean(KEY_AIM_GYRO, false));
        intent.putExtra(KEY_MSAA, msaaSamples);
        intent.putExtra("viewport_stretch", stretch);
        intent.putExtra("present_fsr", fsr);
        intent.putExtra("aa", aa);
        intent.putExtra("present_sharpen", sharpen);
        intent.putExtra("safe_black_floor", safeBlackFloor);
        intent.putExtra("safe_black_gray", safeBlackGray);
        intent.putExtra(GamepadBindings.KEY, prefs.getString(GamepadBindings.KEY, ""));
        intent.putExtra(GamepadBindings.STICKS,prefs.getString(GamepadBindings.STICKS,null));
        intent.putExtra(GamepadBindings.VIBRATION, prefs.getBoolean(GamepadBindings.VIBRATION, false));
        intent.putExtra(GamepadBindings.MANUAL_SPRINT, prefs.getBoolean(GamepadBindings.MANUAL_SPRINT, false));
        intent.putExtra("tilt_pulse", tiltPulseEnabled);
        intent.putExtra("tilt_threshold_mg", tiltPulseThresholdMilliG);
        intent.putExtra("tilt_cooldown_ms", tiltPulseCooldownMs);
        intent.putExtra("shadow_boost", shadowBoostPercent);
        intent.putExtra("fsr3_ahb_probe", fsr3AhbProbe);
        intent.putExtra("fsr3_force", fsr3ForceEnabled);
        intent.putExtra("fsr3_fg", fsr3FrameGeneration);
        intent.putExtra("fsr3_real_depth", fsr3RealDepth);
        intent.putExtra("fsr3_gpu_depth", fsr3GpuDepth);
        intent.putExtra("fsr3_async", fsr3Async);
        intent.putExtra("fsr3_direct_output", fsr3DirectOutput);
        intent.putExtra("fsr3_diag_readback", fsr3DiagReadback);
        intent.putExtra("fsr3_trace", fsr3Trace);
        intent.putExtra("fsr3_fg_synthetic", fsr3FgSynthetic);
        intent.putExtra("fsr3_fg_probe", fsr3FgProbe);
        String diagnosticEnv = getIntent().getStringExtra("diagnostic_env");
        if (diagnosticEnv != null && !diagnosticEnv.trim().isEmpty()) {
            intent.putExtra("diagnostic_env", diagnosticEnv);
        }
        if (ipaPath != null && !ipaPath.trim().isEmpty()) {
            intent.putExtra("ipa_path", ipaPath);
        }
        startActivity(intent);
        finish();
    }

    private void addSaveNodeControls(LinearLayout parent) {
        CheckBox enabled = addToggle(parent, L("自动采集存档节点（可选）"),
                L("默认关闭，下次启动游戏生效。开启后归档游戏写出的存档，便于整理一周目节点。"),
                prefs.getBoolean(SaveNodeMonitor.KEY_ENABLED, false));
        enabled.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean(SaveNodeMonitor.KEY_ENABLED, checked).apply(); refreshSaveNodeStatus();
        });
        saveNodeSession = new EditText(this); saveNodeSession.setSingleLine(true);
        saveNodeSession.setTextColor(COLOR_TEXT); saveNodeSession.setHintTextColor(COLOR_MUTED);
        saveNodeSession.setHint(L("本轮名称，例如：一周目 · 玩家A"));
        saveNodeSession.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
        saveNodeSession.setText(prefs.getString(SaveNodeMonitor.KEY_SESSION, L("一周目采集")));
        parent.addView(saveNodeSession, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        CheckBox images = addToggle(parent, L("附带节点画面"), L("仅在节点采集开启时拍摄游戏画面。"), prefs.getBoolean(SaveNodeMonitor.KEY_IMAGES, true));
        images.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(SaveNodeMonitor.KEY_IMAGES, checked).apply());
        saveNodeStatus = text("", 12, COLOR_MUTED, false); saveNodeStatus.setPadding(dp(14), dp(8), dp(14), dp(8));
        parent.addView(saveNodeStatus); refreshSaveNodeStatus();
        Button export = button(L("导出采集节点库 ZIP"), false);
        export.setOnClickListener(v -> {
            export.setEnabled(false);
            new Thread(() -> {
                try {
                    File file = SaveNodeMonitor.export(this);
                    runOnUiThread(() -> new AlertDialog.Builder(this).setTitle(L("节点库已导出"))
                            .setMessage(L("文件：") + file.getName() + L("\n可在应用文件目录的 save-node-exports 中取出。"))
                            .setPositiveButton(L("确定"), null).show());
                } catch (Exception error) { runOnUiThread(() -> Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show()); }
                finally { runOnUiThread(() -> { export.setEnabled(true); refreshSaveNodeStatus(); }); }
            }, "save-node-export").start();
        });
        parent.addView(export, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));
    }

    private void refreshSaveNodeStatus() {
        if (saveNodeStatus == null) return;
        String state = prefs.getBoolean(SaveNodeMonitor.KEY_ENABLED, false) ? L("采集已开启（下次启动生效）") : L("采集关闭");
        try {
            if (new File(SaveNodeMonitor.bank(this), "initialization-error.txt").isFile()) {
                saveNodeStatus.setText(state + L(" · 上次采集初始化失败，详见导出记录。")); return;
            }
            File file = new File(SaveNodeMonitor.bank(this), "status.json");
            if (!file.isFile() || file.length() > 65536) { saveNodeStatus.setText(state + L(" · 尚无节点")); return; }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (FileInputStream input = new FileInputStream(file)) { byte[] buffer = new byte[4096]; int count; while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count); }
            org.json.JSONObject status = new org.json.JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            String message = state + L(" · 已归档 ") + status.optLong("nodes") + L(" 个节点 / ") + status.optLong("versions") + L(" 个文件版本");
            message += String.format(java.util.Locale.US, L("\n约 %.1f MB · 最近 %s"), status.optLong("estimated_bytes") / 1048576.0, status.optString("last_level", ""));
            if (!status.optString("last_error", "").isEmpty()) message += L("\n最近采集暂缓，详见导出记录。");
            saveNodeStatus.setText(message);
        } catch (Exception error) { saveNodeStatus.setText(state + L(" · 状态更新中")); }
    }

    private void refreshSystemLanguage() {
        // The manifest handles locale changes without recreating the Activity.
        if (displayedSystemLocale == null || displayedSystemLocale.equals(LauncherLanguage.deviceLocale())) return;
        LauncherLanguage.initialize(this);
        HdTextLanguage.initialize(this);
        setContentView(buildUi());
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        refreshSystemLanguage();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateTextureLabel();
        refreshSystemLanguage();
        if (resourceMaintenanceDone) refreshResourceStatusAsync();
        refreshSaveNodeStatus();
        if (saveNodeStatus != null) saveNodeStatus.postDelayed(this::refreshSaveNodeStatus, 3500);
    }

    private void updateFsr3SelectionStatus() {
        if (fsr3SelectionStatus == null) return;
        updateFsr3ControlEnablement();
        if (!fsr3Supported && !fsr3ForceEnabled) {
            fsr3SelectionStatus.setTextColor(COLOR_WARN);
            fsr3SelectionStatus.setText(
                    L("当前选择：不可用。设备未满足基础 Vulkan/ABI/API 条件，将使用原生路径。"));
            if (fsr3DepthToggle != null) fsr3DepthToggle.setEnabled(false);
            return;
        }

        boolean depthEnabled = fsr3AhbToggle.isChecked() && fsr3DepthToggle.isChecked();
        fsr3DepthToggle.setEnabled(fsr3AhbToggle.isChecked());
        fsr3GpuDepthToggle.setEnabled(depthEnabled);
        fsr3AsyncToggle.setEnabled(fsr3AhbToggle.isChecked());
        fsr3DirectOutputToggle.setEnabled(
                fsr3AhbToggle.isChecked() && fsr3AsyncToggle.isChecked());
        if (!fsr3AhbToggle.isChecked()) {
            fsr3SelectionStatus.setTextColor(COLOR_MUTED);
            fsr3SelectionStatus.setText(
                    L("当前选择：原生路径。FSR3 超分、真实深度和帧生成均不会运行。"));
        } else if (!depthEnabled) {
            fsr3SelectionStatus.setTextColor(COLOR_WARN);
            fsr3SelectionStatus.setText(
                    L("当前选择：FSR3.1 呈现/超分探针，depth=false。")
                            + L("请同时开启“真实深度输入 D16”才能形成当前可验证的最小输入组合。"));
        } else {
            fsr3SelectionStatus.setTextColor(COLOR_ACCENT);
            fsr3SelectionStatus.setText(
                    L("当前选择：FSR3.1 + 真实 D16 深度（")
                            + (fsr3GpuDepthToggle.isChecked() ? L("GPU 直通") : L("CPU 读回"))
                            + "，" + (fsr3AsyncToggle.isChecked() ? L("异步一帧流水线") : L("同步等待"))
                            + (fsr3DirectOutputToggle.isChecked() ? L(" + 直接输出") : "")
                            + "）。"
                            + L("仍缺 motion/jitter/history/HUD 分层；帧生成保持关闭。"));
        }
    }

    private boolean fsr3Usable() {
        return fsr3Supported || fsr3ForceEnabled;
    }

    private void updateFsr3ControlEnablement() {
        boolean usable = fsr3Usable();
        boolean ahb = usable && fsr3AhbToggle != null && fsr3AhbToggle.isChecked();
        boolean depth = ahb && fsr3DepthToggle != null && fsr3DepthToggle.isChecked();
        if (fsr3AhbToggle != null) fsr3AhbToggle.setEnabled(usable);
        if (fsr3DepthToggle != null) fsr3DepthToggle.setEnabled(ahb);
        if (fsr3GpuDepthToggle != null) fsr3GpuDepthToggle.setEnabled(depth);
        if (fsr3AsyncToggle != null) fsr3AsyncToggle.setEnabled(ahb);
        if (fsr3DirectOutputToggle != null) {
            fsr3DirectOutputToggle.setEnabled(
                    ahb && fsr3AsyncToggle != null && fsr3AsyncToggle.isChecked());
        }
    }

    private void addInfoCard(LinearLayout root, String title, String body, int accent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(panelBackground(COLOR_PANEL, COLOR_LINE));

        TextView heading = text(title, 15, accent, true);
        card.addView(heading);

        TextView detail = text(body, 13, COLOR_MUTED, false);
        detail.setLineSpacing(0f, 1.08f);
        detail.setPadding(0, dp(5), 0, 0);
        card.addView(detail);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        root.addView(card, params);
    }

    private void addSection(LinearLayout root, String label) {
        TextView section = text(label.toUpperCase(), 12, COLOR_ACCENT, true);
        section.setLetterSpacing(0.16f);
        section.setPadding(0, dp(19), 0, dp(7));
        root.addView(section);
    }

    private CheckBox addToggle(LinearLayout root, String title, String detail, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(title + "\n" + detail);
        box.setTextSize(15);
        box.setTextColor(COLOR_TEXT);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(COLOR_ACCENT));
        box.setLineSpacing(0f, 1.08f);
        box.setGravity(Gravity.TOP | Gravity.START);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        box.setBackground(panelBackground(COLOR_PANEL, COLOR_LINE));
        box.setChecked(checked);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        root.addView(box, params);
        return box;
    }

    private Button addCycleButton(LinearLayout root, String unused, View.OnClickListener listener) {
        Button button = button("", false);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        params.bottomMargin = dp(8);
        root.addView(button, params);
        return button;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setTextColor(primary ? COLOR_BG : COLOR_TEXT);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackground(panelBackground(primary ? COLOR_ACCENT : COLOR_PANEL_ALT,
                primary ? Color.rgb(169, 245, 247) : COLOR_LINE));
        button.setPadding(dp(15), 0, dp(15), 0);
        return button;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        }
        return view;
    }

    private GradientDrawable panelBackground(int fill, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(4));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveMode() {
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
}
