/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.libsdl.app;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import org.touchhle.android.GamepadTriggers;

import static org.touchhle.android.GamepadTriggers.range;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Presents Android controller ranges in SDL's fixed order, for both system transports. */
public final class DeadSpaceControllerManager extends SDLControllerManager {
    private static final int LT = 4;
    private static final int RT = 5;
    private static final int FACE_BUTTONS = 0x0f;

    private DeadSpaceControllerManager() { }

    public static void install() {
        mJoystickHandler = new FixedAxes();
    }

    public static void releaseTriggers() {
        if (!(mJoystickHandler instanceof FixedAxes)) return;
        for (Pad pad : ((FixedAxes) mJoystickHandler).pads.values()) {
            pad.releaseAll();
        }
    }

    /**
     * Android can deliver a D-pad press as both a key and a hat-axis motion.
     * SDL turns both into the same controller button, which makes a single
     * press advance a menu twice. Consume the key when a hat is available and
     * synthesize a hat only for key-only devices.
     */
    public static boolean handleDpadKey(KeyEvent event) {
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN
                && key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT
                || !(mJoystickHandler instanceof FixedAxes)
                || !GamepadInputProxy.isGamepad(event)) return false;
        Pad pad = ((FixedAxes) mJoystickHandler).pads.get(event.getDeviceId());
        if (pad == null) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN && event.getAction() != KeyEvent.ACTION_UP) {
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() > 0) {
            return true;
        }
        pad.prime();
        if (pad.hasHat()) {
            // The corresponding motion packet is the single source of truth.
            return true;
        }
        pad.updateDpad(key, event.getAction() == KeyEvent.ACTION_DOWN);
        return true;
    }

    public static boolean handleTriggerKey(KeyEvent event) {
        int key = event.getKeyCode();
        if ((key != KeyEvent.KEYCODE_BUTTON_L2 && key != KeyEvent.KEYCODE_BUTTON_R2)
                || !(mJoystickHandler instanceof FixedAxes)) return false;
        Pad pad = ((FixedAxes) mJoystickHandler).pads.get(event.getDeviceId());
        if (pad == null) return false;
        int axis = key == KeyEvent.KEYCODE_BUTTON_L2 ? LT : RT;
        // Some Bluetooth pads advertise an analogue axis but only send keys.
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            pad.prime();
            pad.triggers.key(axis == RT, true);
            pad.emit(axis);
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            pad.triggers.key(axis == RT, false);
            pad.emit(axis);
        }
        return true;
    }

    private static final class FixedAxes extends SDLJoystickHandler_API19 {
        private final Map<Integer, Pad> pads = new ConcurrentHashMap<>();

        @Override public void pollInputDevices() {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (!isGamepad(device) || pads.containsKey(id)) continue;
                Pad pad = new Pad(device);
                int buttons = getButtonMask(device);
                if (device.supportsSource(InputDevice.SOURCE_GAMEPAD)) buttons |= FACE_BUTTONS;
                if (nativeAddJoystick(id, device.getName(), device.getDescriptor(),
                        device.getVendorId(), device.getProductId(), false, buttons,
                        // Reserve one hat even for key-only pads. Some Android
                        // drivers expose the D-pad only as KEYCODE_DPAD_* and
                        // the adapter synthesizes this same SDL hat below.
                        pad.axes.length, 1, 0) >= 0) {
                    pads.put(id, pad);
                }
            }
            for (int id : pads.keySet()) {
                if (!isGamepad(InputDevice.getDevice(id))) {
                    pads.remove(id);
                    nativeRemoveJoystick(id);
                }
            }
        }

        @Override public boolean handleMotionEvent(MotionEvent event) {
            Pad pad = pads.get(event.getDeviceId());
            if (pad == null || event.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
            pad.prime();
            for (int axis = 0; axis < LT; axis++) {
                InputDevice.MotionRange range = pad.axes[axis];
                if (range == null) continue;
                float unit = (event.getAxisValue(range.getAxis()) - range.getMin()) / range.getRange();
                onNativeJoy(pad.id, axis, Math.max(-1.0f, Math.min(1.0f, unit * 2.0f - 1.0f)));
            }
            pad.triggers.sample(event);
            pad.emit(LT);
            pad.emit(RT);
            if (pad.hasHat()) {
                int x = pad.hatX == null ? 0 : Math.round(event.getAxisValue(MotionEvent.AXIS_HAT_X));
                int y = pad.hatY == null ? 0 : Math.round(event.getAxisValue(MotionEvent.AXIS_HAT_Y));
                onNativeHat(pad.id, 0, x, y);
            }
            return true;
        }

        private static boolean isGamepad(InputDevice device) {
            return device != null && !device.isVirtual()
                    && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                        || device.supportsSource(InputDevice.SOURCE_JOYSTICK));
        }
    }

    private static final class Pad {
        private final int id;
        private final InputDevice.MotionRange[] axes;
        private final InputDevice.MotionRange hatX;
        private final InputDevice.MotionRange hatY;
        private boolean primed;
        private final GamepadTriggers triggers;
        private int dpadX;
        private int dpadY;

        private void emit(int axis) {
            float level = axis == LT ? triggers.left() : triggers.right();
            onNativeJoy(id, axis, level * 2f - 1f);
        }

        Pad(InputDevice device) {
            id = device.getId();
            InputDevice.MotionRange rightX = range(device, MotionEvent.AXIS_Z);
            InputDevice.MotionRange rightY = range(device, MotionEvent.AXIS_RZ);
            if (rightX == null || rightY == null) {
                rightX = range(device, MotionEvent.AXIS_RX);
                rightY = range(device, MotionEvent.AXIS_RY);
            }
            axes = new InputDevice.MotionRange[]{
                    range(device, MotionEvent.AXIS_X), range(device, MotionEvent.AXIS_Y),
                    rightX, rightY, null, null // slots 4 and 5 carry the merged triggers
            };
            triggers = new GamepadTriggers(device);
            hatX = range(device, MotionEvent.AXIS_HAT_X);
            hatY = range(device, MotionEvent.AXIS_HAT_Y);
        }

        boolean hasHat() {
            return hatX != null || hatY != null;
        }

        void updateDpad(int key, boolean down) {
            switch (key) {
                case KeyEvent.KEYCODE_DPAD_LEFT: dpadX = down ? -1 : (dpadX < 0 ? 0 : dpadX); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: dpadX = down ? 1 : (dpadX > 0 ? 0 : dpadX); break;
                case KeyEvent.KEYCODE_DPAD_UP: dpadY = down ? -1 : (dpadY < 0 ? 0 : dpadY); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: dpadY = down ? 1 : (dpadY > 0 ? 0 : dpadY); break;
                default: return;
            }
            onNativeHat(id, 0, dpadX, dpadY);
        }

        void releaseAll() {
            triggers.cancel();
            dpadX = 0;
            dpadY = 0;
            onNativeHat(id, 0, 0, 0);
            for (int axis = 0; axis < axes.length; axis++) {
                onNativeJoy(id, axis, axis < LT ? 0.0f : -1.0f);
            }
            // A focus transition can omit Android's key-up callback. Release
            // every SDL button so A/Start cannot remain latched after resume.
            int[] keys = {
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
                    KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
                    KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
                    KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
                    KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            };
            for (int key : keys) onNativePadUp(id, key);
            primed = false;
        }

        // SDL calibrates axes using the first sample. Establish the released
        // values before forwarding the first press or stick movement.
        void prime() {
            if (primed) return;
            for (int axis = 0; axis < axes.length; axis++) {
                onNativeJoy(id, axis, axis < LT ? 0.0f : -1.0f);
            }
            primed = true;
        }
    }

    /** Small adapter that keeps this manager independent of MainActivity's package. */
    private static final class GamepadInputProxy {
        static boolean isGamepad(KeyEvent event) {
            InputDevice device = event.getDevice();
            return device != null && !device.isVirtual()
                    && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                    || device.supportsSource(InputDevice.SOURCE_JOYSTICK));
        }
    }
}
