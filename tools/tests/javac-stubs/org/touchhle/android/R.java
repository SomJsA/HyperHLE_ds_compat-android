/*
 * Synthetic stand-ins for the two generated types Android Gradle Plugin would
 * produce (`R` from aapt2 and `BuildConfig` from the build type). They exist only
 * so `javac` can type-check the real Java sources in a tree that has no Android
 * SDK/gradle build available; they are compiled from `target/javac-stubs`, never
 * from `android/app/src`.
 */
package org.touchhle.android;

public final class R {
    public static final class drawable {
        public static final int icon = 0x7f010001;
    }

    public static final class raw {
        public static final int launcher_en = 0x7f020001;
    }

    private R() {}
}
