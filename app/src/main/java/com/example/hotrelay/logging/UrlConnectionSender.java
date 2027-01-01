package com.example.hotrelay.logging;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Envoi avec {@link HttpURLConnection}, déjà présent dans Android : aucune bibliothèque ajoutée.
 * Délais courts (2 s) : un serveur absent ne retient jamais la file longtemps (§7.1).
 */
final class UrlConnectionSender implements HttpSender {

    static final int TIMEOUT_MS = 2000;

    @Override
    public int put(String url, String apiKey, String json) {
        HttpURLConnection c = null;
        try {
            c = open(url, "PUT");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (apiKey != null && !apiKey.isEmpty()) c.setRequestProperty("X-Api-Key", apiKey);
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            return finish(c);
        } catch (IOException | RuntimeException e) {
            return NO_RESPONSE;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Override
    public int get(String url) {
        HttpURLConnection c = null;
        try {
            c = open(url, "GET");
            return finish(c);
        } catch (IOException | RuntimeException e) {
            return NO_RESPONSE;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static HttpURLConnection open(String url, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setUseCaches(false);
        return c;
    }

    /** Lit le code, puis vide la réponse pour que la connexion se ferme proprement. */
    private static int finish(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) {
            try (InputStream body = in) {
                byte[] buf = new byte[512];
                while (body.read(buf) != -1) { /* on ne garde pas le corps */ }
            }
        }
        return code;
    }
}
