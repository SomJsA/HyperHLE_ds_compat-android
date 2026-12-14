/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

/**
 * R7 automatic full-frame geometry on the Java side.
 *
 * <p>This class is deliberately free of {@code android.*} imports and of any
 * state so it can be compiled and exercised by a plain {@code javac}/{@code java}
 * test (see {@code tools/tests/DisplayFrameGeometryTest.java}).
 *
 * <p>The authoritative policy lives in Rust ({@code src/ds_display_frame.rs});
 * the native presenter uses the measured SDL surface directly. Java only needs
 * the same two answers before the native thread starts: what guest frame to ask
 * for, and which rectangle host-drawn controls must stay inside. The formulas
 * here mirror the Rust ones exactly, and the test file pins the shared cases so
 * the two cannot drift apart silently.
 *
 * <p>Contract:
 *
 * <ul>
 *   <li>The only input is the real drawable in physical pixels, landscape
 *       ordered. No device name, model string or aspect bucket is consulted.
 *   <li>The guest keeps {@link #BASE_SHORT_SIDE_POINTS} logical points on the
 *       display's short side; the long side grows with the real aspect. That is
 *       what makes the 3D projection "keep the vertical field of view and add
 *       world to the sides" on wide displays without touching guest code, and
 *       keeps every menu/HUD element at its original physical size.
 *   <li>Safe-area insets never shrink the rendered image. They only describe the
 *       region where host-drawn controls are placed, so a sensor cutout is never
 *       turned into an application-drawn black bar.
 * </ul>
 */
final class DisplayFrameGeometry {
    /** Logical points across the short side of the original 3:2 panel. */
    static final int BASE_SHORT_SIDE_POINTS = 320;
    /** Original Dead Space 1.3.34 displayed aspect: 480x320 landscape. */
    static final float BASE_ASPECT = 1.5f;
    /** Upper bound for a derived logical extent (8:1); beyond that the reported
     *  display extent is treated as bogus and the original frame is kept. */
    static final int MAX_LONG_SIDE_POINTS = BASE_SHORT_SIDE_POINTS * 8;

    private DisplayFrameGeometry() {}

    /** The native movement tutorial occupies the top fifth of the frame.
     * Keep a readout that overlaps its column below that band. Use the
     * parent coordinates of the view, including the actual cutout margins.
     * Returning a translation avoids feeding layout changes back into SDL. */
    static int fpsTranslation(int width, int height, int left, int top, int panelHeight,
                              int insetBottom) {
        if (width <= 0 || height <= 0 || panelHeight <= 0 || left >= width * .84f) {
            return 0;
        }
        int belowTutorial = Math.round(height * .22f);
        int lastTop = height - Math.max(0, insetBottom) - panelHeight;
        return Math.max(0, Math.min(belowTutorial, lastTop) - top);
    }

    // The menu's header starts near 26/320 and its first interactive row
    // near 72/320. A tap on the stats panel must not mask either one.
    static int menuPanelTop(int height, int insetTop, int panelHeight, int preferredGap) {
        int safe = Math.max(0, insetTop);
        int room = Math.max(0, height * 25 / 320 - safe - panelHeight);
        return safe + Math.min(Math.max(0, preferredGap), room);
    }

    /** Landscape order of a drawable, whatever orientation it was reported in. */
    static int[] landscape(int width, int height) {
        return new int[]{Math.max(width, height), Math.min(width, height)};
    }

    /**
     * Guest frame in portrait logical points, as {@code UIScreen.bounds}
     * reports it, for a drawable of {@code drawableWidth} x
     * {@code drawableHeight} physical pixels.
     *
     * @return {@code {shortSide, longSide}} portrait ordered, or {@code null}
     *     when the drawable is degenerate and the original 3:2 frame must be
     *     kept.
     */
    static int[] guestPoints(int drawableWidth, int drawableHeight) {
        if (drawableWidth <= 0 || drawableHeight <= 0) {
            return null;
        }
        int[] landscape = landscape(drawableWidth, drawableHeight);
        float aspect = (float) landscape[0] / (float) landscape[1];
        if (!Float.isFinite(aspect) || aspect <= 0f) {
            return null;
        }
        long longSide = Math.round((double) BASE_SHORT_SIDE_POINTS * aspect);
        if (longSide < BASE_SHORT_SIDE_POINTS) {
            longSide = BASE_SHORT_SIDE_POINTS;
        }
        if (longSide > MAX_LONG_SIDE_POINTS) {
            longSide = MAX_LONG_SIDE_POINTS;
        }
        return new int[]{BASE_SHORT_SIDE_POINTS, (int) longSide};
    }

    /** True when the drawable is narrower than the original 3:2 panel, i.e. the
     *  case that needs the guest camera field of view widened so the sides are
     *  not cropped. Wide displays need no guest patch at all. */
    static boolean isNarrow(int drawableWidth, int drawableHeight) {
        if (drawableWidth <= 0 || drawableHeight <= 0) {
            return false;
        }
        int[] landscape = landscape(drawableWidth, drawableHeight);
        return (float) landscape[0] / (float) landscape[1] < BASE_ASPECT - 0.0005f;
    }

    /**
     * Internal render extent in physical pixels for a guest frame and render
     * scale, as {@code {width, height}} landscape ordered.
     */
    static int[] internalPixels(int[] guestPoints, int scale) {
        if (guestPoints == null || guestPoints.length != 2 || scale <= 0) {
            return new int[]{0, 0};
        }
        return new int[]{guestPoints[1] * scale, guestPoints[0] * scale};
    }

    /**
     * Clamp insets so the remaining safe rectangle keeps at least one pixel.
     *
     * <p>A display that reports an obviously bogus inset (larger than the
     * drawable, e.g. during a rotation hand-off) must never collapse the control
     * region to nothing, and must never be turned into a black bar.
     *
     * @return {@code {left, top, right, bottom}}
     */
    static int[] clampInsets(int width, int height, int left, int top, int right, int bottom) {
        if (width <= 0 || height <= 0) {
            return new int[]{0, 0, 0, 0};
        }
        int horizontalBudget = Math.max(0, width - 1);
        int verticalBudget = Math.max(0, height - 1);
        int clampedLeft = Math.min(Math.max(0, left), horizontalBudget);
        int clampedRight = Math.min(Math.max(0, right), Math.max(0, horizontalBudget - clampedLeft));
        if (clampedLeft + clampedRight >= width) {
            clampedLeft = horizontalBudget;
            clampedRight = 0;
        }
        int clampedTop = Math.min(Math.max(0, top), verticalBudget);
        int clampedBottom = Math.min(Math.max(0, bottom), Math.max(0, verticalBudget - clampedTop));
        if (clampedTop + clampedBottom >= height) {
            clampedTop = verticalBudget;
            clampedBottom = 0;
        }
        return new int[]{clampedLeft, clampedTop, clampedRight, clampedBottom};
    }

    /**
     * Rectangle that host-drawn controls must stay inside, as
     * {@code {x, y, width, height}}. The rendered background is not limited to
     * it.
     */
    static int[] safeRect(int width, int height, int left, int top, int right, int bottom) {
        int[] insets = clampInsets(width, height, left, top, right, bottom);
        int safeWidth = Math.max(1, width - insets[0] - insets[2]);
        int safeHeight = Math.max(1, height - insets[1] - insets[3]);
        return new int[]{insets[0], insets[1], safeWidth, safeHeight};
    }

    /**
     * Anchor the text canvas to the game, independently of which side the
     * cutout is on. Original uses the actual centered 3:2 viewport; cutouts
     * in its black bars need no second inset. User text offsets apply later.
     */
    static float[] overlayRect(int width, int height, int left, int top, int right, int bottom,
                               boolean fullFrame, boolean stretch) {
        int w = Math.max(width, 1), h = Math.max(height, 1);
        int[] safe = safeRect(w, h, left, top, right, bottom);
        float viewWidth = fullFrame || stretch ? w : Math.min(w, h * BASE_ASPECT);
        float viewHeight = fullFrame || stretch ? h : Math.min(h, w / BASE_ASPECT);
        float margin = Math.max((w - viewWidth) * .5f, Math.max(safe[0], w - safe[0] - safe[2]));
        float y = Math.max((h - viewHeight) * .5f, safe[1]);
        float endY = Math.min((h + viewHeight) * .5f, safe[1] + safe[3]);
        if (w - 2f * margin < 1f || endY - y < 1f) {
            // A malformed inset can even exclude the display centre.
            return new float[]{safe[0], safe[1], safe[2], safe[3]};
        }
        return new float[]{margin, y, w - 2f * margin, endY - y};
    }

    /**
     * Parse the compact {@code left,top,right,bottom} inset hand-off (physical
     * pixels). Returns {@code null} for malformed input so the caller keeps the
     * unobstructed drawable instead of guessing.
     */
    static int[] parseInsets(String spec) {
        if (spec == null) {
            return null;
        }
        String[] parts = spec.trim().split(",", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] values = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) {
                return null;
            }
            try {
                values[i] = Integer.parseInt(part);
            } catch (NumberFormatException error) {
                return null;
            }
            if (values[i] < 0) {
                return null;
            }
        }
        return values;
    }

    /** Format the inset hand-off consumed by {@code ds_full_frame::prepare}. */
    static String formatInsets(int left, int top, int right, int bottom) {
        return left + "," + top + "," + right + "," + bottom;
    }

    /** Format the {@code WxH} drawable hand-off (landscape, physical pixels). */
    static String formatDrawable(int drawableWidth, int drawableHeight) {
        int[] landscape = landscape(drawableWidth, drawableHeight);
        return landscape[0] + "x" + landscape[1];
    }
}
