/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package org.touchhle.android;

import android.view.InputDevice;
import android.view.MotionEvent;
import static android.view.MotionEvent.*;

/** Compile with GamepadTriggers and tools/tests/gamepad-stubs on a desktop JVM. */
public final class GamepadTriggersTest {
    private static int count;

    private static void check(GamepadTriggers pad, float lt, float rt) {
        count++;
        if (pad.left() != lt || pad.right() != rt) {
            throw new AssertionError(count + " expected " + lt + "/" + rt
                    + " got " + pad.left() + "/" + pad.right());
        }
    }

    public static void main(String[] args) {
        for (int mask = 0; mask < 16; mask++) {
            InputDevice device = new InputDevice();
            int[] codes = {AXIS_LTRIGGER, AXIS_RTRIGGER, AXIS_BRAKE, AXIS_GAS};
            for (int i = 0; i < codes.length; i++) {
                device.add(codes[i], (mask & (1 << i)) == 0 ? 0f : -1f, 1f);
            }
            GamepadTriggers pad = new GamepadTriggers(device);
            MotionEvent event = new MotionEvent();
            for (int i = -20; i <= 20; i++) {
                pad.sample(event.set(AXIS_X, i / 20f).set(AXIS_Y, -1f));
                check(pad, 0f, 0f);
            }
            pad.sample(event.set(AXIS_LTRIGGER, 1f));
            check(pad, 1f, 0f);
            pad.sample(event.set(AXIS_RTRIGGER, 1f));
            check(pad, 1f, 1f);
            pad.sample(event.set(AXIS_RTRIGGER, 0f));
            check(pad, 1f, 0f);
            pad.sample(event.set(AXIS_LTRIGGER, 0f));
            check(pad, 0f, 0f);
        }
        GamepadTriggers signed = new GamepadTriggers(new InputDevice()
                .add(AXIS_BRAKE, -1f, 1f).add(AXIS_GAS, 0f, 255f));
        MotionEvent e = new MotionEvent().set(AXIS_BRAKE, -1f);
        signed.sample(e);
        check(signed, 0f, 0f);
        signed.sample(e.set(AXIS_BRAKE, 0.5f).set(AXIS_GAS, 255f));
        check(signed, 0.75f, 1f);
        signed.sample(e.set(AXIS_BRAKE, -1f).set(AXIS_GAS, 0f));
        check(signed, 0f, 0f);
        signed.sample(e.set(AXIS_BRAKE, Float.NaN).set(AXIS_GAS, Float.POSITIVE_INFINITY));
        check(signed, 0f, 0f);

        GamepadTriggers keys = new GamepadTriggers(new InputDevice());
        keys.key(false, true);
        keys.sample(new MotionEvent().set(AXIS_X, -1f));
        check(keys, 1f, 0f);
        keys.key(true, true);
        keys.key(false, false);
        check(keys, 0f, 1f);
        keys.cancel();
        check(keys, 0f, 0f);

        GamepadTriggers mixed = new GamepadTriggers(new InputDevice().add(AXIS_LTRIGGER, 0, 1));
        mixed.key(false, true);
        mixed.sample(e.set(AXIS_LTRIGGER, 1));
        mixed.key(false, false);
        mixed.sample(e.set(AXIS_X, 1));
        check(mixed, 0f, 0f);
        mixed.sample(e.set(AXIS_LTRIGGER, 0));
        mixed.sample(e.set(AXIS_LTRIGGER, 1));
        check(mixed, 1f, 0f);
        mixed.key(false, true);
        mixed.sample(e.set(AXIS_LTRIGGER, 0));
        check(mixed, 0f, 0f);
        mixed.sample(e.set(AXIS_LTRIGGER, 1));
        mixed.cancel();
        mixed.sample(e);
        check(mixed, 0f, 0f);
        mixed.sample(e.set(AXIS_LTRIGGER, 0));
        mixed.sample(e.set(AXIS_LTRIGGER, 1));
        check(mixed, 1f, 0f);
        System.out.println("GamepadTriggersTest passed " + count + " checks");
    }
}
