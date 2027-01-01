package com.example.hotrelay.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.hotrelay.session.TransferRecordFactory;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Envoi et reprise (§7.3), avec un faux serveur et une fausse horloge. */
public class JournalPumpTest {

    private static final String S = "0d9c1f5e-7a4b-4c2d-9e8f-1a2b3c4d5e6f";
    private static final String URL = "http://192.168.43.112:8080";

    /** Faux serveur : répond les codes prévus, dans l'ordre, et note les adresses appelées. */
    static final class FakeServer implements HttpSender {
        final Deque<Integer> codes = new ArrayDeque<>();
        final List<String> calls = new ArrayList<>();
        final List<String> keys = new ArrayList<>();
        int fallback = 204;

        @Override
        public int put(String url, String apiKey, String json) {
            calls.add(url);
            keys.add(apiKey);
            return codes.isEmpty() ? fallback : codes.poll();
        }

        @Override
        public int get(String url) {
            return 200;
        }
    }

    private final JournalQueue queue = new JournalQueue();
    private final FakeServer server = new FakeServer();
    private final JournalPump pump = new JournalPump(queue, server);

    private void fill() {
        queue.add(JournalEvents.session(S, "Hote", null, 1000, 0));
        queue.add(JournalEvents.participant(S, 0, "Hote", true, 1000, 0, null));
        queue.add(JournalEvents.transfer(S, TransferRecordFactory.record(16777217, "COMPLETED", 100)));
    }

    @Test
    public void toutPartDansLOrdre() {
        fill();
        long now = 0;
        while (!queue.isEmpty()) assertEquals(0, pump.step(URL, "cle", now).nextDelayMs);
        assertEquals(URL + "/api/sessions/" + S, server.calls.get(0));
        assertEquals(URL + "/api/sessions/" + S + "/participants/0", server.calls.get(1));
        assertEquals(URL + "/api/sessions/" + S + "/transfers/16777217", server.calls.get(2));
        assertEquals("cle", server.keys.get(0));
        assertEquals(-1, pump.step(URL, "cle", now).nextDelayMs); // file vide
    }

    @Test
    public void serveurCoupeAttentes1_2_5_10_30() {
        fill();
        server.fallback = HttpSender.NO_RESPONSE;
        long now = 0;
        long[] expected = {1000, 2000, 5000, 10000, 30000, 30000};
        for (long delay : expected) {
            JournalPump.Result r = pump.step(URL, "", now);
            assertEquals(delay, r.nextDelayMs);
            assertFalse(r.reachable);
            // avant l'heure : aucun appel, on dit juste combien attendre
            int calls = server.calls.size();
            assertEquals(delay - 1, pump.step(URL, "", now + 1).nextDelayMs);
            assertEquals(calls, server.calls.size());
            now += delay;
        }
        assertEquals(3, queue.size()); // rien de perdu
        assertTrue(pump.isFailing());
        server.fallback = 204; // le serveur revient
        assertEquals(0, pump.step(URL, "", now).nextDelayMs);
        assertEquals(2, queue.size());
        assertFalse(pump.isFailing());
    }

    @Test
    public void erreurServeur5xxCommeUneCoupure() {
        fill();
        server.codes.add(503);
        assertEquals(1000, pump.step(URL, "", 0).nextDelayMs);
        assertEquals(3, queue.size());
    }

    @Test
    public void cleRefuseeArreteEtGardeLaFile() {
        fill();
        server.codes.add(401);
        JournalPump.Result r = pump.step(URL, "mauvaise", 0);
        assertTrue(r.stopped);
        assertEquals(3, queue.size());
    }

    @Test
    public void json400AbandonneLEvenement() {
        fill();
        server.codes.add(400);
        pump.step(URL, "", 0);
        assertEquals(2, queue.size());
    }

    @Test
    public void session404RemisEnFinPuisAbandonneApres5Essais() {
        queue.add(JournalEvents.participant(S, 1, "Client", false, 1000, 0, null));
        queue.add(JournalEvents.session(S, "Hote", null, 1000, 0));
        server.codes.add(404);
        pump.step(URL, "", 0);
        assertEquals(JournalEvent.Kind.SESSION, queue.head().kind); // la session passe devant
        pump.step(URL, "", 0); // session enregistrée
        assertEquals(1, queue.size());

        // Session jamais connue : 5 essais puis abandon
        server.fallback = 404;
        long now = 0;
        for (int i = 0; i < JournalPump.MAX_NOT_FOUND && !queue.isEmpty(); i++) {
            now += 1000;
            pump.step(URL, "", now);
        }
        assertTrue(queue.isEmpty());
    }
}
