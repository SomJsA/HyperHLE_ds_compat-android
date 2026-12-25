/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.touchhle.android;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An explicit subset of our own runtime log. Never walk the data or save directories. */
final class DiagnosticLog {
    private static final int HEAD = 128 * 1024, TAIL = 2 * 1024 * 1024;
    private static final int MAX_LINE = 640;
    private static final Pattern MODULE = Pattern.compile("^touchHLE(?:::[a-zA-Z0-9_]+)*: ");
    private static final Pattern VERSION = Pattern.compile("touchHLE [a-zA-Z0-9.+_-]{1,64}(?: XInput Ultra)?");
    private static final Pattern PRINTABLE = Pattern.compile("[ -~]+");
    private static final Pattern TAG = Pattern.compile(
            "^\\[(DSandroidPad|DSpad|DSaim|DSjump|DSrender|DSmsaa|DSgl|DSviewport|DSwindow|DSpresent|DSstall|DSskin"
                    + "|DSAndroidIap|DSAndroidBench|DSandroidMenu|DSe)\\] ");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?i)[\\\\/@]|(?:token|bearer|secret|password|cookie|authorization|serial|android_id|account|ssid|email)\\b|(?:[0-9a-f]{2}:){5}[0-9a-f]{2}");
    private static final Pattern CRASH = Pattern.compile("^touchHLE native crash: (SIG[A-Z]+|unknown signal)$");
    private static final Pattern PANIC = Pattern.compile("(?:Panic|panicked) at (?:.*?[/\\\\])?([a-zA-Z0-9_.-]+\\.rs:\\d+(?::\\d+)?)");

    private final ArrayDeque<String> input = new ArrayDeque<>(), runtime = new ArrayDeque<>();
    private final ArrayDeque<String> interaction = new ArrayDeque<>();
    private final StringBuilder startup = new StringBuilder();
    private int discarded;
    private String fault;

    private DiagnosticLog() { }

    static File source(File base) throws IOException {
        File file = new File(base.getCanonicalFile(), "touchHLE_log.txt");
        if (!file.equals(file.getCanonicalFile())) throw new IOException("Unexpected log link");
        return file;
    }

    static String read(File base) throws IOException {
        File file = source(base);
        if (!file.isFile()) return null;
        DiagnosticLog report = new DiagnosticLog();
        long size;
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            size = in.length();
            if (size == 0) return null;
            if (size > HEAD + TAIL) {
                report.readPart(in, 0, HEAD, false);
                report.readPart(in, size - TAIL, TAIL, true);
            } else {
                report.readPart(in, 0, (int) size, true);
            }
        }
        StringBuilder out = new StringBuilder("Runtime log (selected events)\n");
        out.append("Modified (epoch ms): ").append(file.lastModified()).append('\n');
        out.append("Source bytes: ").append(size).append('\n');
        if (size > HEAD + TAIL) out.append("Middle omitted. Read first 128 KiB and last 2 MiB.\n");
        if (report.discarded > 0) out.append("Older events omitted: ").append(report.discarded).append('\n');
        if (report.fault != null) out.append("Last detected fault: ").append(report.fault).append('\n');
        out.append(report.startup);
        append(out, "Gamepad", report.input);
        if (!report.interaction.isEmpty()) append(out, "Interaction", report.interaction);
        append(out, "Runtime", report.runtime);
        return out.toString();
    }

    private void readPart(RandomAccessFile in, long start, int count, boolean last) throws IOException {
        // Never read a giant line into memory or copy a fragment as an event.
        boolean partial = false;
        if (start != 0) {
            in.seek(start - 1);
            partial = in.read() != '\n';
        }
        byte[] block = new byte[8192], line = new byte[MAX_LINE];
        int used = 0;
        while (count > 0) {
            int n = in.read(block, 0, Math.min(count, block.length));
            if (n < 0) break;
            count -= n;
            for (int i = 0; i < n; i++) {
                byte b = block[i];
                if (b == '\n') {
                    if (!partial && used > 0) accept(new String(line, 0, used, StandardCharsets.UTF_8));
                    used = 0;
                    partial = false;
                } else if (used >= MAX_LINE) {
                    partial = true;
                } else if (!partial && b != '\r') {
                    line[used++] = b;
                }
            }
        }
        if (last && !partial && used != 0) accept(new String(line, 0, used, StandardCharsets.UTF_8));
    }

    private void accept(String line) {
        if (line.isEmpty()) return;
        String message = line.startsWith("touchHLE:") ? MODULE.matcher(line).replaceFirst("") : line;
        if (message.startsWith("New controller connected: ")) {
            keep(input, "Controller connected", 512);
        } else if (message.startsWith("Warning: Controller disconnected: ")) {
            keep(input, "Controller disconnected", 512);
        } else if (message.startsWith("touchHLE ") && VERSION.matcher(message).matches()) {
            if (startup.length() == 0) startup.append(message).append('\n');
        } else if (message.startsWith("[")) {
            Matcher tag = TAG.matcher(message);
            if (!tag.find() || !PRINTABLE.matcher(message).matches()) return;
            // These two fixed action labels contain a slash but no file path.
            if (PRIVATE.matcher(message).find()
                    && !message.equals("[DSpad] A -> interact/QTE")
                    && !message.equals("[DSpad] LB -> melee/stomp by HUD selection")) return;
            String type = tag.group(1);
            if (type.equals("DSandroidPad") || type.equals("DSpad") || type.equals("DSaim")
                    || type.equals("DSjump")) {
                keep(input, message, 512);
            } else if (type.equals("DSAndroidIap") || type.equals("DSAndroidBench") || type.equals("DSandroidMenu")
                    || message.startsWith("[DSe] interact via engine:")
                    || message.startsWith("[DSe] no live interact region")) {
                // Rendering traces must not displace the station or input routing evidence.
                keep(interaction, message, 96);
            } else if (type.equals("DSe")) {
                return;
            } else {
                if (type.equals("DSstall")) fault = message;
                if (startup.length() < 4096 && !type.equals("DSpresent") && !type.equals("DSskin")) {
                    startup.append(message).append('\n');
                } else keep(runtime, message, 96);
            }
        } else if (CRASH.matcher(message).matches()) {
            fault = message;
        } else if (message.startsWith("Panic at ") || message.startsWith("Panic: ") || message.contains("panicked at ")) {
            Matcher m = PANIC.matcher(message);
            fault = m.find() ? "panic at " + m.group(1) : "panic";
        }
    }

    private void keep(ArrayDeque<String> events, String message, int limit) {
        if (events.size() == limit) {
            events.removeFirst();
            discarded++;
        }
        events.addLast(message);
    }

    private static void append(StringBuilder out, String name, ArrayDeque<String> events) {
        out.append('\n').append(name).append(" events (oldest first)\n");
        if (events.isEmpty()) out.append("No matching events in the sampled log.\n");
        for (String event : events) out.append(event).append('\n');
    }
}
