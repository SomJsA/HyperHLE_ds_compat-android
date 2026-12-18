/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package android.view;

public final class MotionEvent {
    public static final int AXIS_X = 0, AXIS_Y = 1, AXIS_LTRIGGER = 17, AXIS_RTRIGGER = 18,
            AXIS_GAS = 22, AXIS_BRAKE = 23;
    private final float[] values = new float[32];

    public MotionEvent set(int axis, float value) {
        values[axis] = value;
        return this;
    }

    public float getAxisValue(int axis) { return values[axis]; }
}
