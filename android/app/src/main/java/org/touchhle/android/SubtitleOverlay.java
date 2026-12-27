/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.graphics.Typeface;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Native-timed captions and live display preferences; no input interception. */
final class SubtitleOverlay {
    private static native long nativeSnapshot();
    private static native String nativeClassic();
    private final boolean classic;
    private String lastClassic;
    private String[] nativeRows;
    private static native long nativeTiming(long snapshot);
    private static native void nativeSetReady(boolean value);
    private static final String PREVIEW = "字幕显示预览：位置、字号、文字颜色与底板透明度。\n第二行会按可用宽度自动换行。";
    private final Context context;
    private final View owner;
    private final SharedPreferences prefs;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint panel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String[] captions;
    private final String[] captionsEnglish;
    private final String[] ids;
    private final Typeface font;
    private boolean bridgeReady;
    private boolean preview;
    private long lastSnapshot = Long.MIN_VALUE;
    private long layoutKey = Long.MIN_VALUE;
    private String cachedText;
    private StaticLayout layout;
    private float layoutWidth;
    private boolean enabled;
    private int size, width, x, bottom, opacity, color;
    private String longMode;
    private JSONObject localOverrides;
    private final CaptionPresentation presentation=new CaptionPresentation();

    SubtitleOverlay(Context context, View owner, Typeface font) throws Exception {
        OverlayTexts.load(context);
        this.context = context;
        classic = context instanceof MainActivity && ((MainActivity) context).getIntent()
                .getBooleanExtra(LauncherActivity.KEY_CLASSIC_HD, false);
        this.owner = owner;
        this.font = font;
        prefs = context.getSharedPreferences("overlay_display", Context.MODE_PRIVATE);
        text.setTypeface(font);
        text.setShadowLayer(2f, 1f, 2f, Color.BLACK);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = context.getAssets().open("overlay/subtitles-original.json")) {
            byte[] buffer = new byte[16384]; int count;
            while ((count = input.read(buffer)) != -1) { bytes.write(buffer, 0, count); }
        }
        JSONObject root = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        if (root.getInt("schema") != 1) { throw new IllegalArgumentException("Subtitle map schema"); }
        JSONArray entries = root.getJSONArray("entries");
        captions = new String[entries.length() + 1];
        captionsEnglish = new String[captions.length];
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            captions[i + 1] = entry.getString("text");
            captionsEnglish[i + 1] = entry.optString("english", captions[i + 1]);
        }
        ids = new String[captions.length];
        for (int i = 0; i < entries.length(); i++) { ids[i + 1] = entries.getJSONObject(i).getString("id"); }
        reload();
    }

    void reload() {
        OverlayStyle.Layer defaults=OverlayStyle.layer("subtitle", "");
        enabled = prefs.getBoolean("enabled", defaults.enabled());
        size = Math.max(14, Math.min(44, prefs.getInt("size", 22)));
        width = Math.max(50, Math.min(96, prefs.getInt("width", 86)));
        x = Math.max(-12, Math.min(12, prefs.getInt("x", 0)));
        bottom = Math.max(2, Math.min(30, prefs.getInt("bottom", 7)));
        opacity = Math.max(0, Math.min(100, prefs.getInt("opacity", 45)));
        color = prefs.getInt("color", Color.WHITE) | 0xff000000;
        longMode=prefs.getString("long_mode",defaults.string("longTextMode","three"));
        if(!"three".equals(longMode))longMode="paged";
        try{
            localOverrides=new JSONObject();
            if(prefs.contains("enabled"))localOverrides.put("enabled",enabled);
            if(prefs.contains("width"))localOverrides.put("width",width);
            if(prefs.contains("x"))localOverrides.put("x",50+x);
            if(prefs.contains("bottom"))localOverrides.put("y",100-bottom);
            if(prefs.contains("opacity"))localOverrides.put("opacity",opacity/100f);
            if(prefs.contains("color"))localOverrides.put("color",String.format(java.util.Locale.ROOT,"#%06X",color&0xffffff));
            if(prefs.contains("size_reference"))localOverrides.put("fontSize",Math.max(3f,Math.min(36f,prefs.getFloat("size_reference",11.5f))));
            else if(prefs.contains("size"))localOverrides.put("fontSizeSp",size); // Preserve an explicit legacy user choice.
            if(prefs.contains("long_mode"))localOverrides.put("longTextMode",longMode);
        }catch(org.json.JSONException error){throw new IllegalStateException(error);}
        layout = null;
        owner.invalidate();
    }

    void stop() {
        nativeSetReady(false);
        bridgeReady = false;
        lastSnapshot = Long.MIN_VALUE;
    }

    void draw(Canvas canvas, boolean running, float left, float top, float cw, float ch) {
        boolean ready = running && (OverlayStyle.external() ? OverlayStyle.layer("subtitle", "").enabled() : enabled) && captions.length > 1;
        if (ready != bridgeReady) { nativeSetReady(ready); bridgeReady = ready; }
        if (classic) {
            String packed = preview ? "\u00ff" + LauncherLanguage.text(
                    "仿原版高清字幕\n保留游戏的断行与时机。", "Classic HD captions\nOriginal line breaks and timing.")
                    : ready ? nativeClassic() : null;
            if (packed != null && packed.length() > 1 && packed.charAt(0) != 0) {
                drawClassic(canvas, packed, left, top, cw, ch);
            }
            return;
        }
        long snapshot = ready ? nativeSnapshot() : 0;
        int index = (int)snapshot;
        boolean english=HdTextLanguage.isEnglish();
        String value = preview ? LauncherLanguage.text(PREVIEW,"Subtitle preview: position, text size, colour and panel opacity.\nThe second line wraps to the available width.")
                : index > 0 && index < captions.length
                ? OverlayTexts.selected(ids[index]) : null;
        if (snapshot != lastSnapshot) {
            if (snapshot != 0) { android.util.Log.i("touchHLE", "[DSsubtitle-view] serial=" + (snapshot >>> 32) + " index=" + index); }
            lastSnapshot = snapshot;
        }
        if (value == null || (!preview && !running)) { return; }
        String id=index>0&&index<ids.length?ids[index]:"";
        OverlayStyle.Layer style=OverlayStyle.layer("subtitle",id);
        if(!OverlayStyle.external())style=new OverlayStyle.Layer(style.sources[0],style.sources[1],style.sources[2],localOverrides);
        String mode=prefs.contains("long_mode")?longMode:style.string("longTextMode","three");
        String caption=preview?value:OverlayTexts.styled(id);
        presentation.draw(canvas,style,caption,font,left,top,cw,ch,context.getResources().getDisplayMetrics().scaledDensity,
                mode,preview?(12_000L<<32):nativeTiming(snapshot),snapshot,preview);
    }

    // Match the game's rows exactly. Fit the whole block, never re-wrap or
    // run an independent timer. Alpha comes from the same native draw.
    private void drawClassic(Canvas canvas, String packed, float left, float top, float cw, float ch) {
        if (cw <= 0 || ch <= 0) return;
        if (!packed.equals(lastClassic)) {
            lastClassic = packed;
            nativeRows = packed.substring(1).split("\n", -1);
        }
        OverlayStyle.Layer style = OverlayStyle.layer("subtitle", "");
        if (!OverlayStyle.external()) {
            style = new OverlayStyle.Layer(style.sources[0], style.sources[1], style.sources[2], localOverrides);
        }
        float unit = ch / 320f;
        float widthPx = Math.min(cw, cw * style.number("width", 86, 10, 96) / 100f);
        float pad = Math.min(widthPx * .1f, style.number("padding", 5, 0, 20) * unit);
        float spacing = style.number("lineHeight", 1.12f, 1, 2);
        float sizePx = style.get("fontSizeSp") instanceof Number
                ? style.number("fontSizeSp", 22, 14, 44) * context.getResources().getDisplayMetrics().scaledDensity
                : style.number("fontSize", 11.5f, 3, 36) * unit * RoleFonts.heightToEm(font);
        text.setTextSize(sizePx);
        float widest = 1;
        for (String row : nativeRows) widest = Math.max(widest, text.measureText(row));
        float maxHeight = Math.max(1, ch * style.number("maxHeight", 32, 10, 80) / 100f - 2 * pad);
        float fit = Math.min((widthPx - 2 * pad) / widest,
                maxHeight / Math.max(1, (text.descent() - text.ascent()) * spacing * nativeRows.length));
        text.setTextSize(Math.max(1, sizePx * Math.min(1, fit)));
        float stride = (text.descent() - text.ascent()) * spacing;
        float box = 2 * pad + stride * nativeRows.length;
        float x0 = left + Math.max(0, Math.min(cw - widthPx,
                cw * style.number("x", 50, 0, 100) / 100f - widthPx / 2));
        float y0 = top + Math.max(0, Math.min(ch - box, ch * style.number("y", 93, 0, 100) / 100f - box));
        int alpha = Math.min(255, (int) packed.charAt(0));
        panel.setColor(style.color("background", "#000000"));
        panel.setAlpha(Math.round(alpha * style.number("opacity", .45f, 0, 1)));
        float radius = unit * style.number("radius", 2, 0, 20);
        canvas.drawRoundRect(x0, y0, x0 + widthPx, y0 + box, radius, radius, panel);
        text.setColor(style.color("color", "#ffffff"));
        text.setAlpha(alpha);
        text.setTextAlign(Paint.Align.CENTER);
        float baseline = y0 + pad - text.ascent();
        for (String row : nativeRows) {
            canvas.drawText(row, x0 + widthPx / 2, baseline, text);
            baseline += stride;
        }
    }

    AlertDialog settings(Runnable closed) {
        preview = true;
        owner.invalidate();
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(24, 8, 24, 8);
        TextView note = new TextView(context);
        note.setText(LauncherLanguage.text("对白使用当前校订稿。设置实时预览并自动保存。长句可选大字分段或整段三行，按原对白片段时长显示。","Captions follow the selected game language. Changes preview live and save automatically. Long lines can use paged text or a three-line block, timed to the original dialogue."));
        if (classic) note.setText(LauncherLanguage.text(
                "仿原版字幕跟随游戏原有的断行、换段和淡入淡出。长句自动缩小以保持行数。",
                "Classic HD uses the original line breaks, timing and fades. Long lines shrink to fit."));
        controls.addView(note);
        CheckBox toggle = new CheckBox(context);
        toggle.setText(LauncherLanguage.text("启用高清字幕接管（关闭后恢复原字幕）","Enable HD captions (turn off to restore original captions)")); toggle.setChecked(enabled);
        toggle.setOnCheckedChangeListener((button, checked) -> { prefs.edit().putBoolean("enabled", checked).apply(); reload(); });
        controls.addView(toggle);
        if (!classic) {
        TextView modeLabel=new TextView(context);modeLabel.setText(LauncherLanguage.text("长句显示方式","Long-line display"));controls.addView(modeLabel);
        android.widget.Spinner modePicker=new android.widget.Spinner(context);
        android.widget.ArrayAdapter<String> modes=new android.widget.ArrayAdapter<>(context,android.R.layout.simple_spinner_item,new String[]{LauncherLanguage.text("大字分段","Paged large text"),LauncherLanguage.text("整段三行","Three-line block")});
        modes.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);modePicker.setAdapter(modes);modePicker.setSelection("three".equals(longMode)?1:0);
        modePicker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id){
                String mode=position==1?"three":"paged";
                if(!mode.equals(longMode)){prefs.edit().putString("long_mode",mode).apply();reload();}
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });controls.addView(modePicker);
        }
        TextView sizeLabel=new TextView(context);controls.addView(sizeLabel);
        float reference=prefs.getFloat("size_reference",OverlayStyle.layer("subtitle","").number("fontSize",11.5f,3,36));
        sizeLabel.setText(prefs.contains("size")?LauncherLanguage.text("保留原字号：","Keeping original size: ")+size+LauncherLanguage.text(" sp；调整后使用 PC 参考字号"," sp; changes use the PC reference size"):LauncherLanguage.text("字号（与 PC 共用参考值）：","Text size (shared PC reference): ")+reference);
        SeekBar sizeSlider=new SeekBar(context);sizeSlider.setMax(66);sizeSlider.setProgress(Math.round((reference-3f)*2));
        sizeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean user){if(!user)return;float value=3f+progress*.5f;
                sizeLabel.setText(LauncherLanguage.text("字号（与 PC 共用参考值）：","Text size (shared PC reference): ")+value);prefs.edit().remove("size").putFloat("size_reference",value).apply();reload();}
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });controls.addView(sizeSlider);
        slider(controls, LauncherLanguage.text("文字区域宽度","Caption width"), "width", 50, 96, width, "%");
        slider(controls, LauncherLanguage.text("左右偏移","Horizontal offset"), "x", -12, 12, x, "%");
        slider(controls, LauncherLanguage.text("距画面底部","Bottom margin"), "bottom", 2, 30, bottom, "%");
        slider(controls, LauncherLanguage.text("黑色底板不透明度","Black panel opacity"), "opacity", 0, 100, opacity, "%");
        EditText hex = new EditText(context);
        hex.setSingleLine(true); hex.setHint(LauncherLanguage.text("文字颜色 #RRGGBB","Text colour #RRGGBB"));
        hex.setText(String.format(java.util.Locale.ROOT, "#%06X", color & 0xffffff));
        hex.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (s.toString().matches("#[0-9a-fA-F]{6}")) {
                    prefs.edit().putInt("color", Color.parseColor(s.toString())).apply(); reload();
                }
            }
            public void afterTextChanged(android.text.Editable s) {}
        });
        controls.addView(hex);
        controls.setFocusableInTouchMode(true);controls.requestFocus();
        ScrollView scroll = new ScrollView(context); scroll.addView(controls);
        // Keep the lower screen visible so the actual game view shows the preview.
        Runnable finish = () -> { preview = false; owner.invalidate(); closed.run(); };
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(LauncherLanguage.text("字幕显示 · 实时预览","Subtitle display \u00b7 live preview"))
                .setView(scroll).setPositiveButton(LauncherLanguage.text("完成","Done"), (d, w) -> finish.run())
                .setNegativeButton(LauncherLanguage.text("恢复默认","Restore defaults"), (d, w) -> { prefs.edit().clear().apply(); reload(); finish.run(); })
                .setOnCancelListener(d -> finish.run()).create();
        dialog.setOnShowListener(d -> {
            scroll.scrollTo(0,0);
            android.view.Window window = dialog.getWindow();
            if (window != null) {
                window.setGravity(android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
                window.setLayout((int)(owner.getWidth() * .62f), (int)(owner.getHeight() * .58f));
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            }
        });
        return dialog;
    }

    private void slider(LinearLayout parent, String title, String key, int min, int max, int value, String unit) {
        TextView label = new TextView(context); label.setText(title + (LauncherLanguage.english()?": ":"：") + value + unit); parent.addView(label);
        SeekBar slider = new SeekBar(context); slider.setMax(max - min); slider.setProgress(value - min);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                int selected = min + progress; label.setText(title + (LauncherLanguage.english()?": ":"：") + selected + unit);
                prefs.edit().putInt(key, selected).apply(); reload();
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        parent.addView(slider);
    }
}
