package com.example.hotrelay.logging;

import com.example.hotrelay.session.TransferRecord;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * Un événement à envoyer au serveur : un PUT avec l'état complet d'une session, d'un participant
 * ou d'un transfert (docs/journalisation.md §5 et §7.2).
 *
 * <p>Stocké tel quel, une ligne JSON par événement, dans {@code journal-queue.jsonl}.</p>
 */
public final class JournalEvent {

    public enum Kind { SESSION, PARTICIPANT, TRANSFER }

    public final String eventId;
    public final Kind kind;
    public final String sessionId;
    /** Clé de coalescence : deux événements de même clé décrivent la même ligne en base. */
    public final String key;
    /** Chemin du PUT, par exemple {@code /api/sessions/<uuid>/transfers/16777217}. */
    public final String path;
    public final JSONObject payload;
    int attempts;
    long nextAttemptAt;

    JournalEvent(String eventId, Kind kind, String sessionId, String key, String path,
                 JSONObject payload, int attempts, long nextAttemptAt) {
        this.eventId = eventId;
        this.kind = kind;
        this.sessionId = sessionId;
        this.key = key;
        this.path = path;
        this.payload = payload;
        this.attempts = attempts;
        this.nextAttemptAt = nextAttemptAt;
    }

    static JournalEvent create(Kind kind, String sessionId, String key, String path, JSONObject payload) {
        return new JournalEvent(UUID.randomUUID().toString(), kind, sessionId, key, path, payload, 0, 0);
    }

    /**
     * Événement « final » : il ne doit jamais être remplacé par un plus ancien dans la file.
     * Session avec endedAt (le rappel des 30 s ne l'écrase pas), participant parti, transfert
     * terminé (une progression ne l'écrase pas).
     */
    public boolean isFinal() {
        switch (kind) {
            case SESSION: return !payload.isNull("endedAt");
            case PARTICIPANT: return !payload.isNull("leftAt");
            default: return TransferRecord.isFinal(payload.optString("state"));
        }
    }

    /** Simple progression d'un transfert : supprimée en premier si la file déborde. */
    public boolean isProgress() {
        return kind == Kind.TRANSFER && TransferRecord.SENDING.equals(payload.optString("state"));
    }

    public int getAttempts() {
        return attempts;
    }

    public long getNextAttemptAt() {
        return nextAttemptAt;
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject()
                .put("eventId", eventId)
                .put("type", kind.name())
                .put("sessionId", sessionId)
                .put("key", key)
                .put("path", path)
                .put("payload", payload)
                .put("attempts", attempts)
                .put("nextAttemptAt", nextAttemptAt);
    }

    static JournalEvent fromJson(JSONObject o) throws JSONException {
        return new JournalEvent(o.getString("eventId"), Kind.valueOf(o.getString("type")),
                o.getString("sessionId"), o.getString("key"), o.getString("path"),
                o.getJSONObject("payload"), o.optInt("attempts"), o.optLong("nextAttemptAt"));
    }
}
