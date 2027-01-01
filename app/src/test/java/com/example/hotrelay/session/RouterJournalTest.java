package com.example.hotrelay.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.protocol.HrpPacket;
import com.example.hotrelay.protocol.Messages;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Ce que le relais journalise (docs/journalisation.md §6, ajouts §3), sans réseau : un faux hôte
 * note les paquets relayés, une fausse horloge avance à la main.
 */
public class RouterJournalTest {

    private static final int A = 1, B = 2;
    private static final int TID = (A << 24) | 1;

    private final List<TransferRecord> journal = new ArrayList<>();
    private final List<HrpPacket> relayed = new ArrayList<>();
    private final Set<Integer> connected = new HashSet<>();
    /** Destinataires dont l'envoi échoue (socket fermé, client disparu entre deux paquets). */
    private final Set<Integer> broken = new HashSet<>();
    private long now = 1_000_000;
    private TransferRouter router;

    @Before
    public void setUp() {
        connected.add(A);
        connected.add(B);
        router = new TransferRouter(new TransferRouter.Sink() {
            @Override
            public boolean sendTo(int id, HrpPacket p) {
                if (!connected.contains(id) || broken.contains(id)) return false;
                relayed.add(p);
                return true;
            }

            @Override
            public boolean isConnected(int id) {
                return connected.contains(id);
            }

            @Override
            public String nameOf(int id) {
                return id == A ? "Émetteur" : id == B ? "Destinataire" : "ID " + id;
            }
        });
        router.clock = () -> now;
        router.setObserver(journal::add);
    }

    private TransferRecord last() {
        return journal.get(journal.size() - 1);
    }

    private void ready() {
        router.onPacket(new Messages.Ready(A, B, TID, "essai.bin", 3000).toPacket(), A);
    }

    private void take(long seq) {
        router.onPacket(new Messages.Take(TID, seq, 3, new byte[10]).toPacket(), A);
    }

    @Test
    public void transfertCompletJusquaReussi() {
        ready();
        TransferRecord r = last();
        assertEquals(TransferRecord.WAITING_ACCEPT, r.state);
        assertEquals("Émetteur", r.srcName);
        assertEquals("Destinataire", r.dstName);
        assertEquals("essai.bin", r.fileName);
        assertEquals(3000, r.fileSize);
        assertEquals(3, r.blocksTotal);

        router.onPacket(new Messages.YesReady(TID).toPacket(), B);
        assertEquals(TransferRecord.SENDING, last().state);

        for (long seq = 0; seq < 3; seq++) {
            take(seq);
            router.onPacket(new Messages.Nice(TID, seq).toPacket(), B);
        }
        byte[] sha = new byte[Hrp.SHA256_SIZE];
        sha[0] = (byte) 0xAB;
        router.onPacket(new Messages.Finish(TID, sha).toPacket(), A);
        assertEquals(TransferRecord.VERIFYING, last().state);
        assertEquals("ab" + "00".repeat(31), last().sha256);

        now += 500;
        router.onPacket(new Messages.Complete(TID).toPacket(), B);
        r = last();
        assertEquals(TransferRecord.COMPLETED, r.state);
        assertEquals(now, r.endedAt);
        assertEquals(3, r.blocksDone);
        assertEquals(3, r.packets);
        assertEquals(0, r.retries);
    }

    @Test
    public void datagrammeRelayeTelQuel() {
        HrpPacket p = new Messages.Ready(A, B, TID, "essai.bin", 3000).toPacket();
        router.onPacket(p, A);
        assertSame(p, relayed.get(0)); // le journal observe, il ne fabrique rien
    }

    @Test
    public void destinataireInjoignableFinitEnEchec() {
        ready();
        router.onPacket(new Messages.YesReady(TID).toPacket(), B);
        broken.add(B); // B ne répond plus : l'envoi du TAKE échoue
        take(0);
        TransferRecord r = last();
        assertEquals(TransferRecord.FAILED, r.state);
        assertEquals(TransferRecord.UNREACHABLE, r.error);
        assertTrue(r.endedAt > 0);
        assertEquals(0, router.activeRoutes());
    }

    @Test
    public void readyVersUnDestinataireDejaPartiFinitEnEchec() {
        connected.remove(B);
        ready();
        assertEquals(1, journal.size());
        assertEquals(TransferRecord.FAILED, last().state);
        assertEquals(TransferRecord.UNREACHABLE, last().error);
    }

    @Test
    public void readyDontLEnvoiEchoueFinitEnEchec() {
        broken.add(B);
        ready();
        assertEquals(TransferRecord.FAILED, last().state);
        assertEquals(TransferRecord.UNREACHABLE, last().error);
    }

    @Test
    public void progressionAuPlusUneFoisParSeconde() {
        ready();
        router.onPacket(new Messages.YesReady(TID).toPacket(), B);
        int before = journal.size();
        take(0);
        take(1);
        take(1); // doublon
        assertEquals(before, journal.size()); // moins d'une seconde : rien de plus
        now += 1000;
        take(2);
        assertEquals(before + 1, journal.size());
        assertEquals(4, last().packets); // tous les TAKE relayés, doublon compris
        assertEquals(1, last().retries);
    }

    @Test
    public void etatFinalNonEcraseParLesDoublons() {
        ready();
        for (int i = 0; i < 3; i++) router.onPacket(new Messages.Cancel(TID).toPacket(), A); // CANCEL ×3
        assertEquals(TransferRecord.CANCELLED, last().state);
        long end = last().endedAt;
        now += 5000;
        router.onPacket(new Messages.ErrorMessage(Hrp.ERR_TRANSFER_FAILED, TID).toPacket(), B);
        assertEquals(TransferRecord.CANCELLED, last().state);
        assertEquals(end, last().endedAt);
    }

    @Test
    public void erreurDuDestinataire() {
        ready();
        router.onPacket(new Messages.ErrorMessage(Hrp.ERR_TRANSFER_REJECTED, TID).toPacket(), B);
        assertEquals(TransferRecord.FAILED, last().state);
        assertEquals(Integer.valueOf(Hrp.ERR_TRANSFER_REJECTED), last().errorCode);
        assertEquals("refusé par le destinataire", last().error);
    }

    @Test
    public void participantPartiPendantLeTransfert() {
        ready();
        router.onPacket(new Messages.YesReady(TID).toPacket(), B);
        connected.remove(B);
        router.onParticipantLeft(B);
        assertEquals(TransferRecord.FAILED, last().state);
        assertEquals(TransferRecord.PARTICIPANT_LEFT, last().error);
    }

    @Test
    public void routeExpireeSiRienNeBouge() {
        ready();
        now += TransferRouter.ROUTE_IDLE_MS + 1;
        router.expireIdle(now);
        assertEquals(TransferRecord.FAILED, last().state);
        assertEquals(TransferRecord.ROUTE_EXPIRED, last().error);
    }

    @Test
    public void routeTermineeQuiExpireNeChangePlus() {
        ready();
        router.onPacket(new Messages.Complete(TID).toPacket(), B);
        int count = journal.size();
        now += TransferRouter.ROUTE_IDLE_MS + 1;
        router.expireIdle(now);
        assertEquals(count, journal.size());
        assertEquals(TransferRecord.COMPLETED, last().state);
    }

    @Test
    public void sansObservateurLeRelaisMarcheToujours() {
        router.setObserver(null);
        ready();
        assertEquals(1, relayed.size());
        assertNotNull(router.snapshot().get(0));
        assertNull(router.snapshot().get(0).sha256);
    }
}
