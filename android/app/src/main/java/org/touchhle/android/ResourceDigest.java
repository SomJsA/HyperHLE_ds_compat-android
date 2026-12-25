package org.touchhle.android;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Streaming SHA-256 helpers shared by the managed resource store. API 21. */
final class ResourceDigest {
    private ResourceDigest() {}

    static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IOException("SHA-256 is unavailable", error);
        }
    }

    static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        String alphabet = "0123456789abcdef";
        for (int i = 0; i < bytes.length; i++) {
            chars[2 * i] = alphabet.charAt((bytes[i] & 255) >>> 4);
            chars[2 * i + 1] = alphabet.charAt(bytes[i] & 15);
        }
        return new String(chars);
    }

    static void checkpoint() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Resource operation cancelled");
        }
    }

    static String sha256(File file) throws IOException {
        MessageDigest digest = sha256();
        byte[] buffer = new byte[1024 * 1024];
        int count;
        try (InputStream input = new FileInputStream(file)) {
            while ((count = input.read(buffer)) != -1) {
                checkpoint();
                digest.update(buffer, 0, count);
            }
        }
        return hex(digest.digest());
    }
}
