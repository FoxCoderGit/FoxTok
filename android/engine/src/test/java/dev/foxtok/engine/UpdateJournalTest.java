package dev.foxtok.engine;
import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
public class UpdateJournalTest {
    @Test public void missingTrialRestoresPreviousWithoutReplayingItAsCandidate() throws Exception {
        var dir = Files.createTempDirectory("foxtok-missing").toFile();
        var journal = new UpdateJournal(dir);
        journal.stage(10,"verified",new byte[]{1});
        journal.beginLaunch();
        journal.healthy();
        journal.stage(11,"missing",new byte[]{2});
        Files.delete(dir.toPath().resolve("missing.json"));
        journal = new UpdateJournal(dir);
        assertArrayEquals(new byte[]{1}, journal.beginLaunch());
        assertEquals("missing",journal.rejectedId());
        assertEquals("verified",journal.activeId());
        assertEquals(11,journal.highWater());
        assertFalse(journal.stage(11,"retry",new byte[]{2}));
    }
    @Test public void rejectedFactoryDoesNotRestartUntilNewCandidateArrives() throws Exception {
        var dir=Files.createTempDirectory("foxtok-factory").toFile();
        var journal=new UpdateJournal(dir);
        journal.stage(1,"factory",new byte[]{1});
        journal.beginLaunch();
        journal.beginLaunch();
        assertNull(journal.beginLaunch());
        journal=new UpdateJournal(dir);
        assertEquals("factory",journal.rejectedId());
        assertNull(journal.beginLaunch());
        assertTrue(journal.stage(2,"replacement",new byte[]{2}));
        assertArrayEquals(new byte[]{2},journal.beginLaunch());
    }
    @Test public void duplicateFailureNotificationsKeepRecoveryConfirmed() throws Exception {
        var dir=Files.createTempDirectory("foxtok-recovery").toFile();
        var j=new UpdateJournal(dir);
        j.stage(1,"good",new byte[]{1});j.beginLaunch();j.healthy();
        j.stage(2,"bad",new byte[]{2});j.beginLaunch();
        j.rejectActive();j.rejectActive();
        assertEquals("good",j.activeId());assertTrue(j.isConfirmed());
        for(int i=0;i<3;i++) {
            j=new UpdateJournal(dir);
            assertArrayEquals(new byte[]{1},j.beginLaunch());
            assertTrue(j.isConfirmed());assertEquals(2,j.highWater());
        }
    }
    @Test public void twoInterruptedTrialsRollbackWithoutPermittingNetworkDowngrade() throws Exception {
        var dir = Files.createTempDirectory("foxtok-journal").toFile();
        var j = new UpdateJournal(dir);
        assertTrue(j.stage(1,"rules-1",new byte[]{1})); assertArrayEquals(new byte[]{1},j.beginLaunch()); j.healthy();
        assertTrue(j.stage(2,"rules-2",new byte[]{2})); assertArrayEquals(new byte[]{2},j.beginLaunch());
        j = new UpdateJournal(dir); assertArrayEquals(new byte[]{2},j.beginLaunch());
        j = new UpdateJournal(dir); assertArrayEquals(new byte[]{1},j.beginLaunch());
        assertEquals("rollback",j.status()); assertEquals(2,j.highWater()); assertFalse(j.stage(1,"replay",new byte[]{3}));
        assertFalse(j.stage(2,"same-sequence",new byte[]{3})); assertTrue(j.stage(3,"rules-3",new byte[]{3}));
    }
    @Test public void failedFirstPackageFallsBackToNoHooksAndHealthyLaunchClearsCounter() throws Exception {
        var j=new UpdateJournal(Files.createTempDirectory("foxtok-safe").toFile());j.stage(1,"bad",new byte[]{1});j.beginLaunch();j.beginLaunch();assertNull(j.beginLaunch());
        assertEquals("rollback",j.status()); j.stage(2,"good",new byte[]{2});j.beginLaunch();j.healthy();
        assertArrayEquals(new byte[]{2},j.beginLaunch());j.healthy();assertArrayEquals(new byte[]{2},j.beginLaunch());
    }
    @Test public void tamperingAndUntrustedKeyAreRejected() throws Exception {
        var gen=KeyPairGenerator.getInstance("EC");gen.initialize(256);var pair=gen.generateKeyPair();
        byte[] bytes="{\"schema\":1,\"notes\":\"Проверка\"}".getBytes(StandardCharsets.UTF_8);
        var sig=Signature.getInstance("SHA256withECDSA");sig.initSign(pair.getPrivate());sig.update(bytes);
        String payload=Base64.getEncoder().encodeToString(bytes),signature=Base64.getEncoder().encodeToString(sig.sign());
        var v=new EnvelopeVerifier(Map.of("key",Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())));
        assertArrayEquals(bytes,v.verify("key",payload,signature));
        assertThrows(Exception.class,()->v.verify("other",payload,signature));
        assertThrows(Exception.class,()->v.verify("key",Base64.getEncoder().encodeToString("modified".getBytes()),signature));
    }
    @Test public void quickRestartsDoNotDiscardAConfirmedPackage() throws Exception {
        var dir=Files.createTempDirectory("foxtok-confirmed").toFile();
        var j=new UpdateJournal(dir);j.stage(1,"confirmed",new byte[]{1});j.beginLaunch();j.healthy();
        for(int i=0;i<4;i++) {
            j=new UpdateJournal(dir);assertArrayEquals(new byte[]{1},j.beginLaunch());
            assertTrue(j.isConfirmed());assertEquals("healthy",j.status());
        }
    }
}
