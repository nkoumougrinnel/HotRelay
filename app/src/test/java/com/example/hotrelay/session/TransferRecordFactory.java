package com.example.hotrelay.session;

/** Pour les tests d'autres paquets : fabrique un TransferRecord (constructeur du paquet). */
public final class TransferRecordFactory {

    private TransferRecordFactory() { }

    public static TransferRecord record(int tid, String state, long blocksDone) {
        boolean end = TransferRecord.isFinal(state);
        return new TransferRecord(tid, 1, "Emetteur", 2, "Destinataire", "essai.bin", 102400,
                state, end ? "ab".repeat(32) : null, 100, blocksDone, blocksDone, 0, 1000,
                end ? 2000 : 0, null, null);
    }
}
