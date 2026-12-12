package org.touchhle.android;

import android.content.Context;
import java.util.Locale;

/** One resolved language for the original game and all HD text components. */
final class HdTextLanguage {
    static final String KEY = "hd_text_language";
    private static AndroidLanguage selected = AndroidLanguage.EN;
    private HdTextLanguage() { }

    private static AndroidLanguage choice(Context context) {
        return AndroidLanguage.preference(context.getSharedPreferences(LauncherActivity.PREFS,
                Context.MODE_PRIVATE).getAll().get(KEY));
    }
    private static AndroidLanguage resolve(Context context, AndroidLanguage choice) {
        return AndroidLanguage.game(choice, LauncherLanguage.override(context), LauncherLanguage.deviceLocale());
    }
    static void initialize(Context context) { selected = resolve(context, choice(context)); }
    static String get(Context context) { initialize(context); return selected.code; }
    static void set(Context context, String value) {
        AndroidLanguage choice = AndroidLanguage.preference(value);
        context.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, choice.code).apply();
        selected = resolve(context, choice);
    }
    // The separate process can have stale preferences. Use the launcher's
    // resolved snapshot without persisting it over AUTO.
    static void forLaunch(String value) {
        AndroidLanguage snapshot = AndroidLanguage.preference(value);
        if (snapshot != AndroidLanguage.AUTO)
            selected = AndroidLanguage.game(snapshot, AndroidLanguage.AUTO, null);
    }
    static String selected() { return selected.code; }
    static boolean isChinese() { return selected == AndroidLanguage.ZH; }
    static boolean isEnglish() { return selected == AndroidLanguage.EN; }
    static String nativeLocale() { return selected.bank; }
    static String preferredLanguages() { return selected.preferredLanguages; }
    static Locale lineLocale() { return new Locale(selected.code); }

    static int index(Context context) { return choice(context).ordinal(); }
    static String codeAt(int index) {
        AndroidLanguage[] all = AndroidLanguage.values();
        return index >= 0 && index < all.length ? all[index].code : AndroidLanguage.AUTO.code;
    }
    static String[] labels(Context context) {
        String[] labels = {"", LauncherLanguage.text("中文 - 贴吧汉化组"), "English - Original",
                "Français - Original", "Deutsch - Original", "Italiano - Original",
                "한국어 - Original", "Español - Original",
                LauncherLanguage.text("日本語 - 原包为占位文本，使用 English",
                        "日本語 - original placeholders, uses English")};
        AndroidLanguage automatic = resolve(context, AndroidLanguage.AUTO);
        labels[0] = LauncherLanguage.text("自动 · ", "Auto · ") + labels[automatic.ordinal()];
        return labels;
    }
}
