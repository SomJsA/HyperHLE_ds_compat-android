/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
package android.view;

import java.util.ArrayList;
import java.util.List;

/** Only for GamepadTriggersTest. */
public final class InputDevice {
    public static final int SOURCE_CLASS_JOYSTICK = 16;
    public static final int SOURCE_JOYSTICK = 0x01000010;
    private final List<MotionRange> ranges = new ArrayList<>();

    public InputDevice add(int axis, float min, float max) {
        ranges.add(new MotionRange(axis, min, max));
        return this;
    }

    public MotionRange getMotionRange(int axis, int source) {
        for (MotionRange r : ranges) {
            if (r.axis == axis && r.getSource() == source) return r;
        }
        return null;
    }

    public List<MotionRange> getMotionRanges() { return ranges; }

    public static final class MotionRange {
        private final int axis;
        private final float min, max;

        MotionRange(int axis, float min, float max) {
            this.axis = axis;
            this.min = min;
            this.max = max;
        }

        public int getSource() { return SOURCE_JOYSTICK; }
        public int getAxis() { return axis; }
        public float getRange() { return max - min; }
        public float getMin() { return min; }
        public float getMax() { return max; }
    }
}
