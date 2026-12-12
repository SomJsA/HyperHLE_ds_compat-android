/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/
 */
package org.touchhle.android;

import java.util.Locale;
import static org.touchhle.android.AndroidLanguage.*;

/** Desktop JVM checks of the policy shared by launcher, native menus and HD text. */
public final class AndroidLanguageTest {
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    public static void main(String[] args) {
        Locale french = Locale.forLanguageTag("fr-CA");
        Locale chinese = Locale.forLanguageTag("zh-Hant-HK");
        equal(AUTO, preference(null));
        equal(AUTO, preference(false));
        equal(AUTO, preference("bogus"));
        equal(AUTO, uiChoice("fr"));
        equal(EN, launcher(AUTO, french));
        equal(ZH, launcher(AUTO, chinese));
        equal(EN, launcher(EN, chinese));
        equal(ZH, launcher(ZH, french));
        equal(EN, launcher(AUTO, null));
        equal(EN, game(AUTO, AUTO, null));
        equal(FR, game(AUTO, AUTO, french));
        equal(ZH, game(AUTO, AUTO, chinese));
        equal(FR, game(FR, ZH, chinese));
        equal(EN, game(EN, AUTO, chinese));
        equal(ZH, game(AUTO, ZH, french));
        equal(EN, game(AUTO, EN, chinese));
        equal(EN, game(JA, ZH, chinese));
        equal(EN, game(AUTO, AUTO, Locale.JAPAN));
        equal(EN, game(AUTO, AUTO, Locale.forLanguageTag("pt-BR")));
        String[][] supported = {
            {"zh", "CHS_CN", "zh-Hans,zh"}, {"en", "ENG_US", "en-US,en"},
            {"fr", "FRE_FR", "fr-FR,fr"}, {"de", "GER_DE", "de-DE,de"},
            {"it", "ITA_IT", "it-IT,it"}, {"ko", "KOR_KR", "ko-KR,ko"},
            {"es", "SPA_ES", "es-ES,es"}
        };
        for (String[] entry : supported) {
            AndroidLanguage explicit = game(preference(entry[0]), EN, chinese);
            equal(entry[0], explicit.code);
            equal(entry[1], explicit.bank);
            equal(entry[2], explicit.preferredLanguages);
            equal(explicit, game(AUTO, AUTO, new Locale(entry[0])));
        }
    }
}
