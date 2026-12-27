/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package org.touchhle.android;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;

/** Follow the last pad that sent real input. Do not open a second joystick
 * through HIDAPI or treat the phone accelerometer as a pad gyroscope. */
final class ControllerGyroscope implements InputManager.InputDeviceListener, SensorEventListener {
    private InputManager input;
    private SensorManager sensors;
    private Sensor gyro;
    private int selected = -1;

    void resume(Context context) {
        if (Build.VERSION.SDK_INT < 31 || input != null) return;
        try {
            InputManager service = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
            if (service == null) return;
            service.registerInputDeviceListener(this, null);
            input = service;
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("touchHLE", "[DSgyro] controller events unavailable", unavailable);
        }
    }

    void select(int id) {
        if (id < 0 || id == selected || input == null || Build.VERSION.SDK_INT < 31) return;
        clear();
        selected = id;
        try {
            InputDevice device = input.getInputDevice(id);
            if (device == null || device.isVirtual()
                    || !(device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                    || device.supportsSource(InputDevice.SOURCE_JOYSTICK))) return;
            SensorManager manager = Api31.manager(device);
            Sensor candidate = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            if (candidate != null && manager.registerListener(this, candidate, SensorManager.SENSOR_DELAY_GAME)) {
                sensors = manager;
                gyro = candidate;
            }
            Log.i("touchHLE", "[DSgyro] Android pad=" + id + " ready=" + (gyro != null));
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w("touchHLE", "[DSgyro] no input-device gyroscope", unavailable);
        }
    }

    @android.annotation.TargetApi(31)
    private static class Api31 {
        static SensorManager manager(InputDevice device) { return device.getSensorManager(); }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (gyro == null || event.sensor != gyro || event.values.length < 3) return;
        long age = SystemClock.elapsedRealtimeNanos() - event.timestamp;
        if (age < -5_000_000L || age > 100_000_000L) return;
        // Gyroscope axes belong to the pad, independent of handset rotation.
        MainActivity.nativePadAngularRate(event.values[0], event.values[1], true);
    }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    @Override public void onInputDeviceAdded(int id) {}
    @Override public void onInputDeviceChanged(int id) { if (id == selected) clear(); }
    @Override public void onInputDeviceRemoved(int id) { if (id == selected) clear(); }

    void clear() {
        selected = -1;
        gyro = null;
        if (sensors == null) return;
        try { sensors.unregisterListener(this); }
        catch (RuntimeException | LinkageError ignored) { }
        sensors = null;
        MainActivity.nativePadAngularRate(0, 0, false);
    }

    void suspend() {
        clear();
        if (input == null) return;
        try { input.unregisterInputDeviceListener(this); }
        catch (RuntimeException | LinkageError ignored) { }
        input = null;
    }
}
