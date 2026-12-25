package org.touchhle.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.DisplayMetrics;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

/** First launch review uses existing preferences; never writes a distribution marker. */
final class LaunchReview {
    static final String LIGHTING = "advanced_lighting";
    static final String REVIEWED = "launch_review_r4_completed";
    /** R7 automatic full-frame switch. Default on: follow the real drawable. */
    static final String FULLFRAME = LauncherActivity.KEY_FULLFRAME;
    interface Confirm { void accept(boolean text, boolean lighting, boolean textures, int mode, int scale, String language); }
    private static String t(String value) { return LauncherLanguage.text(value); }
    static boolean lighting(SharedPreferences preferences) {
        return preferences.getBoolean(LIGHTING, BuildConfig.BUNDLED_TEXTURES);
    }
    /** Automatic full-frame: on unless the user explicitly turned it off. */
    static boolean fullFrame(SharedPreferences preferences) {
        return preferences.getBoolean(FULLFRAME, true);
    }
    static boolean textures(SharedPreferences preferences) {
        return preferences.getBoolean("bundled_textures", BuildConfig.BUNDLED_TEXTURES);
    }
    /** Select the largest supported internal scale whose short edge stays within the device. */
    static int recommendedScale(Context context, int maxScale) {
        DisplayMetrics metrics=new DisplayMetrics();
        android.view.WindowManager manager=(android.view.WindowManager)context.getSystemService(Context.WINDOW_SERVICE);
        if(manager!=null) manager.getDefaultDisplay().getRealMetrics(metrics);
        else metrics.setTo(context.getResources().getDisplayMetrics());
        int shortEdge=Math.min(metrics.widthPixels,metrics.heightPixels);
        int scale=shortEdge/320;
        return Math.max(1,Math.min(Math.max(1,maxScale),scale));
    }
    static String resolution(Context context, int scale, boolean stretch, boolean fullframe) {
        DisplayMetrics metrics=new DisplayMetrics();
        android.view.WindowManager manager=(android.view.WindowManager)context.getSystemService(Context.WINDOW_SERVICE);
        if(manager!=null) manager.getDefaultDisplay().getRealMetrics(metrics);
        else metrics.setTo(context.getResources().getDisplayMetrics());
        int width=Math.max(metrics.widthPixels,metrics.heightPixels);
        int height=Math.min(metrics.widthPixels,metrics.heightPixels);
        if (fullframe) {
            // Automatic full-frame: report what will really be used. The guest
            // keeps 320 logical points on the short side and the internal
            // renderer follows the real drawable aspect, so the game viewport is
            // the whole display - no application bars, no stretch, no crop.
            int[] points = DisplayFrameGeometry.guestPoints(width, height);
            if (points != null) {
                int[] internal = DisplayFrameGeometry.internalPixels(points, scale);
                return t("内部渲染")+": "+scale+"× · "+internal[0]+" × "+internal[1]
                        +"\n"+t("输出分辨率")+": "+width+" × "+height+" · "+t("设备屏幕")
                        +"\n"+t("游戏视区")+": "+width+" × "+height+" · "
                        +LauncherLanguage.text("全画幅（画面比例随屏幕，不拉伸不裁切）",
                                "full frame (aspect follows the display, no stretch, no crop)");
            }
        }
        int viewWidth=width,viewHeight=height;
        if (!stretch) {
            if ((long)width*2>(long)height*3) viewWidth=height*3/2;
            else viewHeight=width*2/3;
        }
        return t("内部渲染")+": "+scale+"× · "+(480*scale)+" × "+(320*scale)
                +"\n"+t("输出分辨率")+": "+width+" × "+height+" · "+t("设备屏幕")
                +"\n"+t("游戏视区")+": "+viewWidth+" × "+viewHeight;
    }
    static String resolution(Context context, int scale, boolean stretch) {
        return resolution(context, scale, stretch, false);
    }
    static String[] modeNames() {
        return new String[]{LauncherLanguage.text("智能（默认）","Smart (default)"),
                LauncherLanguage.text("原味 3:2","Original 3:2"),
                LauncherLanguage.text("自定义","Custom")};
    }
    static void show(Activity activity, SharedPreferences preferences, int currentMode, int currentScale,
                     boolean stretch, boolean fullframe, Confirm confirm) {
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(20*activity.getResources().getDisplayMetrics().density+.5f);
        body.setPadding(pad,pad,pad,pad);
        TextView explanation=new TextView(activity);
        explanation.setText(t("首次启动前，请复核以下画面设置；以后可在启动器中修改。"));
        body.addView(explanation);
        CheckBox text=new CheckBox(activity);text.setText(t("高清文字组件（章节 / 任务 / 字幕）"));
        text.setChecked(preferences.getBoolean("overlay_enabled",true));body.addView(text);
        TextView languageLabel=new TextView(activity);languageLabel.setText(t("游戏与高清文字语言"));body.addView(languageLabel);
        Spinner language=new Spinner(activity);
        language.setAdapter(new ArrayAdapter<String>(activity,android.R.layout.simple_spinner_dropdown_item,
                HdTextLanguage.labels(activity)));
        language.setSelection(HdTextLanguage.index(activity));body.addView(language);
        CheckBox lighting=new CheckBox(activity);lighting.setText(t("高级光影"));
        lighting.setChecked(lighting(preferences));body.addView(lighting);
        TextView effects=new TextView(activity);
        effects.setText(t(BuildConfig.BUNDLED_TEXTURES
                ? "HD版默认开启高级光影，恢复护甲与环境反光、动态灯光等原生高档效果。"
                : "普通版也支持高级光影，默认关闭。可在画质设置中开启，恢复护甲与环境反光、动态灯光等原生高档效果。"));
        body.addView(effects);
        CheckBox textures=new CheckBox(activity);textures.setText(t("高清纹理"));
        textures.setChecked(textures(preferences));
        boolean managedTextures=BuildConfig.BUNDLED_TEXTURES||BundledGameResources.hasPublishedTextures(activity);
        textures.setEnabled(managedTextures);
        body.addView(textures);
        TextView textureNote=new TextView(activity);
        textureNote.setText(BuildConfig.BUNDLED_TEXTURES
                ? LauncherLanguage.text("FULL 版默认载入内置 4× 高清纹理；关闭后使用原版纹理，可降低显存和加载压力。",
                        "FULL loads the bundled 4x HD textures by default; disable to use original textures and reduce GPU memory/load.")
                : managedTextures
                ? LauncherLanguage.text("检测到已校验的高清纹理，可在此选择；关闭后使用原版纹理。",
                        "Verified HD textures are available here; disable to use original textures.")
                : LauncherLanguage.text("DATA 版内置游戏与原版纹理，适合新用户；需要 4× 纹理请安装 FULL，或从旧版 HD APK 导入。",
                        "DATA bundles the game with original textures for new users; install FULL for 4x textures, or import them from an old HD APK."));
        body.addView(textureNote);
        TextView modeLabel=new TextView(activity);
        modeLabel.setText(LauncherLanguage.text("分辨率模式","Resolution mode"));
        body.addView(modeLabel);
        Spinner mode=new Spinner(activity);
        mode.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,modeNames()));
        mode.setSelection(currentMode);
        body.addView(mode);
        Spinner scale=new Spinner(activity);
        scale.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"1×","2×","3×","4×","5×","6×","7×","8×"}));
        scale.setSelection(Math.max(0,Math.min(7,currentScale-1)));
        body.addView(scale);
        TextView output=new TextView(activity);
        body.addView(output);
        Runnable refresh = () -> {
            ResolutionPolicy display = new ResolutionPolicy(mode.getSelectedItemPosition(),
                    recommendedScale(activity, BuildConfig.BUNDLED_TEXTURES ? 8 : 3),
                    scale.getSelectedItemPosition()+1, fullframe, stretch);
            scale.setVisibility(display.mode == ResolutionPolicy.CUSTOM ? android.view.View.VISIBLE : android.view.View.GONE);
            output.setText(resolution(activity,display.scale,display.stretch,display.fullFrame));
        };
        android.widget.AdapterView.OnItemSelectedListener changes=new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View view,int position,long id) {
                refresh.run();
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        };
        mode.setOnItemSelectedListener(changes);
        scale.setOnItemSelectedListener(changes);
        refresh.run();
        TextView languages=new TextView(activity);languages.setPadding(0,pad,0,0);
        languages.setText(t("自动模式优先使用手动选择的启动器语言，否则跟随系统。游戏菜单和高清文字使用同一语言。关闭高清文字后，游戏菜单仍保留所选语言。日语及其他未支持的语言使用英语。"));
        body.addView(languages);
        ScrollView scroll=new ScrollView(activity);scroll.addView(body);
        new AlertDialog.Builder(activity).setTitle(t("首次启动 · 画面设置复核")).setView(scroll)
                .setNegativeButton(t("返回设置"),null)
                .setPositiveButton(t("确认并启动"),(dialog,which)->confirm.accept(text.isChecked(),lighting.isChecked(),textures.isChecked(),mode.getSelectedItemPosition(),scale.getSelectedItemPosition()+1,
                        HdTextLanguage.codeAt(language.getSelectedItemPosition())))
                .show();
    }
}
