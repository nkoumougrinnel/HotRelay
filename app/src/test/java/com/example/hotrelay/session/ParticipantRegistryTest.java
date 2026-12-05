package com.example.hotrelay.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.example.hotrelay.session.ParticipantRegistry.Entry;

import org.junit.Test;

import java.net.InetAddress;
import java.util.List;

/** Critère de #14 : trois ajouts, une suppression, des IDs uniques. */
public class ParticipantRegistryTest {

    private static InetAddress ip() throws Exception {
        return InetAddress.getByName("192.168.43.10");
    }

    @Test
    public void ajouteTroisParticipantsAvecDesIdsUniques() throws Exception {
        ParticipantRegistry r = new ParticipantRegistry();
        InetAddress ip = ip();

        Entry a = r.add("A", ip, 50001, 11);
        Entry b = r.add("B", ip, 50002, 12);
        Entry c = r.add("C", ip, 50003, 13);

        assertNotNull(a);
        assertNotNull(b);
        assertNotNull(c);
        assertEquals(1, a.id);
        assertEquals(2, b.id);
        assertEquals(3, c.id);
        assertEquals(3, r.size());

        List<Entry> liste = r.list();
        assertEquals(3, liste.size());
        assertEquals("A", liste.get(0).name);
        assertEquals("B", liste.get(1).name);
        assertEquals("C", liste.get(2).name);

        assertSame(b, r.get(2));
        assertSame(b, r.findByEndpoint(ip, 50002));
        assertSame(c, r.findByRequestId(13));
    }

    @Test
    public void supprimeUnParticipantSansToucherAuxAutres() throws Exception {
        ParticipantRegistry r = new ParticipantRegistry();
        InetAddress ip = ip();
        r.add("A", ip, 50001);
        r.add("B", ip, 50002);
        r.add("C", ip, 50003);

        assertNotNull(r.remove(2));
        assertNull(r.get(2));
        assertEquals(2, r.size());

        List<Entry> liste = r.list();
        assertEquals(1, liste.get(0).id);
        assertEquals(3, liste.get(1).id);
        assertNull(r.remove(2));
    }

    @Test
    public void touchMetAJourLeDernierSigneDeVie() throws Exception {
        ParticipantRegistry r = new ParticipantRegistry();
        Entry e = r.add("A", ip(), 50001);
        assertNotNull(e);

        e.lastSeen = 1000;
        r.touch(e.id);

        assertTrue(e.getLastSeen() > 1000);
    }

    @Test
    public void refuseLeParticipantEnTrop() throws Exception {
        ParticipantRegistry r = new ParticipantRegistry();
        InetAddress ip = ip();

        for (int i = 1; i <= ParticipantRegistry.MAX_CLIENT_ID; i++) {
            assertNotNull(r.add("C" + i, ip, 50000 + i));
        }

        assertNull(r.add("trop", ip, 50099));
        assertEquals(ParticipantRegistry.MAX_CLIENT_ID, r.size());
    }

    @Test
    public void expireLesParticipantsSilencieux() throws Exception {
        ParticipantRegistry r = new ParticipantRegistry();
        Entry e = r.add("A", ip(), 50001);
        assertNotNull(e);

        assertTrue(r.expired(e.getLastSeen(), 5000).isEmpty());
        assertEquals(1, r.expired(e.getLastSeen() + 5001, 5000).size());
    }
}
