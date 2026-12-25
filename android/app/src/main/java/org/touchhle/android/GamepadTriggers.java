/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.touchhle.android;

import android.view.InputDevice;
import android.view.MotionEvent;

/** Per-device trigger state shared by the SDL adapter and launcher input tester. */
public final class GamepadTriggers {
    private final Channel left;
    private final Channel right;

    public GamepadTriggers(InputDevice device) {
        left = new Channel(device, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE);
        right = new Channel(device, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS);
    }

    public void sample(MotionEvent event) {
        left.sample(event);
        right.sample(event);
    }

    public void key(boolean isRight, boolean down) {
        (isRight ? right : left).key(down);
    }

    public float left() { return left.level(); }
    public float right() { return right.level(); }

    public void cancel() {
        left.cancel();
        right.cancel();
    }

    public static InputDevice.MotionRange range(InputDevice device, int axis) {
        InputDevice.MotionRange exact = device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK);
        if (exact != null && exact.getRange() > 0f) return exact;
        for (InputDevice.MotionRange candidate : device.getMotionRanges()) {
            if (candidate.getAxis() == axis && candidate.getRange() > 0f
                    && (candidate.getSource() & InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
                return candidate;
            }
        }
        return null;
    }

    private static final class Axis {
        private final InputDevice.MotionRange range;
        private boolean seenNegativeRest;

        Axis(InputDevice device, int axis) {
            range = range(device, axis);
        }

        float read(MotionEvent event) {
            if (range == null) return 0f;
            float raw = event.getAxisValue(range.getAxis());
            if (Float.isNaN(raw) || Float.isInfinite(raw)) return 0f;
            float min = range.getMin(), max = range.getMax();
            // An untouched or absent axis reads zero even on some devices
            // advertising [-1, 1]. Mapping that to 50% crosses the game's
            // press threshold. Learn negative rest independently per alias.
            if (min < 0f && max > 0f && !seenNegativeRest) {
                if (raw <= min * 0.9f) seenNegativeRest = true;
                else min = 0f;
            }
            return Math.max(0f, Math.min(1f, (raw - min) / (max - min)));
        }
    }

    private static final class Channel {
        // Below the native 6000/32767 release threshold.
        private static final float RELEASE = 0.18f;
        private final Axis trigger, pedal;
        private boolean keyDown, waitNeutral;
        private float analogue;

        Channel(InputDevice device, int main, int alternate) {
            trigger = new Axis(device, main);
            pedal = new Axis(device, alternate);
        }

        void sample(MotionEvent event) {
            float next = Math.max(trigger.read(event), pedal.read(event));
            if (next < RELEASE) {
                // A stick-only packet must not release a digital-only pad.
                if (analogue >= RELEASE) keyDown = false;
                waitNeutral = false;
            }
            analogue = next;
        }

        void key(boolean down) {
            keyDown = down;
            waitNeutral = !down && analogue >= RELEASE;
        }

        void cancel() {
            keyDown = false;
            waitNeutral = analogue >= RELEASE;
        }

        float level() {
            return keyDown ? 1f : waitNeutral ? 0f : analogue;
        }
    }
}
