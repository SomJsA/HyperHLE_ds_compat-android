/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.touchhle.android;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.InputDevice;

/** UI-thread only. Never use the device-wide vibrator as a controller fallback. */
final class ControllerVibration implements InputManager.InputDeviceListener {
    private InputManager input;
    private int id = -1;
    private String descriptor;
    private Vibrator motor;
    private boolean playing;

    // Stop foreground polling as soon as a pad is detached, even when the
    // player is idle. Android can reuse a numeric ID after a reconnect.
    void resume(Context context) {
        if (input != null) return;
        try {
            InputManager candidate = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
            if (candidate == null) return;
            candidate.registerInputDeviceListener(this, null);
            input = candidate;
        } catch (RuntimeException ignored) {
            // Some vendor services refuse registration. Still verify the
            // descriptor on every actual pulse.
        }
    }

    void suspend() {
        clear();
        if (input == null) return;
        try { input.unregisterInputDeviceListener(this); } catch (RuntimeException ignored) { }
        input = null;
    }

    @Override public void onInputDeviceRemoved(int deviceId) {
        if (deviceId == id) clear();
    }
    @Override public void onInputDeviceChanged(int deviceId) {
        if (deviceId == id) clear();
    }
    @Override public void onInputDeviceAdded(int deviceId) { }

    @SuppressWarnings("deprecation")
    private static Vibrator resolve(InputDevice pad) {
        if (Build.VERSION.SDK_INT >= 31) {
            return pad.getVibratorManager().getDefaultVibrator();
        }
        return pad.getVibrator();
    }

    // Called only for pad buttons and deliberate stick input. Cache failures
    // too so a controller with no motors doesn't generate binder traffic.
    boolean select(int deviceId) {
        if (deviceId < 0 || deviceId == id) return false;
        try {
            InputDevice pad = InputDevice.getDevice(deviceId);
            if (!GamepadInput.isGamepad(pad)) return false;
            clear();
            id = deviceId;
            descriptor = pad.getDescriptor();
            Vibrator candidate = resolve(pad);
            if (candidate != null && candidate.hasVibrator()) motor = candidate;
            return true;
        } catch (RuntimeException e) {
            stop();
            motor = null;
            return false;
        }
    }

    boolean ready() { return motor != null; }

    @SuppressWarnings("deprecation")
    void pulse(int ms) {
        if (motor == null || (ms != 45 && ms != 90)) return;
        try {
            InputDevice current = InputDevice.getDevice(id);
            if (!GamepadInput.isGamepad(current) || descriptor == null
                    || !descriptor.equals(current.getDescriptor())) {
                clear();
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                motor.vibrate(VibrationEffect.createOneShot(ms, ms == 45 ? 96 : 160));
            } else {
                motor.vibrate(ms);
            }
            playing = true;
        } catch (RuntimeException e) {
            // Revoked permission, detached controller or vendor backend error.
            stop();
            motor = null;
        }
    }

    private void stop() {
        if (playing && motor != null) {
            try { motor.cancel(); } catch (RuntimeException ignored) { }
        }
        playing = false;
    }

    void clear() {
        stop();
        id = -1;
        descriptor = null;
        motor = null;
    }
}
