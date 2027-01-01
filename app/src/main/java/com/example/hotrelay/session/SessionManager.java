package com.example.hotrelay.session;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.example.hotrelay.R;
import com.example.hotrelay.files.FileInfo;
import com.example.hotrelay.model.Participant;
import com.example.hotrelay.logging.HostJournal;
import com.example.hotrelay.logging.JournalClient;
import com.example.hotrelay.network.NetworkUtils;
import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.protocol.Messages;
import com.example.hotrelay.transfer.DownloadsStorage;
import com.example.hotrelay.transfer.Transfer;
import com.example.hotrelay.transfer.TransferEngine;

import java.net.InetAddress;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Point d'entrée unique de l'interface vers le réseau (#16, #18).
 *
 * <p>Une seule session à la fois dans l'application : hôte OU client. Elle survit aux
 * changements d'écran. Les écrans s'abonnent avec {@link #addListener} dans
 * {@code onStart} et se désabonnent dans {@code onStop}.</p>
 *
 * <p>Tout ce qui sort d'ici arrive sur le <b>thread UI</b> : les écrans peuvent
 * toucher aux vues directement. Les getters sont à appeler depuis le thread UI.</p>
 */
public final class SessionManager {

    public enum Role { NONE, HOST, CLIENT }

    public enum Status { IDLE, JOINING, CONNECTED }

    /** Abonnement des écrans. Toutes les méthodes sont appelées sur le thread UI. */
    public interface Listener {
        /** Rôle, statut ou liste des participants ont changé. */
        void onSessionChanged(SessionManager session);

        /** Le client vient d'être admis (JOIN reçu). */
        default void onJoined(int myId, String hostName) {}

        /** La tentative de connexion a échoué (hôte injoignable, session pleine…). */
        default void onJoinFailed(String reason) {}

        /** La session s'est terminée sans que l'utilisateur l'ait demandé (EXIT, hôte perdu). */
        default void onSessionEnded(String reason) {}

        /** Un transfert (envoi ou réception) a avancé ou changé d'état. */
        default void onTransferChanged(Transfer transfer) {}
    }

    private static final String PREFS = "hotrelay";
    private static final String KEY_NAME = "device_name";
    /** Hôte : vérification que le réseau de la session (hotspot ou Wi-Fi) est toujours là. */
    private static final long HOTSPOT_CHECK_MS = 3000;

    private static SessionManager instance;

    public static synchronized SessionManager get(Context context) {
        if (instance == null) instance = new SessionManager(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private Role role = Role.NONE;
    private Status status = Status.IDLE;
    private HostSession host;
    private ClientSession client;
    private List<Participant> participants = Collections.emptyList();
    private int myId = -1;
    private String hostName = "";
    private InetAddress hostIp;
    /** Hôte : journal de la session en cours (null si client ou pas de session). */
    private volatile HostJournal journal;
    /** Hôte : true si la session a été créée sur un Wi-Fi ordinaire plutôt que sur le hotspot. */
    private boolean hostOnWifi;

    /** Moteur de transfert de la session en cours (créé dès qu'on connaît son ID). */
    private volatile TransferEngine engine;
    /** Tous les transferts de cette exécution de l'app, du plus ancien au plus récent. */
    private final Map<Integer, Transfer> transfers = new LinkedHashMap<>();
    private TransferNotifier notifier;

    private SessionManager(Context app) {
        this.app = app;
    }

    // ------------------------------------------------------------------
    // Abonnements
    // ------------------------------------------------------------------

    public void addListener(Listener l) {
        listeners.add(l);
        l.onSessionChanged(this);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // ------------------------------------------------------------------
    // Nom de l'appareil (Paramètres)
    // ------------------------------------------------------------------

    public String getDeviceName() {
        String n = prefs().getString(KEY_NAME, null);
        return n == null || n.trim().isEmpty() ? Build.MODEL : n;
    }

    public void setDeviceName(String name) {
        prefs().edit().putString(KEY_NAME, name == null ? "" : name.trim()).apply();
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------
    // Hôte
    // ------------------------------------------------------------------

    /** Ouvre la session hôte sur le hotspot, port 50000. Sans effet si elle est déjà ouverte. */
    public void startHost() throws SocketException {
        startHost(false);
    }

    /**
     * Ouvre la session hôte sur le Wi-Fi auquel ce téléphone est connecté (box, routeur).
     * Les autres téléphones du même Wi-Fi la rejoignent en tapant l'adresse affichée.
     */
    public void startHostOnWifi() throws SocketException {
        startHost(true);
    }

    private void startHost(boolean onWifi) throws SocketException {
        if (role == Role.HOST) return;
        if (role != Role.NONE) throw new IllegalStateException("une session client est en cours");
        // Journal (docs/journalisation.md §6) : identifiant généré ici, pas par le serveur, pour
        // pouvoir tout mettre en file même si le serveur est absent.
        InetAddress shareIp = onWifi ? NetworkUtils.getWifiIp(app) : NetworkUtils.getHotspotIp(app);
        HostJournal hj = new HostJournal(UUID.randomUUID().toString(), getDeviceName(),
                shareIp == null ? null : shareIp.getHostAddress(), System.currentTimeMillis(),
                JournalClient.get(app)::enqueue);
        HostSession h = new HostSession(getDeviceName(), new HostSession.Listener() {
            @Override
            public void onParticipantsChanged(List<Messages.Participant> list) {
                main.post(() -> onHostParticipants(list));
            }

            // Ces deux-là arrivent sur le thread de la session : le journal ne fait que déposer
            // un événement dans sa file, sans attendre le réseau.
            @Override
            public void onParticipantJoined(ParticipantRegistry.Entry p) {
                hj.participantJoined(p.id, p.name, System.currentTimeMillis());
            }

            @Override
            public void onParticipantLeft(ParticipantRegistry.Entry p, String reason) {
                hj.participantLeft(p.id, p.name, System.currentTimeMillis(), reason);
            }
        });
        h.setTransferObserver(hj);
        h.start();
        journal = hj;
        hj.start();
        main.postDelayed(journalHeartbeat, HostJournal.HEARTBEAT_MS);
        TransferEngine e = newEngine(Hrp.HOST_ID, h::sendFromHost);
        h.setLocalEndpoint(e::onPacket); // l'hôte envoie / reçoit lui aussi
        engine = e;
        host = h;
        role = Role.HOST;
        status = Status.CONNECTED;
        myId = Hrp.HOST_ID;
        hostName = getDeviceName();
        hostOnWifi = onWifi;
        SessionService.start(app);
        main.postDelayed(networkWatch, HOTSPOT_CHECK_MS);
        notifyChanged();
    }

    private void onHostParticipants(List<Messages.Participant> list) {
        if (role != Role.HOST || host == null) return;
        List<Participant> out = new ArrayList<>();
        for (Messages.Participant p : list) {
            String ip = null;
            int port = 0;
            ParticipantRegistry.Entry e = host.getRegistry().get(p.id);
            if (e != null) {
                ip = e.address.getHostAddress();
                port = e.port;
            }
            out.add(toModel(p, ip, port));
        }
        participants = out;
        notifyChanged();
    }

    /** Hôte : rappel de session toutes les 30 s, pour que le serveur sache que l'hôte est là. */
    private final Runnable journalHeartbeat = new Runnable() {
        @Override
        public void run() {
            HostJournal hj = journal;
            if (role != Role.HOST || hj == null) return;
            hj.heartbeat();
            main.postDelayed(this, HostJournal.HEARTBEAT_MS);
        }
    };

    /** Hôte : si le point d'accès (ou le Wi-Fi) est coupé, la session s'arrête (EXIT à tous). */
    private final Runnable networkWatch = new Runnable() {
        @Override
        public void run() {
            if (role != Role.HOST) return;
            if (getShareIp() == null) {
                endSession(app.getString(hostOnWifi ? R.string.wifi_off_reason : R.string.hotspot_off_reason));
                return;
            }
            main.postDelayed(this, HOTSPOT_CHECK_MS);
        }
    };

    /** Hôte : true si la session tourne sur un Wi-Fi ordinaire (les invités tapent l'adresse). */
    public boolean isHostOnWifi() { return hostOnWifi; }

    /** IP à donner aux invités : celle du hotspot, ou celle du Wi-Fi si la session y a été créée. */
    public String getShareIp() {
        InetAddress a = hostOnWifi ? NetworkUtils.getWifiIp(app) : NetworkUtils.getHotspotIp(app);
        return a == null ? null : a.getHostAddress();
    }

    // ------------------------------------------------------------------
    // Client
    // ------------------------------------------------------------------

    /** Envoie NEW à l'hôte. Le résultat arrive par onJoined / onJoinFailed. */
    public void join(InetAddress hostAddress, String name) throws SocketException {
        if (role != Role.NONE) throw new IllegalStateException("une session est déjà en cours");
        setDeviceName(name);
        final ClientSession[] self = new ClientSession[1];
        ClientSession c = new ClientSession(getDeviceName(), hostAddress, new ClientSession.Listener() {
            @Override
            public void onJoined(int id, String hName) {
                // Le moteur doit exister avant le premier READY : créé ici, sur le thread réseau.
                engine = newEngine(id, self[0]::send);
                main.post(() -> onClientJoined(id, hName));
            }

            @Override
            public void onTransferPacket(com.example.hotrelay.protocol.HrpPacket packet) {
                TransferEngine e = engine;
                if (e != null) e.onPacket(packet);
            }

            @Override
            public void onParticipantsChanged(List<Messages.Participant> list) {
                main.post(() -> onClientParticipants(list));
            }

            @Override
            public void onJoinFailed(String reason) {
                main.post(() -> onClientJoinFailed(reason));
            }

            @Override
            public void onDisconnected(String reason) {
                main.post(() -> onClientDisconnected(reason));
            }
        });
        self[0] = c;
        c.start();
        client = c;
        hostIp = hostAddress;
        role = Role.CLIENT;
        status = Status.JOINING;
        SessionService.start(app);
        notifyChanged();
    }

    /** IP de la passerelle Wi-Fi = IP probable de l'hôte, pour pré-remplir le champ (#13). */
    public String guessHostIp() {
        InetAddress a = NetworkUtils.getGatewayIp(app);
        return a == null ? null : a.getHostAddress();
    }

    private void onClientJoined(int id, String hName) {
        if (role != Role.CLIENT) return;
        myId = id;
        hostName = hName;
        status = Status.CONNECTED;
        notifyChanged();
        for (Listener l : listeners) l.onJoined(id, hName);
    }

    private void onClientParticipants(List<Messages.Participant> list) {
        if (role != Role.CLIENT) return;
        List<Participant> out = new ArrayList<>();
        for (Messages.Participant p : list) {
            // Les clients ne connaissent que l'IP de l'hôte (§7 : IP et ports jamais diffusés).
            String ip = p.id == Hrp.HOST_ID && hostIp != null ? hostIp.getHostAddress() : null;
            out.add(toModel(p, ip, p.id == Hrp.HOST_ID ? Hrp.PORT : 0));
        }
        participants = out;
        notifyChanged();
    }

    private void onClientJoinFailed(String reason) {
        stopEngine(reason);
        reset();
        for (Listener l : listeners) l.onJoinFailed(reason);
    }

    private void onClientDisconnected(String reason) {
        stopEngine(reason);
        reset();
        for (Listener l : listeners) l.onSessionEnded(reason);
    }

    // ------------------------------------------------------------------
    // Transferts (#22, #23)
    // ------------------------------------------------------------------

    private TransferEngine newEngine(int id, TransferEngine.PacketSender sender) {
        return new TransferEngine(id, sender, new DownloadsStorage(app),
                t -> main.post(() -> onTransferUpdate(t)));
    }

    private void onTransferUpdate(Transfer t) {
        Transfer before = transfers.put(t.transferId, t);
        for (Listener l : listeners) l.onTransferChanged(t);
        if (!t.outgoing) announceIncoming(before, t);
        boolean justFinished = t.state.isFinished() && (before == null || !before.state.isFinished());
        if (justFinished) {
            if (notifier == null) notifier = new TransferNotifier(app);
            notifier.onFinished(t, participantName(t.peerId));
        }
    }

    /** Destinataire : un message court, quel que soit l'écran ouvert. */
    private void announceIncoming(Transfer before, Transfer t) {
        boolean changed = before == null || before.state != t.state;
        if (!changed) return;
        String from = participantName(t.peerId);
        String msg = null;
        if (before == null) {
            msg = app.getString(R.string.receiving_file, t.fileName, from);
        } else if (t.state == Transfer.State.COMPLETED) {
            msg = app.getString(R.string.received_file, from, t.fileName);
        } else if (t.state == Transfer.State.FAILED) {
            msg = app.getString(R.string.receive_failed, t.fileName, t.error);
        }
        if (msg != null) android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_LONG).show();
    }

    /**
     * Envoie un fichier à un participant.
     *
     * @return le TRANSFER_ID, ou -1 s'il n'y a pas de session connectée.
     */
    public int sendFile(FileInfo file, int recipientId) {
        TransferEngine e = engine;
        if (e == null || status != Status.CONNECTED) return -1;
        return e.send(file.name, file.size, () -> file.open(app.getContentResolver()), recipientId);
    }

    /** Annule un envoi en cours (CANCEL ×3). */
    public void cancelTransfer(int transferId) {
        TransferEngine e = engine;
        if (e != null) e.cancel(transferId);
    }

    public Transfer getTransfer(int transferId) {
        return transfers.get(transferId);
    }

    /** Transferts du plus récent au plus ancien. */
    public List<Transfer> getTransfers() {
        List<Transfer> l = new ArrayList<>(transfers.values());
        Collections.reverse(l);
        return l;
    }

    /** Nom d'un participant par son ID (ou « ID n » s'il est parti). */
    public String participantName(int id) {
        for (Participant p : participants) {
            if (p.getId().equals(String.valueOf(id))) return p.getName();
        }
        return "ID " + id;
    }

    private void stopEngine(String reason) {
        TransferEngine e = engine;
        engine = null;
        if (e != null) e.shutdown(reason);
    }

    // ------------------------------------------------------------------
    // Fin de session
    // ------------------------------------------------------------------

    /** Arrête la session en cours (hôte : EXIT ×3 ; client : BYE). */
    public void stop() {
        stop(app.getString(R.string.stop_requested_reason));
    }

    private void stop(String reason) {
        HostJournal hj = journal;
        journal = null;
        main.removeCallbacks(journalHeartbeat);
        if (hj != null) hj.end(System.currentTimeMillis(), reason);
        stopEngine("session fermée");
        main.removeCallbacks(networkWatch);
        if (host != null) host.stop();
        if (client != null) client.leave();
        reset();
    }

    /** Fin de session non demandée par l'utilisateur : arrêt + message aux écrans. */
    private void endSession(String reason) {
        stop(reason);
        for (Listener l : listeners) l.onSessionEnded(reason);
    }

    private void reset() {
        SessionService.stop(app);
        host = null;
        client = null;
        role = Role.NONE;
        status = Status.IDLE;
        participants = Collections.emptyList();
        myId = -1;
        hostName = "";
        hostIp = null;
        hostOnWifi = false;
        notifyChanged();
    }

    // ------------------------------------------------------------------
    // Lecture de l'état (thread UI)
    // ------------------------------------------------------------------

    public Role getRole() { return role; }

    public Status getStatus() { return status; }

    public boolean isActive() { return role != Role.NONE; }

    /** Tous les participants, hôte compris (ID 0 en premier). */
    public List<Participant> getParticipants() { return participants; }

    /** Participants sauf l'hôte. */
    public List<Participant> getClients() {
        List<Participant> out = new ArrayList<>();
        for (Participant p : participants) if (!p.isHost()) out.add(p);
        return out;
    }

    public int getMyId() { return myId; }

    public String getHostName() { return hostName; }

    /** IP de l'hôte vue par ce téléphone (client), ou celle à donner aux invités (hôte). */
    public String getHostAddress() {
        if (role == Role.CLIENT && hostIp != null) return hostIp.getHostAddress();
        if (role == Role.HOST) return getShareIp();
        return null;
    }

    /** Destinataires possibles : tous les participants sauf ce téléphone. */
    public List<Participant> getOthers() {
        List<Participant> out = new ArrayList<>();
        for (Participant p : participants) if (!p.isMe()) out.add(p);
        return out;
    }

    /** Pour la couche transfert (bloc 2). */
    public HostSession getHostSession() { return host; }

    /** Pour la couche transfert (bloc 2). */
    public ClientSession getClientSession() { return client; }

    // ------------------------------------------------------------------

    private Participant toModel(Messages.Participant p, String ip, int port) {
        Participant m = new Participant(String.valueOf(p.id), p.name, ip, port, true, p.id == Hrp.HOST_ID);
        m.setMe(p.id == myId);
        return m;
    }

    private void notifyChanged() {
        for (Listener l : listeners) l.onSessionChanged(this);
    }
}
