package org.touchhle.android;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileLock;
import java.nio.channels.FileLockInterruptionException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Durable, verified game and HD texture store. Everything lives under
 * filesDir/touchHLE_resources, outside generated texture caches and outside
 * saves/settings. Every publication is staged, hashed and renamed as a whole
 * directory while holding an in-process and cross-process lock. A previously
 * valid published directory is never overwritten.
 */
final class ResourceStoreCore {
    interface InputStreamSource { InputStream open() throws IOException; }
    interface NamedSource { InputStream open(String name) throws IOException; }

    enum SourceState { VALID, MISSING, CORRUPT }

    static final class PublishResult {
        final File path;
        final boolean reused;
        final String label;

        PublishResult(File path, boolean reused, String label) {
            this.path = path;
            this.reused = reused;
            this.label = label;
        }
    }

    static final class Inspection {
        final SourceState state;
        final File path;
        final List<String> missing;
        final List<String> corrupt;
        final List<String> unexpected;
        final boolean fromCache;

        Inspection(SourceState state, File path, List<String> missing, List<String> corrupt, List<String> unexpected) {
            this(state, path, missing, corrupt, unexpected, false);
        }

        Inspection(SourceState state, File path, List<String> missing, List<String> corrupt,
                   List<String> unexpected, boolean fromCache) {
            this.state = state;
            this.path = path;
            this.missing = missing;
            this.corrupt = corrupt;
            this.unexpected = unexpected;
            this.fromCache = fromCache;
        }

        boolean valid() { return state == SourceState.VALID; }

        List<String> affected() {
            List<String> all = new ArrayList<>();
            all.addAll(missing);
            all.addAll(corrupt);
            all.addAll(unexpected);
            return all;
        }

        String describe() {
            StringBuilder out = new StringBuilder(state.name());
            if (path != null) out.append(" file=").append(path.getPath());
            if (!missing.isEmpty()) out.append(" missing=").append(missing);
            if (!corrupt.isEmpty()) out.append(" corrupt=").append(corrupt);
            if (!unexpected.isEmpty()) out.append(" unexpected=").append(unexpected);
            return out.toString();
        }
    }

    private interface LockedAction<T> { T run() throws IOException; }

    private static final Object LOCAL_LOCK = new Object();
    private static final Pattern OWNED_TEMP = Pattern.compile(
            "[.](?:pending|quarantine)-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    // A full SHA-256 pass is remembered for this process together with a
    // metadata stamp (names, lengths, mtimes, canonical paths). Any change to
    // the tree invalidates the stamp and forces a complete re-hash. The
    // launcher also hands the one-Play receipt to the :game process.
    private static final Map<String, String> VERIFIED_GAME_STAMPS = new HashMap<>();
    private static final Map<String, String> VERIFIED_TEXTURE_STAMPS = new HashMap<>();
    private final File root;

    ResourceStoreCore(File filesDir) throws IOException {
        if (filesDir == null) throw new IOException("Application files directory unavailable");
        this.root = new File(filesDir.getCanonicalFile(), "touchHLE_resources");
        if (!root.equals(root.getCanonicalFile())) throw new IOException("Linked resource store");
    }

    File rootDirectory() { return root; }

    private File gameParent() throws IOException { return child(root, "game"); }
    private File textureParent() throws IOException { return child(root, "textures"); }

    private File gameDirectory(ResourceContract contract) throws IOException {
        return child(gameParent(), contract.gameSha256);
    }

    private File textureDirectory(ResourceContract contract) throws IOException {
        return child(textureParent(), contract.textureSetId);
    }

    private void ensureRoot() throws IOException {
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) {
            throw new IOException("Could not create managed resource directory");
        }
        if (!root.equals(root.getCanonicalFile())) throw new IOException("Linked resource store");
    }

    private static File child(File parent, String name) throws IOException {
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\") || name.equals("..")) {
            throw new IOException("Unsafe resource path component");
        }
        File target = new File(parent, name);
        if (!target.getCanonicalFile().equals(target.getAbsoluteFile())) {
            throw new IOException("Linked resource path: " + target.getName());
        }
        return target;
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create resource directory: " + directory);
        }
    }

    private <T> T locked(LockedAction<T> action) throws IOException {
        synchronized (LOCAL_LOCK) {
            ensureRoot();
            File lockFile = child(root, ".resource-lock");
            try (RandomAccessFile raf = new RandomAccessFile(lockFile, "rw");
                 FileChannel channel = raf.getChannel();
                 FileLock ignored = channel.lock()) {
                cleanupOwnedTemps(gameParent());
                cleanupOwnedTemps(textureParent());
                return action.run();
            } catch (FileLockInterruptionException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Resource operation cancelled");
            } catch (ClosedByInterruptException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Resource operation cancelled");
            }
        }
    }

    private static void cleanupOwnedTemps(File parent) {
        File[] entries = parent.listFiles();
        if (entries == null) return;
        for (File entry : entries) {
            if (OWNED_TEMP.matcher(entry.getName()).matches()) deleteOwnedTree(entry, parent, 0);
        }
    }

    private static void deleteOwnedTree(File entry, File parent, int depth) {
        if (depth >= 32) return;
        try {
            if (!entry.getParentFile().getCanonicalFile().equals(parent.getCanonicalFile())) return;
            if (!entry.getCanonicalFile().equals(entry.getAbsoluteFile())) return;
            if (entry.isDirectory()) {
                File[] children = entry.listFiles();
                if (children == null) return;
                for (File child : children) deleteOwnedTree(child, entry, depth + 1);
            }
            entry.delete();
        } catch (IOException ignored) {
            // Best-effort cleanup of a staging/quarantine directory we created.
        }
    }

    private static String verifiedMarker(ResourceContract contract) {
        return contract.textureSetId + " " + contract.textureBytes + " " + contract.textures.size() + "\n";
    }

    private String gameCacheKey(ResourceContract contract) {
        return root.getAbsolutePath() + "|game|" + contract.gameSha256;
    }

    private String textureCacheKey(ResourceContract contract) {
        return root.getAbsolutePath() + "|textures|" + contract.textureSetId + "|" + contract.sourceSha256;
    }

    /** Metadata-only stamp; returns null unless the tree has exactly the expected files. */
    private static String gameMetadataStamp(ResourceContract contract, File directory, File expected) {
        try {
            if (!directory.isDirectory() || !directory.getCanonicalFile().equals(directory.getAbsoluteFile())) return null;
            File[] entries = directory.listFiles();
            if (entries == null || entries.length != 1) return null;
            File only = entries[0];
            if (!contract.gameName.equals(only.getName()) || !expected.equals(only)) return null;
            if (!expected.isFile() || !expected.getCanonicalFile().equals(expected.getAbsoluteFile())) return null;
            if (expected.length() != contract.gameSize) return null;
            return contract.gameName + "|" + expected.length() + "|" + expected.lastModified()
                    + "|" + directory.getCanonicalPath();
        } catch (IOException error) {
            return null;
        }
    }

    /** Metadata-only stamp over the published texture directory and verified marker. */
    private static String textureMetadataStamp(ResourceContract contract, File directory) {
        try {
            if (!directory.isDirectory() || !directory.getCanonicalFile().equals(directory.getAbsoluteFile())) return null;
            File[] entries = directory.listFiles();
            if (entries == null || entries.length != contract.textures.size() + 1) return null;
            if (!verifiedMarker(contract).equals(readSmall(new File(directory, ".verified"), 512))) return null;
            Map<String, File> present = new HashMap<>();
            for (File entry : entries) present.put(entry.getName(), entry);
            StringBuilder stamp = new StringBuilder(directory.getCanonicalPath());
            for (ResourceContract.Entry expected : contract.textures.values()) {
                File file = present.get(expected.name);
                if (file == null || !file.isFile()
                        || !file.getCanonicalFile().equals(file.getAbsoluteFile())
                        || file.length() != expected.size) return null;
                stamp.append('\n').append(expected.name).append('|').append(file.length()).append('|').append(file.lastModified());
            }
            File marker = present.get(".verified");
            if (marker == null || !marker.isFile()) return null;
            stamp.append("\n.verified|").append(marker.length()).append('|').append(marker.lastModified());
            return stamp.toString();
        } catch (IOException error) {
            return null;
        }
    }

    private static String readSmall(File file, int max) throws IOException {
        if (!file.isFile() || file.length() > max) return null;
        try (InputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[512];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > max) return null;
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeDurable(File file, byte[] bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
            out.getFD().sync();
        }
    }

    Inspection inspectPublishedGame(ResourceContract contract) throws IOException {
        return locked(() -> inspectPublishedGameLocked(contract));
    }

    private Inspection inspectPublishedGameLocked(ResourceContract contract) throws IOException {
        List<String> missing = new ArrayList<>(), corrupt = new ArrayList<>(), unexpected = new ArrayList<>();
        File directory;
        File expected;
        try {
            File parent = gameParent();
            directory = child(parent, contract.gameSha256);
            expected = child(directory, contract.gameName);
        } catch (IOException linked) {
            corrupt.add(linked.getMessage());
            return new Inspection(SourceState.CORRUPT, null, missing, corrupt, unexpected);
        }
        if (!directory.exists()) {
            VERIFIED_GAME_STAMPS.remove(gameCacheKey(contract));
            return new Inspection(SourceState.MISSING, expected, missing, corrupt, unexpected);
        }
        String cacheKey = gameCacheKey(contract);
        String stamp = gameMetadataStamp(contract, directory, expected);
        if (stamp != null && stamp.equals(VERIFIED_GAME_STAMPS.get(cacheKey))) {
            return new Inspection(SourceState.VALID, expected, missing, corrupt, unexpected, true);
        }
        if (!directory.isDirectory()) {
            VERIFIED_GAME_STAMPS.remove(cacheKey);
            corrupt.add(directory.getName());
            return new Inspection(SourceState.CORRUPT, expected, missing, corrupt, unexpected);
        }
        File[] entries = directory.listFiles();
        if (entries == null) {
            VERIFIED_GAME_STAMPS.remove(cacheKey);
            corrupt.add(directory.getName());
            return new Inspection(SourceState.CORRUPT, expected, missing, corrupt, unexpected);
        }
        for (File entry : entries) {
            String name = entry.getName();
            if (!contract.gameName.equals(name)) unexpected.add(name);
            try {
                if (!entry.getCanonicalFile().equals(entry.getAbsoluteFile())) corrupt.add(name);
            } catch (IOException error) {
                corrupt.add(name);
            }
        }
        if (!expected.isFile()) missing.add(contract.gameName);
        else if (expected.length() != contract.gameSize || !contract.gameSha256.equals(ResourceDigest.sha256(expected))) {
            corrupt.add(contract.gameName);
        }
        SourceState state = missing.isEmpty() && corrupt.isEmpty() && unexpected.isEmpty()
                ? SourceState.VALID : SourceState.CORRUPT;
        if (state == SourceState.VALID) VERIFIED_GAME_STAMPS.put(cacheKey, stamp);
        else VERIFIED_GAME_STAMPS.remove(cacheKey);
        return new Inspection(state, expected, missing, corrupt, unexpected);
    }

    Inspection inspectPublishedTextures(ResourceContract contract) throws IOException {
        return locked(() -> inspectPublishedTexturesLocked(contract));
    }

    private Inspection inspectPublishedTexturesLocked(ResourceContract contract) throws IOException {
        List<String> missing = new ArrayList<>(), corrupt = new ArrayList<>(), unexpected = new ArrayList<>();
        File directory;
        try {
            directory = textureDirectory(contract);
        } catch (IOException linked) {
            corrupt.add(linked.getMessage());
            return new Inspection(SourceState.CORRUPT, null, missing, corrupt, unexpected);
        }
        if (!directory.exists()) {
            VERIFIED_TEXTURE_STAMPS.remove(textureCacheKey(contract));
            return new Inspection(SourceState.MISSING, directory, missing, corrupt, unexpected);
        }
        String cacheKey = textureCacheKey(contract);
        String cachedStamp = VERIFIED_TEXTURE_STAMPS.get(cacheKey);
        if (cachedStamp != null) {
            String currentStamp = textureMetadataStamp(contract, directory);
            if (currentStamp != null && cachedStamp.equals(currentStamp)) {
                return new Inspection(SourceState.VALID, directory, missing, corrupt, unexpected, true);
            }
        }
        if (!directory.isDirectory()) {
            VERIFIED_TEXTURE_STAMPS.remove(cacheKey);
            corrupt.add(directory.getName());
            return new Inspection(SourceState.CORRUPT, directory, missing, corrupt, unexpected);
        }
        File[] entries = directory.listFiles();
        if (entries == null) {
            VERIFIED_TEXTURE_STAMPS.remove(cacheKey);
            corrupt.add(directory.getName());
            return new Inspection(SourceState.CORRUPT, directory, missing, corrupt, unexpected);
        }
        Map<String, File> present = new HashMap<>();
        for (File entry : entries) present.put(entry.getName(), entry);
        String marker = readSmall(new File(directory, ".verified"), 512);
        if (!verifiedMarker(contract).equals(marker)) corrupt.add(".verified");
        for (ResourceContract.Entry expected : contract.textures.values()) {
            File file = present.get(expected.name);
            if (file == null) {
                missing.add(expected.name);
                continue;
            }
            try {
                if (!file.isFile() || !file.getCanonicalFile().equals(file.getAbsoluteFile())
                        || file.length() != expected.size || !expected.sha256.equals(ResourceDigest.sha256(file))) {
                    corrupt.add(expected.name);
                }
            } catch (InterruptedIOException interrupted) {
                throw interrupted;
            } catch (IOException error) {
                corrupt.add(expected.name);
            }
        }
        for (String name : present.keySet()) {
            if (!".verified".equals(name) && !contract.textures.containsKey(name)) unexpected.add(name);
        }
        SourceState state = missing.isEmpty() && corrupt.isEmpty() && unexpected.isEmpty()
                ? SourceState.VALID : SourceState.CORRUPT;
        if (state == SourceState.VALID) VERIFIED_TEXTURE_STAMPS.put(cacheKey, textureMetadataStamp(contract, directory));
        else VERIFIED_TEXTURE_STAMPS.remove(cacheKey);
        return new Inspection(state, directory, missing, corrupt, unexpected);
    }

    File findValidGame(ResourceContract contract) throws IOException {
        Inspection inspection = inspectPublishedGame(contract);
        return inspection.valid() ? inspection.path : null;
    }

    File findValidTextures(ResourceContract contract) throws IOException {
        Inspection inspection = inspectPublishedTextures(contract);
        return inspection.valid() ? inspection.path : null;
    }

    /** Quick check only; launch still performs the full hash verification. */
    boolean hasPublishedTextures(ResourceContract contract) {
        try {
            File directory = textureDirectory(contract);
            if (!directory.isDirectory() || !new File(directory, ".verified").isFile()) return false;
            for (ResourceContract.Entry expected : contract.textures.values()) {
                File file = new File(directory, expected.name);
                if (!file.isFile() || file.length() != expected.size) return false;
            }
            return true;
        } catch (IOException error) {
            return false;
        }
    }

    /** Low-cost launcher status predicate; integrity is still verified on Play. */
    boolean hasPublishedGame(ResourceContract contract) {
        try {
            File directory = gameDirectory(contract);
            File file = new File(directory, contract.gameName);
            return directory.isDirectory() && file.isFile() && file.length() == contract.gameSize;
        } catch (IOException error) {
            return false;
        }
    }

    SourceState inspectGameSource(ResourceContract contract, File source) throws IOException {
        if (source == null || !source.exists()) return SourceState.MISSING;
        try {
            if (!source.isFile() || !source.getCanonicalFile().equals(source.getAbsoluteFile())) return SourceState.CORRUPT;
            if (source.length() != contract.gameSize) return SourceState.CORRUPT;
            return contract.gameSha256.equals(ResourceDigest.sha256(source)) ? SourceState.VALID : SourceState.CORRUPT;
        } catch (InterruptedIOException interrupted) {
            throw interrupted;
        } catch (IOException error) {
            return SourceState.CORRUPT;
        }
    }

    /** Reads an already-extracted legacy texture directory without modifying it. */
    Inspection inspectTextureSource(ResourceContract contract, File directory) throws IOException {
        List<String> missing = new ArrayList<>(), corrupt = new ArrayList<>(), unexpected = new ArrayList<>();
        if (directory == null || !directory.exists()) {
            return new Inspection(SourceState.MISSING, directory, missing, corrupt, unexpected);
        }
        if (!directory.isDirectory() || !directory.getCanonicalFile().equals(directory.getAbsoluteFile())) {
            corrupt.add(String.valueOf(directory.getName()));
            return new Inspection(SourceState.CORRUPT, directory, missing, corrupt, unexpected);
        }
        for (ResourceContract.Entry expected : contract.textures.values()) {
            File file = new File(directory, expected.name);
            if (!file.exists()) {
                missing.add(expected.name);
                continue;
            }
            try {
                if (!file.isFile() || !file.getCanonicalFile().equals(file.getAbsoluteFile())
                        || file.length() != expected.size || !expected.sha256.equals(ResourceDigest.sha256(file))) {
                    corrupt.add(expected.name);
                }
            } catch (InterruptedIOException interrupted) {
                throw interrupted;
            } catch (IOException error) {
                corrupt.add(expected.name);
            }
        }
        SourceState state = missing.isEmpty() && corrupt.isEmpty()
                ? SourceState.VALID : SourceState.CORRUPT;
        return new Inspection(state, directory, missing, corrupt, unexpected);
    }

    private void copyVerified(InputStream raw, File target, long expectedSize, String expectedSha, String label) throws IOException {
        if (raw == null) throw new IOException(label + " source is unavailable");
        MessageDigest digest = ResourceDigest.sha256();
        long total = 0;
        byte[] buffer = new byte[1024 * 1024];
        try (InputStream input = raw; FileOutputStream output = new FileOutputStream(target)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                ResourceDigest.checkpoint();
                total += count;
                if (total > expectedSize) throw new IOException(label + " exceeds its expected size");
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
            }
            output.getFD().sync();
        }
        if (total != expectedSize || !expectedSha.equals(ResourceDigest.hex(digest.digest()))) {
            throw new ResourceException(ResourceException.Kind.GAME_CORRUPT,
                    label + " SHA-256 or length does not match the canonical contract");
        }
    }

    PublishResult publishGame(final ResourceContract contract, final String label,
                              final InputStreamSource source) throws IOException {
        return locked(() -> {
            Inspection existing = inspectPublishedGameLocked(contract);
            if (existing.valid()) return new PublishResult(existing.path, true, label);
            File parent = gameParent();
            ensureDirectory(parent);
            File staging = new File(parent, ".pending-" + UUID.randomUUID());
            if (!staging.mkdir()) throw new IOException("Could not create game staging directory");
            boolean moved = false;
            File quarantine = null;
            File destination = gameDirectory(contract);
            try {
                File temporary = new File(staging, contract.gameName);
                InputStream input;
                try {
                    input = source.open();
                } catch (InterruptedIOException interrupted) {
                    throw interrupted;
                } catch (IOException error) {
                    throw new ResourceException(ResourceException.Kind.GAME_CORRUPT,
                            label + " source could not be opened: " + error.getMessage(), error);
                }
                copyVerified(input, temporary, contract.gameSize, contract.gameSha256, label);
                if (destination.exists()) {
                    quarantine = new File(parent, ".quarantine-" + UUID.randomUUID());
                    if (!destination.renameTo(quarantine)) {
                        throw new IOException("Could not set aside the invalid previous game resource");
                    }
                }
                if (!staging.renameTo(destination)) {
                    if (quarantine != null && !destination.exists()) quarantine.renameTo(destination);
                    throw new IOException("Could not publish verified game resource");
                }
                moved = true;
                if (quarantine != null) deleteOwnedTree(quarantine, parent, 0);
                String stamp = gameMetadataStamp(contract, destination, new File(destination, contract.gameName));
                if (stamp != null) VERIFIED_GAME_STAMPS.put(gameCacheKey(contract), stamp);
                return new PublishResult(new File(destination, contract.gameName), false, label);
            } finally {
                if (!moved) {
                    deleteOwnedTree(staging, parent, 0);
                    if (quarantine != null && !destination.exists()) quarantine.renameTo(destination);
                }
            }
        });
    }

    PublishResult publishTextures(final ResourceContract contract, final String label,
                                  final NamedSource source) throws IOException {
        return locked(() -> {
            Inspection existing = inspectPublishedTexturesLocked(contract);
            if (existing.valid()) return new PublishResult(existing.path, true, label);
            File parent = textureParent();
            ensureDirectory(parent);
            File staging = new File(parent, ".pending-" + UUID.randomUUID());
            if (!staging.mkdir()) throw new IOException("Could not create texture staging directory");
            boolean moved = false;
            File quarantine = null;
            File destination = textureDirectory(contract);
            List<String> missing = new ArrayList<>(), corrupt = new ArrayList<>();
            try {
                byte[] buffer = new byte[1024 * 1024];
                for (ResourceContract.Entry expected : contract.textures.values()) {
                    InputStream raw;
                    try {
                        raw = source.open(expected.name);
                    } catch (InterruptedIOException interrupted) {
                        throw interrupted;
                    } catch (FileNotFoundException missingFile) {
                        missing.add(expected.name);
                        continue;
                    } catch (IOException error) {
                        corrupt.add(expected.name);
                        continue;
                    }
                    if (raw == null) {
                        missing.add(expected.name);
                        continue;
                    }
                    boolean good = false;
                    long total = 0;
                    MessageDigest digest = ResourceDigest.sha256();
                    try (InputStream input = raw; FileOutputStream output = new FileOutputStream(new File(staging, expected.name))) {
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            ResourceDigest.checkpoint();
                            total += count;
                            if (total > expected.size) break;
                            digest.update(buffer, 0, count);
                            output.write(buffer, 0, count);
                        }
                        if (total <= expected.size) output.getFD().sync();
                        good = total == expected.size && expected.sha256.equals(ResourceDigest.hex(digest.digest()));
                    } catch (InterruptedIOException interrupted) {
                        throw interrupted;
                    } catch (IOException error) {
                        // Truncated/corrupt source member. Continue collecting the
                        // other names so the report is specific and deterministic.
                        good = false;
                    }
                    if (!good) corrupt.add(expected.name);
                }
                if (!missing.isEmpty() || !corrupt.isEmpty()) {
                    List<String> affected = new ArrayList<>();
                    affected.addAll(missing);
                    affected.addAll(corrupt);
                    ResourceException.Kind kind = corrupt.isEmpty()
                            ? ResourceException.Kind.TEXTURES_MISSING : ResourceException.Kind.TEXTURES_CORRUPT;
                    throw new ResourceException(kind,
                            "Texture source is incomplete or differs from the canonical manifest", affected);
                }
                writeDurable(new File(staging, ".verified"), verifiedMarker(contract).getBytes(StandardCharsets.UTF_8));
                if (destination.exists()) {
                    quarantine = new File(parent, ".quarantine-" + UUID.randomUUID());
                    if (!destination.renameTo(quarantine)) {
                        throw new IOException("Could not set aside the invalid previous texture resource");
                    }
                }
                if (!staging.renameTo(destination)) {
                    if (quarantine != null && !destination.exists()) quarantine.renameTo(destination);
                    throw new IOException("Could not publish verified texture resource");
                }
                moved = true;
                if (quarantine != null) deleteOwnedTree(quarantine, parent, 0);
                String stamp = textureMetadataStamp(contract, destination);
                if (stamp != null) VERIFIED_TEXTURE_STAMPS.put(textureCacheKey(contract), stamp);
                return new PublishResult(destination, false, label);
            } finally {
                if (!moved) {
                    deleteOwnedTree(staging, parent, 0);
                    if (quarantine != null && !destination.exists()) quarantine.renameTo(destination);
                }
            }
        });
    }

    /**
     * The launcher writes this receipt only after its full hash pass (or a
     * metadata-stamp cache hit for that same pass). The :game process consumes
     * it for exactly one launch; any changed length/mtime/path invalidates it
     * and falls back to a full verification.
     */
    void issueTextureHandoff(final ResourceContract contract, final File directory) throws IOException {
        locked(() -> {
            File expected = textureDirectory(contract);
            if (!expected.getCanonicalFile().equals(directory.getCanonicalFile())) {
                throw new IOException("Refusing handoff for a non-managed texture directory");
            }
            String stamp = textureMetadataStamp(contract, expected);
            if (stamp == null) throw new IOException("Refusing handoff for unverified textures");
            File handoff = child(root, "handoff");
            ensureDirectory(handoff);
            File receipt = child(handoff, "textures-" + contract.textureSetId + ".receipt");
            String body = "v1\n" + contract.sourceSha256 + "\n" + expected.getCanonicalPath() + "\n"
                    + ResourceDigest.hex(stamp.getBytes(StandardCharsets.UTF_8)) + "\n";
            writeDurable(receipt, body.getBytes(StandardCharsets.UTF_8));
            return null;
        });
    }

    File consumeTextureHandoff(final ResourceContract contract) throws IOException {
        return locked(() -> {
            File handoff = child(root, "handoff");
            if (!handoff.isDirectory()) return null;
            File receipt = child(handoff, "textures-" + contract.textureSetId + ".receipt");
            if (!receipt.isFile()) return null;
            String text = readSmall(receipt, 8192);
            receipt.delete();
            if (text == null) return null;
            String[] lines = text.split("\n", -1);
            if (lines.length < 5 || !"v1".equals(lines[0]) || !contract.sourceSha256.equals(lines[1])) return null;
            File expected = textureDirectory(contract);
            if (!expected.getCanonicalPath().equals(lines[2])) return null;
            String current = textureMetadataStamp(contract, expected);
            if (current == null || !current.equals(unhexUtf8(lines[3]))) return null;
            return expected;
        });
    }

    private static String unhexUtf8(String hex) {
        if (hex == null || (hex.length() & 1) != 0) return null;
        byte[] data = new byte[hex.length() / 2];
        for (int i = 0; i < data.length; i++) {
            int high = Character.digit(hex.charAt(2 * i), 16);
            int low = Character.digit(hex.charAt(2 * i + 1), 16);
            if (high < 0 || low < 0) return null;
            data[i] = (byte) ((high << 4) | low);
        }
        return new String(data, StandardCharsets.UTF_8);
    }
}
