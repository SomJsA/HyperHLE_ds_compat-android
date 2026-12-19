/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.touchhle.android;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** Standalone desktop JVM checks. Uses temporary synthetic logs only. */
public final class DiagnosticLogTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("ds-log-test").toFile();
        File file = new File(root, "touchHLE_log.txt");
        File unrelated = new File(root, "settings.sb");
        try {
            Files.write(unrelated.toPath(), "unrelated-private-data".getBytes(StandardCharsets.UTF_8));
            check(DiagnosticLog.read(root) == null, "missing log");
            Files.createFile(file.toPath());
            check(DiagnosticLog.read(root) == null, "empty log");
            // Retain the release label, never an arbitrary trailing name.
            String ultra = "touchHLE R8.5.3 XInput Ultra";
            Files.write(file.toPath(), (ultra + " PrivateOwner\r\n" + ultra + "\r\n").getBytes(StandardCharsets.UTF_8));
            String header = DiagnosticLog.read(root);
            check(header != null && header.contains(ultra) && !header.contains("PrivateOwner"), "XInput Ultra header");
            String source = "touchHLE R8.5.1\r\n"
                    + "touchHLE::window: New controller connected: PrivateOwner's pad\r\n"
                    + "touchHLE::window: [DSandroidPad] t_ms=101 edge=LT sdl=Some(16383) lt=true\r\n"
                    + "touchHLE::frameworks::opengles::ds_android_pad_bridge: [DSandroidPad] shot dispatched=true alt=0 ammo=Some(20)->Some(19)\n"
                    + "touchHLE::window: Warning: Controller disconnected: PrivateOwner's pad\n"
                    + "touchHLE::window: [DSviewport] drawable=1080x2376 guest_frame=960x2112\n"
                    + "[Android] arguments=[PrivateOwner]\n"
                    + "[DSskin] token=PrivateOwner\n"
                    + "[DSpad] 00:11:22:33:44:55\n"
                    + "[DSrender] file=/storage/emulated/0/PrivateOwner\n"
                    + "private chatter [DSandroidPad] PrivateOwner\n"
                    + "[DSandroidPad] content://example/PrivateOwner\n"
                    + "[DSandroidPad] PrivateOwner@example.org\n"
                    + "Panic at C:\\Users\\PrivateOwner\\src\\window.rs:17:22: private payload";
            byte[] original = source.getBytes(StandardCharsets.UTF_8);
            Files.write(file.toPath(), original);
            String report = DiagnosticLog.read(root);
            for (String expected : new String[]{"touchHLE R8.5.1","Controller connected", "edge=LT", "Some(16383)",
                    "shot dispatched=true", "Some(20)->Some(19)", "Controller disconnected", "drawable=1080x2376",
                    "panic at window.rs:17:22"}) {
                check(report.contains(expected), "missing " + expected);
            }
            for (String forbidden : new String[]{"PrivateOwner", "content://", "/storage/", "00:11:22:33:44:55",
                    "private payload", "unrelated-private-data", "settings.sb"}) {
                check(!report.contains(forbidden), "private field " + forbidden);
            }
            check(Arrays.equals(original, Files.readAllBytes(file.toPath())), "source changed");

            try (RandomAccessFile fileOut = new RandomAccessFile(file, "rw")) {
                fileOut.setLength(0);
                fileOut.writeBytes("[DSrender] actual=125\n");
                fileOut.seek(128 * 1024 + 2048);
                fileOut.writeBytes("\n[DSandroidPad] OMIT_MIDDLE\n");
                fileOut.seek(64 * 1024 * 1024);
                fileOut.writeBytes("\n[DSskin] active=true\n");
                for (int i=0;i<600;i++) fileOut.writeBytes("[DSandroidPad] edge=RT n=" + i + "\n");
                fileOut.writeBytes("[DSandroidPad] release=complete native_aim=Some(0)\n");
                fileOut.writeBytes("thread 'main' panicked at src/lib.rs:50:3: not for export\n");
            }
            report = DiagnosticLog.read(root);
            check(report.contains("actual=125") && report.contains("Middle omitted"), "bounded head");
            check(!report.contains("OMIT_MIDDLE") && report.contains("n=599\n") && !report.contains("n=0\n"), "bounded tail");
            check(report.contains("release=complete") && report.contains("Older events omitted: 89"), "input cap");
            check(report.contains("panic at lib.rs:50:3") && !report.contains("not for export"), "panic");
            check(report.length() < 400000, "unbounded export");
            System.out.println("PASS missing, empty, CRLF, event selection, privacy, panic, 64 MiB log, bounded output, no source writes");
        } finally {
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(unrelated.toPath());
            Files.deleteIfExists(root.toPath());
        }
    }
}
