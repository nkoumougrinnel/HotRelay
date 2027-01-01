package com.example.hotrelay.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.hotrelay.session.TransferRecordFactory;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** File persistante du journal (§7.2) : coalescence, ordre, fin jamais écrasée, disque. */
public class JournalQueueTest {

    private static final String S = "0d9c1f5e-7a4b-4c2d-9e8f-1a2b3c4d5e6f";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static JournalEvent transfer(int tid, String state, long done) {
        return JournalEvents.transfer(S, TransferRecordFactory.record(tid, state, done));
    }

    @Test
    public void memeCleUneSeuleEntreeDernierEtatGagne() {
        JournalQueue q = new JournalQueue();
        q.add(JournalEvents.session(S, "Hote", "192.168.43.1", 1000, 0));
        q.add(transfer(7, "SENDING", 10));
        q.add(transfer(7, "SENDING", 20));
        q.add(transfer(7, "SENDING", 30));
        assertEquals(2, q.size());
        assertEquals(30, q.list().get(1).payload.optLong("blocksDone"));
    }

    @Test
    public void laSessionResteDevantSesTransferts() {
        JournalQueue q = new JournalQueue();
        q.add(JournalEvents.session(S, "Hote", null, 1000, 0));
        q.add(transfer(7, "WAITING_ACCEPT", 0));
        q.add(JournalEvents.session(S, "Hote", null, 1000, 0)); // rappel des 30 s
        List<JournalEvent> l = q.list();
        assertEquals(JournalEvent.Kind.SESSION, l.get(0).kind);
        assertEquals(JournalEvent.Kind.TRANSFER, l.get(1).kind);
    }

    @Test
    public void uneProgressionNEcrasePasLaFin() {
        JournalQueue q = new JournalQueue();
        q.add(transfer(7, "COMPLETED", 100));
        q.add(transfer(7, "SENDING", 40));
        assertEquals(1, q.size());
        assertEquals("COMPLETED", q.head().payload.optString("state"));
    }

    @Test
    public void laFinRemplaceUneProgression() {
        JournalQueue q = new JournalQueue();
        q.add(transfer(7, "SENDING", 40));
        q.add(transfer(7, "FAILED", 40));
        assertEquals("FAILED", q.head().payload.optString("state"));
    }

    @Test
    public void leRappelDeSessionNEcrasePasEndedAt() {
        JournalQueue q = new JournalQueue();
        q.add(JournalEvents.session(S, "Hote", null, 1000, 5000));
        q.add(JournalEvents.session(S, "Hote", null, 1000, 0)); // rappel arrivé après la fin
        assertEquals(1, q.size());
        assertFalse(q.head().payload.isNull("endedAt"));
    }

    @Test
    public void fileTropPleineLesProgressionsPartentDabord() {
        JournalQueue q = new JournalQueue(3);
        q.add(JournalEvents.session(S, "Hote", null, 1000, 0));
        q.add(transfer(1, "SENDING", 5));
        q.add(transfer(2, "COMPLETED", 9));
        q.add(transfer(3, "COMPLETED", 9));
        assertEquals(3, q.size());
        for (JournalEvent e : q.list()) assertFalse(e.isProgress());
        q.add(transfer(4, "COMPLETED", 9)); // plus de progression : la plus ancienne part
        assertEquals(3, q.size());
        assertEquals(JournalEvent.Kind.TRANSFER, q.head().kind);
    }

    @Test
    public void relueApresRedemarrage() throws Exception {
        File f = tmp.newFile("journal-queue.jsonl");
        JournalQueue q = new JournalQueue();
        q.add(JournalEvents.session(S, "Hote « é »", null, 1000, 0));
        q.add(transfer(7, "SENDING", 4));
        q.save(f);
        assertFalse(new File(f.getPath() + ".tmp").exists()); // renommé, pas laissé de côté
        JournalQueue back = JournalQueue.load(f);
        assertEquals(2, back.size());
        assertEquals("Hote « é »", back.head().payload.getString("hostName"));
        assertEquals("transfer:" + S + ":7", back.list().get(1).key);
    }

    @Test
    public void ligneAbimeeIgnoree() throws Exception {
        File f = tmp.newFile("journal-queue.jsonl");
        JournalQueue q = new JournalQueue();
        q.add(JournalEvents.session(S, "Hote", null, 1000, 0));
        q.save(f);
        String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        Files.write(f.toPath(), (text + "{pas du json\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(1, JournalQueue.load(f).size());
    }

    @Test
    public void fichierAbsentFileVide() throws Exception {
        assertTrue(JournalQueue.load(new File(tmp.getRoot(), "absent.jsonl")).isEmpty());
    }
}
