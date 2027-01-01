package com.example.hotrelay.logging;

import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.session.TransferRecord;
import com.example.hotrelay.session.TransferRouter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Le journal d'une session hôte : transforme ce qui se passe (démarrage, arrivées, départs,
 * transferts, fin) en événements pour la file (docs/journalisation.md §6).
 *
 * <p>Sans Android : testé directement. Appelé depuis le thread de l'interface et depuis celui de
 * la session ; il ne fait que fabriquer des événements et les passer à {@code out}, qui les
 * dépose dans la file sans attendre le réseau.</p>
 */
public final class HostJournal implements TransferRouter.Observer {

    /** Intervalle du rappel de session : le serveur voit que l'hôte est toujours là (ajouts §2). */
    public static final long HEARTBEAT_MS = 30_000;

    private final String sessionId;
    private final String hostName;
    private final String hostIp;
    private final long startedAt;
    private final Consumer<JournalEvent> out;
    /** Participants encore là : ID → (nom, heure d'arrivée). Fermés à la fin de la session. */
    private final Map<Integer, Object[]> present = new ConcurrentHashMap<>();
    private volatile boolean ended;

    public HostJournal(String sessionId, String hostName, String hostIp, long startedAt,
                       Consumer<JournalEvent> out) {
        this.sessionId = sessionId;
        this.hostName = hostName;
        this.hostIp = hostIp;
        this.startedAt = startedAt;
        this.out = out;
    }

    public String getSessionId() {
        return sessionId;
    }

    /** Démarrage de l'hôte : la session, puis l'hôte comme participant 0. */
    public void start() {
        out.accept(JournalEvents.session(sessionId, hostName, hostIp, startedAt, 0));
        out.accept(JournalEvents.participant(sessionId, Hrp.HOST_ID, hostName, true, startedAt, 0, null));
    }

    /** Toutes les 30 s : la même session, sans fin. La file ne laisse pas ce rappel écraser la fin. */
    public void heartbeat() {
        if (ended) return;
        out.accept(JournalEvents.session(sessionId, hostName, hostIp, startedAt, 0));
    }

    public void participantJoined(int id, String name, long at) {
        if (ended) return;
        present.put(id, new Object[]{name, at});
        out.accept(JournalEvents.participant(sessionId, id, name, false, at, 0, null));
    }

    public void participantLeft(int id, String name, long at, String reason) {
        Object[] p = present.remove(id);
        long joined = p != null ? (long) p[1] : at;
        out.accept(JournalEvents.participant(sessionId, id, name, false, joined, at,
                JournalEvents.leftReason(reason)));
    }

    @Override
    public void onTransfer(TransferRecord record) {
        out.accept(JournalEvents.transfer(sessionId, record));
    }

    /** Fin de la session : les participants encore là partent, l'hôte aussi, la session a sa fin. */
    public void end(long at, String reason) {
        if (ended) return;
        ended = true;
        for (Map.Entry<Integer, Object[]> e : present.entrySet()) {
            out.accept(JournalEvents.participant(sessionId, e.getKey(), (String) e.getValue()[0],
                    false, (long) e.getValue()[1], at, "fin de session"));
        }
        present.clear();
        out.accept(JournalEvents.participant(sessionId, Hrp.HOST_ID, hostName, true, startedAt, at, reason));
        out.accept(JournalEvents.session(sessionId, hostName, hostIp, startedAt, at));
    }
}
