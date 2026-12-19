import dev.foxtok.loader.CacheFiles;
import java.nio.file.*;
import java.io.*;
import java.util.zip.*;

/** Standalone JVM regression tests for interrupted extraction; no user or Android data. */
public class CacheFilesTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("foxtok-cache-test-");
        try {
            Path core = root.resolve("core.apk"), module = root.resolve("module.apk"), apk = root.resolve("source.apk"), cache = root.resolve("cache");
            Files.writeString(core, "test-core"); Files.writeString(module, "test-module");
            long moduleCrc;
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(apk))) {
                zip.putNextEntry(new ZipEntry("assets/lspatch/origin.apk")); zip.write(Files.readAllBytes(core)); zip.closeEntry();
                ZipEntry entry = new ZipEntry("assets/lspatch/modules/dev.foxtok.app.apk");
                zip.putNextEntry(entry); zip.write(Files.readAllBytes(module)); zip.closeEntry(); moduleCrc = entry.getCrc();
            }
            String moduleHash = CacheFiles.hash(module.toFile()), coreHash = CacheFiles.hash(core.toFile());
            CacheFiles.prepare(apk.toFile(), cache.toFile(), moduleHash, coreHash);
            Path target = cache.resolve("lspatch/dev.foxtok.app/" + moduleCrc + ".apk");
            check(CacheFiles.hash(target.toFile()).equals(moduleHash));
            target.toFile().setWritable(true); Files.write(target, new byte[0]);
            CacheFiles.prepare(apk.toFile(), cache.toFile(), moduleHash, coreHash);
            check(CacheFiles.hash(target.toFile()).equals(moduleHash));
            target.toFile().setWritable(true); Files.writeString(target, "bad!-module");
            check(Files.size(target) == Files.size(module));
            CacheFiles.prepare(apk.toFile(), cache.toFile(), moduleHash, coreHash);
            check(CacheFiles.hash(target.toFile()).equals(moduleHash));
            Path prefs = root.resolve("shared_prefs.xml"); Files.writeString(prefs, "preserve-settings");
            try { CacheFiles.prepare(apk.toFile(), cache.toFile(), "0".repeat(64), coreHash); throw new AssertionError("Expected hash rejection"); }
            catch (IOException expected) { check(expected.getMessage().contains("integrity")); }
            check(Files.readString(prefs).equals("preserve-settings"));
            System.out.println("Cache regression passed: extraction, zero-length recovery, same-size corruption, hash rejection, settings preserved.");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) { file.toFile().setWritable(true); Files.delete(file); }
            }
        }
    }
}
