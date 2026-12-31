package com.example.hotrelay.ui.transfers;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.hotrelay.R;
import com.example.hotrelay.files.FileInfo;
import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.session.SessionManager;
import com.example.hotrelay.transfer.Transfer;
import com.example.hotrelay.ui.adapter.TransferStatusText;
import com.example.hotrelay.ui.widget.PacketGridView;
import com.example.hotrelay.ui.widget.RouteBinder;

/**
 * Détail d'un transfert (maquette app-5) : trajet, avancement, compteurs, grille des paquets.
 * Le Stop-and-Wait du protocole rendu visible.
 */
public class TransferDetailActivity extends AppCompatActivity implements SessionManager.Listener {

    private static final String EXTRA_ID = "transfer_id";

    public static void open(Context context, int transferId) {
        context.startActivity(new Intent(context, TransferDetailActivity.class).putExtra(EXTRA_ID, transferId));
    }

    private SessionManager session;
    private int transferId;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private View route, btnCancel;
    private TextView tvTop, tvFile, tvPercent, tvState;
    private TextView tvBlocks, tvBlocksLabel, tvPackets, tvPacketsLabel, tvRetries, tvRetriesLabel, tvSpeed;
    private TextView tvGridTitle, tvLegendDone, tvLegendRetried, tvLegendPending;
    private ProgressBar pbDetail;
    private PacketGridView grid;

    /** Rafraîchit le débit et le temps restant chaque seconde, même sans nouveau paquet. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_transfer_detail);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        session = SessionManager.get(this);
        transferId = getIntent().getIntExtra(EXTRA_ID, 0);

        route = findViewById(R.id.detailRoute);
        tvTop = findViewById(R.id.tvTopTitle);
        tvFile = findViewById(R.id.tvDetailFile);
        tvPercent = findViewById(R.id.tvDetailPercent);
        pbDetail = findViewById(R.id.pbDetail);
        tvState = findViewById(R.id.tvDetailState);
        tvBlocks = findViewById(R.id.tvMetricBlocks);
        tvBlocksLabel = findViewById(R.id.tvMetricBlocksLabel);
        tvPackets = findViewById(R.id.tvMetricPackets);
        tvPacketsLabel = findViewById(R.id.tvMetricPacketsLabel);
        tvRetries = findViewById(R.id.tvMetricRetries);
        tvRetriesLabel = findViewById(R.id.tvMetricRetriesLabel);
        tvSpeed = findViewById(R.id.tvMetricSpeed);
        tvGridTitle = findViewById(R.id.tvGridTitle);
        tvLegendDone = findViewById(R.id.tvLegendDone);
        tvLegendRetried = findViewById(R.id.tvLegendRetried);
        tvLegendPending = findViewById(R.id.tvLegendPending);
        grid = findViewById(R.id.packetGrid);
        btnCancel = findViewById(R.id.btnCancelSend);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnCancel.setOnClickListener(v -> confirmCancel());
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (session.getTransfer(transferId) == null) {
            finish(); // transfert inconnu (application redémarrée)
            return;
        }
        session.addListener(this);
        ui.post(tick);
    }

    @Override
    protected void onStop() {
        ui.removeCallbacks(tick);
        session.removeListener(this);
        super.onStop();
    }

    @Override
    public void onSessionChanged(SessionManager s) {
        render();
    }

    @Override
    public void onTransferChanged(Transfer t) {
        if (t.transferId == transferId) render();
    }

    // ------------------------------------------------------------------

    private void render() {
        Transfer t = session.getTransfer(transferId);
        if (t == null) return;

        tvTop.setText(titleFor(t));
        showRoute(t);

        tvFile.setText(t.fileName);
        tvPercent.setText(getString(R.string.percent, t.percent()));
        pbDetail.setProgress(t.percent());
        showStateLine(t);

        long now = System.currentTimeMillis();
        tvBlocks.setText(getString(R.string.blocks_ratio, t.blocksDone, t.blocksTotal));
        tvPackets.setText(String.valueOf(t.packets));
        tvRetries.setText(String.valueOf(t.retransmissions));
        tvSpeed.setText(getString(R.string.speed_value, FileInfo.formatSize(t.bytesPerSecond(now))));
        if (t.outgoing) {
            tvBlocksLabel.setText(R.string.metric_blocks_sent);
            tvPacketsLabel.setText(R.string.metric_packets_sent);
            tvRetriesLabel.setText(R.string.metric_retries);
            tvLegendDone.setText(R.string.legend_done);
            tvLegendRetried.setText(R.string.legend_retried);
            tvLegendPending.setText(R.string.legend_pending_out);
        } else {
            tvBlocksLabel.setText(R.string.metric_blocks_received);
            tvPacketsLabel.setText(R.string.metric_packets_received);
            tvRetriesLabel.setText(R.string.metric_duplicates);
            tvLegendDone.setText(R.string.legend_written);
            tvLegendRetried.setText(R.string.legend_duplicate);
            tvLegendPending.setText(R.string.legend_pending_in);
        }

        int cells = t.gridCells();
        long perCell = Math.max(1, (t.blocksTotal + cells - 1) / cells);
        tvGridTitle.setText(perCell > 1
                ? getString(R.string.grid_title_grouped, perCell)
                : getString(R.string.grid_title_single));
        grid.setTransfer(t);

        btnCancel.setVisibility(t.outgoing && !t.state.isFinished() ? View.VISIBLE : View.GONE);
    }

    /**
     * Trajet : l'expéditeur à gauche, le destinataire à droite, le relais au centre.
     * Si l'hôte est lui-même un bout du trajet, il n'y a que deux nœuds.
     */
    private void showRoute(Transfer t) {
        boolean iAmHost = session.getRole() == SessionManager.Role.HOST;
        String me = getString(iAmHost ? R.string.you_host : R.string.you);
        int myId = Math.max(0, session.getMyId());
        String meDetail = iAmHost ? getString(R.string.host_with_id, myId) : getString(R.string.id_label, myId);
        String peer = session.participantName(t.peerId);
        String peerDetail = t.peerId == Hrp.HOST_ID
                ? getString(R.string.host_with_id, t.peerId) : getString(R.string.id_label, t.peerId);

        boolean relayed = !iAmHost && t.peerId != Hrp.HOST_ID;
        String relayName = relayed ? session.getHostName() : null;
        String relayDetail = relayed ? getString(R.string.host_with_id, Hrp.HOST_ID) : null;

        if (t.outgoing) {
            RouteBinder.bind(route, me, meDetail, relayName, relayDetail, peer, peerDetail);
        } else {
            RouteBinder.bind(route, peer, peerDetail, relayName, relayDetail, me, meDetail);
        }
        RouteBinder.setCut(route, t.state == Transfer.State.FAILED);
    }

    private String titleFor(Transfer t) {
        switch (t.state) {
            case COMPLETED: return getString(t.outgoing ? R.string.detail_sent : R.string.detail_received);
            case FAILED: return getString(R.string.detail_failed);
            case CANCELLED: return getString(R.string.detail_cancelled);
            default: return getString(t.outgoing ? R.string.detail_sending : R.string.detail_receiving);
        }
    }

    /** « 1,2 Mo sur 1,8 Mo, encore 33 s environ », ou le statut (icône + mot) une fois fini. */
    private void showStateLine(Transfer t) {
        String done = FileInfo.formatSize(t.bytesDone());
        String total = FileInfo.formatSize(t.fileSize);
        if (t.state.isFinished() || t.state == Transfer.State.WAITING_ACCEPT
                || t.state == Transfer.State.VERIFYING) {
            TransferStatusText.bind(tvState, t, true);
            return;
        }
        tvState.setCompoundDrawablesRelative(null, null, null, null);
        tvState.setTextColor(getColor(R.color.text_secondary));
        long speed = t.bytesPerSecond(System.currentTimeMillis());
        if (speed <= 0) {
            tvState.setText(getString(R.string.bytes_progress, done, total));
        } else {
            long seconds = (t.fileSize - t.bytesDone()) / speed;
            tvState.setText(getString(R.string.bytes_progress_eta, done, total, duration(seconds)));
        }
    }

    private String duration(long s) {
        if (s < 60) return getString(R.string.duration_seconds, Math.max(1, s));
        return getString(R.string.duration_minutes, s / 60, s % 60);
    }

    /** Annuler l'envoi coupe le transfert : toujours une confirmation (DESIGN.md, bouton Danger). */
    private void confirmCancel() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.cancel_send)
                .setMessage(R.string.confirm_cancel_send)
                .setNegativeButton(R.string.keep_sending, null)
                .setPositiveButton(R.string.cancel_send, (d, w) -> session.cancelTransfer(transferId))
                .show();
    }
}
