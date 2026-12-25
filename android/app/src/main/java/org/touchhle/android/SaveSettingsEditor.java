package org.touchhle.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Editor for the shared Documents/var/settings.sb DLC plugin flags. */
final class SaveSettingsEditor {
    private static final String[] MODULES = {"attack", "defense", "loot"};
    private final byte[] raw;
    private final int dataStart, dataLength, dataHeader;
    private final List<String> strings;
    private final int[] entries;
    private final Map<String, Integer> fields = new HashMap<>();
    private final Map<String, Boolean> values = new HashMap<>();

    static final class Snapshot {
        final boolean attack, defense, loot, complete;
        final String missing;
        Snapshot(boolean attack, boolean defense, boolean loot, String missing) {
            this.attack = attack; this.defense = defense; this.loot = loot;
            this.complete = missing.isEmpty(); this.missing = missing;
        }
    }

    SaveSettingsEditor(File file) throws IOException {
        this(readBytes(file));
    }

    private SaveSettingsEditor(byte[] bytes) throws IOException {
        raw = bytes;
        if (raw.length < 8 || raw.length > 16 * 1024 * 1024 || u32(raw, 0) != 0x4e494253 ||
                u32(raw, 4) != 2) throw bad("Expected SBIN v2");
        Map<String, Integer> headers = new HashMap<>();
        for (int at = 8; at < raw.length;) {
            if (raw.length - at < 12) throw bad("Truncated section");
            String tag = new String(raw, at, 4, StandardCharsets.US_ASCII);
            int size = u32(raw, at + 4);
            if (size < 0 || size > raw.length - at - 12 || headers.put(tag, at) != null ||
                    hash(raw, at + 12, size) != u32(raw, at + 8)) throw bad("Invalid " + tag + " section");
            at = (at + 12 + size + 3) & ~3;
            if (at > raw.length) throw bad("Missing section padding");
        }
        if (!headers.keySet().containsAll(Arrays.asList("DATA", "OHDR", "STRS")))
            throw bad("Missing settings section");
        dataHeader = headers.get("DATA");
        dataStart = dataHeader + 12;
        dataLength = u32(raw, dataHeader + 4);
        int table = headers.get("OHDR"), length = u32(raw, table + 4);
        if (length < 4 || length % 4 != 0 || length / 4 > 65535) throw bad("Invalid object table");
        entries = new int[length / 4];
        for (int i = 0; i < entries.length; i++) entries[i] = u32(raw, table + 12 + i * 4);
        int strs = headers.get("STRS"), end = strs + 12 + u32(raw, strs + 4);
        int at = strs + 12;
        if (end - at < 4) throw bad("Missing string count");
        int count = u32(raw, at);
        if (count < 0 || count > 65535) throw bad("Invalid string count");
        at += 4;
        strings = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (end - at < 4) throw bad("Truncated string");
            int size = u32(raw, at);
            at += 4;
            if (size < 0 || size > end - at) throw bad("Invalid string size");
            strings.add(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw, at, size)).toString());
            at += size;
        }
        if (at != end) throw bad("Extra string data");
        scanDlc();
    }

    static Snapshot read(File base) throws IOException {
        return new SaveSettingsEditor(settings(base)).snapshot();
    }

    static File save(File base, boolean attack, boolean defense, boolean loot) throws IOException {
        File file = settings(base);
        SaveSettingsEditor original = new SaveSettingsEditor(file);
        byte[] now = readBytes(file);
        if (!Arrays.equals(now, original.raw)) throw bad("settings.sb 在读取后发生变化，请重新读取");
        byte[] edited = original.edit(attack, defense, loot);
        SaveSettingsEditor check = new SaveSettingsEditor(edited);
        Snapshot result = check.snapshot();
        if (!result.complete || result.attack != attack || result.defense != defense || result.loot != loot)
            throw bad("内购模块写入验证失败");
        File backup = SaveArchiveCore.backupDocuments(base);
        File temporary = new File(file.getPath() + "." + UUID.randomUUID() + ".tmp");
        File previous = new File(file.getPath() + "." + UUID.randomUUID() + ".bak");
        write(temporary, edited);
        if (!file.renameTo(previous)) { temporary.delete(); throw bad("无法保留原 settings.sb"); }
        if (!temporary.renameTo(file)) {
            previous.renameTo(file);
            throw bad("无法发布新的 settings.sb；原文件已恢复");
        }
        previous.delete();
        return backup;
    }

    private static File settings(File base) throws IOException {
        File file = new File(SaveArchiveCore.documents(base), "var/settings.sb");
        if (!file.isFile()) throw bad("找不到 Documents/var/settings.sb");
        return file;
    }

    Snapshot snapshot() {
        StringBuilder missing = new StringBuilder();
        for (String name : MODULES) if (!fields.containsKey(name)) {
            if (missing.length() > 0) missing.append("、");
            missing.append(name);
        }
        return new Snapshot(bool("attack"), bool("defense"), bool("loot"), missing.toString());
    }

    private boolean bool(String name) {
        Boolean value = values.get(name);
        return value != null && value;
    }

    private final Map<String, Integer> children = new HashMap<>();
    private int parent = -1;

    private byte[] edit(boolean attack, boolean defense, boolean loot) throws IOException {
        SaveSettingsEditor ready = this;
        if (fields.size() != MODULES.length) {
            Writer writer = new Writer();
            int group = parent < 0 ? writer.newChild(0, "dlc_modules") : parent;
            for (String name : MODULES) {
                if (fields.containsKey(name)) continue;
                Integer child = children.get(name);
                int id = child == null ? writer.newChild(group, name) : child;
                writer.extend(id, "unlocked", null);
            }
            ready = new SaveSettingsEditor(writer.finish());
            if (!ready.snapshot().complete) throw bad("Incomplete module structure");
        }
        byte[] edited = ready.raw.clone();
        boolean[] states = {attack, defense, loot};
        for (int i = 0; i < MODULES.length; i++) edited[ready.fields.get(MODULES[i])] = (byte)(states[i] ? 1 : 0);
        put32(edited, ready.dataHeader + 8, hash(edited, ready.dataStart, ready.dataLength));
        return edited;
    }

    private static final class Field {
        final int type, offset;
        Field(int type, int offset) { this.type = type; this.offset = offset; }
    }

    // The dictionary offsets are relative to DATA. Validate both the recorded
    // extent and the next object's boundary before trusting a field offset.
    private Map<String, Field> dictionary(int index) throws IOException {
        int entry = entries[index];
        if ((entry & 7) != 1) throw bad("Expected a settings dictionary");
        int start = dataStart + (entry >>> 3);
        int count = u16(raw, start), end = start + u16(raw, start + 2);
        Integer next = boundaries.higher(start);
        if (end < start + 4 || next == null || end > next) throw bad("Invalid dictionary size");
        Map<String, Field> result = new HashMap<>();
        int cursor = start + 4;
        for (int i = 0; i < count; ++i) {
            if (cursor + 8 > end) throw bad("Truncated settings field");
            int key = u16(raw, cursor), type = u16(raw, cursor + 2);
            int offset = start + u32(raw, cursor + 4);
            if (key < 1 || key > strings.size()) throw bad("Invalid field name");
            int width;
            switch (type) {
                case 9: case 13: width = 2; break;
                case 5: case 6: case 10: case 15: width = 4; break;
                default: throw bad("Unsupported settings field");
            }
            if (offset < cursor + 8 || offset > cursor + 10 ||
                    offset + (type == 9 ? 1 : width) > end) throw bad("Invalid field offset");
            if (result.put(strings.get(key - 1), new Field(type, offset)) != null)
                throw bad("Duplicate settings field");
            cursor = offset + width;
        }
        return result;
    }

    private int reference(Field field) throws IOException {
        if (field == null) return -1;
        if (field.type != 15) throw bad("Module is not an object");
        int id = u32(raw, field.offset);
        if (id <= 0 || id >= entries.length) throw bad("Invalid module reference");
        return id;
    }

    private final TreeSet<Integer> boundaries = new TreeSet<>();

    private void scanDlc() throws IOException {
        boundaries.add(dataStart + dataLength);
        for (int entry : entries) {
            int start = entry >>> 3;
            if (((entry & 7) != 1 && (entry & 7) != 2) || start > dataLength - 4 ||
                    !boundaries.add(dataStart + start)) throw bad("Invalid settings object offset");
        }
        parent = reference(dictionary(0).get("dlc_modules"));
        if (parent < 0) return;
        Map<String, Field> modules = dictionary(parent);
        for (String name : MODULES) {
            int child = reference(modules.get(name));
            if (child < 0) continue;
            children.put(name, child);
            Field flag = dictionary(child).get("unlocked");
            if (flag == null) continue;
            if (flag.type != 9 || (raw[flag.offset] & 255) > 1) throw bad("Invalid module switch");
            fields.put(name, flag.offset);
            values.put(name, raw[flag.offset] != 0);
        }
        // Never change a node/registration reward through a shared reference.
        Set<Integer> targets = new HashSet<>(children.values());
        targets.add(parent);
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < entries.length; i++) {
            if ((entries[i] & 7) != 1) continue;
            for (Field field : dictionary(i).values()) {
                if (field.type != 15) continue;
                int id = reference(field);
                if (targets.contains(id) && !seen.add(id)) throw bad("Shared module reference");
            }
        }
    }

    // Grow in place logically. Keep all field bytes, object IDs and original
    // string IDs, including any pre-existing rewards the editor doesn't own.
    private final class Writer {
        final List<String> names = new ArrayList<>(strings);
        final List<Integer> table = new ArrayList<>();
        byte[] data = Arrays.copyOfRange(raw, dataStart, dataStart + dataLength);

        Writer() {
            for (int entry : entries) table.add(entry);
        }

        int newChild(int id, String name) throws IOException {
            int child = table.size();
            if (child >= 65535) throw bad("Object table full");
            int start = (data.length + 3) & ~3;
            data = Arrays.copyOf(data, start + 4);
            table.add((start << 3) | 1);
            put32(data, start, 4 << 16);
            extend(id, name, child);
            return child;
        }

        void extend(int id, String name, Integer child) throws IOException {
            int start = table.get(id) >>> 3;
            int count = u16(data, start) + 1;
            int end = start + u16(data, start + 2);
            int cursor = (end + 1) & ~1;
            int value = child == null ? cursor + 8 : (cursor + 11) & ~3;
            int newEnd = value + (child == null ? 1 : 4);
            if (count > 65535 || newEnd - start > 65535) throw bad("Module object too large");
            int added = (newEnd - end + 3) & ~3;
            byte[] grown = new byte[data.length + added];
            System.arraycopy(data, 0, grown, 0, end);
            System.arraycopy(data, end, grown, end + added, data.length - end);
            data = grown;
            int key = names.indexOf(name) + 1;
            if (key == 0) {
                if (names.size() >= 65535) throw bad("String table full");
                names.add(name);
                key = names.size();
            }
            put32(data, start, count | ((newEnd - start) << 16));
            put32(data, cursor, key | ((child == null ? 9 : 15) << 16));
            put32(data, cursor + 4, value - start);
            if (child != null) put32(data, value, child);
            for (int i = 0; i < table.size(); i++) {
                int entry = table.get(i);
                if ((entry >>> 3) > start) table.set(i, entry + (added << 3));
            }
        }

        byte[] finish() throws IOException {
            ByteArrayOutputStream ohdr = new ByteArrayOutputStream();
            for (int entry : table) put32(ohdr, entry);
            ByteArrayOutputStream strs = new ByteArrayOutputStream();
            put32(strs, names.size());
            for (String name : names) {
                byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
                put32(strs, bytes.length);
                strs.write(bytes);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(raw, 0, 8);
            for (int at = 8; at < raw.length;) {
                String tag = new String(raw, at, 4, StandardCharsets.US_ASCII);
                int next = (at + 12 + u32(raw, at + 4) + 3) & ~3;
                byte[] payload;
                switch (tag) {
                    case "OHDR": payload = ohdr.toByteArray(); break;
                    case "STRS": payload = strs.toByteArray(); break;
                    case "DATA": payload = data; break;
                    default:
                        out.write(raw, at, next - at);
                        at = next;
                        continue;
                }
                out.write(raw, at, 4);
                put32(out, payload.length);
                put32(out, hash(payload, 0, payload.length));
                out.write(payload);
                while ((out.size() & 3) != 0) out.write(0);
                at = next;
            }
            return out.toByteArray();
        }
    }

    private static void put32(ByteArrayOutputStream b,int v){b.write(v);b.write(v>>>8);b.write(v>>>16);b.write(v>>>24);}
    private static void put32(byte[] b,int at,int v){for(int i=0;i<4;i++)b[at+i]=(byte)(v>>>(8*i));}
    private static int u16(byte[] b,int at){return(b[at]&255)|((b[at+1]&255)<<8);} private static int u32(byte[]b,int at){return(b[at]&255)|((b[at+1]&255)<<8)|((b[at+2]&255)<<16)|((b[at+3]&255)<<24);}
    private static int hash(byte[] b,int at,int n){int h=0x811c9dc5;for(int i=at;i<at+n;i++)h=(h*0x01000193)^(b[i]&255);return h;}
    private static byte[] readBytes(File file) throws IOException {
        long length = file.length();
        if (length < 8 || length > 16 * 1024 * 1024) throw bad("Invalid SBIN size");
        byte[] bytes = new byte[(int)length];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            in.readFully(bytes);
            if (in.read() != -1) throw bad("Save changed during read");
        }
        return bytes;
    }
    private static void write(File f,byte[]b)throws IOException{try(FileOutputStream out=new FileOutputStream(f)){out.write(b);out.getFD().sync();}}
    private static IOException bad(String msg){return new IOException(msg);}
}
