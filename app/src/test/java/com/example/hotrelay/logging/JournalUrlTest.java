package com.example.hotrelay.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Adresse du serveur tapée sur le téléphone. */
public class JournalUrlTest {

    @Test
    public void ajouteHttpEtRetireLaBarreFinale() {
        assertEquals("http://192.168.43.112:8080", JournalUrl.normalize(" 192.168.43.112:8080 "));
        assertEquals("http://192.168.43.112:8080", JournalUrl.normalize("http://192.168.43.112:8080/"));
        assertEquals("", JournalUrl.normalize("   "));
    }

    @Test
    public void validation() {
        assertTrue(JournalUrl.isValid("http://192.168.43.112:8080"));
        assertTrue(JournalUrl.isValid("http://pc.local:8080"));
        assertFalse(JournalUrl.isValid("http://"));
        assertFalse(JournalUrl.isValid("ftp://192.168.1.2"));
        assertFalse(JournalUrl.isValid("http://192.168.1.2:8080/api"));
        assertFalse(JournalUrl.isValid("pas une adresse"));
    }

    @Test
    public void affichageSansSchema() {
        assertEquals("192.168.43.112:8080", JournalUrl.display("http://192.168.43.112:8080"));
    }
}
