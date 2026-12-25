package org.touchhle.android;

import java.io.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The shared 1.3.34 marker, read once from SAF. Never install the contained IPA.
 * Files are private, outside saves, exports, and the bundled HD cache. */
final class MarkerTextures {
    static final String KEY = "marker_texture_tier";
    static final AtomicBoolean BUSY = new AtomicBoolean();
    static final int[] TIERS = {2, 4, 6};
    private static final String ARCHIVE = "31eed3209ec3207cfb82d52b82dca1a41f4fe4240525fdb4cdbf5f646187577b";
    private static final String MANIFEST = "086de5ac26d16236b730f31cedd1a39300d78a015cb1d9960753fc2d0d45dd0e";
    private static final String FORMAT = "marker-v3-" + ARCHIVE;
    private static final long MAX_FILE = 80L << 20;
    private static final long MAX_RAW = 2600000000L;
    private static final long MAX_ARCHIVE = 2470353290L;
    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    private static String hex(byte[] b) {
        StringBuilder out = new StringBuilder();
        for (int v : b) out.append(Integer.toHexString(256 + (v & 255)).substring(1));
        return out.toString();
    }
    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid or incomplete vandal.marker");
    }
    private static final class Limit extends FilterInputStream {
        long total;
        Limit(InputStream in) { super(in); }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) require((total += n) <= MAX_ARCHIVE);
            return n;
        }
        @Override public int read() throws IOException {
            int n = super.read();
            if (n >= 0) require(++total <= MAX_ARCHIVE);
            return n;
        }
    }
    static File tier(File root, int n) {
        if (n != 2 && n != 4 && n != 6) return null;
        File dir = new File(new File(root, FORMAT), Integer.toString(n));
        // This index is written only after the whole stream passes SHA verification.
        try (DataInputStream in = new DataInputStream(new FileInputStream(new File(dir, ".files")))) {
            int count = in.readInt();
            if (count != (n == 2 ? 34 : n == 4 ? 34 : 29)) return null;
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                long size = in.readLong();
                if (!name.matches("[a-f0-9]{8}\\.png") || size <= 0 || new File(dir, name).length() != size) return null;
            }
            return dir;
        } catch (IOException e) { return null; }
    }
    private static boolean complete(File root) {
        for (int n : TIERS) if (tier(root, n) == null) return false;
        return true;
    }
    // Both directories are scoped to this importer. No symlink following.
    private static void clear(File file) throws IOException {
        if (!file.exists()) return;
        require(file.getCanonicalFile().equals(file.getAbsoluteFile()));
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            require(children != null);
            for (File child : children) clear(child);
        }
        require(file.delete());
    }

    static synchronized void install(File storage, InputStream source) throws IOException {
        require(source != null);
        File root = storage.getCanonicalFile();
        File ready = new File(root, FORMAT);
        File stage = new File(root, FORMAT + ".partial");
        File prev = new File(root, FORMAT + ".prev");
        clear(stage);
        if (!ready.exists() && prev.exists()) require(prev.renameTo(ready));
        require(stage.mkdirs());
        try {
            unpack(stage, source);
            for (int n : TIERS) {
                File dir = new File(stage, Integer.toString(n));
                File[] files = dir.listFiles();
                require(files != null && files.length == (n == 2 ? 34 : n == 4 ? 34 : 29));
                try (DataOutputStream index = new DataOutputStream(new FileOutputStream(new File(dir, ".files")))) {
                    index.writeInt(files.length);
                    for (File file : files) { index.writeUTF(file.getName()); index.writeLong(file.length()); }
                }
            }
            // Never interrupt a valid installation or change the user's selected tier.
            if (complete(root)) return;
            clear(prev);
            if (ready.exists()) require(ready.renameTo(prev));
            if (!stage.renameTo(ready)) {
                if (prev.exists()) require(prev.renameTo(ready));
                throw new IOException("Could not activate textures");
            }
            clear(prev);
        } finally { clear(stage); }
    }

    private static void unpack(File stage, InputStream source) throws IOException {
        final Limit limit = new Limit(new BufferedInputStream(source, 256 * 1024));
        MessageDigest full = sha(), manifest = sha();
        DigestInputStream raw = new DigestInputStream(limit, full);
        byte[] buf = new byte[128 * 1024];
        HashSet<String> names = new HashSet<>();
        long total = 0;
        try (ZipInputStream stream = new ZipInputStream(raw)) {
            for (ZipEntry e; (e = stream.getNextEntry()) != null;) {
                String path = e.getName();
                require(path.length() < 128 && names.add(path) && names.size() <= 105);
                boolean first = names.size() == 1;
                boolean game = path.equals("payload/DeadSpace.ipa");
                require(first ? path.equals("vandal.json") : game ||
                    path.matches("payload/texture-packs/[246]/([0-9a-f]{8}\\.png|PACK\\.json|README\\.md|STATUS\\.json|MODEL-ATTRIBUTION\\.md)"));
                File target = null;
                if (path.endsWith(".png")) {
                    String[] pieces = path.split("/");
                    File dir = new File(stage, pieces[2]);
                    require(dir.mkdir() || dir.isDirectory());
                    target = new File(dir, pieces[3]);
                    require(target.createNewFile());
                }
                long bytes = 0, cap = first ? 65536 : game ? 532322054L : MAX_FILE;
                try (OutputStream out = target == null ? null : new FileOutputStream(target)) {
                    for (int n; (n = stream.read(buf)) != -1;) {
                        require((bytes += n) <= cap && (total += n) <= MAX_RAW);
                        if (first) manifest.update(buf, 0, n);
                        if (out != null) out.write(buf, 0, n);
                    }
                }
                if (first) require(hex(manifest.digest()).equals(MANIFEST));
                stream.closeEntry();
            }
            // Drain the central directory as well, including any bytes buffered by the inflater.
            while (raw.read(buf) != -1) { }
            require(limit.total == MAX_ARCHIVE && ARCHIVE.equals(hex(full.digest())));
        }
    }
}
