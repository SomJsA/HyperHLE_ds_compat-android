package org.touchhle.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.view.View;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared settings editor for the three module unlock booleans. */
final class SaveSettingsDialog {
    static String damageLabel() {
        return LauncherLanguage.text("伤害模块 · 对尸变体伤害 +25%",
                "Damage Module · +25% damage to Necromorphs");
    }
    static String armorLabel() {
        return LauncherLanguage.text("护甲模块 · 受到的伤害 −25%",
                "Armor Module · −25% damage taken");
    }
    static String creditLabel() {
        return LauncherLanguage.text("信用点模块 · 拾取的信用点 +25%",
                "Credit Module · +25% credits per pickup");
    }
    static String moduleHelp() {
        return LauncherLanguage.text(
                "三个档位共用，备份并保存后重新读档生效。关闭会移除对应加成和背甲上的模块，已拾取的信用点保留。只修改本地存档，不会发起购买。",
                "All three slots share these settings. Back up and save, then reload a slot. Switching off a module removes its bonus and RIG attachment. Credits already collected are kept. Editing is local and makes no purchase.");
    }
    static String moduleStatus(boolean complete) {
        return complete ? LauncherLanguage.text("共享设置已就绪。", "Shared settings are ready.")
                : LauncherLanguage.text("更改开关并保存时会补齐缺少的模块。", "Saving a switch change adds any missing module fields.");
    }

    static void show(Activity activity) {
        LauncherLanguage.initialize(activity);
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * activity.getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad, pad, pad);
        panel.setBackgroundColor(Color.rgb(12, 21, 30));
        TextView status = label(activity, LauncherLanguage.text("读取共享 settings.sb。保存前自动备份整个 Documents。"), panel);
        CheckBox attack = toggle(activity, damageLabel(), panel);
        CheckBox defense = toggle(activity, armorLabel(), panel);
        CheckBox loot = toggle(activity, creditLabel(), panel);
        label(activity, moduleHelp(), panel);
        ScrollView scroll = new ScrollView(activity); scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(LauncherLanguage.text("内购模块"))
                .setView(scroll).setNegativeButton(LauncherLanguage.text("关闭"), null)
                .setPositiveButton(LauncherLanguage.text("备份并保存"), null).create();
        ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "save-settings"));
        dialog.setOnDismissListener(ignored -> worker.shutdown());
        dialog.setOnShowListener(ignored -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE); save.setEnabled(false);
            setEnabled(attack, defense, loot, false);
            worker.execute(() -> {
                try {
                    SaveSettingsEditor.Snapshot value = SaveArchiveImporter.readSettings(activity);
                    activity.runOnUiThread(() -> {
                        attack.setChecked(value.attack); defense.setChecked(value.defense); loot.setChecked(value.loot);
                        status.setText(moduleStatus(value.complete));
                        save.setEnabled(true); setEnabled(attack, defense, loot, true);
                    });
                } catch (Exception error) {
                    activity.runOnUiThread(() -> status.setText(LauncherLanguage.text("无法读取共享设置：") + error.getMessage()));
                }
            });
            save.setOnClickListener(v -> {
                save.setEnabled(false); setEnabled(attack, defense, loot, false);
                status.setText(LauncherLanguage.text("正在备份并写入 settings.sb……"));
                boolean damage = attack.isChecked(), armor = defense.isChecked(), credits = loot.isChecked();
                worker.execute(() -> {
                    try {
                        java.io.File backup = SaveArchiveImporter.editSettings(activity, damage, armor, credits);
                        activity.runOnUiThread(() -> {
                            status.setText(LauncherLanguage.text("已保存内购模块状态。\n备份：") + backup.getName());
                            save.setEnabled(true); setEnabled(attack, defense, loot, true);
                        });
                    } catch (Exception error) {
                        activity.runOnUiThread(() -> {
                            status.setText(LauncherLanguage.text("未保存：") + error.getMessage());
                            save.setEnabled(true); setEnabled(attack, defense, loot, true);
                        });
                    }
                });
            });
        });
        dialog.show();
    }

    private static void setEnabled(CheckBox a, CheckBox b, CheckBox c, boolean value) {
        a.setEnabled(value); b.setEnabled(value); c.setEnabled(value);
    }
    private static CheckBox toggle(Activity activity, String text, LinearLayout parent) {
        CheckBox box = new CheckBox(activity); box.setText(text); box.setTextColor(Color.WHITE); parent.addView(box); return box;
    }
    private static TextView label(Activity activity, String text, LinearLayout parent) {
        TextView view = new TextView(activity); view.setText(text); view.setTextColor(Color.rgb(225,239,245)); view.setTextSize(14); view.setPadding(0, 10, 0, 6); parent.addView(view); return view;
    }
}
