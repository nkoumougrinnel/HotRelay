package com.example.hotrelay.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Événements d'une session hôte, et statut de session vu par la file (ajouts §2). */
public class HostJournalTest {

    private static final String S = "0d9c1f5e-7a4b-4c2d-9e8f-1a2b3c4d5e6f";

    private final List<JournalEvent> out = new ArrayList<>();
    private final HostJournal journal = new HostJournal(S, "Hote", "192.168.43.1", 1000, out::add);

    @Test
    public void demarrageSessionPuisHote() throws Exception {
        journal.start();
        assertEquals(2, out.size());
        assertEquals("/api/sessions/" + S, out.get(0).path);
        assertEquals("Hote", out.get(0).payload.getString("hostName"));
        assertEquals("192.168.43.1", out.get(0).payload.getString("hostIp"));
        assertEquals("1970-01-01T00:00:01Z", out.get(0).payload.getString("startedAt"));
        assertTrue(out.get(0).payload.isNull("endedAt"));
        assertEquals("HOST", out.get(1).payload.getString("role"));
        assertEquals(0, out.get(1).payload.getInt("deviceId"));
    }

    @Test
    public void rappelSansFin() {
        journal.start();
        journal.heartbeat();
        assertTrue(out.get(2).payload.isNull("endedAt"));
        assertEquals("session:" + S, out.get(2).key);
    }

    @Test
    public void departAvecRaisonCourte() throws Exception {
        journal.participantJoined(1, "Client", 2000);
        journal.participantLeft(1, "Client", 9000, "silence de 15012 ms");
        JournalEvent left = out.get(1);
        assertEquals("silence", left.payload.getString("leftReason"));
        assertEquals("1970-01-01T00:00:02Z", left.payload.getString("joinedAt"));
        assertTrue(left.isFinal());
    }

    @Test
    public void finFermeToutLeMonde() throws Exception {
        journal.start();
        journal.participantJoined(1, "Client", 2000);
        out.clear();
        journal.end(10_000, "arrêt demandé");
        assertEquals(3, out.size()); // client encore là, hôte, session
        assertEquals("fin de session", out.get(0).payload.getString("leftReason"));
        assertEquals("arrêt demandé", out.get(1).payload.getString("leftReason"));
        assertFalse(out.get(2).payload.isNull("endedAt"));
        journal.heartbeat(); // plus rien après la fin
        journal.end(20_000, "encore");
        assertEquals(3, out.size());
    }

    @Test
    public void fileFinaleSessionTermineeMalgreUnRappelTardif() {
        JournalQueue q = new JournalQueue();
        journal.start();
        journal.end(10_000, "arrêt demandé");
        for (JournalEvent e : out) q.add(e);
        q.add(JournalEvents.session(S, "Hote", "192.168.43.1", 1000, 0)); // rappel en retard
        JournalEvent session = null;
        for (JournalEvent e : q.list()) if (e.kind == JournalEvent.Kind.SESSION) session = e;
        assertFalse(session.payload.isNull("endedAt")); // le serveur affichera « Terminée »
    }

    @Test
    public void nomVideRemplace() throws Exception {
        journal.participantJoined(3, "  ", 2000);
        assertEquals("sans nom", out.get(0).payload.getString("name"));
    }
}
