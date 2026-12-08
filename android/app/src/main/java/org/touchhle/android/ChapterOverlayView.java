/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

import android.content.Context;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.text.StaticLayout;
import android.text.Layout;
import android.text.TextPaint;

/** Output-only chapter layer: never changes the SDL viewport or touch routing. */
final class ChapterOverlayView extends View {
    private final ChapterTypography typography;
    private static native long nativeSnapshot();
    private static native void nativeSetReady(boolean ready);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panel = new RectF();
    private final Typeface font;
    private final boolean stretch;
    /**
     * R7 automatic full-frame: the guest canvas fills the whole drawable, so the
     * overlay must use the whole view too. Only the reported safe-area insets
     * move the panels, never the image.
     */
    private final boolean fullframe;
    /** System-reported safe-area insets in physical pixels. */
    private int safeLeft, safeTop, safeRight, safeBottom;
    private boolean running;
    private boolean bridgeReady;
    private long lastSnapshot;
    private long phaseStarted;
    private ChapterOverlayGeometry geometry;
    private SubtitleOverlay subtitles;
    private ObjectiveOverlay objectives;
    private StaticLayout chapterChinese, chapterEnglish;
    private int cachedChapter;
    private final TextPaint chapterPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        geometry = width > 0 && height > 0 ? new ChapterOverlayGeometry(width, height, stretch) : null;
        cachedChapter = 0;
    }

    ChapterOverlayView(Context context, boolean stretch) {
        this(context, stretch, false);
    }

    ChapterOverlayView(Context context, boolean stretch, boolean fullframe) {
        super(context);
        this.stretch = stretch;
        this.fullframe = fullframe;
        try { typography=new ChapterTypography(context); } catch(Exception e) {throw new IllegalStateException("Chapter fonts unavailable",e);}
        // Failure throws before the view is attached/acknowledged; native drawing
        // remains enabled. Use a dedicated font, not the guest font substitution.
        font = RoleFonts.get(context).story;
        try { OverlayStyle.init(context); objectives = new ObjectiveOverlay(context, font); }
        catch (Exception error) { Log.e("touchHLE", "[DSobjective-view] initialization failed; native display retained", error); }
        setClickable(false);
        setLongClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setTypeface(font);
        paint.setTextAlign(Paint.Align.CENTER);
        chapterPaint.setTypeface(font);
        try {
            subtitles = new SubtitleOverlay(context, this, font);
        } catch (Exception error) {
            Log.e("touchHLE", "[DSsubtitle-view] map unavailable; retaining native subtitles", error);
        }
    }

    void setRunning(boolean value) {
        running = value;
        if (!value) {
            if (subtitles != null) { subtitles.stop(); }
            if (objectives != null) { objectives.stop(); }
            nativeSetReady(false);
            bridgeReady = false;
            lastSnapshot = 0;
        }
        invalidate();
    }

    /**
     * Update the safe area the panels must stay inside.
     *
     * <p>Insets are the system-reported obstruction in physical pixels (display
     * cutout, bars, hinge). They never move or shrink the rendered image - the
     * guest already covers the whole drawable - so a sensor cutout is not turned
     * into an application-drawn black bar.
     */
    void setSafeInsets(int left, int top, int right, int bottom) {
        // Store the reported values verbatim; clamping happens at draw time so
        // an inset handed over before the first layout (width 0) is not lost and
        // a bogus hand-off can never collapse the panels.
        int clampedLeft = Math.max(0, left);
        int clampedTop = Math.max(0, top);
        int clampedRight = Math.max(0, right);
        int clampedBottom = Math.max(0, bottom);
        if (clampedLeft == safeLeft && clampedTop == safeTop
                && clampedRight == safeRight && clampedBottom == safeBottom) {
            return;
        }
        safeLeft = clampedLeft;
        safeTop = clampedTop;
        safeRight = clampedRight;
        safeBottom = clampedBottom;
        invalidate();
    }

    /**
     * The rectangle the overlay text may use, as {@code {x, y, width, height}}.
     *
     * <p>In full-frame mode this is the whole safe area: the guest canvas has the
     * real display aspect, so clamping to 3:2 would place chapter titles and
     * subtitles in the wrong place. Without full-frame the original 3:2 (or
     * explicit stretch) composition is preserved exactly as before.
     */
    private float[] contentRect() {
        int[] insets = DisplayFrameGeometry.clampInsets(getWidth(), getHeight(),
                safeLeft, safeTop, safeRight, safeBottom);
        float left = insets[0], top = insets[1];
        float width = Math.max(1, getWidth() - insets[0] - insets[2]);
        float height = Math.max(1, getHeight() - insets[1] - insets[3]);
        if (fullframe) {
            return new float[]{left, top, width, height};
        }
        float contentWidth = width, contentHeight = height;
        if (!stretch) {
            if (contentWidth / contentHeight > 1.5f) { contentWidth = contentHeight * 1.5f; }
            else { contentHeight = contentWidth / 1.5f; }
        }
        return new float[]{left + (width - contentWidth) / 2f, top + (height - contentHeight) / 2f,
                contentWidth, contentHeight};
    }

    @Override protected void onDetachedFromWindow() {
        setRunning(false);
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() == 0 || getHeight() == 0) { return; }
        OverlayStyle.poll();
        float[] rect = contentRect();
        float cw = rect[2], ch = rect[3];
        if (subtitles != null) {
            subtitles.draw(canvas, running, rect[0], rect[1], cw, ch);
        }
        if (objectives != null) { objectives.draw(canvas, running, rect[0], rect[1], cw, ch); }
        if (!running) { return; }
        boolean chapterEnabled=OverlayStyle.layer("chapter", "").enabled();
        if (bridgeReady != chapterEnabled) {
            nativeSetReady(chapterEnabled);
            bridgeReady = chapterEnabled;
            Log.i("touchHLE", "[DSchapter-view] ready; Canvas font loaded; touch passthrough");
        }
        long snapshot = nativeSnapshot();
        if (snapshot != lastSnapshot) {
            if (snapshot != 0 && (lastSnapshot == 0 || (snapshot >>> 32) != (lastSnapshot >>> 32))) {
                typography.beginPlayback();
            }
            phaseStarted = SystemClock.uptimeMillis();
            lastSnapshot = snapshot;
            if (snapshot != 0) {
                Log.i("touchHLE", "[DSchapter-view] serial=" + (snapshot >>> 32)
                        + " chapter=" + (snapshot & 255) + " phase=" + ((snapshot >>> 8) & 255));
            }
        }
        int chapter = (int)(snapshot & 255);
        int phase = (int)((snapshot >>> 8) & 255);
        if ((snapshot & (1L << 16)) != 0 && chapter >= 1 && chapter <= 12) {
            // State transitions are driven by the guest. These presentation-only
            // fades use the researched 400/500 ms windows; native timing is intact.
            long elapsed = SystemClock.uptimeMillis() - phaseStarted;
            float opacity = phase == 1 ? Math.min(1f, elapsed / 400f)
                    : phase == 3 ? Math.max(0f, 1f - elapsed / 500f) : 1f;
            drawChapter(canvas, chapter, opacity);
        }
        // Native text state needs a poll, not a 120 Hz fullscreen View redraw.
        // 30 Hz still resolves the 50/80 ms projection and signal phases.
        postInvalidateDelayed(33);
    }

    private void drawChapter(Canvas canvas, int chapter, float opacity) {
        String id=String.format(java.util.Locale.ROOT,"CHAPTER_%02d_GAME_TITLE",chapter);
        float[] rect = contentRect();
        typography.draw(canvas,chapter,opacity,rect[0],rect[1],rect[2],rect[3]);
    }

    AlertDialog subtitleSettings(Runnable closed) {
        if (subtitles == null) { return null; }
        return subtitles.settings(closed);
    }

}
