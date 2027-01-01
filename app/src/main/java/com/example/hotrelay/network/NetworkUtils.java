package com.example.hotrelay.network;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.DhcpInfo;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.Collections;

/**
 * Adresses IP utiles à HotRelay (#13).
 *
 * <ul>
 *   <li>Client : {@link #getGatewayIp} = IP de l'hôte (la passerelle du Wi-Fi du hotspot),
 *       pour pré-remplir le champ. L'utilisateur peut toujours la corriger (protocole §2).</li>
 *   <li>Hôte : {@link #getHotspotIp} = IP à afficher sur l'écran hôte.</li>
 * </ul>
 * Depuis Android 10, l'adresse n'est pas toujours 192.168.43.1 : on la lit sur le système.
 */
public final class NetworkUtils {

    private static final String TAG = "NetworkUtils";

    private NetworkUtils() {}

    /**
     * IP de la passerelle du réseau Wi-Fi auquel on est connecté, ou {@code null}.
     * Méthode 1 : routes du réseau Wi-Fi (fiable sur Android récents).
     * Méthode 2 : DhcpInfo (ancienne API, encore utile sur certains téléphones).
     */
    public static InetAddress getGatewayIp(Context context) {
        InetAddress fromRoutes = gatewayFromRoutes(context);
        if (fromRoutes != null) return fromRoutes;
        return gatewayFromDhcp(context);
    }

    private static InetAddress gatewayFromRoutes(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        // On cherche le réseau Wi-Fi, pas forcément le réseau « actif »
        // (sans Internet, Android peut préférer les données mobiles).
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp == null) continue;
            for (RouteInfo route : lp.getRoutes()) {
                InetAddress gw = route.getGateway();
                if (route.isDefaultRoute() && gw instanceof Inet4Address && !gw.isAnyLocalAddress()) {
                    return gw;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static InetAddress gatewayFromDhcp(Context context) {
        WifiManager wm = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        if (wm == null) return null;
        DhcpInfo info = wm.getDhcpInfo();
        if (info == null || info.gateway == 0) return null;
        return intToInet(info.gateway);
    }

    /** DhcpInfo stocke l'IP en little-endian : 0x0101A8C0 = 192.168.1.1. */
    static InetAddress intToInet(int ip) {
        byte[] b = {
                (byte) (ip & 0xFF),
                (byte) ((ip >> 8) & 0xFF),
                (byte) ((ip >> 16) & 0xFF),
                (byte) ((ip >> 24) & 0xFF)
        };
        try {
            return InetAddress.getByAddress(b);
        } catch (UnknownHostException e) {
            return null; // impossible avec 4 octets
        }
    }

    /**
     * IP de ce téléphone sur l'interface de son point d'accès, ou {@code null} si le hotspot
     * est coupé.
     *
     * <p>Android n'a pas d'API publique pour savoir si le hotspot est actif : on cherche une
     * interface Wi-Fi qui a une adresse locale mais qui n'est <b>pas</b> celle d'un Wi-Fi
     * auquel on est connecté en client (sinon on confondrait les deux, cf. #13).
     * Les noms varient selon les marques : ap0, swlan0, softap0, wlan1…</p>
     */
    public static InetAddress getHotspotIp(Context context) {
        java.util.Set<String> clientIfaces = wifiClientInterfaces(context);
        InetAddress candidate = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName().toLowerCase();
                if (clientIfaces.contains(name)) continue; // Wi-Fi client, pas hotspot
                boolean apName = name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap");
                boolean wlanName = name.startsWith("wlan") || name.startsWith("wifi");
                if (!apName && !wlanName) continue; // données mobiles, USB, VPN…
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    if (apName) return a; // nom sans ambiguïté
                    if (candidate == null) candidate = a;
                }
            }
        } catch (SocketException e) {
            Log.w(TAG, "interfaces : " + e.getMessage());
        }
        return candidate;
    }

    /** Noms des interfaces utilisées pour un Wi-Fi auquel ce téléphone est connecté en client. */
    private static java.util.Set<String> wifiClientInterfaces(Context context) {
        java.util.Set<String> out = new java.util.HashSet<>();
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return out;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null && lp.getInterfaceName() != null) out.add(lp.getInterfaceName().toLowerCase());
        }
        return out;
    }

    /** true si ce téléphone est connecté à un Wi-Fi en tant que client. */
    public static boolean isOnWifi(Context context) {
        return !wifiClientInterfaces(context).isEmpty();
    }

    /**
     * IP de ce téléphone sur le Wi-Fi auquel il est connecté en client, ou {@code null}.
     * C'est l'adresse à donner aux autres quand on crée une session sur un Wi-Fi ordinaire.
     */
    public static InetAddress getWifiIp(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp == null) continue;
            for (LinkAddress la : lp.getLinkAddresses()) {
                InetAddress a = la.getAddress();
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a;
            }
        }
        return null;
    }

    /**
     * Lit une IP tapée par l'utilisateur ; {@code null} si ce n'est pas une IPv4 utilisable
     * pour joindre un téléphone (refuse aussi 0.x.x.x, 127.x.x.x et 255.255.255.255).
     */
    public static InetAddress parseIpv4(String text) {
        if (text == null) return null;
        // -1 : garde les morceaux vides, pour refuser « 1.2.3.4. » ou « 1..2.3 »
        String[] parts = text.trim().split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] b = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3) return null;
            try {
                int v = Integer.parseInt(parts[i]);
                if (v < 0 || v > 255) return null;
                b[i] = (byte) v;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        int first = b[0] & 0xFF;
        if (first == 0 || first == 127 || first >= 224) return null; // pas un téléphone
        try {
            return InetAddress.getByAddress(b);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
