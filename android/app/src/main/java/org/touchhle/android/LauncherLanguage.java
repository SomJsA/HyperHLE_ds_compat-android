package org.touchhle.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONObject;

/** Bilingual launcher. The resolved UI fallback must not erase other game languages. */
final class LauncherLanguage {
    static final String KEY = "ui_language_mode";
    static final String LEGACY_KEY = "ui_language";
    private static boolean english;
    private static JSONObject translations = new JSONObject();
    static Locale deviceLocale() {
        // The app may have only English/Chinese resources. Do not use the
        // best resource match as a substitute for the primary system locale.
        Configuration config = Resources.getSystem().getConfiguration();
        if (Build.VERSION.SDK_INT >= 24 && !config.getLocales().isEmpty())
            return config.getLocales().get(0);
        return config.locale;
    }

    static AndroidLanguage override(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
        return AndroidLanguage.uiChoice(prefs.getAll().get(KEY));
    }

    static AndroidLanguage choice(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
        // R7 persisted even the first automatic UI choice. Keep the old UI
        // until changed, but never treat it as an explicit game override.
        return AndroidLanguage.uiChoice(prefs.getAll().get(prefs.contains(KEY) ? KEY : LEGACY_KEY));
    }

    static void initialize(Context context) {
        english = AndroidLanguage.launcher(choice(context), deviceLocale()) == AndroidLanguage.EN;
        try (InputStream in = context.getResources().openRawResource(R.raw.launcher_en)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192]; int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            translations = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception error) { throw new IllegalStateException("Launcher translations unavailable", error); }
    }
    static boolean gameEnglish(String uiLanguage, String textLanguage) {
        return !"zh".equals(uiLanguage) || !AndroidLanguage.ZH.code.equals(textLanguage);
    }
    static void forGame(String uiLanguage, String textLanguage) {
        english=gameEnglish(uiLanguage==null?(english?"en":"zh"):uiLanguage,textLanguage);
    }
    static boolean english() { return english; }
    static void set(Context context, AndroidLanguage choice) {
        context.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE)
                .edit().remove(LEGACY_KEY).putString(KEY, choice.code).apply();
        english = AndroidLanguage.launcher(choice, deviceLocale()) == AndroidLanguage.EN;
    }
    static String text(String source) {
        return english ? translations.optString(source, source) : source;
    }
    static String text(String chinese,String englishText) { return english ? englishText : chinese; }
}
