package com.example.hotrelay;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;

import com.example.hotrelay.session.SessionManager;
import com.example.hotrelay.ui.session.SessionFragment;
import com.example.hotrelay.ui.start.StartFragment;
import com.example.hotrelay.ui.transfers.TransferDetailActivity;

/**
 * Écran unique de l'application. Il affiche :
 * <ul>
 *   <li>{@link StartFragment} tant qu'on n'est pas dans une session (guide, ou bouton
 *       « Démarrer le relais » / « Rejoindre la session » selon le réseau du téléphone) ;</li>
 *   <li>{@link SessionFragment} dès qu'on est dans une session (hôte ou client).</li>
 * </ul>
 * Fermer l'application ne ferme pas la session : elle continue dans {@code SessionService}.
 */
public class MainActivity extends AppCompatActivity implements SessionManager.Listener {

    /** Ouvre directement le détail d'un transfert (depuis une notification). */
    public static final String EXTRA_TRANSFER_ID = "transfer_id";

    private SessionManager session;

    /** Android 13+ : autorisation d'afficher les notifications (session active, fin de transfert). */
    private final ActivityResultLauncher<String> askNotifications =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {});

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        session = SessionManager.get(this);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.fragment_container), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
        openRequestedTransfer(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openRequestedTransfer(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        session.addListener(this); // appelle onSessionChanged tout de suite
    }

    @Override
    protected void onStop() {
        session.removeListener(this);
        super.onStop();
    }

    @Override
    public void onSessionChanged(SessionManager s) {
        boolean inSession = s.getStatus() == SessionManager.Status.CONNECTED;
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.fragment_container);
        if (inSession && !(current instanceof SessionFragment)) {
            show(new SessionFragment());
        } else if (!inSession && !(current instanceof StartFragment)) {
            show(new StartFragment());
        }
    }

    @Override
    public void onSessionEnded(String reason) {
        Toast.makeText(this, getString(R.string.session_ended, reason), Toast.LENGTH_LONG).show();
    }

    private void show(Fragment f) {
        getSupportFragmentManager().beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.fragment_container, f)
                .commitAllowingStateLoss();
    }

    private void openRequestedTransfer(Intent intent) {
        int tid = intent == null ? 0 : intent.getIntExtra(EXTRA_TRANSFER_ID, 0);
        if (tid != 0) {
            intent.removeExtra(EXTRA_TRANSFER_ID);
            TransferDetailActivity.open(this, tid);
        }
    }
}
