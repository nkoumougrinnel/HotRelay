package com.example.hotrelay.logging;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * File d'attente des événements du journal (docs/journalisation.md §7.2). Sans Android : testée
 * directement.
 *
 * <ul>
 *   <li><b>Ordre</b> : les événements partent dans l'ordre d'arrivée (la session avant ses
 *       participants et ses transferts).</li>
 *   <li><b>Coalescence</b> : un événement de même clé remplace l'ancien, à sa place. Il n'en
 *       reste qu'un par session, participant ou transfert.</li>
 *   <li><b>Un événement final n'est jamais écrasé</b> : ni une session terminée par le rappel des
 *       30 s, ni un transfert terminé par une progression.</li>
 *   <li><b>Taille maximale</b> : au-delà, les progressions les plus anciennes partent d'abord,
 *       puis les autres événements les plus anciens.</li>
 *   <li><b>Persistance</b> : {@code journal-queue.jsonl}, une ligne JSON par événement, écrit dans
 *       un fichier temporaire puis renommé (jamais de fichier à moitié écrit).</li>
 * </ul>
 *
 * <p>Non synchronisée : utilisée par un seul thread (celui de {@link JournalClient}).</p>
 */
public final class JournalQueue {

    public static final int MAX_EVENTS = 5000;

    private final List<JournalEvent> events = new ArrayList<>();
    private final int max;

    public JournalQueue() {
        this(MAX_EVENTS);
    }

    JournalQueue(int max) {
        this.max = max;
    }

    public int size() {
        return events.size();
    }

    public boolean isEmpty() {
        return events.isEmpty();
    }

    /** Premier événement à envoyer, ou {@code null}. */
    public JournalEvent head() {
        return events.isEmpty() ? null : events.get(0);
    }

    /** Ajoute un événement, ou remplace celui qui a la même clé. */
    public void add(JournalEvent e) {
        for (int i = 0; i < events.size(); i++) {
            JournalEvent old = events.get(i);
            if (!old.key.equals(e.key)) continue;
            if (old.isFinal() && !e.isFinal()) return; // la fin gagne toujours
            e.attempts = old.attempts;
            e.nextAttemptAt = old.nextAttemptAt;
            events.set(i, e);
            return;
        }
        events.add(e);
        trim();
    }

    public void remove(JournalEvent e) {
        events.remove(e);
    }

    /** Remet un événement en fin de file (réponse 404 : sa session doit passer avant). */
    public void moveToBack(JournalEvent e) {
        if (events.remove(e)) events.add(e);
    }

    /** Vide la file. */
    public void clear() {
        events.clear();
    }

    private void trim() {
        while (events.size() > max) {
            Iterator<JournalEvent> it = events.iterator();
            boolean removed = false;
            while (it.hasNext()) {
                if (it.next().isProgress()) {
                    it.remove();
                    removed = true;
                    break;
                }
            }
            if (!removed) events.remove(0);
        }
    }

    // ------------------------------------------------------------------
    // Fichier
    // ------------------------------------------------------------------

    /** Écrit la file : fichier temporaire, puis renommage (atomique sur le même disque). */
    public void save(File file) throws IOException {
        File tmp = new File(file.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            for (JournalEvent e : events) {
                w.write(e.toJson().toString());
                w.write('\n');
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        if (!tmp.renameTo(file)) {
            throw new IOException("renommage impossible : " + tmp);
        }
    }

    /** Relit la file au démarrage de l'app. Une ligne illisible est ignorée, pas le fichier. */
    public static JournalQueue load(File file) throws IOException {
        JournalQueue q = new JournalQueue();
        if (!file.exists()) return q;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                try {
                    q.add(JournalEvent.fromJson(new JSONObject(line)));
                } catch (JSONException | IllegalArgumentException ignored) {
                    // ligne abîmée : on garde les autres
                }
            }
        }
        return q;
    }

    /** Pour les tests. */
    List<JournalEvent> list() {
        return new ArrayList<>(events);
    }
}
