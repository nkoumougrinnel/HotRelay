package com.example.hotrelay.network;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

/**
 * Android 17 (API 37) : l'accès au réseau local devient une permission à demander,
 * {@code ACCESS_LOCAL_NETWORK}. Sans elle, envoyer ou recevoir de l'UDP vers un autre téléphone
 * (et l'HTTP vers le PC de journalisation) échoue avec EPERM.
 *
 * <p>Avant Android 17, la permission INTERNET suffit : il n'y a rien à demander.
 * Doc : https://developer.android.com/privacy-and-security/local-network-permission</p>
 */
public final class LocalNetworkPermission {

    /** Première version d'Android qui exige la permission. */
    public static final int FIRST_SDK = Build.VERSION_CODES.CINNAMON_BUN; // 37

    /**
     * Nom de la permission. La constante n'existe qu'à partir de l'API 37, mais ce n'est qu'une
     * chaîne : on ne la demande que si {@link #isGranted} a répondu non, donc sur Android 17+.
     */
    @SuppressLint("InlinedApi")
    public static final String NAME = Manifest.permission.ACCESS_LOCAL_NETWORK;

    private LocalNetworkPermission() { }

    /** true si ce téléphone peut parler au réseau local tout de suite. */
    public static boolean isGranted(Context context) {
        boolean granted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN
                && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK)
                == PackageManager.PERMISSION_GRANTED;
        return !mustAsk(Build.VERSION.SDK_INT, granted);
    }

    /** Règle pure, testable : faut-il demander la permission avant d'ouvrir un socket ? */
    static boolean mustAsk(int sdk, boolean granted) {
        return sdk >= FIRST_SDK && !granted;
    }
}
