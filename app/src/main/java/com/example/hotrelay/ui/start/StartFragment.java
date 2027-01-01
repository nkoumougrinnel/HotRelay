package com.example.hotrelay.ui.start;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.example.hotrelay.R;
import com.example.hotrelay.network.NetworkState;
import com.example.hotrelay.session.SessionManager;
import com.example.hotrelay.ui.widget.RouteBinder;

import java.net.SocketException;

/**
 * Accueil (maquettes app-1, app-2) : l'app regarde le réseau du téléphone et propose la seule
 * action utile.
 *
 * <ul>
 *   <li>point d'accès activé ⇒ « Démarrer le relais » (on sera l'hôte) ;</li>
 *   <li>Wi-Fi rejoint ⇒ « Rejoindre la session » (l'hôte est la passerelle du Wi-Fi) ;</li>
 *   <li>rien ⇒ guide avec raccourcis vers les réglages Android.</li>
 * </ul>
 * L'écran se met à jour tout seul quand le réseau change. L'action se lance toujours par un
 * appui : il n'y a plus de mode automatique.
 */
public class StartFragment extends Fragment implements SessionManager.Listener {

    private static final long POLL_MS = 1500;

    private SessionManager session;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView tvTitle, tvText, tvError, tvMainLabel;
    private View guideActions, route, btnMain, pbMain;
    private EditText etName;

    private NetworkState state;
    /** Réseau sur lequel la dernière recherche a échoué (le bouton devient « Réessayer »). */
    private NetworkState failedOn;
    private String error;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, POLL_MS);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_start, container, false);
        session = SessionManager.get(requireContext());

        tvTitle = root.findViewById(R.id.tvStateTitle);
        tvText = root.findViewById(R.id.tvStateText);
        tvError = root.findViewById(R.id.tvStartError);
        tvMainLabel = root.findViewById(R.id.tvMainLabel);
        guideActions = root.findViewById(R.id.guideActions);
        route = root.findViewById(R.id.startRoute);
        btnMain = root.findViewById(R.id.btnMain);
        pbMain = root.findViewById(R.id.pbMain);
        etName = root.findViewById(R.id.etName);
        ((TextView) root.findViewById(R.id.tvBrand)).setText(brand());

        etName.setText(session.getDeviceName());
        etName.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_DONE) {
                saveName();
                v.clearFocus();
            }
            return false;
        });

        root.findViewById(R.id.btnOpenHotspot).setOnClickListener(v -> openHotspotSettings());
        root.findViewById(R.id.btnOpenWifi).setOnClickListener(v -> openSettings(Settings.ACTION_WIFI_SETTINGS));
        btnMain.setOnClickListener(v -> act());
        return root;
    }

    /** « Hot » blanc, « Relay » orange, comme le logo. */
    private CharSequence brand() {
        SpannableString s = new SpannableString(getString(R.string.app_name));
        s.setSpan(new ForegroundColorSpan(ContextCompat.getColor(requireContext(), R.color.primary)),
                3, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    @Override
    public void onStart() {
        super.onStart();
        session.addListener(this);
        ui.post(poll);
    }

    @Override
    public void onStop() {
        ui.removeCallbacks(poll);
        session.removeListener(this);
        saveName();
        super.onStop();
    }

    // ------------------------------------------------------------------
    // Réseau → écran
    // ------------------------------------------------------------------

    private void refresh() {
        NetworkState now = NetworkState.detect(requireContext());
        if (!now.equals(state)) {
            state = now;
            if (failedOn != null && !failedOn.equals(now)) {
                failedOn = null; // autre réseau : on oublie l'échec
                error = null;
            }
        }
        render();
    }

    private void render() {
        if (state == null || getView() == null) return;
        boolean joining = session.getStatus() == SessionManager.Status.JOINING;

        switch (state.kind) {
            case HOTSPOT:
                tvTitle.setText(R.string.state_hotspot_title);
                tvText.setText(R.string.state_hotspot_text);
                tvMainLabel.setText(R.string.start_relay);
                // Vous êtes le relais, au centre
                RouteBinder.bind(route,
                        getString(R.string.route_friend), getString(R.string.route_sends),
                        getString(R.string.you), state.ip(),
                        getString(R.string.route_friend), getString(R.string.route_receives));
                break;
            case WIFI:
                tvTitle.setText(R.string.state_wifi_title);
                tvText.setText(state.ip() != null ? R.string.state_wifi_text : R.string.state_wifi_no_gateway);
                tvMainLabel.setText(joining ? R.string.searching_session
                        : failedOn != null ? R.string.retry : R.string.join_session);
                // L'hôte probable (la passerelle du Wi-Fi) relaie entre vous et les autres
                RouteBinder.bind(route,
                        getString(R.string.you), getString(R.string.route_this_phone),
                        getString(R.string.host), state.ip() != null ? state.ip() : "?",
                        getString(R.string.route_friend), getString(R.string.route_receives));
                break;
            default:
                tvTitle.setText(R.string.state_none_title);
                tvText.setText(R.string.state_none_text);
        }

        boolean ready = state.kind != NetworkState.Kind.NONE;
        guideActions.setVisibility(ready ? View.GONE : View.VISIBLE);
        route.setVisibility(ready ? View.VISIBLE : View.GONE);
        btnMain.setVisibility(ready ? View.VISIBLE : View.GONE);
        boolean canAct = ready && !joining && (state.kind != NetworkState.Kind.WIFI || state.address != null);
        btnMain.setEnabled(canAct);
        pbMain.setVisibility(joining ? View.VISIBLE : View.GONE);

        boolean showError = error != null && ready;
        tvError.setVisibility(showError ? View.VISIBLE : View.GONE);
        if (showError) tvError.setText(error);
    }

    private void act() {
        if (state == null || session.isActive()) return;
        saveName();
        error = null;
        try {
            if (state.kind == NetworkState.Kind.HOTSPOT) {
                session.startHost();
            } else if (state.kind == NetworkState.Kind.WIFI && state.address != null) {
                session.join(state.address, session.getDeviceName());
            }
        } catch (SocketException | IllegalStateException e) {
            error = getString(R.string.start_error, e.getMessage());
            failedOn = state;
        }
        render();
    }

    @Override
    public void onSessionChanged(SessionManager s) {
        render();
    }

    @Override
    public void onJoinFailed(String reason) {
        failedOn = state;
        error = reason;
        render();
    }

    // ------------------------------------------------------------------
    // Nom, réglages Android
    // ------------------------------------------------------------------

    private void saveName() {
        if (etName == null) return;
        String name = etName.getText().toString().trim();
        if (!name.isEmpty()) session.setDeviceName(name);
    }

    /** Il n'existe pas d'action publique pour le point d'accès : on essaie, sinon « Réseau ». */
    private void openHotspotSettings() {
        Intent tether = new Intent(Intent.ACTION_MAIN)
                .setClassName("com.android.settings", "com.android.settings.TetherSettings");
        try {
            startActivity(tether);
        } catch (ActivityNotFoundException | SecurityException e) {
            openSettings(Settings.ACTION_WIRELESS_SETTINGS);
        }
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }
}
