package org.touchhle.android;

import java.io.File;
import java.io.IOException;

/** Removes only generated texture caches. Saves, marker sources and IPA files are outside this scope. */
final class TextureCacheMaintenance {
    private static final String[] GENERATED_DIRECTORIES = {
            "touchHLE_pvrtc_cache",
            "touchHLE_textures"
    };

    private TextureCacheMaintenance() {}

    static final class Summary {
        final int files;
        final long bytes;

        Summary(int files, long bytes) {
            this.files = files;
            this.bytes = bytes;
        }
    }

    static Summary clearGeneratedCaches(File selectedRoot) throws IOException {
        File root = selectedRoot.getCanonicalFile();
        if (!root.isDirectory()) return new Summary(0, 0);
        int files = 0;
        long bytes = 0;
        for (String name : GENERATED_DIRECTORIES) {
            File target = new File(root, name).getCanonicalFile();
            if (!root.equals(target.getParentFile())) {
                throw new IOException("Texture cache escaped the selected data root");
            }
            if (!target.exists()) continue;
            if (isLinked(target)) {
                throw new IOException("Refusing linked texture cache: " + name);
            }
            Summary deleted = deleteTree(target, root);
            files += deleted.files;
            bytes += deleted.bytes;
        }
        return new Summary(files, bytes);
    }

    private static boolean isLinked(File file) throws IOException {
        return !file.getCanonicalFile().equals(file.getAbsoluteFile());
    }

    private static boolean isWithin(File root, File child) throws IOException {
        String rootPath = root.getCanonicalPath();
        String childPath = child.getCanonicalPath();
        return childPath.equals(rootPath)
                || childPath.startsWith(rootPath + File.separator);
    }

    private static Summary deleteTree(File file, File allowedRoot) throws IOException {
        if (isLinked(file)) {
            throw new IOException("Refusing linked texture cache entry: " + file.getName());
        }
        int files = 0;
        long bytes = 0;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) throw new IOException("Cannot list texture cache: " + file);
            for (File child : children) {
                if (isLinked(child) || !isWithin(allowedRoot, child)) {
                    throw new IOException("Texture cache entry escaped its root");
                }
                Summary deleted = deleteTree(child, allowedRoot);
                files += deleted.files;
                bytes += deleted.bytes;
            }
        } else {
            bytes = Math.max(0, file.length());
            files = 1;
        }
        if (!file.delete()) throw new IOException("Cannot remove texture cache entry: " + file);
        return new Summary(files, bytes);
    }
}
