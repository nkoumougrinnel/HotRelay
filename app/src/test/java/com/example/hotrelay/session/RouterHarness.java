package com.example.hotrelay.session;

import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.protocol.HrpPacket;
import com.example.hotrelay.protocol.Messages;

import java.util.HashSet;
import java.util.Set;

/** Pour les tests d'autres paquets : fait passer un transfert dans le vrai relais, sans réseau. */
public final class RouterHarness {

    private final Set<Integer> broken = new HashSet<>();
    private final TransferRouter router;

    public RouterHarness(TransferRouter.Observer observer) {
        router = new TransferRouter(new TransferRouter.Sink() {
            @Override public boolean sendTo(int id, HrpPacket p) { return !broken.contains(id); }
            @Override public boolean isConnected(int id) { return true; }
            @Override public String nameOf(int id) { return "Client " + id; }
        });
        router.setObserver(observer);
    }

    public void completeTransfer(int src, int dst, int tid, String name, long size) {
        router.onPacket(new Messages.Ready(src, dst, tid, name, size).toPacket(), src);
        router.onPacket(new Messages.YesReady(tid).toPacket(), dst);
        long total = Hrp.totalBlocks(size);
        for (long seq = 0; seq < total; seq++) {
            router.onPacket(new Messages.Take(tid, seq, total, new byte[8]).toPacket(), src);
            router.onPacket(new Messages.Nice(tid, seq).toPacket(), dst);
        }
        router.onPacket(new Messages.Finish(tid, new byte[Hrp.SHA256_SIZE]).toPacket(), src);
        router.onPacket(new Messages.Complete(tid).toPacket(), dst);
    }

    public void unreachableTransfer(int src, int dst, int tid, String name, long size) {
        router.onPacket(new Messages.Ready(src, dst, tid, name, size).toPacket(), src);
        router.onPacket(new Messages.YesReady(tid).toPacket(), dst);
        broken.add(dst);
        router.onPacket(new Messages.Take(tid, 0, Hrp.totalBlocks(size), new byte[8]).toPacket(), src);
        broken.remove(dst);
    }
}
