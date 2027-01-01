package com.example.hotrelay.logging;

import com.example.hotrelay.session.TransferRecord;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;

/**
 * Fabrique les événements du journal, au format JSON de l'API (docs/journalisation.md §5).
 * Les dates sont en ISO-8601 UTC, par exemple {@code 2026-12-13T14:05:00Z}.
 */
public final class JournalEvents {

    private JournalEvents() { }

    public static JournalEvent session(String sessionId, String hostName, String hostIp,
                                       long startedAt, long endedAt) {
        JSONObject p = new JSONObject();
        put(p, "hostName", name(hostName));
        put(p, "hostIp", hostIp);
        put(p, "startedAt", iso(startedAt));
        put(p, "endedAt", endedAt > 0 ? iso(endedAt) : null);
        return JournalEvent.create(JournalEvent.Kind.SESSION, sessionId, "session:" + sessionId,
                "/api/sessions/" + sessionId, p);
    }

    public static JournalEvent participant(String sessionId, int deviceId, String name, boolean host,
                                           long joinedAt, long leftAt, String leftReason) {
        JSONObject p = new JSONObject();
        put(p, "deviceId", deviceId);
        put(p, "name", name(name));
        put(p, "role", host ? "HOST" : "CLIENT");
        put(p, "joinedAt", iso(joinedAt));
        put(p, "leftAt", leftAt > 0 ? iso(leftAt) : null);
        put(p, "leftReason", leftAt > 0 ? clip(leftReason, 64) : null);
        return JournalEvent.create(JournalEvent.Kind.PARTICIPANT, sessionId,
                "participant:" + sessionId + ":" + deviceId,
                "/api/sessions/" + sessionId + "/participants/" + deviceId, p);
    }

    public static JournalEvent transfer(String sessionId, TransferRecord t) {
        JSONObject p = new JSONObject();
        put(p, "transferId", t.transferId);
        put(p, "srcId", t.srcId);
        put(p, "srcName", name(t.srcName));
        put(p, "dstId", t.dstId);
        put(p, "dstName", name(t.dstName));
        put(p, "fileName", clip(t.fileName, 255));
        put(p, "fileSize", t.fileSize);
        put(p, "state", t.state);
        put(p, "sha256", t.sha256);
        put(p, "startedAt", iso(t.startedAt));
        put(p, "endedAt", t.endedAt > 0 ? iso(t.endedAt) : null);
        put(p, "blocksTotal", t.blocksTotal);
        put(p, "blocksDone", Math.min(t.blocksDone, t.blocksTotal));
        put(p, "packets", t.packets);
        put(p, "retries", t.retries);
        put(p, "errorCode", t.errorCode);
        put(p, "error", t.error);
        return JournalEvent.create(JournalEvent.Kind.TRANSFER, sessionId,
                "transfer:" + sessionId + ":" + t.transferId,
                "/api/sessions/" + sessionId + "/transfers/" + t.transferId, p);
    }

    /** Raison de départ lisible et courte : « silence de 15012 ms » devient « silence ». */
    public static String leftReason(String reason) {
        if (reason == null) return null;
        if (reason.startsWith("silence")) return "silence";
        return reason;
    }

    static String iso(long millis) {
        return Instant.ofEpochMilli(millis).toString();
    }

    /** Le serveur refuse un nom vide : « sans nom » plutôt qu'un événement perdu. */
    private static String name(String s) {
        return s == null || s.trim().isEmpty() ? "sans nom" : clip(s, 64);
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static void put(JSONObject o, String name, Object value) {
        try {
            o.put(name, value == null ? JSONObject.NULL : value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(name, e); // seulement pour NaN : impossible ici
        }
    }
}
