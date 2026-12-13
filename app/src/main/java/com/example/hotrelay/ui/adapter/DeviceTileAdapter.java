package com.example.hotrelay.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.hotrelay.R;
import com.example.hotrelay.model.Participant;

import java.util.ArrayList;
import java.util.List;

/** Tuiles des appareils de la session : un appui = envoyer un fichier à cet appareil. */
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
        h.name.setText(p.getName());
        if (p.isHost()) {
            h.role.setText(R.string.status_host);
            h.icon.setImageResource(R.drawable.ic_logo_hotrelay);
            h.icon.setImageTintList(null);
            h.icon.setBackgroundResource(R.drawable.bg_dark_hero_card);
            h.icon.setPadding(0, 0, 0, 0);
        } else {
            h.role.setText(h.itemView.getContext().getString(R.string.id_label, Integer.parseInt(p.getId())));
            h.icon.setImageResource(R.drawable.ic_nav_devices);
            h.icon.setImageTintList(ContextCompat.getColorStateList(h.itemView.getContext(), R.color.text_primary));
            h.icon.setBackgroundResource(R.drawable.bg_badge_wifi_square);
            int pad = (int) (10 * h.itemView.getResources().getDisplayMetrics().density);
            h.icon.setPadding(pad, pad, pad, pad);
        }
        h.itemView.setOnClickListener(v -> onClick.onClick(p));
    }

    @Override
    public int getItemCount() {
        return devices.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name, role;

        ViewHolder(@NonNull View v) {
            super(v);
            icon = v.findViewById(R.id.ivDeviceIcon);
            name = v.findViewById(R.id.tvDeviceName);
            role = v.findViewById(R.id.tvDeviceRole);
        }
    }
}
