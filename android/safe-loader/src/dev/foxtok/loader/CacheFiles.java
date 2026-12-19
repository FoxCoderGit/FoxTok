package dev.foxtok.loader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Atomic, verified preparation of the two exact cache entries used by embedded LSPatch. */
public final class CacheFiles {
    private CacheFiles() {}

    public static synchronized File prepare(File apk, File cache, String moduleHash, String coreHash) throws Exception {
        if (!moduleHash.matches("[a-f0-9]{64}") || !coreHash.matches("[a-f0-9]{64}")) throw new IOException("Invalid trust metadata");
        File root = cache.getCanonicalFile();
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cache unavailable");
        File lock = scoped(root, ".foxtok-loader.lock");
        try (FileChannel channel = FileChannel.open(lock.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = channel.lock(); ZipFile zip = new ZipFile(apk)) {
            prepareEntry(zip, apk, root, "assets/lspatch/origin.apk", "lspatch/origin", coreHash, false);
            return prepareEntry(zip, apk, root, "assets/lspatch/modules/dev.foxtok.app.apk", "lspatch/dev.foxtok.app", moduleHash, true);
        }
    }

    private static File scoped(File root, String name) throws IOException {
        File result = new File(root, name).getCanonicalFile();
        if (!result.toPath().startsWith(root.toPath()) || result.equals(root)) throw new IOException("Cache path escapes application cache");
        return result;
    }

    private static File prepareEntry(ZipFile zip, File source, File root, String name, String directory,
                                     String expectedHash, boolean alwaysHash) throws Exception {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.getSize() <= 0) throw new IOException("Missing embedded APK");
        File folder = scoped(root, directory);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot prepare cache directory");
        File target = scoped(root, directory + "/" + entry.getCrc() + ".apk");
        File proof = scoped(root, directory + "/foxtok-verified");
        String stamp = expectedHash + ":" + entry.getSize() + ":" + target.lastModified() + ":" + source.length() + ":" + source.lastModified();
        boolean valid = target.isFile() && target.length() == entry.getSize();
        if (valid) {
            if (alwaysHash || !proof.isFile() || proof.length() > 512 ||
                    !new String(Files.readAllBytes(proof.toPath()), StandardCharsets.UTF_8).equals(stamp)) {
                valid = hash(target).equals(expectedHash);
            }
        }
        if (!valid) {
            File part = File.createTempFile("foxtok-", ".part", folder);
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long count = 0;
                try (InputStream input = zip.getInputStream(entry); FileOutputStream output = new FileOutputStream(part)) {
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = input.read(buffer)) != -1) {
                        count += n;
                        if (count > entry.getSize()) throw new IOException("Embedded APK exceeds declared size");
                        digest.update(buffer, 0, n); output.write(buffer, 0, n);
                    }
                    output.getFD().sync();
                }
                if (count != entry.getSize() || !hex(digest.digest()).equals(expectedHash)) throw new IOException("Embedded APK integrity mismatch");
                if (!part.setReadOnly()) throw new IOException("Cannot protect cached executable");
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(part.toPath()); }
        }
        if (!target.setReadOnly()) throw new IOException("Cannot protect cached executable");
        String currentStamp = expectedHash + ":" + entry.getSize() + ":" + target.lastModified() + ":" + source.length() + ":" + source.lastModified();
        if (!alwaysHash && (!valid || !proof.isFile() || proof.length() > 512 ||
                !new String(Files.readAllBytes(proof.toPath()), StandardCharsets.UTF_8).equals(currentStamp))) {
            File part = File.createTempFile("foxtok-proof-", ".part", folder);
            try {
                try (FileOutputStream output = new FileOutputStream(part)) {
                    output.write(currentStamp.getBytes(StandardCharsets.UTF_8)); output.getFD().sync();
                }
                Files.move(part.toPath(), proof.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(part.toPath()); }
        }
        return target;
    }

    public static String hash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[65536]; int n;
            while ((n = input.read(buffer)) != -1) digest.update(buffer, 0, n);
        }
        return hex(digest.digest());
    }
    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return out.toString();
    }
}
