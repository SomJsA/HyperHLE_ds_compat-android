package org.touchhle.android;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Desktop JDK test. Run with a read-only Documents fixture and a NEW output path. */
public final class SaveModuleRegressionTest {
    private static void require(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static int mask(SaveSettingsEditor.Snapshot state) {
        return (state.attack ? 1 : 0) | (state.defense ? 2 : 0) | (state.loot ? 4 : 0);
    }

    private static byte[] zipBytes(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry("Documents/var/" + name);
        if (entry == null) throw new AssertionError("Missing backup entry " + name);
        try (InputStream in = zip.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static byte[] save(File base, int bits, Map<String, byte[]> companions) throws Exception {
        Path dir = SaveArchiveCore.documents(base).toPath().resolve("var");
        Path settings = dir.resolve("settings.sb");
        byte[] before = Files.readAllBytes(settings);
        File backup = SaveSettingsEditor.save(base, (bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0);
        try (ZipFile zip = new ZipFile(backup)) {
            require(Arrays.equals(zipBytes(zip, "settings.sb"), before), "backup of settings");
            for (Map.Entry<String, byte[]> file : companions.entrySet()) {
                String name = file.getKey();
                require(Arrays.equals(zipBytes(zip, name), file.getValue()), "backup " + name);
                require(Arrays.equals(Files.readAllBytes(dir.resolve(name)), file.getValue()), "changed " + name);
            }
        }
        SaveArchiveCore.validateSbin(settings.toFile());
        SaveSettingsEditor.Snapshot reloaded = SaveSettingsEditor.read(base);
        require(reloaded.complete && mask(reloaded) == bits, "cold module read " + bits);
        return Files.readAllBytes(settings);
    }

    public static void main(String[] args) throws Exception {
        Path original = Paths.get(args[0]).toRealPath().resolve("var");
        Path dest = Paths.get(args[1]).toAbsolutePath().normalize();
        require(!dest.startsWith(original) && !Files.exists(dest), "use new output outside fixture");
        File base = Files.createDirectory(dest).toFile();
        Path var = Files.createDirectories(SaveArchiveCore.documents(base).toPath().resolve("var"));
        Map<String, byte[]> companions = new TreeMap<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(original, "*.sb")) {
            for (Path src : files) {
                String name = src.getFileName().toString();
                Files.copy(src, var.resolve(name));
                if (!name.equals("settings.sb")) companions.put(name, Files.readAllBytes(src));
            }
        }
        Path settings = var.resolve("settings.sb");
        byte[] stock = Files.readAllBytes(settings);
        Map<String, String> originalValues = SaveScalarEditor.readFields(settings.toFile());
        SaveSettingsEditor.Snapshot initial = SaveSettingsEditor.read(base);
        System.out.println("initial: " + mask(initial) + " missing=" + initial.missing);
        byte[][] canonical = new byte[8][];
        for (int i = 0; i < 8; i++) {
            canonical[i] = save(base, i, companions);
            Files.write(dest.resolve("mask-" + i + ".sb"), canonical[i], StandardOpenOption.CREATE_NEW);
            require(SaveScalarEditor.readFields(settings.toFile()).entrySet().containsAll(originalValues.entrySet()),
                    "non-module settings preserved");
        }
        for (int from = 0; from < 8; ++from) {
            for (int to = 0; to < 8; ++to) {
                Files.write(settings, canonical[from]);
                require(Arrays.equals(save(base, to, companions), canonical[to]), "transition " + from + " -> " + to);
            }
        }
        byte[] broken = canonical[7].clone();
        broken[broken.length - 4] ^= 1;
        Files.write(settings, broken);
        try {
            SaveSettingsEditor.save(base, false, false, false);
            throw new AssertionError("bad checksum accepted");
        } catch (IOException expected) {
            require(Arrays.equals(Files.readAllBytes(settings), broken), "corrupt file overwritten");
        }
        Files.write(settings, canonical[0]);
        require(Arrays.equals(stock, Files.readAllBytes(original.resolve("settings.sb"))), "fixture touched");
        System.out.println("PASS 8 states, 64 transitions, 72 ZIP backups, " + companions.size()
                + " companions, corrupt input rejected. Size " + stock.length + " -> " + canonical[0].length);
    }
}
