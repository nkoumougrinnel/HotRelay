package com.example.hotrelay.logging;

import java.net.URI;
import java.net.URISyntaxException;

/** Adresse du serveur telle que tapée sur le téléphone : nettoyage et vérification. */
public final class JournalUrl {

    private JournalUrl() { }

    /**
     * « 192.168.43.112:8080 » devient « http://192.168.43.112:8080 » ; la barre finale est retirée.
     * Une adresse vide reste vide (journal non configuré).
     */
    public static String normalize(String typed) {
        if (typed == null) return "";
        String s = typed.trim();
        if (s.isEmpty()) return "";
        if (!s.contains("://")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** true si l'adresse (déjà normalisée) est une URL http(s) avec un hôte. */
    public static boolean isValid(String url) {
        try {
            URI u = new URI(url);
            String scheme = u.getScheme();
            return ("http".equals(scheme) || "https".equals(scheme))
                    && u.getHost() != null && !u.getHost().isEmpty()
                    && (u.getPath() == null || u.getPath().isEmpty());
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /** Pour la carte « Journal » : « 192.168.43.112:8080 », sans « http:// ». */
    public static String display(String url) {
        int i = url.indexOf("://");
        return i >= 0 ? url.substring(i + 3) : url;
    }
}
