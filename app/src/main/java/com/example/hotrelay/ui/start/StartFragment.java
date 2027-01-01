package com.example.hotrelay.ui.start;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.example.hotrelay.R;
import com.example.hotrelay.logging.JournalClient;
import com.example.hotrelay.network.LocalNetworkPermission;
import com.example.hotrelay.network.NetworkState;
import com.example.hotrelay.network.NetworkUtils;
import com.example.hotrelay.session.SessionManager;
import com.example.hotrelay.ui.journal.JournalCardBinder;
import com.example.hotrelay.ui.widget.RouteBinder;

import java.net.InetAddress;
import java.net.SocketException;

/**
 * Accueil (maquettes app-1, app-2) : l'app regarde le réseau du téléphone et propose la seule
 * action utile.
 *
 * <ul>
 *   <li>point d'accès activé ⇒ « Démarrer le relais » (on sera l'hôte) ;</li>
 *   <li>Wi-Fi rejoint ⇒ « Rejoindre la session » : l'hôte est la passerelle si ce Wi-Fi est le
 *       point d'accès d'un ami. Sur une box, la passerelle n'est pas un téléphone : on peut alors
 *       taper l'adresse de l'hôte, ou créer la session sur ce Wi-Fi ;</li>
 *   <li>rien ⇒ guide avec raccourcis vers les réglages Android.</li>
 * </ul>
 * Android 17 : la permission « réseau local » est demandée au premier appui, juste avant
 * d'ouvrir le socket ; si elle est refusée, rien ne part et l'écran explique pourquoi.
 * L'écran se met à jour tout seul quand le réseau change. L'action se lance toujours par un
 * appui : il n'y a plus de mode automatique.
 */
public class StartFragment extends Fragment implements SessionManager.Listener, JournalClient.Listener {

    private static final long POLL_MS = 1500;

    private SessionManager session;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView tvTitle, tvText, tvError, tvMainLabel, tvManualToggle, tvCreateHere;
    private View guideActions, route, btnMain, pbMain, manualBox, journalCard;
    private JournalClient journal;
    private EditText etName, etHostIp;

    /** Action à relancer quand la permission « réseau local » vient d'être accordée. */
    private Runnable afterPermission;
    /** Refus définitif : le lien d'erreur ouvre les réglages de l'app au lieu de redemander. */
    private boolean permissionBlocked;

    /** Android 17 : demande de la permission « réseau local » (ACCESS_LOCAL_NETWORK). */
    private final ActivityResultLauncher<String> askLocalNetwork =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable next = afterPermission;
                afterPermission = null;
                if (granted) {
                    permissionBlocked = false;
                    if (next != null) next.run();
                    return;
                }
                // Plus de boîte de dialogue possible : il faut passer par les réglages d'Android
                permissionBlocked = !shouldShowRequestPermissionRationale(LocalNetworkPermission.NAME);
                error = getString(permissionBlocked ? R.string.local_network_blocked : R.string.local_network_denied);
                render();
            });

    /** Wi-Fi : l'utilisateur tape lui-même l'adresse de l'hôte au lieu de la passerelle. */
    private boolean manual;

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
        manualBox = root.findViewById(R.id.manualBox);
        journalCard = root.findViewById(R.id.journalCard);
        journal = JournalClient.get(requireContext());
        JournalCardBinder.setup(journalCard);
        etHostIp = root.findViewById(R.id.etHostIp);
        tvManualToggle = root.findViewById(R.id.tvManualToggle);
        tvCreateHere = root.findViewById(R.id.tvCreateHere);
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
        btnMain.setOnClickListener(v -> withLocalNetwork(this::act));
        tvManualToggle.setOnClickListener(v -> {
            manual = !manual;
            error = null;
            failedOn = null;
            render();
            if (manual) etHostIp.requestFocus();
        });
        tvCreateHere.setOnClickListener(v -> withLocalNetwork(this::createHere));
        tvError.setOnClickListener(v -> {
            if (permissionBlocked) openAppSettings();
        });
        etHostIp.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) { }
            @Override
            public void afterTextChanged(Editable e) {
                error = null; // l'adresse change : l'ancien message ne vaut plus
                render();
            }
        });
        etHostIp.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_GO) withLocalNetwork(this::act);
            return false;
        });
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
        journal.addListener(this);
        ui.post(poll);
    }

    @Override
    public void onStop() {
        ui.removeCallbacks(poll);
        session.removeListener(this);
        journal.removeListener(this);
        saveName();
        super.onStop();
    }

    // ------------------------------------------------------------------
    // Réseau → écran
    // ------------------------------------------------------------------

    private void refresh() {
        if (permissionBlocked && LocalNetworkPermission.isGranted(requireContext())) {
            permissionBlocked = false; // accordée depuis les réglages d'Android
            error = null;
        }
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
                InetAddress target = wifiTarget();
                if (manual) {
                    tvText.setText(R.string.state_wifi_manual_text);
                    tvMainLabel.setText(joining ? R.string.searching_session : R.string.join_this_address);
                } else {
                    tvText.setText(state.ip() != null ? R.string.state_wifi_text : R.string.state_wifi_no_gateway);
                    tvMainLabel.setText(joining ? R.string.searching_session
                            : failedOn != null ? R.string.retry : R.string.join_session);
                }
                // L'hôte (passerelle ou adresse tapée) relaie entre vous et les autres
                RouteBinder.bind(route,
                        getString(R.string.you), getString(R.string.route_this_phone),
                        getString(R.string.host), target != null ? target.getHostAddress() : "?",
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
        boolean wifi = state.kind == NetworkState.Kind.WIFI;
        manualBox.setVisibility(wifi && manual ? View.VISIBLE : View.GONE);
        tvManualToggle.setVisibility(wifi && !joining ? View.VISIBLE : View.GONE);
        tvManualToggle.setText(manual ? R.string.use_detected_host : R.string.enter_host_ip);
        tvCreateHere.setVisibility(wifi && !joining && state.local != null ? View.VISIBLE : View.GONE);
        // En manuel, le bouton reste actif même si l'adresse est fausse : l'appui explique l'erreur
        boolean canAct = ready && !joining && (!wifi || manual || state.address != null);
        btnMain.setEnabled(canAct);
        pbMain.setVisibility(joining ? View.VISIBLE : View.GONE);

        // Carte « Journal » : visible dès qu'on peut devenir hôte (point d'accès, ou Wi-Fi où l'on
        // peut créer la session). C'est le seul chemin vers le réglage du serveur.
        journalCard.setVisibility(ready ? View.VISIBLE : View.GONE);
        if (ready) JournalCardBinder.bind(journalCard, journal, false);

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
            } else if (state.kind == NetworkState.Kind.WIFI) {
                InetAddress target = wifiTarget();
                if (target == null) {
                    error = getString(manual ? R.string.host_ip_invalid : R.string.state_wifi_no_gateway);
                } else {
                    session.join(target, session.getDeviceName());
                }
            }
        } catch (SocketException | IllegalStateException e) {
            error = getString(R.string.start_error, e.getMessage());
            failedOn = state;
        }
        render();
    }

    /**
     * Lance {@code action} si le réseau local est accessible ; sinon demande d'abord la permission
     * (Android 17) et relance l'action si l'utilisateur accepte.
     */
    private void withLocalNetwork(Runnable action) {
        if (LocalNetworkPermission.isGranted(requireContext())) {
            action.run();
            return;
        }
        if (permissionBlocked) {
            openAppSettings();
            return;
        }
        afterPermission = action;
        askLocalNetwork.launch(LocalNetworkPermission.NAME);
    }

    private void openAppSettings() {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", requireContext().getPackageName(), null));
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            openSettings(Settings.ACTION_SETTINGS);
        }
    }

    /** Wi-Fi : adresse à rejoindre (tapée en manuel, sinon la passerelle), ou {@code null}. */
    private InetAddress wifiTarget() {
        if (!manual) return state.address;
        return NetworkUtils.parseIpv4(etHostIp.getText().toString());
    }

    /** Wi-Fi ordinaire : ce téléphone devient l'hôte, les autres tapent son adresse. */
    private void createHere() {
        if (state == null || session.isActive()) return;
        saveName();
        error = null;
        try {
            session.startHostOnWifi();
        } catch (SocketException | IllegalStateException e) {
            error = getString(R.string.start_error, e.getMessage());
        }
        render();
    }

    @Override
    public void onJournalChanged(JournalClient j) {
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
        // La passerelle ne répond pas : c'est sans doute une box, on propose l'adresse à la main
        if (state != null && state.kind == NetworkState.Kind.WIFI) manual = true;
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
