package com.example.hotrelay.logging;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Client du serveur de journalisation (docs/journalisation.md §7).
 *
 * <ul>
 *   <li>{@link #enqueue} dépose l'événement et rend la main tout de suite : aucun appel réseau
 *       sur le thread de l'interface ni sur celui de la session.</li>
 *   <li>Un seul thread ({@code journal}) lit et écrit la file, et envoie les requêtes.</li>
 *   <li>La file est sur le disque : une coupure ou un redémarrage de l'app ne perd rien.</li>
 *   <li>Aucune exception ne remonte : si le serveur est absent, la session continue.</li>
 * </ul>
 */
public final class JournalClient {

    private static final String TAG = "JournalClient";
    private static final String PREFS = "journal";
    private static final String KEY_URL = "url";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_ENABLED = "enabled";
    static final String QUEUE_FILE = "journal-queue.jsonl";

    /** État montré par la carte « Journal ». */
    public enum Status {
        /** Aucune adresse : « Ajouter un serveur ». */
        NOT_CONFIGURED,
        /** Adresse enregistrée mais interrupteur coupé. */
        DISABLED,
        /** Clé refusée (401) : « Journal arrêté ». */
        STOPPED,
        /** Le serveur ne répond pas : « n événements en attente ». */
        PENDING,
        /** Tout est parti : « Journal prêt » ou « Journal à jour ». */
        OK
    }

    public interface Listener {
        /** Sur le thread de l'interface. */
        void onJournalChanged(JournalClient journal);
    }

    public interface TestCallback {
        /** Code HTTP de {@code GET /api/health}, ou {@link HttpSender#NO_RESPONSE}. */
        void onResult(int code);
    }

    private static JournalClient instance;

    public static synchronized JournalClient get(Context context) {
        if (instance == null) instance = new JournalClient(context.getApplicationContext());
        return instance;
    }

    private final SharedPreferences prefs;
    private final File queueFile;
    private final HttpSender sender = new UrlConnectionSender();
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "journal"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    // Utilisés seulement sur le thread « journal »
    private final JournalQueue queue = new JournalQueue();
    private final JournalPump pump = new JournalPump(queue, sender);
    private ScheduledFuture<?> scheduled;

    // Lus par l'interface
    private volatile int pending;
    private volatile boolean failing;
    private volatile boolean stopped;

    private JournalClient(Context app) {
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        queueFile = new File(app.getFilesDir(), QUEUE_FILE);
        worker.execute(this::load);
    }

    // ------------------------------------------------------------------
    // Réglages
    // ------------------------------------------------------------------

    public String getUrl() {
        return prefs.getString(KEY_URL, "");
    }

    public String getApiKey() {
        return prefs.getString(KEY_API_KEY, "");
    }

    public boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    /** true si le journal doit recevoir les événements (adresse présente, interrupteur activé). */
    public boolean isActive() {
        return isEnabled() && !getUrl().isEmpty();
    }

    /** Enregistre les réglages et relance les envois (une clé corrigée débloque « Journal arrêté »). */
    public void saveSettings(String url, String apiKey, boolean enabled) {
        prefs.edit()
                .putString(KEY_URL, JournalUrl.normalize(url))
                .putString(KEY_API_KEY, apiKey == null ? "" : apiKey.trim())
                .putBoolean(KEY_ENABLED, enabled)
                .apply();
        worker.execute(() -> {
            stopped = false;
            pump.reset();
            JournalEvent head = queue.head();
            if (head != null) head.nextAttemptAt = 0; // on réessaie tout de suite
            run();
        });
        notifyChanged();
    }

    // ------------------------------------------------------------------
    // État
    // ------------------------------------------------------------------

    public Status getStatus() {
        if (getUrl().isEmpty()) return Status.NOT_CONFIGURED;
        if (!isEnabled()) return Status.DISABLED;
        if (stopped) return Status.STOPPED;
        if (pending > 0 && failing) return Status.PENDING;
        return Status.OK;
    }

    public int getPendingCount() {
        return pending;
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // ------------------------------------------------------------------
    // Événements
    // ------------------------------------------------------------------

    /** Dépose un événement. Rend la main tout de suite. Ignoré si le journal est désactivé. */
    public void enqueue(JournalEvent event) {
        if (!isActive()) return;
        worker.execute(() -> {
            queue.add(event);
            save();
            run();
        });
    }

    /** Bouton « Tester » : {@code GET /api/health} sur l'adresse tapée, sans l'enregistrer. */
    public void test(String url, TestCallback callback) {
        String base = JournalUrl.normalize(url);
        worker.execute(() -> {
            int code = JournalUrl.isValid(base) ? sender.get(base + "/api/health") : HttpSender.NO_RESPONSE;
            main.post(() -> callback.onResult(code));
        });
    }

    // ------------------------------------------------------------------
    // Thread « journal »
    // ------------------------------------------------------------------

    private void load() {
        try {
            JournalQueue loaded = JournalQueue.load(queueFile);
            while (!loaded.isEmpty()) { // même objet que la pompe : on recopie
                JournalEvent e = loaded.head();
                loaded.remove(e);
                e.nextAttemptAt = 0;
                queue.add(e);
            }
        } catch (IOException e) {
            Log.w(TAG, "file illisible : " + e.getMessage());
        }
        run();
    }

    /** Envoie tant que le serveur répond, puis se reprogramme au bon moment. */
    private void run() {
        if (scheduled != null) {
            scheduled.cancel(false);
            scheduled = null;
        }
        try {
            if (isActive() && !stopped) {
                String url = getUrl();
                String key = getApiKey();
                for (int sent = 0; sent < 100; sent++) {
                    JournalPump.Result r = pump.step(url, key, System.currentTimeMillis());
                    if (r.queueChanged) save();
                    failing = !r.reachable;
                    if (r.stopped) {
                        stopped = true;
                        Log.w(TAG, "clé refusée par le serveur : journal arrêté");
                        break;
                    }
                    if (r.nextDelayMs > 0) {
                        scheduled = worker.schedule(this::run, r.nextDelayMs, TimeUnit.MILLISECONDS);
                        break;
                    }
                    if (r.nextDelayMs < 0) break; // file vide
                    if (sent == 99) scheduled = worker.schedule(this::run, 0, TimeUnit.MILLISECONDS);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "envoi : " + e.getMessage()); // jamais d'exception vers la session
            scheduled = worker.schedule(this::run, JournalPump.BACKOFF_MS[4], TimeUnit.MILLISECONDS);
        }
        pending = queue.size();
        notifyChanged();
    }

    private void save() {
        try {
            queue.save(queueFile);
        } catch (IOException e) {
            Log.w(TAG, "écriture de la file : " + e.getMessage());
        }
    }

    private void notifyChanged() {
        main.post(() -> {
            for (Listener l : listeners) l.onJournalChanged(this);
        });
    }
}
