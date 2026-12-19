package dev.foxtok.engine;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;

/** Single-main-process journal. New rules run only on the next launch; two failed trials roll back. */
public final class UpdateJournal {
    private final File dir;
    private final Properties state = new Properties();
    public UpdateJournal(File dir) throws IOException {
        this.dir = dir; if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create journal");
        var file = new File(dir, "state.properties");
        if (file.exists()) try (var in = new FileInputStream(file)) { state.load(in); }
    }
    private String get(String k) { return state.getProperty(k, ""); }
    private long number(String k) { return Long.parseLong(state.getProperty(k, "0")); }
    private void put(String k, Object v) { state.setProperty(k, String.valueOf(v)); }
    private static void atomic(File target, byte[] bytes) throws IOException {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (var out = new FileOutputStream(temp)) { out.write(bytes); out.getFD().sync(); }
        try { Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING); }
    }
    private void save() throws IOException { var out = new ByteArrayOutputStream(); state.store(out, "FoxTok update journal"); atomic(new File(dir, "state.properties"), out.toByteArray()); }
    public synchronized long highWater() { return number("highWater"); }
    public synchronized String status() { return get("status").isEmpty() ? "healthy" : get("status"); }
    public synchronized String activeId() { return get("active"); }
    public synchronized String pendingId() { return get("candidate"); }
    public synchronized String rejectedId() { return get("rejected"); }
    public synchronized boolean isConfirmed() { return !Boolean.parseBoolean(get("pending")); }
    public synchronized boolean stage(long sequence, String id, byte[] envelope) throws IOException {
        if (sequence <= highWater() || !id.matches("[a-z0-9][a-z0-9._-]{0,79}") || new File(dir, id + ".json").exists()) return false;
        // The immutable package is committed first. An interrupted write cannot activate partial bytes.
        atomic(new File(dir, id + ".json"), envelope);
        put("candidate", id); put("candidateSequence", sequence); put("highWater", sequence); save(); return true;
    }
    public synchronized byte[] beginLaunch() throws IOException {
        if (!get("candidate").isEmpty()) {
            put("previous", get("lastGood")); put("active", get("candidate")); put("candidate", "");
            put("attempts", 0); put("trial", true); put("pending", false); put("status", "healthy");
        }
        if (Boolean.parseBoolean(get("pending"))) put("attempts", number("attempts") + 1);
        if (number("attempts") >= 2) {
            rejectActive();
        }
        // A confirmed package is not a new trial on every ordinary restart. Otherwise
        // two quick user force-stops could discard an already confirmed release.
        put("pending", Boolean.parseBoolean(get("trial"))); save();
        try {
            return activeBytes();
        } catch (NoSuchFileException missing) {
            rejectActive();
            try { return activeBytes(); }
            catch (NoSuchFileException previousMissing) { return null; }
        }
    }
    public synchronized byte[] activeBytes() throws IOException { return get("active").isEmpty() ? null : Files.readAllBytes(new File(dir, get("active") + ".json").toPath()); }
    public synchronized void healthy() throws IOException { put("pending", false); put("attempts", 0); put("trial", false); put("lastGood", get("active")); save(); }
    public synchronized void rejectActive() throws IOException {
        // Error propagation may reject the same trial at both the loader and lifecycle boundary.
        // Recovery must not itself be rejected by that second notification.
        if ("rollback".equals(get("status")) && !Boolean.parseBoolean(get("trial"))) return;
        put("rejected", get("active")); put("active", get("previous")); put("previous", "");
        put("lastGood", get("active"));
        put("pending", false); put("trial", false); put("attempts", 0); put("status", "rollback"); save();
    }
}
