package com.example.hotrelay.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.hotrelay.R;
import com.example.hotrelay.model.Participant;

import java.util.ArrayList;
import java.util.List;

/**
 * Tuiles « Envoyer un fichier à » : un appui = envoyer un fichier à cet appareil.
 * Un appareil est toujours l'icône de téléphone, l'hôte aussi (DESIGN.md).
 */
public class DeviceTileAdapter extends RecyclerView.Adapter<DeviceTileAdapter.ViewHolder> {

    public interface OnDeviceClick {
        void onClick(Participant participant);
    }

    private List<Participant> devices = new ArrayList<>();
    private final OnDeviceClick onClick;

    public DeviceTileAdapter(OnDeviceClick onClick) {
        this.onClick = onClick;
    }

    public void setDevices(List<Participant> list) {
        devices = new ArrayList<>(list);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_device_tile, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder h, int position) {
        Participant p = devices.get(position);
        Context c = h.itemView.getContext();
        int id = Integer.parseInt(p.getId());
        h.name.setText(p.getName());
        h.role.setText(p.isHost() ? c.getString(R.string.host_with_id, id) : c.getString(R.string.id_label, id));
        h.itemView.setContentDescription(c.getString(R.string.send_file_to, p.getName()));
        h.itemView.setOnClickListener(v -> onClick.onClick(p));
    }

    @Override
    public int getItemCount() {
        return devices.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView name, role;

        ViewHolder(@NonNull View v) {
            super(v);
            name = v.findViewById(R.id.tvDeviceName);
            role = v.findViewById(R.id.tvDeviceRole);
        }
    }
}
