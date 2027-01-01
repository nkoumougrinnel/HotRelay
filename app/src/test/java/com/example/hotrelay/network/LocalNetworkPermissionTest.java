package com.example.hotrelay.network;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Quand faut-il demander la permission « réseau local » avant d'ouvrir un socket ? */
public class LocalNetworkPermissionTest {

    @Test
    public void avantAndroid17OnNeDemandeRien() {
        assertFalse(LocalNetworkPermission.mustAsk(34, false)); // itel A671L, Android 14
        assertFalse(LocalNetworkPermission.mustAsk(36, false));
    }

    @Test
    public void android17SansPermissionOnDemande() {
        assertTrue(LocalNetworkPermission.mustAsk(37, false));
    }

    @Test
    public void android17AvecPermissionOnNeRedemandePas() {
        assertFalse(LocalNetworkPermission.mustAsk(37, true));
    }
}
