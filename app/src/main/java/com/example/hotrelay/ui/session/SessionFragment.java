package com.example.hotrelay.ui.session;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.hotrelay.R;
import com.example.hotrelay.files.FileInfo;
import com.example.hotrelay.model.Participant;
import com.example.hotrelay.protocol.Hrp;
import com.example.hotrelay.session.SessionManager;
import com.example.hotrelay.transfer.Transfer;
import com.example.hotrelay.ui.adapter.DeviceTileAdapter;
import com.example.hotrelay.ui.adapter.TransferAdapter;
import com.example.hotrelay.ui.transfers.TransferDetailActivity;

import java.io.IOException;
import java.util.List;

/**
 * Écran 3 : la session, le même pour l'hôte et les clients.
 *
 * <p>Toucher un appareil ouvre le sélecteur de fichiers d'Android ; le fichier choisi part
 * aussitôt vers cet appareil. Toucher un transfert ouvre son détail.</p>
 */
public class SessionFragment extends Fragment implements SessionManager.Listener {

    private SessionManager session;
    private DeviceTileAdapter devices;
    private TransferAdapter transfers;

    private TextView tvTitle, tvSubtitle, tvHostIp, tvHostPort, tvNoDevices, tvMe, tvNoTransfers, tvLeave;
    private View hostIpBlock;

    /** Appareil touché, en attente du choix du fichier. */
    private int recipientId = -1;
    private String recipientName;

    private final ActivityResultLauncher<String[]> pickFile =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onFilePicked);

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_session, container, false);
        session = SessionManager.get(requireContext());
        if (savedInstanceState != null) {
            recipientId = savedInstanceState.getInt("recipient", -1);
            recipientName = savedInstanceState.getString("recipient_name");
        }

        tvTitle = root.findViewById(R.id.tvSessionTitle);
        tvSubtitle = root.findViewById(R.id.tvSessionSubtitle);
        hostIpBlock = root.findViewById(R.id.hostIpBlock);
        tvHostIp = root.findViewById(R.id.tvHostIp);
        tvHostPort = root.findViewById(R.id.tvHostPort);
        tvNoDevices = root.findViewById(R.id.tvNoDevices);
        tvMe = root.findViewById(R.id.tvMe);
        tvNoTransfers = root.findViewById(R.id.tvNoTransfers);
        tvLeave = root.findViewById(R.id.tvLeaveLabel);
        tvHostPort.setText(getString(R.string.udp_port_label, Hrp.PORT));

        RecyclerView rvDevices = root.findViewById(R.id.rvDevices);
        rvDevices.setLayoutManager(new GridLayoutManager(requireContext(), 3));
        devices = new DeviceTileAdapter(this::chooseFileFor);
        rvDevices.setAdapter(devices);

        RecyclerView rvTransfers = root.findViewById(R.id.rvTransfers);
        rvTransfers.setLayoutManager(new LinearLayoutManager(requireContext()));
        transfers = new TransferAdapter(session::participantName);
        transfers.setOnItemClickListener(t -> TransferDetailActivity.open(requireContext(), t.transferId));
        rvTransfers.setAdapter(transfers);

        root.findViewById(R.id.btnLeave).setOnClickListener(v -> confirmLeave());
        return root;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("recipient", recipientId);
        out.putString("recipient_name", recipientName);
    }

    @Override
    public void onStart() {
        super.onStart();
        session.addListener(this);
    }

    @Override
    public void onStop() {
        session.removeListener(this);
        super.onStop();
    }

    // ------------------------------------------------------------------
    // Affichage
    // ------------------------------------------------------------------

    @Override
    public void onSessionChanged(SessionManager s) {
        if (getView() == null || s.getStatus() != SessionManager.Status.CONNECTED) return;
        boolean host = s.getRole() == SessionManager.Role.HOST;
        int count = s.getParticipants().size();

        if (host) {
            tvTitle.setText(R.string.session_title_host);
            tvSubtitle.setText(getResources().getQuantityString(R.plurals.devices_count, count, count));
            String ip = s.getHotspotIp();
            hostIpBlock.setVisibility(View.VISIBLE);
            tvHostIp.setText(ip != null ? ip : getString(R.string.host_ip_unknown));
            tvLeave.setText(R.string.stop_relay);
        } else {
            tvTitle.setText(getString(R.string.session_title_client, s.getHostName()));
            String devicesText = getResources().getQuantityString(R.plurals.devices_count, count, count);
            String ip = s.getHostAddress();
            tvSubtitle.setText(ip != null ? ip + " · " + devicesText : devicesText);
            hostIpBlock.setVisibility(View.GONE);
            tvLeave.setText(R.string.leave_session);
        }

        List<Participant> others = s.getOthers();
        devices.setDevices(others);
        tvNoDevices.setVisibility(others.isEmpty() ? View.VISIBLE : View.GONE);
        tvNoDevices.setText(R.string.waiting_devices);
        tvMe.setText(getString(R.string.me_label, s.getDeviceName(), s.getMyId()));
        showTransfers();
    }

    @Override
    public void onTransferChanged(Transfer t) {
        showTransfers();
    }

    private void showTransfers() {
        List<Transfer> list = session.getTransfers();
        transfers.setTransfers(list, -1);
        tvNoTransfers.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------
    // Envoi : appareil → fichier → départ
    // ------------------------------------------------------------------

    private void chooseFileFor(Participant p) {
        recipientId = Integer.parseInt(p.getId());
        recipientName = p.getName();
        pickFile.launch(new String[]{"*/*"});
    }

    private void onFilePicked(Uri uri) {
        if (uri == null || recipientId < 0) return; // annulé
        try {
            requireContext().getContentResolver()
                    .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // accès temporaire seulement : suffit tant que l'app tourne
        }
        try {
            FileInfo file = FileInfo.from(requireContext().getContentResolver(), uri);
            int tid = session.sendFile(file, recipientId);
            if (tid == -1) {
                Toast.makeText(requireContext(), R.string.send_failed_no_session, Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(requireContext(), getString(R.string.sending_to, file.name, recipientName),
                        Toast.LENGTH_SHORT).show();
            }
        } catch (IOException | SecurityException e) {
            Toast.makeText(requireContext(), getString(R.string.file_unreadable, e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
        recipientId = -1;
    }

    // ------------------------------------------------------------------

    private void confirmLeave() {
        boolean host = session.getRole() == SessionManager.Role.HOST;
        new AlertDialog.Builder(requireContext())
                .setTitle(host ? R.string.stop_relay : R.string.leave_session)
                .setMessage(host ? R.string.confirm_stop_host : R.string.confirm_leave)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(host ? R.string.stop_relay : R.string.leave_session, (d, w) -> session.stop())
                .show();
    }
}
