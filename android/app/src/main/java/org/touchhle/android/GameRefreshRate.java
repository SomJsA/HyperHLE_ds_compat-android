/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package org.touchhle.android;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;

/** A foreground-only hint. The system chooses the rate; the guest clock is untouched. */
final class GameRefreshRate extends BroadcastReceiver implements SurfaceHolder.Callback {
    private static final String TAG = "touchHLE";
    private final Activity activity;
    private final SurfaceView view;
    private final int cap;
    private boolean active;
    private boolean registered;
    private float requested;

    GameRefreshRate(Activity activity, SurfaceView view, int cap) {
        this.activity = activity;
        this.view = view;
        this.cap = cap;
        view.getHolder().addCallback(this);
    }

    float requestedFps() {
        return requested;
    }

    void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (value && !registered) {
            try {
                activity.registerReceiver(this, new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED));
                registered = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "[DSrefresh] cannot observe power saver, retaining system default", e);
            }
        } else if (!value && registered) {
            try {
                activity.unregisterReceiver(this);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "[DSrefresh] power saver receiver already removed", e);
            } finally {
                registered = false;
            }
        }
        update(value);
    }

    @Override public void onReceive(Context context, Intent intent) { update(active); }
    @Override public void surfaceCreated(SurfaceHolder holder) { update(active); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { update(active); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        update(false);
        if (Build.VERSION.SDK_INT >= 30) requested = 0; // A new Surface needs its own hint.
    }

    void close() {
        setActive(false);
        view.getHolder().removeCallback(this);
    }

    @SuppressWarnings("deprecation")
    private void update(boolean visible) {
        try {
            Surface surface = view.getHolder().getSurface();
            Display display = view.getDisplay();
            PowerManager power = (PowerManager) activity.getSystemService(Context.POWER_SERVICE);
            boolean eligible = visible && registered && surface != null && surface.isValid()
                    && display != null && power != null && !power.isPowerSaveMode();
            float target = 0;
            if (eligible) {
                if (Build.VERSION.SDK_INT >= 30) {
                    target = Api30.target(display, cap);
                } else {
                    target = GameRefreshPolicy.target(cap, false, display.getSupportedRefreshRates());
                }
            }
            if (target == requested) return;
            float before = display != null ? display.getRefreshRate() : 0;
            if (Build.VERSION.SDK_INT >= 30) {
                if (surface == null || !surface.isValid()) return;
                surface.setFrameRate(target, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } else {
                WindowManager.LayoutParams params = activity.getWindow().getAttributes();
                if (params.preferredRefreshRate != requested) return;
                params.preferredRefreshRate = target;
                activity.getWindow().setAttributes(params);
            }
            requested = target;
            Log.i(TAG, "[DSrefresh] cap=" + cap + " before_hz=" + before + " requested_fps=" + target);
        } catch (RuntimeException e) {
            Log.w(TAG, "[DSrefresh] display hint unavailable", e);
        }
    }

    @android.annotation.TargetApi(30)
    private static final class Api30 {
        static float target(Display display, int cap) {
            Display.Mode active = display.getMode();
            Display.Mode[] modes = display.getSupportedModes();
            float[] rates = new float[modes.length];
            for (int i = 0; i < modes.length; i++) {
                Display.Mode mode = modes[i];
                if (mode.getPhysicalWidth() != active.getPhysicalWidth()
                        || mode.getPhysicalHeight() != active.getPhysicalHeight()) continue;
                rates[i] = mode.getRefreshRate();
            }
            return GameRefreshPolicy.target(cap, true, rates);
        }
    }
}
