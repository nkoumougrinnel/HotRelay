package com.example.hotrelay.session;

/**
 * Photo d'un transfert vu par le relais, pour le journal (docs/journalisation.md §6).
 *
 * <p>Immuable : le routeur en fabrique une nouvelle à chaque changement. Les compteurs sont
 * ceux que l'hôte observe en relayant (TAKE vus, doublons) ; les compteurs exacts restent dans
 * l'app de l'émetteur.</p>
 */
public final class TransferRecord {

    /** États du journal (mêmes valeurs que la colonne {@code state} du serveur). */
    public static final String WAITING_ACCEPT = "WAITING_ACCEPT";
    public static final String SENDING = "SENDING";
    public static final String VERIFYING = "VERIFYING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    /** Raison journalisée quand le relais ne peut pas joindre le destinataire (ajouts §3). */
    public static final String UNREACHABLE = "destinataire injoignable";
    public static final String PARTICIPANT_LEFT = "participant parti";
    public static final String ROUTE_EXPIRED = "route expirée";

    public final int transferId;
    public final int srcId;
    public final String srcName;
    public final int dstId;
    public final String dstName;
    public final String fileName;
    public final long fileSize;
    public final String state;
    /** Empreinte en hexadécimal (64 caractères), ou {@code null} avant FINISH. */
    public final String sha256;
    public final long blocksTotal;
    public final long blocksDone;
    public final long packets;
    public final long retries;
    public final long startedAt;
    /** 0 tant que le transfert n'est pas fini. */
    public final long endedAt;
    /** Code HRP de l'ERROR, ou {@code null}. */
    public final Integer errorCode;
    public final String error;

    TransferRecord(int transferId, int srcId, String srcName, int dstId, String dstName,
                   String fileName, long fileSize, String state, String sha256, long blocksTotal,
                   long blocksDone, long packets, long retries, long startedAt, long endedAt,
                   Integer errorCode, String error) {
        this.transferId = transferId;
        this.srcId = srcId;
        this.srcName = srcName;
        this.dstId = dstId;
        this.dstName = dstName;
        this.fileName = fileName;
        this.fileSize = fileSize;
        this.state = state;
        this.sha256 = sha256;
        this.blocksTotal = blocksTotal;
        this.blocksDone = blocksDone;
        this.packets = packets;
        this.retries = retries;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        this.errorCode = errorCode;
        this.error = error;
    }

    public static boolean isFinal(String state) {
        return COMPLETED.equals(state) || FAILED.equals(state) || CANCELLED.equals(state);
    }

    public boolean isFinal() {
        return isFinal(state);
    }
}
