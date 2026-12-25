package org.touchhle.android;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Selectively imports the canonical IPA and/or the verified 4x texture pack
 * from a user-chosen old APK. The archive is never installed or executed and
 * unrelated members are never extracted. Android verifies the archive signer
 * before calling this class; every imported byte is still SHA-256 checked.
 */
final class ResourceImportCore {
    interface SignerValidator { void validate(File archive) throws IOException; }

    static final long MAX_APK_BYTES = 1500000000L;
    static final long IMPORT_RESERVE_BYTES = 64L * 1024 * 1024;
    private static final String IPA_MEMBER = "assets/touchHLE_bundled/DeadSpace.ipa";
    private static final String TEXTURE_ROOT = "assets/touchHLE_textures/";

    static final class SpaceBudget {
        final long availableBytes, apkBytes, extractionBytes, reserveBytes, peakRequiredBytes;

        SpaceBudget(long availableBytes, long apkBytes, long extractionBytes, long reserveBytes) {
            this.availableBytes = availableBytes;
            this.apkBytes = apkBytes;
            this.extractionBytes = extractionBytes;
            this.reserveBytes = reserveBytes;
            this.peakRequiredBytes = saturatedSum(apkBytes, extractionBytes, reserveBytes);
        }

        boolean enough() { return availableBytes >= peakRequiredBytes; }

        long shortfallBytes() { return enough() ? 0 : peakRequiredBytes - availableBytes; }

        String describe() {
            return "required=" + peakRequiredBytes + " bytes (APK staging=" + apkBytes
                    + ", needed extracted resources=" + extractionBytes + ", reserve=" + reserveBytes
                    + "), available=" + availableBytes + " bytes, shortfall=" + shortfallBytes();
        }
    }

    private static long saturatedSum(long a, long b, long c) {
        long limit = Long.MAX_VALUE;
        if (a > limit - b) return limit;
        long partial = a + b;
        return partial > limit - c ? limit : partial + c;
    }

    /**
     * Peak extra space while an old APK is staged and only the still-missing
     * canonical components are extracted. The picker's temporary APK copy is
     * deleted after extraction; existing valid resources are never rewritten.
     */
    static SpaceBudget planSpace(long availableBytes, long apkBytes, long extractionBytes) {
        return new SpaceBudget(availableBytes, Math.max(0, apkBytes), Math.max(0, extractionBytes), IMPORT_RESERVE_BYTES);
    }

    /** Examines ZIP member names only; no extraction or hashing of large members. */
    static long estimateExtractionBytes(ResourceContract contract, File apk,
                                        boolean gameNeeded, boolean texturesNeeded) throws IOException {
        long bytes = 0;
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry game = zip.getEntry(IPA_MEMBER);
            boolean hasGame = game != null && !game.isDirectory();
            boolean hasTextures = false;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().startsWith(TEXTURE_ROOT)) {
                    hasTextures = true;
                    break;
                }
            }
            if (gameNeeded && hasGame) bytes += contract.gameSize;
            if (texturesNeeded && hasTextures) bytes += contract.textureBytes;
        }
        return bytes;
    }

    static final class Result {
        boolean gameFound, texturesFound;
        boolean gameImported, gameReused;
        boolean texturesImported, texturesReused;
        String gameError, texturesError;

        boolean anyUsable() {
            return gameImported || gameReused || texturesImported || texturesReused;
        }

        boolean complete() {
            return gameError == null && texturesError == null;
        }

        String describe() {
            return "gameFound=" + gameFound + " gameImported=" + gameImported + " gameReused=" + gameReused
                    + " texturesFound=" + texturesFound + " texturesImported=" + texturesImported
                    + " texturesReused=" + texturesReused + " gameError=" + gameError
                    + " texturesError=" + texturesError;
        }
    }

    private ResourceImportCore() {}

    static Result importApk(ResourceStoreCore store, ResourceContract contract, File apk,
                            SignerValidator validator) throws IOException {
        if (apk == null || !apk.isFile() || apk.length() <= 0 || apk.length() > MAX_APK_BYTES) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "The selected file is not an old DeadSpaceMobile APK within the 1.5 GB import limit");
        }
        if (validator != null) validator.validate(apk);
        Result result = new Result();
        try (ZipFile zip = new ZipFile(apk)) {
            Set<String> names = new HashSet<>();
            boolean textureNamespace = false;
            int count = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!names.add(name) || ++count > 50000) {
                    throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                            "Selected APK has duplicate or excessive archive members");
                }
                if (name.startsWith(TEXTURE_ROOT) && !entry.isDirectory()) textureNamespace = true;
            }
            final ZipEntry gameEntry = zip.getEntry(IPA_MEMBER);
            result.gameFound = gameEntry != null && !gameEntry.isDirectory();
            result.texturesFound = textureNamespace;
            if (!result.gameFound && !result.texturesFound) {
                throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                        "The selected APK contains neither the original bundled game nor 4x textures. " +
                                "It cannot restore resources; choose an old DATA or HD APK, or install DATA/FULL.");
            }
            if (result.gameFound) {
                try {
                    ResourceStoreCore.PublishResult published = store.publishGame(contract, "imported-old-apk",
                            () -> zip.getInputStream(gameEntry));
                    result.gameImported = !published.reused;
                    result.gameReused = published.reused;
                } catch (InterruptedIOException interrupted) {
                    throw interrupted;
                } catch (ResourceException error) {
                    result.gameError = error.getMessage();
                } catch (IOException error) {
                    result.gameError = "Original IPA could not be read: " + error.getMessage();
                }
            }
            if (result.texturesFound) {
                try {
                    ResourceStoreCore.PublishResult published = store.publishTextures(contract, "imported-old-apk",
                            name -> {
                                ZipEntry entry = textureEntry(zip, contract, name);
                                if (entry == null) throw new FileNotFoundException(name);
                                return zip.getInputStream(entry);
                            });
                    result.texturesImported = !published.reused;
                    result.texturesReused = published.reused;
                } catch (InterruptedIOException interrupted) {
                    throw interrupted;
                } catch (ResourceException error) {
                    result.texturesError = error.getMessage()
                            + (error.affected.isEmpty() ? "" : " [" + error.affected + "]");
                } catch (IOException error) {
                    result.texturesError = "4x textures could not be read: " + error.getMessage();
                }
            }
        } catch (ZipException error) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "Selected file is not a readable APK/ZIP archive", error);
        }
        if (!result.anyUsable()) {
            List<String> problems = new ArrayList<>();
            if (result.gameError != null) problems.add("game: " + result.gameError);
            if (result.texturesError != null) problems.add("textures: " + result.texturesError);
            ResourceException.Kind kind = result.gameFound && result.gameError != null
                    ? ResourceException.Kind.GAME_CORRUPT : ResourceException.Kind.TEXTURES_CORRUPT;
            throw new ResourceException(kind,
                    "Selected APK does not contain compliant canonical resources: " + problems, problems);
        }
        return result;
    }

    private static ZipEntry textureEntry(ZipFile zip, ResourceContract contract, String name) {
        if (!contract.textures.containsKey(name)) return null;
        ZipEntry flat = zip.getEntry(TEXTURE_ROOT + name);
        if (flat != null && !flat.isDirectory()) return flat;
        ZipEntry tier = zip.getEntry(TEXTURE_ROOT + "4x/" + name);
        return tier != null && !tier.isDirectory() ? tier : null;
    }
}
