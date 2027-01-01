package com.example.hotrelay.network;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * L'adresse de l'hôte tapée à la main (Wi-Fi d'une box) : ce qui est accepté, ce qui est refusé.
 */
public class NetworkUtilsTest {

    private static String ip(String typed) {
        java.net.InetAddress a = NetworkUtils.parseIpv4(typed);
        return a == null ? null : a.getHostAddress();
    }

    @Test
    public void accepteUneAdresseNormale() {
        assertEquals("192.168.1.23", ip("192.168.1.23"));
        assertEquals("10.0.0.5", ip("10.0.0.5"));
    }

    @Test
    public void ignoreLesEspacesAutour() {
        assertEquals("192.168.43.1", ip("  192.168.43.1 "));
    }

    @Test
    public void refuseUnNombreDeMorceauxFaux() {
        assertNull(ip("192.168.1"));
        assertNull(ip("192.168.1.2.3"));
        assertNull(ip("192.168.1.23.")); // point final en trop
        assertNull(ip("192..1.23"));     // morceau vide
    }

    @Test
    public void refuseLesValeursHorsLimites() {
        assertNull(ip("192.168.1.256"));
        assertNull(ip("192.168.1.-1"));
        assertNull(ip("192.168.1.0023")); // plus de 3 chiffres
    }

    @Test
    public void refuseCeQuiNEstPasUneAdresse() {
        assertNull(ip(null));
        assertNull(ip(""));
        assertNull(ip("box.local"));
        assertNull(ip("192.168.1.a"));
    }

    @Test
    public void refuseLesAdressesQuiNeSontPasUnTelephone() {
        assertNull(ip("0.0.0.0"));
        assertNull(ip("127.0.0.1"));       // ce téléphone lui-même
        assertNull(ip("255.255.255.255")); // diffusion
        assertNull(ip("224.0.0.1"));       // multicast
    }
}
