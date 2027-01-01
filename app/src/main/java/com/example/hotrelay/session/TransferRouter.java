package com.example.hotrelay.session;

import android.util.Log;

import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.protocol.HrpPacket;
import com.example.hotrelay.protocol.Messages;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Relais de l'hôte (#21, #26) — protocole §2, §7, §9, §11.
 *
 * <p>L'hôte ne stocke aucun fichier : il garde seulement, pour chaque TRANSFER_ID,
 * qui envoie (SRC) et qui reçoit (DST).</p>
 *
 * <ul>
 *   <li><b>READY</b> : vérifie SRC = expéditeur réel, DST connecté, 1er octet du
 *       TRANSFER_ID = SRC, TRANSFER_ID inédit ; mémorise la route puis relaie.</li>
 *   <li><b>TAKE, FINISH, CANCEL</b> : seulement de SRC vers DST.</li>
 *   <li><b>YES_READY, NICE, COMPLETE</b> : seulement de DST vers SRC.</li>
 *   <li><b>ERROR</b> : dans les deux sens.</li>
 * </ul>
 *
 * <p>Le relais renvoie le datagramme tel quel : l'hôte ne fabrique jamais de NICE.
 * Chaque transfert a sa route : deux transferts simultanés ne se mélangent pas (#26).</p>
 *
 * <p>L'hôte (ID 0) peut lui-même envoyer ou recevoir : ses paquets entrent par
 * {@link #fromHost} et ceux qui lui sont destinés sortent par {@link LocalEndpoint}.</p>
 *
 * <p><b>Journal</b> (docs/journalisation.md §6) : le routeur observe les messages qu'il relaie et
 * tient, pour chaque route, l'état du transfert (nom, taille, noms, compteurs, empreinte). Il
 * prévient l'{@link Observer} à chaque changement d'état, et au plus une fois par seconde pour
 * la progression. Il ne modifie aucun paquet : le datagramme relayé reste identique.</p>
 *
 * <p>Utilisé uniquement sur le thread de {@link HostSession} : pas de verrou.</p>
 */
public final class TransferRouter {

    private static final String TAG = "TransferRouter";
    /** Une route sans activité depuis ce délai est oubliée (le destinataire abandonne à 15 s). */
    static final long ROUTE_IDLE_MS = 2 * Hrp.PEER_TIMEOUT_MS;

    /** Reçoit les messages de transfert destinés à l'hôte lui-même (DST = 0 ou SRC = 0). */
    public interface LocalEndpoint {
        void onPacket(HrpPacket packet);
    }

    /** Reçoit l'état d'un transfert à chaque changement (thread de la session : ne pas bloquer). */
    public interface Observer {
        void onTransfer(TransferRecord record);
    }

    /** Ce dont le routeur a besoin de l'hôte. */
    interface Sink {
        boolean sendTo(int participantId, HrpPacket packet);
        boolean isConnected(int participantId);
        /** Nom affiché d'un participant (copié dans le journal au moment des faits). */
        default String nameOf(int participantId) { return "ID " + participantId; }
    }

    /** Au plus une mise à jour de progression par seconde et par transfert (§6). */
    static final long PROGRESS_LOG_MS = 1000;

    static final class Route {
        final int transferId;
        final int src;
        final int dst;
        long lastActivity;
        boolean completed;

        // Métadonnées pour le journal (ajouts §3) : l'état complet est renvoyé à chaque PUT
        String srcName = "";
        String dstName = "";
        String fileName = "";
        long fileSize;
        String state = TransferRecord.WAITING_ACCEPT;
        String sha256;
        long blocksTotal;
        long blocksDone;
        long packets;
        long retries;
        long maxTakeSeq = -1;
        long startedAt;
        long endedAt;
        Integer errorCode;
        String error;
        long lastLogged;

        Route(int transferId, int src, int dst, long now) {
            this.transferId = transferId;
            this.src = src;
            this.dst = dst;
            this.lastActivity = now;
            this.startedAt = now;
        }

        int other(int id) {
            return id == src ? dst : src;
        }

        boolean isFinal() {
            return TransferRecord.isFinal(state);
        }

        /** Passe à un état final, une seule fois : les doublons (CANCEL ×3) ne changent rien. */
        boolean end(String finalState, Integer code, String reason, long now) {
            if (isFinal()) return false;
            state = finalState;
            errorCode = code;
            error = reason;
            endedAt = now;
            return true;
        }

        TransferRecord record() {
            return new TransferRecord(transferId, src, srcName, dst, dstName, fileName, fileSize,
                    state, sha256, blocksTotal, blocksDone, packets, retries, startedAt, endedAt,
                    errorCode, error);
        }

        @Override
        public String toString() {
            return String.format("%08X %d→%d", transferId, src, dst);
        }
    }

    private final Sink sink;
    private final Map<Integer, Route> routes = new HashMap<>();
    private LocalEndpoint local;
    private Observer observer = r -> { };
    /** Horloge, remplaçable par les tests. */
    LongSupplier clock = System::currentTimeMillis;

    TransferRouter(Sink sink) {
        this.sink = sink;
    }

    void setLocalEndpoint(LocalEndpoint endpoint) {
        this.local = endpoint;
    }

    void setObserver(Observer o) {
        this.observer = o == null ? r -> { } : o;
    }

    /** Nombre de transferts en cours (pour les logs et les tests). */
    int activeRoutes() {
        return routes.size();
    }

    // ------------------------------------------------------------------
    // Entrées
    // ------------------------------------------------------------------

    /** Message de transfert reçu d'un client connu. */
    void onPacket(HrpPacket p, int fromId) {
        route(p, fromId);
    }

    /** Message de transfert émis par l'hôte lui-même (ID 0). */
    void fromHost(HrpPacket p) {
        route(p, Hrp.HOST_ID);
    }

    /** Un participant est parti : ses transferts échouent, l'autre partie est prévenue (§11). */
    void onParticipantLeft(int id) {
        Iterator<Route> it = routes.values().iterator();
        while (it.hasNext()) {
            Route r = it.next();
            if (r.src != id && r.dst != id) continue;
            it.remove();
            if (!r.completed) {
                Log.i(TAG, "transfert " + r + " interrompu : départ de " + id);
                deliver(r.other(id), new Messages.ErrorMessage(Hrp.ERR_TRANSFER_FAILED, r.transferId).toPacket());
            }
            if (r.end(TransferRecord.FAILED, null, TransferRecord.PARTICIPANT_LEFT, clock.getAsLong())) {
                log(r);
            }
        }
    }

    /** Oublie les routes inactives (appelé régulièrement par l'hôte). */
    void expireIdle(long now) {
        Iterator<Route> it = routes.values().iterator();
        while (it.hasNext()) {
            Route r = it.next();
            if (now - r.lastActivity > ROUTE_IDLE_MS) {
                Log.d(TAG, "route oubliée (inactive) : " + r);
                it.remove();
                if (r.end(TransferRecord.FAILED, null, TransferRecord.ROUTE_EXPIRED, now)) log(r);
            }
        }
    }

    // ------------------------------------------------------------------
    // Routage
    // ------------------------------------------------------------------

    private void route(HrpPacket p, int fromId) {
        if (p.type == Hrp.READY) {
            onReady(p, fromId);
            return;
        }
        int tid = p.transferId();
        Route r = routes.get(tid);
        if (r == null) {
            if (p.type == Hrp.ERROR) return; // jamais d'ERROR en réponse à un ERROR
            Log.d(TAG, Hrp.typeName(p.type) + String.format(" pour un transfert inconnu %08X", tid));
            reply(fromId, Hrp.ERR_UNKNOWN_TRANSFER, tid);
            return;
        }
        if (!allowed(p.type, r, fromId)) {
            Log.w(TAG, Hrp.typeName(p.type) + " de " + fromId + " refusé pour " + r);
            return;
        }
        long now = clock.getAsLong();
        r.lastActivity = now;
        boolean changed = observe(r, p, now);
        int to = r.other(fromId);
        if (!deliver(to, p)) {
            routes.remove(tid);
            reply(fromId, Hrp.ERR_UNKNOWN_PARTICIPANT, tid);
            // Sans cette ligne, le transfert resterait « En cours » dans le journal (ajouts §3)
            r.end(TransferRecord.FAILED, null, TransferRecord.UNREACHABLE, now);
            log(r);
            return;
        }
        if (changed || now - r.lastLogged >= PROGRESS_LOG_MS) log(r);
        switch (p.type) {
            case Hrp.COMPLETE:
                r.completed = true; // on garde la route un moment : FINISH renvoyé ⇒ COMPLETE renvoyé
                Log.i(TAG, "transfert terminé : " + r);
                break;
            case Hrp.CANCEL:
            case Hrp.ERROR:
                r.completed = true; // fin, mais les doublons (CANCEL ×3) doivent encore passer
                break;
            default:
                break;
        }
    }

    private void onReady(HrpPacket p, int fromId) {
        Messages.Ready m;
        try {
            m = Messages.Ready.parse(p);
        } catch (Messages.MalformedPacketException e) {
            Log.w(TAG, "READY mal formé : " + e.getMessage());
            reply(fromId, Hrp.ERR_INVALID_MESSAGE, p.transferId());
            return;
        }
        // Contrôles du §7 (READY) et du §12
        if (m.src != fromId || Hrp.senderOf(m.transferId) != fromId) {
            Log.w(TAG, "READY usurpé : SRC=" + m.src + " mais reçu de " + fromId);
            reply(fromId, Hrp.ERR_INVALID_MESSAGE, m.transferId);
            return;
        }
        boolean dstReachable = m.dst == Hrp.HOST_ID ? local != null : sink.isConnected(m.dst);
        if (m.dst == m.src || !dstReachable) {
            reply(fromId, Hrp.ERR_UNKNOWN_PARTICIPANT, m.transferId);
            if (m.dst != m.src && routes.get(m.transferId) == null) {
                // Destinataire parti avant le READY : le transfert est journalisé en échec
                Route failed = newRoute(m, clock.getAsLong());
                failed.end(TransferRecord.FAILED, null, TransferRecord.UNREACHABLE, failed.startedAt);
                log(failed);
            }
            return;
        }
        Route existing = routes.get(m.transferId);
        if (existing != null) {
            if (existing.src != m.src || existing.dst != m.dst) {
                reply(fromId, Hrp.ERR_INVALID_MESSAGE, m.transferId); // TRANSFER_ID déjà pris
                return;
            }
            // READY renvoyé (YES_READY perdu) : on relaie à nouveau, le destinataire répondra pareil.
            existing.retries++;
        } else {
            Route created = newRoute(m, clock.getAsLong());
            routes.put(m.transferId, created);
            Log.i(TAG, "nouveau transfert " + created + " « " + m.fileName
                    + " » " + m.fileSize + " o (" + routes.size() + " en cours)");
            log(created);
        }
        Route r = routes.get(m.transferId);
        r.lastActivity = clock.getAsLong();
        if (!deliver(m.dst, p)) {
            routes.remove(m.transferId);
            reply(fromId, Hrp.ERR_UNKNOWN_PARTICIPANT, m.transferId);
            r.end(TransferRecord.FAILED, null, TransferRecord.UNREACHABLE, clock.getAsLong());
            log(r);
        }
    }

    private Route newRoute(Messages.Ready m, long now) {
        Route r = new Route(m.transferId, m.src, m.dst, now);
        r.srcName = sink.nameOf(m.src);
        r.dstName = sink.nameOf(m.dst);
        r.fileName = m.fileName;
        r.fileSize = m.fileSize;
        r.blocksTotal = Hrp.totalBlocks(m.fileSize);
        return r;
    }

    // ------------------------------------------------------------------
    // Journal : ce que le relais observe (il ne touche pas au paquet)
    // ------------------------------------------------------------------

    /** Met à jour l'état de la route. Renvoie true si l'état a changé (journal immédiat). */
    private boolean observe(Route r, HrpPacket p, long now) {
        try {
            switch (p.type) {
                case Hrp.YES_READY:
                    if (!TransferRecord.WAITING_ACCEPT.equals(r.state)) return false;
                    r.state = TransferRecord.SENDING;
                    return true;
                case Hrp.TAKE: {
                    Messages.Take t = Messages.Take.parse(p);
                    r.packets++;
                    r.blocksTotal = t.total;
                    if (t.seq <= r.maxTakeSeq) r.retries++; // bloc renvoyé (NICE perdu)
                    else r.maxTakeSeq = t.seq;
                    return false;
                }
                case Hrp.NICE:
                    r.blocksDone = Math.max(r.blocksDone, Messages.Nice.parse(p).seq + 1);
                    return false;
                case Hrp.FINISH:
                    if (r.isFinal() || r.sha256 != null) return false;
                    r.sha256 = hex(Messages.Finish.parse(p).sha256);
                    r.state = TransferRecord.VERIFYING;
                    return true;
                case Hrp.COMPLETE:
                    if (!r.end(TransferRecord.COMPLETED, null, null, now)) return false;
                    r.blocksDone = r.blocksTotal;
                    return true;
                case Hrp.CANCEL:
                    return r.end(TransferRecord.CANCELLED, null, null, now);
                case Hrp.ERROR: {
                    int code = Messages.ErrorMessage.parse(p).code;
                    return r.end(TransferRecord.FAILED, code, Hrp.errorText(code), now);
                }
                default:
                    return false;
            }
        } catch (Messages.MalformedPacketException e) {
            return false; // le destinataire le refusera ; le journal ne change pas
        }
    }

    private void log(Route r) {
        r.lastLogged = clock.getAsLong();
        try {
            observer.onTransfer(r.record());
        } catch (RuntimeException e) {
            Log.w(TAG, "journal : " + e.getMessage()); // le journal ne doit jamais casser le relais
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        return sb.toString();
    }

    /** Qui a le droit d'envoyer quoi (§6). */
    private static boolean allowed(int type, Route r, int fromId) {
        switch (type) {
            case Hrp.TAKE:
            case Hrp.FINISH:
            case Hrp.CANCEL:
                return fromId == r.src;
            case Hrp.YES_READY:
            case Hrp.NICE:
            case Hrp.COMPLETE:
                return fromId == r.dst;
            case Hrp.ERROR:
                return fromId == r.src || fromId == r.dst;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------
    // Sorties
    // ------------------------------------------------------------------

    /** Envoie vers un participant, ou vers l'hôte lui-même si l'ID est 0. */
    private boolean deliver(int to, HrpPacket p) {
        if (to == Hrp.HOST_ID) {
            if (local == null) return false;
            local.onPacket(p);
            return true;
        }
        return sink.sendTo(to, p);
    }

    private void reply(int to, int code, int tid) {
        deliver(to, new Messages.ErrorMessage(code, tid).toPacket());
    }

    /** Pour les tests. */
    List<Route> snapshot() {
        return new ArrayList<>(routes.values());
    }
}
