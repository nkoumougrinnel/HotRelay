package com.example.hotrelay.logging;

/**
 * Envoie le premier événement de la file et décide de la suite (§7.3). Sans Android, sans
 * thread : {@link JournalClient} l'appelle en boucle sur son thread, les tests l'appellent
 * directement avec un faux serveur et une fausse horloge.
 *
 * <table>
 *   <tr><td>2xx</td><td>événement enregistré : retiré de la file</td></tr>
 *   <tr><td>400</td><td>refusé (JSON invalide) : abandonné, renvoyer ne changerait rien</td></tr>
 *   <tr><td>401</td><td>clé refusée : la journalisation s'arrête, la file est gardée</td></tr>
 *   <tr><td>404</td><td>session pas encore connue : remis en fin de file, 5 essais au plus</td></tr>
 *   <tr><td>5xx, pas de réponse</td><td>nouvel essai après 1, 2, 5, 10 puis 30 s</td></tr>
 * </table>
 */
public final class JournalPump {

    /** Attentes entre deux essais quand le serveur ne répond pas (§7.3). */
    static final long[] BACKOFF_MS = {1000, 2000, 5000, 10000, 30000};
    static final int MAX_NOT_FOUND = 5;

    /** Ce qu'il faut faire ensuite. */
    public static final class Result {
        /** Délai avant le prochain appel ; -1 : rien à faire tant qu'un événement n'arrive pas. */
        public final long nextDelayMs;
        /** true : clé refusée (401), plus aucun envoi jusqu'à de nouveaux réglages. */
        public final boolean stopped;
        /** true : le dernier essai a eu une réponse utilisable (serveur joignable). */
        public final boolean reachable;
        /** true : la file a changé (à réécrire sur le disque). */
        public final boolean queueChanged;

        Result(long nextDelayMs, boolean stopped, boolean reachable, boolean queueChanged) {
            this.nextDelayMs = nextDelayMs;
            this.stopped = stopped;
            this.reachable = reachable;
            this.queueChanged = queueChanged;
        }
    }

    private final JournalQueue queue;
    private final HttpSender sender;
    private int failures;

    public JournalPump(JournalQueue queue, HttpSender sender) {
        this.queue = queue;
        this.sender = sender;
    }

    /** Remet le compteur d'échecs à zéro (nouveaux réglages). */
    public void reset() {
        failures = 0;
    }

    /**
     * Essaie d'envoyer le premier événement prêt.
     *
     * @param baseUrl par exemple {@code http://192.168.43.112:8080}
     */
    public Result step(String baseUrl, String apiKey, long now) {
        JournalEvent e = queue.head();
        if (e == null) return new Result(-1, false, true, false);
        if (e.nextAttemptAt > now) return new Result(e.nextAttemptAt - now, false, failures == 0, false);

        int code = sender.put(baseUrl + e.path, apiKey, e.payload.toString());
        if (code >= 200 && code < 300) {
            failures = 0;
            queue.remove(e);
            return new Result(0, false, true, true);
        }
        if (code == 400 || code == 422) {
            failures = 0;
            queue.remove(e); // le serveur ne l'acceptera jamais
            return new Result(0, false, true, true);
        }
        if (code == 401 || code == 403) {
            return new Result(-1, true, true, false);
        }
        if (code == 404) {
            failures = 0;
            e.attempts++;
            if (e.attempts >= MAX_NOT_FOUND) {
                queue.remove(e); // sa session n'arrivera plus
            } else {
                e.nextAttemptAt = now + BACKOFF_MS[0];
                queue.moveToBack(e);
            }
            return new Result(0, false, true, true);
        }
        // 5xx ou pas de réponse : toute la file attend (le serveur est le même pour tous)
        failures++;
        e.attempts++;
        long delay = BACKOFF_MS[Math.min(failures, BACKOFF_MS.length) - 1];
        e.nextAttemptAt = now + delay;
        return new Result(delay, false, false, true);
    }

    /** true si le dernier essai a échoué faute de réponse du serveur. */
    public boolean isFailing() {
        return failures > 0;
    }
}
