package com.example.hotrelay.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.example.hotrelay.session.RouterHarness;
import com.example.hotrelay.session.TransferRecord;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Vérification de bout en bout avec le vrai serveur (server/). Ignorée si aucun serveur n'est
 * indiqué ; pour la lancer :
 *
 * <pre>HOTRELAY_SERVER_URL=http://localhost:8080 ./gradlew testDebugUnitTest --tests '*JournalServerCheck*'</pre>
 *
 * Le vrai code de l'app (relais, journal de session, file, envoi HTTP) parle au vrai serveur.
 */
public class JournalServerCheck {

    private static final String URL_ENV = System.getenv("HOTRELAY_SERVER_URL");

    @Test
    public void sessionComplete() throws Exception {
        assumeTrue("HOTRELAY_SERVER_URL non défini", URL_ENV != null);
        String base = JournalUrl.normalize(URL_ENV);
        String sid = UUID.randomUUID().toString();
        JournalQueue queue = new JournalQueue();
        HostJournal journal = new HostJournal(sid, "Hote Verif", "192.168.43.1",
                System.currentTimeMillis() - 60_000, queue::add);

        journal.start();
        journal.participantJoined(1, "Client Un", System.currentTimeMillis() - 50_000);
        journal.participantJoined(2, "Client Deux", System.currentTimeMillis() - 40_000);
        RouterHarness h = new RouterHarness(journal);
        h.completeTransfer(1, 2, (1 << 24) | 1, "verif.bin", 5000);
        h.unreachableTransfer(1, 2, (1 << 24) | 2, "perdu.bin", 2000);
        journal.participantLeft(2, "Client Deux", System.currentTimeMillis(), "silence de 15000 ms");
        journal.heartbeat();
        journal.end(System.currentTimeMillis(), "arrêt demandé");
        journal.heartbeat(); // après la fin : ignoré

        JournalPump pump = new JournalPump(queue, new UrlConnectionSender());
        drain(pump, queue, base);

        JSONObject s = getJson(base + "/api/sessions/" + sid);
        assertEquals("ENDED", s.getString("status"));
        assertEquals(3, s.getInt("participantsCount"));
        JSONArray transfers = s.getJSONArray("transfers");
        assertEquals(2, transfers.length());
        for (int i = 0; i < transfers.length(); i++) {
            JSONObject t = transfers.getJSONObject(i);
            if (t.getInt("transferId") == ((1 << 24) | 1)) {
                assertEquals(TransferRecord.COMPLETED, t.getString("state"));
                assertEquals(64, t.getString("sha256").length());
            } else {
                assertEquals(TransferRecord.FAILED, t.getString("state"));
                assertEquals(TransferRecord.UNREACHABLE, t.getString("error"));
            }
        }

        // Tout renvoyer : aucune ligne en plus (PUT idempotents)
        journal = new HostJournal(sid, "Hote Verif", "192.168.43.1", System.currentTimeMillis() - 60_000, queue::add);
        journal.start();
        new RouterHarness(journal).completeTransfer(1, 2, (1 << 24) | 1, "verif.bin", 5000);
        drain(pump, queue, base);
        s = getJson(base + "/api/sessions/" + sid);
        assertEquals(2, s.getJSONArray("transfers").length());
        assertEquals("ENDED", s.getString("status")); // le renvoi sans fin ne rouvre pas
    }

    @Test
    public void serveurInjoignablePuisDeRetour() throws Exception {
        assumeTrue("HOTRELAY_SERVER_URL non défini", URL_ENV != null);
        String base = JournalUrl.normalize(URL_ENV);
        String sid = UUID.randomUUID().toString();
        JournalQueue queue = new JournalQueue();
        HostJournal journal = new HostJournal(sid, "Hote Coupure", null, System.currentTimeMillis(), queue::add);
        journal.start();
        JournalPump pump = new JournalPump(queue, new UrlConnectionSender());

        // Port fermé : pas de réponse, la file garde tout
        JournalPump.Result r = pump.step("http://127.0.0.1:9", "", System.currentTimeMillis());
        assertEquals(1000, r.nextDelayMs);
        assertEquals(2, queue.size());

        // Le serveur « revient » : tout part
        queue.head().nextAttemptAt = 0;
        drain(pump, queue, base);
        assertEquals("ACTIVE", getJson(base + "/api/sessions/" + sid).getString("status"));
    }

    private static void drain(JournalPump pump, JournalQueue queue, String base) {
        for (int i = 0; i < 200 && !queue.isEmpty(); i++) {
            JournalPump.Result r = pump.step(base, "", System.currentTimeMillis());
            assertTrue("le serveur doit répondre", r.reachable);
        }
        assertTrue(queue.isEmpty());
    }

    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            c.disconnect();
        }
    }
}
