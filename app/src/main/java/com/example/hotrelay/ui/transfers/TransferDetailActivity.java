package com.example.hotrelay.ui.transfers;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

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

/**
 * Écran 4 : détail d'un transfert (trajet, avancement, compteurs NICE / TAKE / renvois,
 * débit, grille des paquets en direct). Le Stop-and-Wait du protocole rendu visible.
 */
public class TransferDetailActivity extends AppCompatActivity implements SessionManager.Listener {

    private static final String EXTRA_ID = "transfer_id";

    public static void open(Context context, int transferId) {
        context.startActivity(new Intent(context, TransferDetailActivity.class).putExtra(EXTRA_ID, transferId));
    }

    private SessionManager session;
    private int transferId;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private View btnCancel, node2, line2;
    private TextView tvTop, tvDetailTitle, tvFile, tvPercent, tvState;
    private TextView tvNode1Name, tvNode1Detail, tvNode2Name, tvNode2Detail, tvNode3Name, tvNode3Detail;
    private TextView tvBlocks, tvBlocksLabel, tvAcks, tvAcksLabel, tvRetries, tvRetriesLabel, tvSpeed, tvSpeedLabel;
    private TextView tvGridTitle, tvGrid, tvLegend;
    private ProgressBar pbDetail;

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
        View root = findViewById(android.R.id.content);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        session = SessionManager.get(this);
        transferId = getIntent().getIntExtra(EXTRA_ID, 0);

        tvTop = findViewById(R.id.tvTopTitle);
        tvDetailTitle = findViewById(R.id.tvDetailTitle);
        tvNode1Name = findViewById(R.id.tvNode1Name);
        tvNode1Detail = findViewById(R.id.tvNode1Detail);
        tvNode2Name = findViewById(R.id.tvNode2Name);
        tvNode2Detail = findViewById(R.id.tvNode2Detail);
        tvNode3Name = findViewById(R.id.tvNode3Name);
        tvNode3Detail = findViewById(R.id.tvNode3Detail);
        node2 = findViewById(R.id.node2);
        line2 = findViewById(R.id.tvLine2);
        tvFile = findViewById(R.id.tvDetailFile);
        tvPercent = findViewById(R.id.tvDetailPercent);
        pbDetail = findViewById(R.id.pbDetail);
        tvState = findViewById(R.id.tvDetailState);
        tvBlocks = findViewById(R.id.tvMetricBlocks);
        tvBlocksLabel = findViewById(R.id.tvMetricBlocksLabel);
        tvAcks = findViewById(R.id.tvMetricAcks);
        tvAcksLabel = findViewById(R.id.tvMetricAcksLabel);
        tvRetries = findViewById(R.id.tvMetricRetries);
        tvRetriesLabel = findViewById(R.id.tvMetricRetriesLabel);
        tvSpeed = findViewById(R.id.tvMetricSpeed);
        tvSpeedLabel = findViewById(R.id.tvMetricSpeedLabel);
        tvGridTitle = findViewById(R.id.tvGridTitle);
        tvGrid = findViewById(R.id.tvPacketGrid);
        tvLegend = findViewById(R.id.tvGridLegend);
        btnCancel = findViewById(R.id.btnCancelSend);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnCancel.setOnClickListener(v -> session.cancelTransfer(transferId));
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

    private void render() {
        Transfer t = session.getTransfer(transferId);
        if (t == null) return;
        tvTop.setText(t.fileName);
        showDetail(t);
    }

    private void showDetail(Transfer t) {
        tvDetailTitle.setText(titleFor(t));
        showRoute(t);

        tvFile.setText(t.fileName);
        tvPercent.setText(t.percent() + " %");
        pbDetail.setProgress(t.percent());
        tvState.setText(stateLine(t));

        long now = System.currentTimeMillis();
        if (t.outgoing) {
            tvBlocks.setText(t.blocksDone + " / " + t.blocksTotal);
            tvBlocksLabel.setText(R.string.metric_blocks_sent);
            tvAcks.setText(String.valueOf(t.packets));
            tvAcksLabel.setText(R.string.metric_take_sent);
            tvRetriesLabel.setText(R.string.metric_retries);
            tvLegend.setText(R.string.grid_legend_out);
        } else {
            tvBlocks.setText(t.blocksDone + " / " + t.blocksTotal);
            tvBlocksLabel.setText(R.string.metric_blocks_received);
            tvAcks.setText(String.valueOf(t.packets));
            tvAcksLabel.setText(R.string.metric_take_received);
            tvRetriesLabel.setText(R.string.metric_duplicates);
            tvLegend.setText(R.string.grid_legend_in);
        }
        tvRetries.setText(String.valueOf(t.retransmissions));
        tvSpeed.setText(FileInfo.formatSize(t.bytesPerSecond(now)) + "/s");
        tvSpeedLabel.setText(R.string.metric_speed);

        int cells = t.gridCells();
        long perCell = Math.max(1, (t.blocksTotal + cells - 1) / cells);
        tvGridTitle.setText(perCell > 1
                ? getString(R.string.grid_title_grouped, t.blocksTotal, perCell)
                : getString(R.string.grid_title, t.blocksTotal));
        tvGrid.setText(grid(t));

        btnCancel.setVisibility(t.outgoing && !t.state.isFinished() ? View.VISIBLE : View.GONE);
    }

    /** Trajet : l'expéditeur à gauche, le destinataire à droite, l'hôte au milieu s'il relaie. */
    private void showRoute(Transfer t) {
        boolean iAmHost = session.getRole() == SessionManager.Role.HOST;
        String me = getString(iAmHost ? R.string.you_host : R.string.you);
        String meDetail = getString(R.string.id_label, Math.max(0, session.getMyId()));
        String peer = session.participantName(t.peerId);
        String peerDetail = getString(R.string.id_label, t.peerId);

        // L'hôte n'apparaît au milieu que s'il relaie entre deux clients.
        boolean relayed = !iAmHost && t.peerId != Hrp.HOST_ID;
        node2.setVisibility(relayed ? View.VISIBLE : View.GONE);
        line2.setVisibility(relayed ? View.VISIBLE : View.GONE);
        if (relayed) {
            tvNode2Name.setText(R.string.host);
            String ip = session.getHostAddress();
            tvNode2Detail.setText(ip != null ? ip : session.getHostName());
        }

        if (t.outgoing) {
            tvNode1Name.setText(me);
            tvNode1Detail.setText(meDetail);
            tvNode3Name.setText(peer);
            tvNode3Detail.setText(peerDetail);
        } else {
            tvNode1Name.setText(peer);
            tvNode1Detail.setText(peerDetail);
            tvNode3Name.setText(me);
            tvNode3Detail.setText(meDetail);
        }
    }

    private String titleFor(Transfer t) {
        switch (t.state) {
            case COMPLETED: return getString(t.outgoing ? R.string.detail_sent : R.string.detail_received);
            case FAILED: return getString(R.string.detail_failed);
            case CANCELLED: return getString(R.string.detail_cancelled);
            default: return getString(t.outgoing ? R.string.detail_sending : R.string.detail_receiving);
        }
    }

    private String stateLine(Transfer t) {
        String done = FileInfo.formatSize(t.bytesDone());
        String total = FileInfo.formatSize(t.fileSize);
        switch (t.state) {
            case WAITING_ACCEPT: return getString(R.string.transfer_waiting);
            case VERIFYING: return getString(R.string.transfer_verifying);
            case COMPLETED: return getString(R.string.transfer_done) + " • " + total;
            case FAILED: return getString(R.string.transfer_failed, t.error);
            case CANCELLED: return getString(R.string.transfer_cancelled);
            default:
                long speed = t.bytesPerSecond(System.currentTimeMillis());
                if (speed <= 0) return getString(R.string.bytes_progress, done, total);
                long seconds = (t.fileSize - t.bytesDone()) / speed;
                return getString(R.string.bytes_progress_eta, done, total, duration(seconds));
        }
    }

    private static String duration(long s) {
        if (s < 60) return Math.max(1, s) + " s";
        return (s / 60) + " min " + (s % 60) + " s";
    }

    /**
     * Grille des paquets : chaque case regroupe un ou plusieurs blocs.
     * 🟩 confirmé · 🟧 au moins un renvoi / doublon · 🟦 en cours · ⬜ à venir.
     */
    private static String grid(Transfer t) {
        int cells = t.gridCells();
        if (t.blocksTotal == 0) return "🟩";
        int doneCells = (int) (t.blocksDone * cells / t.blocksTotal); // cases entièrement terminées
        boolean active = !t.state.isFinished();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells; i++) {
            boolean retried = (t.retriedCells & (1L << i)) != 0;
            String cell;
            if (i < doneCells || t.state == Transfer.State.COMPLETED) {
                cell = retried ? "🟧" : "🟩";
            } else if (i == doneCells && active) {
                cell = retried ? "🟧" : "🟦";
            } else {
                cell = "⬜";
            }
            sb.append(cell);
            if ((i + 1) % 15 == 0 && i + 1 < cells) sb.append('\n');
        }
        return sb.toString();
    }
}
