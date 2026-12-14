/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/
 */

/*
 * Standalone regression test for DisplayFrameGeometry, the Java half of the R7
 * automatic full-frame policy.
 *
 * It compiles the real production class (no android.* dependency) and pins the
 * same cases as the Rust policy tests in
 * tools/tests/DsDisplayFrameTest.rs, so the two halves cannot drift apart.
 *
 * Run from the repository root:
 *   javac -encoding UTF-8 -d target/java-display-frame-test \
 *       android/app/src/main/java/org/touchhle/android/DisplayFrameGeometry.java \
 *       tools/tests/DisplayFrameGeometryTest.java
 *   java -cp target/java-display-frame-test org.touchhle.android.DisplayFrameGeometryTest
 */

package org.touchhle.android;

public final class DisplayFrameGeometryTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void checkEquals(long expected, long actual, String message) {
        check(expected == actual, message + " (expected " + expected + ", got " + actual + ")");
    }

    private static void checkArray(int[] expected, int[] actual, String message) {
        check(actual != null && actual.length == expected.length,
                message + ": wrong arity " + java.util.Arrays.toString(actual));
        for (int i = 0; i < expected.length; i++) {
            check(expected[i] == actual[i], message + " index " + i
                    + " (expected " + java.util.Arrays.toString(expected)
                    + ", got " + java.util.Arrays.toString(actual) + ")");
        }
        checks++;
    }

    public static void main(String[] args) {
        guestFrame();
        narrowDetection();
        internalPixels();
        insets();
        handOffFormatting();
        fpsPanel();
        System.out.println("DisplayFrameGeometryTest: " + checks + " checks passed");
    }

    private static void fpsPanel() {
        checkEquals(8, DisplayFrameGeometry.menuPanelTop(1200, 0, 46, 8),
                "16:10 menu stats remain above Sound FX");
        checkEquals(1, DisplayFrameGeometry.menuPanelTop(320, 0, 24, 6),
                "original menu stops before header");
        checkEquals(36, DisplayFrameGeometry.menuPanelTop(720, 36, 32, 12),
                "menu respects the cutout");
        for (int height : new int[]{320, 375, 720, 900, 1080, 1200, 1600}) {
            int panel = height / 16;
            int top = DisplayFrameGeometry.menuPanelTop(height, 0, panel, 12);
            check(top >= 0 && top + panel <= height * 25 / 320, "menu header remains visible");
        }
        checkEquals(180, DisplayFrameGeometry.fpsTranslation(1920, 1200, 1392, 84, 160, 0),
                "tablet capture button clears the movement prompt");
        checkEquals(0, DisplayFrameGeometry.fpsTranslation(3200, 900, 2760, 24, 128, 0),
                "a wide screen keeps the corner clear");
        checkEquals(0, DisplayFrameGeometry.fpsTranslation(1280, 720, 900, 172, 80, 0),
                "a safe-area inset already clears the prompt");
        checkEquals(0, DisplayFrameGeometry.fpsTranslation(0, 0, 0, 0, 0, 0),
                "before first layout");
        for (int width : new int[]{320, 600, 750, 900, 1200, 1440, 1920, 2560, 3440}) {
            for (int height : new int[]{320, 375, 720, 900, 1200}) {
                int dy = DisplayFrameGeometry.fpsTranslation(width, height, width / 2, 14, 112, 34);
                check(14 + dy >= height / 5, "overlap clears tutorial");
                check(14 + dy + 112 <= height - 34, "bottom inset respected");
            }
        }
        checkEquals(16, DisplayFrameGeometry.fpsTranslation(640, 240, 320, 14, 180, 30),
                "clip to available height on a tiny surface");
    }

    private static void guestFrame() {
        // Exact original 3:2 panel (960x640 drawable) is unchanged: 320x480 points.
        checkArray(new int[]{320, 480}, DisplayFrameGeometry.guestPoints(960, 640), "3:2");
        // 20:9 phone, 16:9, 16:10, 4:3, square, Duo-class and iPad.
        checkArray(new int[]{320, 711}, DisplayFrameGeometry.guestPoints(2400, 1080), "20:9");
        checkArray(new int[]{320, 569}, DisplayFrameGeometry.guestPoints(1920, 1080), "16:9");
        checkArray(new int[]{320, 512}, DisplayFrameGeometry.guestPoints(2560, 1600), "16:10");
        checkArray(new int[]{320, 427}, DisplayFrameGeometry.guestPoints(2048, 1536), "4:3");
        checkArray(new int[]{320, 320}, DisplayFrameGeometry.guestPoints(1080, 1080), "square");
        checkArray(new int[]{320, 322}, DisplayFrameGeometry.guestPoints(1088, 1080), "near square");
        checkArray(new int[]{320, 466}, DisplayFrameGeometry.guestPoints(2034, 1398), "Duo");
        // Landscape and portrait pixel orders agree.
        checkArray(DisplayFrameGeometry.guestPoints(2400, 1080),
                DisplayFrameGeometry.guestPoints(1080, 2400), "portrait order");
        // Degenerate drawables keep the original frame.
        check(DisplayFrameGeometry.guestPoints(0, 1080) == null, "zero width");
        check(DisplayFrameGeometry.guestPoints(2400, 0) == null, "zero height");
        // Absurd extents are clamped instead of multiplied into the frame.
        checkArray(new int[]{320, DisplayFrameGeometry.MAX_LONG_SIDE_POINTS},
                DisplayFrameGeometry.guestPoints(64000, 720), "clamped");
        // The derived guest aspect tracks the drawable aspect within rounding.
        int[][] drawables = {{2400, 1080}, {2340, 1080}, {1920, 1080}, {2048, 1536},
                {2560, 1600}, {1088, 1080}, {2034, 1398}, {1024, 768}};
        for (int[] drawable : drawables) {
            int[] points = DisplayFrameGeometry.guestPoints(drawable[0], drawable[1]);
            float guestAspect = (float) points[1] / (float) points[0];
            int[] landscape = DisplayFrameGeometry.landscape(drawable[0], drawable[1]);
            float drawableAspect = (float) landscape[0] / (float) landscape[1];
            check(Math.abs(guestAspect - drawableAspect) <= 0.002f,
                    "aspect " + drawable[0] + "x" + drawable[1] + " guest " + guestAspect
                            + " drawable " + drawableAspect);
        }
    }

    private static void narrowDetection() {
        check(!DisplayFrameGeometry.isNarrow(960, 640), "3:2 is not narrow");
        check(!DisplayFrameGeometry.isNarrow(2400, 1080), "20:9 is not narrow");
        check(!DisplayFrameGeometry.isNarrow(1920, 1080), "16:9 is not narrow");
        check(DisplayFrameGeometry.isNarrow(2048, 1536), "4:3 is narrow");
        check(DisplayFrameGeometry.isNarrow(1088, 1080), "square is narrow");
        check(DisplayFrameGeometry.isNarrow(2034, 1398), "Duo is narrow");
        check(!DisplayFrameGeometry.isNarrow(0, 0), "degenerate is not narrow");
    }

    private static void internalPixels() {
        checkArray(new int[]{1920, 1280}, DisplayFrameGeometry.internalPixels(
                DisplayFrameGeometry.guestPoints(960, 640), 4), "3:2 at 4x");
        checkArray(new int[]{2844, 1280}, DisplayFrameGeometry.internalPixels(
                DisplayFrameGeometry.guestPoints(2400, 1080), 4), "20:9 at 4x");
        checkArray(new int[]{0, 0}, DisplayFrameGeometry.internalPixels(null, 4), "null frame");
        checkArray(new int[]{0, 0}, DisplayFrameGeometry.internalPixels(new int[]{320, 480}, 0),
                "zero scale");
    }

    private static void insets() {
        checkArray(new int[]{0, 0, 2400, 1080},
                DisplayFrameGeometry.safeRect(2400, 1080, 0, 0, 0, 0), "no obstruction");
        checkArray(new int[]{96, 0, 2304, 1080},
                DisplayFrameGeometry.safeRect(2400, 1080, 96, 0, 0, 0), "notch on the left");
        checkArray(new int[]{40, 0, 2320, 1056},
                DisplayFrameGeometry.safeRect(2400, 1080, 40, 0, 40, 24), "bars both sides");
        // A bogus hand-off must not collapse the control rect to nothing.
        checkArray(new int[]{2399, 1079, 1, 1},
                DisplayFrameGeometry.safeRect(2400, 1080, 5000, 5000, 5000, 5000), "bogus");
        checkArray(new int[]{2399, 1079, 0, 0}, new int[]{
                DisplayFrameGeometry.clampInsets(2400, 1080, 5000, 5000, 5000, 5000)[0],
                DisplayFrameGeometry.clampInsets(2400, 1080, 5000, 5000, 5000, 5000)[1],
                DisplayFrameGeometry.clampInsets(2400, 1080, 5000, 5000, 5000, 5000)[2],
                DisplayFrameGeometry.clampInsets(2400, 1080, 5000, 5000, 5000, 5000)[3],
        }, "clamped insets");
        checkArray(new int[]{0, 0, 0, 0},
                DisplayFrameGeometry.clampInsets(0, 0, 10, 10, 10, 10), "degenerate drawable");
        checkArray(new int[]{4, 0, 1, 1},
                DisplayFrameGeometry.safeRect(9, 1, 4, 0, 4, 0), "one pixel tall");
        for (int width : new int[]{960, 1080, 1620, 1920, 2376, 2557, 3440, 4321}) {
            for (int preset = 0; preset < 3; ++preset) {
                boolean full = preset == 0, stretch = preset == 2;
                float[] left = DisplayFrameGeometry.overlayRect(width, 1080, 111, 5, 9, 26, full, stretch);
                float[] right = DisplayFrameGeometry.overlayRect(width, 1080, 9, 5, 111, 26, full, stretch);
                check(java.util.Arrays.equals(left, right), "rotating cutout must not move captions");
                check(2f * left[0] + left[2] == width, "content keeps the game centre");
                check(left[0] >= 111 && left[1] >= 5 && left[1] + left[3] <= 1054, "safe bounds");
                if (preset == 1 && width >= 1920) {
                    check(left[2] == 1620f, "avoid applying the cutout twice inside a pillarbox");
                }
            }
        }
        float[] invalid = DisplayFrameGeometry.overlayRect(2400, 1080, 5000, 5000, 5000, 5000, true, false);
        check(invalid[2] == 1f && invalid[3] == 1f, "bogus insets still leave a pixel");

        // Parsing never guesses.
        checkArray(new int[]{34, 0, 0, 12},
                DisplayFrameGeometry.parseInsets("34,0,0,12"), "parse");
        checkArray(new int[]{1, 2, 3, 4},
                DisplayFrameGeometry.parseInsets(" 1 , 2 , 3 , 4 "), "parse padded");
        for (String bad : new String[]{"", "1,2,3", "1,2,3,4,5", "1,2,3,x", "-1,0,0,0", "1,2,3,"}) {
            check(DisplayFrameGeometry.parseInsets(bad) == null, "reject " + bad);
        }
        check(DisplayFrameGeometry.parseInsets(null) == null, "reject null");
    }

    private static void handOffFormatting() {
        check("2400x1080".equals(DisplayFrameGeometry.formatDrawable(1080, 2400)),
                "drawable hand-off is landscape ordered");
        check("96,0,0,24".equals(DisplayFrameGeometry.formatInsets(96, 0, 0, 24)),
                "inset hand-off");
        // Round trip through the parser the native side mirrors.
        int[] parsed = DisplayFrameGeometry.parseInsets(
                DisplayFrameGeometry.formatInsets(96, 0, 12, 24));
        checkArray(new int[]{96, 0, 12, 24}, parsed, "inset round trip");
    }
}
