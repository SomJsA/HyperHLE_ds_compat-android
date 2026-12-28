/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class OfflineIapView extends View implements Runnable {
    private static final RectF TAB = new RectF(321, 112, 467, 140);
    private static final RectF PANEL = new RectF(14, 147, 468, 276);
    private static final RectF BACK = new RectF(15, 278, 142, 312);
    private static final RectF APPLY = new RectF(314, 278, 453, 312);
    private static final int EDGE = 0xff74cad8;
    private static final int TEXT = 0xffdefaff;
    private static final int MUTED = 0xffa0bac8;
    private static final int DARK = 0xff10242f;
    private static final String[] MODIFIERS = {"+25%", "−25%", "+25%"};
    private static native long nativeState();
    private static native void nativeAction(int owner, int action);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF row = new RectF();
    private final JSONObject labels;
    private final JSONObject english;
    private long state;
    private int pressed = -1;
    private int pressedOwner;

    static boolean dismiss() {
        long current = nativeState();
        if ((current & 2) == 0) return false;
        nativeAction((int) (current >>> 32), 1);
        return true;
    }

    OfflineIapView(Context context) {
        super(context);
        JSONObject bank;
        try (InputStream input = getResources().openRawResource(R.raw.offline_iap_text);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] data = new byte[4096];
            for (int n; (n = input.read(data)) != -1;) output.write(data, 0, n);
            bank = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Invalid offline module text bank", e);
        }
        english = bank.optJSONObject("en");
        JSONObject preference = bank.optJSONObject(HdTextLanguage.selected());
        labels = preference == null ? english : preference;
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private String label(String key) { return labels.optString(key, english.optString(key)); }
    private String label(String key, int index) {
        JSONArray items = labels.optJSONArray(key);
        if (items == null) items = english.optJSONArray(key);
        return items.optString(index);
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(this);
        if (visibility == VISIBLE) post(this);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(this);
        super.onDetachedFromWindow();
    }

    @Override public void run() {
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
        long next = nativeState();
        if (next != state) {
            state = next;
            invalidate();
        }
        postDelayed(this, state == 0 ? 100 : 33);
    }

    private void frame(Canvas canvas, RectF rect, int fill, int outline) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(rect, 2, 2, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(outline);
        canvas.drawRoundRect(rect, 2, 2, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void text(Canvas canvas, String value, float x, float y, float size, float width, int color) {
        paint.setColor(color);
        paint.setTextSize(size);
        float measured = paint.measureText(value);
        if (measured > width) paint.setTextSize(size * width / measured);
        canvas.drawText(value, x, y, paint);
    }

    private void button(Canvas canvas, RectF bounds, String title, boolean focused) {
        frame(canvas, bounds, focused ? 0xff225565 : DARK, EDGE);
        text(canvas, title, bounds.left + 8, bounds.centerY() + 4, 12, bounds.width() - 16, TEXT);
    }

    private static final int HOME = 0, MODULES = 1, WARDROBE = 2;
    private static int page(long state) { return (int) ((state >>> 17) & 3); }

    // Mirror the shared station's tags. Hit rectangles are the painted cells,
    // including the split previous/next control, never the gap between rows.
    private void cell(Canvas canvas, float y, float height, boolean selected) {
        row.set(22, y, 460, y + height);
        frame(canvas, row, selected ? 0xff225565 : 0xff173340, selected ? EDGE : 0xff487084);
        if (selected) {
            paint.setColor(EDGE);
            canvas.drawRect(23, y + 1, 26, y + height - 1, paint);
        }
    }

    private void drawPanel(Canvas canvas, int flags) {
        int which = page(flags), focus = (flags >>> 8) & 3;
        int visual = ((flags >>> 13) & 3) + 1;
        int owned = ((flags >>> 15) & 3) + 1;
        boolean inherit = (flags & (1 << 19)) != 0;
        boolean available = (flags & 20) == 0;
        String title = which == HOME ? "tab" : which == MODULES ? "title" : "wardrobe";
        String status = (flags & 4) != 0 ? "reading" : (flags & 16) != 0 ? "error" :
                (flags & 8) != 0 ? "applied" : which == HOME ? "homeHint" :
                which == MODULES ? "ready" : owned == 1 ? "onlySuit" : "rigHint";
        if (available && which == WARDROBE && (flags & (1 << 22)) != 0) status = "unsaved";
        frame(canvas, PANEL, DARK, EDGE);
        text(canvas, label(title), 22, 165, 13, 172, TEXT);
        text(canvas, label(status), 206, 165, 11, 252, available ? MUTED : 0xffffc895);
        if (which == HOME) {
            for (int index = 0; index < 2; index++) {
                float y = 173 + index * 49;
                cell(canvas, y, 44, available && focus == index);
                text(canvas, label(index == 0 ? "title" : "wardrobe"), 35, y + 27, 14, 133, TEXT);
                text(canvas, label(index == 0 ? "modulesHint" : "suitsHint"), 178, y + 26, 11, 244, MUTED);
                text(canvas, "›", 436, y + 28, 20, 14, EDGE);
            }
        } else if (available && which == MODULES) {
            for (int i = 0; i < MODIFIERS.length; i++) {
                float y = 173 + i * 33;
                cell(canvas, y, 29, focus == i);
                boolean enabled = (flags & (32 << i)) != 0;
                text(canvas, label("modules", i), 31, y + 18, 11, 130, TEXT);
                text(canvas, label("effects", i), 168, y + 18, 10, 153, MUTED);
                text(canvas, MODIFIERS[i], 336, y + 18, 11, 45, TEXT);
                text(canvas, label("switches", enabled ? 1 : 0), 389, y + 18, 11, 63, enabled ? EDGE : MUTED);
            }
        } else if (available && which == WARDROBE && (flags & 2048) != 0) {
            cell(canvas, 173, 44, focus == 0);
            text(canvas, label("appearance"), 35, 200, 13, 140, TEXT);
            text(canvas, "‹", 188, 201, 20, 14, EDGE);
            text(canvas, visual + " / " + owned, 223, 201, 16, 53, TEXT);
            text(canvas, "›", 291, 201, 20, 14, EDGE);
            text(canvas, label("defense") + "  " + (inherit ? owned : visual), 317, 200, 12, 136, EDGE);
            cell(canvas, 222, 44, focus == 1);
            text(canvas, label("inherit"), 35, 249, 13, 148, TEXT);
            text(canvas, label(inherit ? "usingBest" : "usingWorn"), 190, 248, 11, 194, MUTED);
            text(canvas, label("switches", inherit ? 1 : 0), 391, 249, 13, 60, inherit ? EDGE : TEXT);
        }
        button(canvas, BACK, label("back"), false);
        int profile = (flags >>> 20) & 3;
        if (which == WARDROBE && profile != 0) {
            text(canvas, label("profile") + "  " + profile, 173, 299, 12, 117, TEXT);
        }
        button(canvas, APPLY, label(which == HOME ? "open" : "apply"),
                available && which != HOME && focus == (which == MODULES ? 3 : 2));
    }

    @Override protected void onDraw(Canvas canvas) {
        if (state == 0 || getWidth() == 0 || getHeight() == 0) return;
        int flags = (int) state;
        boolean open = (flags & 2) != 0;
        canvas.save();
        canvas.scale(getWidth() / 480f, getHeight() / 320f);
        button(canvas, TAB, label("tab"), open || (flags & 1024) != 0);
        if (open) drawPanel(canvas, flags);
        canvas.restore();
    }

    private int hit(long current, float x, float y) {
        if (current == 0) return -1;
        if ((current & 2) == 0) return TAB.contains(x, y) ? 0 : -1;
        if (BACK.contains(x, y)) return 1;
        if ((current & 20) != 0) return -2;
        int which = page(current);
        if (APPLY.contains(x, y)) return which == HOME ? 8 : 5;
        if (x < 22 || x >= 460) return -2;
        if (which == MODULES) {
            if (y >= 173 && y < 272 && (y - 173) % 33 < 29) return 2 + (int) ((y - 173) / 33);
        } else if (which == HOME || (current & 2048) != 0) {
            if (y >= 173 && y < 217) return which == HOME ? 13 : x < 248 ? 11 : 12;
            if (y >= 222 && y < 266) return which == HOME ? 14 : 15;
        }
        return -2;  // While open, never forward touches to the game underneath.
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (getWidth() == 0 || getHeight() == 0) return false;
        long current = nativeState();
        float x = event.getX() * 480f / getWidth(), y = event.getY() * 320f / getHeight();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = hit(current, x, y);
                pressedOwner = (int) (current >>> 32);
                return pressed != -1;
            case MotionEvent.ACTION_UP:
                if (pressed >= 0 && pressed == hit(current, x, y)) nativeAction(pressedOwner, pressed);
                pressed = -1;
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                return true;
            default:
                return pressed != -1;
        }
    }
}
