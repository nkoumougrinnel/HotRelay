package com.example.hotrelay.network;

import android.content.Context;

import java.net.InetAddress;

/**
 * Ce que le réseau du téléphone dit de son rôle, à l'ouverture de l'app :
 * hotspot activé ⇒ hôte, connecté à un Wi-Fi ⇒ client, sinon ⇒ guide.
 */
public final class NetworkState {

    public enum Kind {
        /** Le point d'accès de ce téléphone est activé : il sera l'hôte. */
        HOTSPOT,
        /** Connecté à un Wi-Fi : l'hôte est probablement la passerelle. */
        WIFI,
        /** Ni l'un ni l'autre. */
        NONE
    }

    public final Kind kind;
    /** HOTSPOT : IP de ce téléphone sur le hotspot. WIFI : IP de la passerelle (hôte probable). */
    public final InetAddress address;

    private NetworkState(Kind kind, InetAddress address) {
        this.kind = kind;
        this.address = address;
    }

    /** Lit l'état actuel. Rapide (pas de réseau), appelable depuis le thread UI. */
    public static NetworkState detect(Context context) {
        InetAddress hotspot = NetworkUtils.getHotspotIp(context);
        if (hotspot != null) return new NetworkState(Kind.HOTSPOT, hotspot); // hotspot prioritaire
        if (NetworkUtils.isOnWifi(context)) {
            return new NetworkState(Kind.WIFI, NetworkUtils.getGatewayIp(context));
        }
        return new NetworkState(Kind.NONE, null);
    }

    public String ip() {
        return address == null ? null : address.getHostAddress();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof NetworkState)) return false;
        NetworkState s = (NetworkState) o;
        return kind == s.kind && (address == null ? s.address == null : address.equals(s.address));
    }

    @Override
    public int hashCode() {
        return kind.hashCode() * 31 + (address == null ? 0 : address.hashCode());
    }

    @Override
    public String toString() {
        return kind + (address != null ? " " + address.getHostAddress() : "");
    }
}
