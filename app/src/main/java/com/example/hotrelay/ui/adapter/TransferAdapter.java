package com.example.hotrelay.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.hotrelay.R;
import com.example.hotrelay.files.FileInfo;
import com.example.hotrelay.transfer.Transfer;

import java.util.ArrayList;
import java.util.List;

/** « Mes transferts » : composant LigneTransfert de DESIGN.md. */
public class TransferAdapter extends RecyclerView.Adapter<TransferAdapter.ViewHolder> {

    public interface OnItemClickListener {
        void onItemClick(Transfer transfer);
    }

    /** Donne le nom d'un participant à partir de son ID. */
    public interface NameResolver {
        String nameOf(int participantId);
    }

    private List<Transfer> transfers = new ArrayList<>();
    private OnItemClickListener onItemClickListener;
    private final NameResolver names;

    public TransferAdapter(NameResolver names) {
        this.names = names;
    }

    public void setTransfers(List<Transfer> newTransfers) {
        this.transfers = new ArrayList<>(newTransfers);
        notifyDataSetChanged();
    }

    public void setOnItemClickListener(OnItemClickListener listener) {
        this.onItemClickListener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_transfer, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder h, int position) {
        Transfer t = transfers.get(position);
        Context c = h.itemView.getContext();
        h.tvFileName.setText(t.fileName);
        String peer = names.nameOf(t.peerId);
        String size = FileInfo.formatSize(t.fileSize);
        h.tvMeta.setText(c.getString(t.outgoing ? R.string.item_sent_to : R.string.item_received_from, peer, size));

        // Dans la liste, « Échec » seul : la raison est dans le détail et dans la description.
        TransferStatusText.bind(h.tvStatus, t, false);
        h.itemView.setContentDescription(t.fileName + ", " + h.tvMeta.getText() + ", "
                + TransferStatusText.word(c, t));

        boolean sending = t.state == Transfer.State.SENDING;
        h.pbTransfer.setVisibility(sending ? View.VISIBLE : View.GONE);
        h.pbTransfer.setProgress(t.percent());

        h.itemView.setOnClickListener(v -> {
            if (onItemClickListener != null) onItemClickListener.onItemClick(t);
        });
    }

    @Override
    public int getItemCount() {
        return transfers.size();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvFileName, tvMeta, tvStatus;
        final ProgressBar pbTransfer;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvFileName = itemView.findViewById(R.id.tvFileName);
            tvMeta = itemView.findViewById(R.id.tvTransferMeta);
            tvStatus = itemView.findViewById(R.id.tvStatus);
            pbTransfer = itemView.findViewById(R.id.pbTransfer);
        }
    }
}
