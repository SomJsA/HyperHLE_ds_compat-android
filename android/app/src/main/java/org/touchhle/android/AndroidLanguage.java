/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/
 */
package org.touchhle.android;

import java.util.Locale;

/** Local preferences keep AUTO. Only a resolved language crosses into :game. */
enum AndroidLanguage {
    AUTO("auto", null, null),
    ZH("zh", "CHS_CN", "zh-Hans,zh"),
    EN("en", "ENG_US", "en-US,en"),
    FR("fr", "FRE_FR", "fr-FR,fr"),
    DE("de", "GER_DE", "de-DE,de"),
    IT("it", "ITA_IT", "it-IT,it"),
    KO("ko", "KOR_KR", "ko-KR,ko"),
    ES("es", "SPA_ES", "es-ES,es"),
    // 1.3.34 has placeholders for Japanese. Keep the existing picker choice.
    JA("ja", "ENG_US", "en-US,en");

    final String code;
    final String bank;
    final String preferredLanguages;

    AndroidLanguage(String code, String bank, String preferredLanguages) {
        this.code = code;
        this.bank = bank;
        this.preferredLanguages = preferredLanguages;
    }

    static AndroidLanguage preference(Object value) {
        for (AndroidLanguage language : values())
            if (language.code.equals(value)) return language;
        return AUTO;
    }

    static AndroidLanguage uiChoice(Object value) {
        AndroidLanguage language = preference(value);
        return language == ZH || language == EN ? language : AUTO;
    }

    static AndroidLanguage launcher(AndroidLanguage choice, Locale device) {
        if (choice == ZH || choice == EN) return choice;
        return device != null && "zh".equalsIgnoreCase(device.getLanguage()) ? ZH : EN;
    }

    static AndroidLanguage game(AndroidLanguage choice, AndroidLanguage ui, Locale device) {
        if (choice == AUTO) choice = uiChoice(ui.code);
        if (choice == AUTO && device != null) choice = preference(device.getLanguage());
        return choice == AUTO || choice == JA ? EN : choice;
    }
}
