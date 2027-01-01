package com.example.hotrelay.logging;

/** Envoi HTTP, remplaçable par un faux serveur dans les tests. */
public interface HttpSender {

    /** Pas de réponse : serveur éteint, mauvaise adresse, délai dépassé, réseau coupé. */
    int NO_RESPONSE = -1;

    /** PUT JSON. Renvoie le code HTTP, ou {@link #NO_RESPONSE}. */
    int put(String url, String apiKey, String json);

    /** GET. Renvoie le code HTTP, ou {@link #NO_RESPONSE}. */
    int get(String url);
}
