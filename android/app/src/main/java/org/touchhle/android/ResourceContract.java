package org.touchhle.android;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Canonical resource manifest packaged with every variant. It describes the
 * exact original IPA and the verified 4x texture pack; a package variant only
 * decides which of those resources it carries, never their expected bytes.
 */
final class ResourceContract {
    static final String ASSET_NAME = "resource-contract.tsv";
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern SET_ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;

    static final class Entry {
        final String name;
        final long size;
        final String sha256;

        Entry(String name, long size, String sha256) {
            this.name = name;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    final String gameName;
    final String gameVersion;
    final long gameSize;
    final String gameSha256;
    final String textureSetId;
    final long textureBytes;
    final String sourceSha256;
    final Map<String, Entry> textures;

    private ResourceContract(String gameName, String gameVersion, long gameSize, String gameSha256,
                             String textureSetId, Map<String, Entry> textures, byte[] source) {
        this.gameName = gameName;
        this.gameVersion = gameVersion;
        this.gameSize = gameSize;
        this.gameSha256 = gameSha256;
        this.textureSetId = textureSetId;
        this.textures = Collections.unmodifiableMap(textures);
        long total = 0;
        for (Entry entry : textures.values()) total += entry.size;
        this.textureBytes = total;
        try {
            this.sourceSha256 = ResourceDigest.hex(ResourceDigest.sha256().digest(source));
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    static byte[] readBounded(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException("Resource contract is unavailable");
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > limit) throw new IOException("Resource contract is too large");
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }

    static ResourceContract parse(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_MANIFEST_BYTES) {
            throw new IOException("Resource contract has an invalid size");
        }
        String schema = null;
        String gameName = null;
        String gameVersion = null;
        Long gameSize = null;
        String gameSha = null;
        String setId = null;
        Integer textureCount = null;
        LinkedHashMap<String, Entry> textures = new LinkedHashMap<>();
        String text = new String(bytes, StandardCharsets.UTF_8);
        for (String raw : text.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.startsWith("#") || line.trim().isEmpty()) continue;
            if (line.startsWith("texture ")) {
                String[] pieces = line.split(" ", -1);
                if (pieces.length != 4 || !SHA.matcher(pieces[1]).matches()
                        || !FILE_NAME.matcher(pieces[3]).matches()) {
                    throw new IOException("Invalid texture contract row");
                }
                long size;
                try {
                    size = Long.parseLong(pieces[2]);
                } catch (NumberFormatException error) {
                    throw new IOException("Invalid texture size in contract", error);
                }
                if (size <= 0) throw new IOException("Non-positive texture size in contract");
                if (textures.put(pieces[3], new Entry(pieces[3], size, pieces[1])) != null) {
                    throw new IOException("Duplicate texture entry in contract: " + pieces[3]);
                }
                if (textures.size() > 256) throw new IOException("Too many texture entries in contract");
                continue;
            }
            int equals = line.indexOf('=');
            if (equals <= 0) throw new IOException("Malformed resource contract line");
            String key = line.substring(0, equals);
            String value = line.substring(equals + 1);
            if ("schema".equals(key)) schema = value;
            else if ("variant-contract".equals(key) || "game.version".equals(key)) {
                if ("game.version".equals(key)) gameVersion = value;
            } else if ("game.name".equals(key)) gameName = value;
            else if ("game.size".equals(key)) {
                try {
                    gameSize = Long.valueOf(value);
                } catch (NumberFormatException error) {
                    throw new IOException("Invalid game size in contract", error);
                }
            } else if ("game.sha256".equals(key)) gameSha = value;
            else if ("textures.id".equals(key)) setId = value;
            else if ("textures.count".equals(key)) {
                try {
                    textureCount = Integer.valueOf(value);
                } catch (NumberFormatException error) {
                    throw new IOException("Invalid texture count in contract", error);
                }
            } else {
                throw new IOException("Unknown resource contract field: " + key);
            }
        }
        if (!"1".equals(schema) || gameName == null || !FILE_NAME.matcher(gameName).matches()
                || gameVersion == null || gameSize == null || gameSize <= 0
                || gameSha == null || !SHA.matcher(gameSha).matches()
                || setId == null || !SET_ID.matcher(setId).matches()
                || textureCount == null || textureCount < 1 || textureCount != textures.size()) {
            throw new IOException("Incomplete or inconsistent resource contract");
        }
        return new ResourceContract(gameName, gameVersion, gameSize, gameSha, setId, textures, bytes);
    }
}
