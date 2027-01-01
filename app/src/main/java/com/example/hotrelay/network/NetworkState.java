package com.example.hotrelay.network;

import android.content.Context;

import java.net.InetAddress;
import java.util.Objects;

/**
 * Ce que le réseau du téléphone dit de son rôle, à l'ouverture de l'app :
 * hotspot activé ⇒ hôte, connecté à un Wi-Fi ⇒ client (ou hôte si l'utilisateur le choisit),
 * sinon ⇒ guide.
 */
public final class NetworkState {

    public enum Kind {
        /** Le point d'accès de ce téléphone est activé : il sera l'hôte. */
        HOTSPOT,
        /**
         * Connecté à un Wi-Fi. Si c'est le point d'accès d'un ami, l'hôte est la passerelle ;
         * sur une box, l'hôte est un autre téléphone du même Wi-Fi (adresse tapée à la main).
         */
        WIFI,
        /** Ni l'un ni l'autre. */
        NONE
    }

    public final Kind kind;
    /** HOTSPOT : IP de ce téléphone sur le hotspot. WIFI : IP de la passerelle (hôte probable). */
    public final InetAddress address;
    /** WIFI : IP de ce téléphone sur ce Wi-Fi (pour créer une session ici). Sinon {@code null}. */
    public final InetAddress local;

    private NetworkState(Kind kind, InetAddress address, InetAddress local) {
        this.kind = kind;
        this.address = address;
        this.local = local;
    }

    /** Lit l'état actuel. Rapide (pas de réseau), appelable depuis le thread UI. */
    public static NetworkState detect(Context context) {
        InetAddress hotspot = NetworkUtils.getHotspotIp(context);
        if (hotspot != null) return new NetworkState(Kind.HOTSPOT, hotspot, null); // hotspot prioritaire
        if (NetworkUtils.isOnWifi(context)) {
            return new NetworkState(Kind.WIFI, NetworkUtils.getGatewayIp(context),
                    NetworkUtils.getWifiIp(context));
        }
        return new NetworkState(Kind.NONE, null, null);
    }

    public String ip() {
        return address == null ? null : address.getHostAddress();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof NetworkState)) return false;
        NetworkState s = (NetworkState) o;
        return kind == s.kind && Objects.equals(address, s.address) && Objects.equals(local, s.local);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, address, local);
    }

    @Override
    public String toString() {
        return kind + (address != null ? " " + address.getHostAddress() : "");
    }
}
