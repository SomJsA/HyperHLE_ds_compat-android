/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.touchhle.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import static org.touchhle.android.LauncherLanguage.text;

/** The launcher owns the picker. Only an explicit second action opens the share sheet. */
final class DiagnosticExport {
    static final int REQUEST = 86;
    private boolean busy;
    private byte[] pending;

    void show(Activity activity) {
        if (busy) return;
        new AlertDialog.Builder(activity)
                .setTitle(text("导出游戏日志", "Export game log"))
                .setMessage(text(
                        "请在下次开始游戏前导出。TXT 包含最近一次游戏的部分运行和手柄事件、手机型号、系统版本、当前手柄设置和已连接手柄的扳机范围。请尽量保持手柄连接。\n\n不含存档、截图或系统日志。由你选择保存位置，分享前可以先查看文件。",
                        "Export before starting another game. The TXT includes selected events from the last game, phone model, Android version, saved controls and trigger ranges for connected gamepads. Keep your controller connected if possible.\n\nNo saves, screenshots or system logs. Choose where to save and review the file before sharing."))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(text("保存 TXT", "Save TXT"), (dialog, which) -> prepare(activity))
                .show();
    }

    private void prepare(Activity activity) {
        if (busy) return;
        busy = true;
        new Thread(() -> {
            try {
                byte[] data = report(activity);
                activity.runOnUiThread(() -> {
                    if (!active(activity)) return;
                    if (data == null) {
                        busy = false;
                        toast(activity, text("还没有游戏日志。请先进游戏，出现问题后回到这里导出。",
                                "No game log yet. Play first, then return here after the problem occurs."));
                        return;
                    }
                    pending = data;
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                            .putExtra(Intent.EXTRA_TITLE, "DeadSpace-Log-" + stamp + ".txt");
                    try {
                        activity.startActivityForResult(create, REQUEST);
                    } catch (ActivityNotFoundException | SecurityException error) {
                        busy = false;
                        pending = null;
                        toast(activity, text("无法打开文件选择器。", "Could not open the file picker."));
                    }
                });
            } catch (IOException | RuntimeException error) {
                failed(activity, text("无法读取游戏日志，请检查资料位置。", "Could not read the game log. Check the data location."));
            }
        }, "game-log-read").start();
    }

    void finish(Activity activity, int result, Intent data) {
        byte[] prepared = pending;
        pending = null;
        Uri target = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || target == null || !"content".equals(target.getScheme())) {
            busy = false;
            return;
        }
        busy = true;
        new Thread(() -> {
            try {
                // Android may recreate the activity while the document picker is open.
                byte[] bytes = prepared != null ? prepared : report(activity);
                if (bytes == null) throw new IOException("Log no longer available");
                try (OutputStream out = activity.getContentResolver().openOutputStream(target, "wt")) {
                    if (out == null) throw new IOException("Provider could not open document");
                    out.write(bytes);
                }
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (!active(activity)) return;
                    new AlertDialog.Builder(activity)
                            .setTitle(text("日志已保存", "Log saved"))
                            .setMessage(text("反馈时请附上这个 TXT，说明问题出现前的操作。若使用手柄，请注明型号和连接方式。",
                                    "Attach this TXT and describe what you did just before the issue. If you used a controller, include its model and connection type."))
                            .setNegativeButton(text("完成", "Done"), null)
                            .setPositiveButton(text("分享文件", "Share file"), (dialog, which) -> share(activity, target))
                            .show();
                });
            } catch (IOException | RuntimeException error) {
                failed(activity, text("保存失败，请换一个位置重试。", "Save failed. Try a different folder."));
            }
        }, "game-log-write").start();
    }

    private static void share(Activity activity, Uri target) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, target)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("DeadSpace log", target));
        try {
            activity.startActivity(Intent.createChooser(send, text("分享游戏日志", "Share game log")));
        } catch (ActivityNotFoundException | SecurityException error) {
            toast(activity, text("请从已保存的位置分享 TXT。", "Share the saved TXT from your file manager."));
        }
    }

    private void failed(Activity activity, String message) {
        activity.runOnUiThread(() -> {
            busy = false;
            if (active(activity)) toast(activity, message);
        });
    }

    private static boolean active(Activity a) { return !a.isFinishing() && !a.isDestroyed(); }
    private static void toast(Activity a, String message) { Toast.makeText(a, message, Toast.LENGTH_LONG).show(); }

    private static byte[] report(Activity activity) throws IOException {
        String log = DiagnosticLog.read(RuntimeStorage.dataBase(activity));
        if (log == null) return null;
        StringBuilder info = new StringBuilder("DeadSpaceMobile-Restored Android diagnostics v1\n");
        info.append("Exporter: ").append(BuildConfig.RELEASE_TAG).append(" b").append(BuildConfig.VERSION_CODE)
                .append(" variant=").append(BuildConfig.PACKAGE_VARIANT)
                .append(" bundledTextures=").append(BuildConfig.BUNDLED_TEXTURES)
                .append(" bundledGame=").append(BuildConfig.BUNDLED_GAME_RESOURCES).append('\n');
        info.append("Model: ").append(Build.MODEL.replaceAll("[\\r\\n]", " "))
                .append(" Android ").append(Build.VERSION.RELEASE).append(" API ").append(Build.VERSION.SDK_INT).append('\n');
        android.content.SharedPreferences prefs = activity.getSharedPreferences(LauncherActivity.PREFS, Activity.MODE_PRIVATE);
        int[] buttons = GamepadBindings.parse(prefs.getString(GamepadBindings.KEY, null));
        int[] sticks = GamepadBindings.options(prefs.getString(GamepadBindings.STICKS, null), buttons);
        info.append("Saved at export: LT=").append(sticks[0] == 0 ? "hold" : "toggle")
                .append(sticks[1] == 1 ? " RT=fire switch=" : " RT=secondary primary=")
                .append(GamepadBindings.BUTTONS[buttons[5]]).append(" sticks=").append(GamepadBindings.encode(sticks)).append('\n');
        int pads = 0;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (!GamepadInput.isGamepad(device)) continue;
            // Don't include user-assigned names, Bluetooth addresses or descriptors.
            info.append("Connected at export #").append(++pads).append(" VID=").append(device.getVendorId())
                    .append(" PID=").append(device.getProductId());
            appendRange(info, device, "LT", MotionEvent.AXIS_LTRIGGER);
            appendRange(info, device, "BRAKE", MotionEvent.AXIS_BRAKE);
            appendRange(info, device, "RT", MotionEvent.AXIS_RTRIGGER);
            appendRange(info, device, "GAS", MotionEvent.AXIS_GAS);
            info.append('\n');
            if (pads == 8) break;
        }
        if (pads == 0) info.append("No gamepad connected at export.\n");
        return info.append('\n').append(log).toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendRange(StringBuilder out, InputDevice device, String label, int axis) {
        InputDevice.MotionRange range = GamepadTriggers.range(device, axis);
        out.append(' ').append(label).append('=');
        if (range == null) out.append("absent");
        else out.append(range.getMin()).append("..").append(range.getMax());
    }
}
