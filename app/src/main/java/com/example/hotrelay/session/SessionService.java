package com.example.hotrelay.session;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.example.hotrelay.MainActivity;
import com.example.hotrelay.R;
import com.example.hotrelay.transfer.Transfer;

/**
 * Garde la session en vie quand l'application est fermée (service au premier plan).
 *
 * <p>Android finit par tuer une app en arrière-plan, et son socket UDP avec elle. Tant que ce
 * service tourne, une notification permanente l'indique (« session active · 3 appareils »)
 * avec un bouton Quitter. Il démarre avec la session et s'arrête avec elle : c'est
 * {@link SessionManager} qui le pilote.</p>
 */
public class SessionService extends Service implements SessionManager.Listener {

    private static final String CHANNEL = "session";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_STOP = "com.example.hotrelay.STOP_SESSION";
    /** Au plus une mise à jour de la notification par seconde. */
    private static final long UPDATE_INTERVAL_MS = 1000;

    private SessionManager session;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long lastUpdate;
    private boolean updatePending;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    static void start(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, SessionService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, SessionService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        session = SessionManager.get(this);
        createChannel();
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0;
        ServiceCompat.startForeground(this, NOTIFICATION_ID, build(), type);
        acquireLocks();
        session.addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            session.stop(); // arrête aussi ce service
            return START_NOT_STICKY;
        }
        if (!session.isActive()) stopSelf(); // relancé sans session (ex. après un crash)
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        session.removeListener(this);
        main.removeCallbacksAndMessages(null);
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------
    // Mise à jour de la notification
    // ------------------------------------------------------------------

    @Override
    public void onSessionChanged(SessionManager s) {
        scheduleUpdate();
    }

    @Override
    public void onTransferChanged(Transfer t) {
        scheduleUpdate();
    }

    private void scheduleUpdate() {
        if (updatePending) return;
        long wait = Math.max(0, UPDATE_INTERVAL_MS - (System.currentTimeMillis() - lastUpdate));
        updatePending = true;
        main.postDelayed(() -> {
            updatePending = false;
            lastUpdate = System.currentTimeMillis();
            if (!session.isActive()) return;
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(NOTIFICATION_ID, build());
        }, wait);
    }

    private Notification build() {
        boolean host = session.getRole() == SessionManager.Role.HOST;
        int devices = session.getParticipants().size();
        String title = getString(R.string.service_title);
        String text;
        if (session.getStatus() == SessionManager.Status.JOINING) {
            text = getString(R.string.service_joining);
        } else if (host) {
            text = getString(R.string.service_host, devices);
        } else {
            text = getString(R.string.service_client, session.getHostName(), devices);
        }

        Transfer active = null;
        for (Transfer t : session.getTransfers()) {
            if (!t.state.isFinished()) {
                active = t;
                break;
            }
        }

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopPi = PendingIntent.getService(this, 1,
                new Intent(this, SessionService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_send)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .addAction(0, getString(host ? R.string.stop_relay : R.string.leave_session), stopPi);
        if (active != null) {
            String arrow = active.outgoing ? " → " : " ← ";
            b.setSubText(active.fileName + arrow + session.participantName(active.peerId));
            b.setProgress(100, active.percent(), active.state == Transfer.State.WAITING_ACCEPT);
        }
        return b.build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL,
                getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.createNotificationChannel(ch);
    }

    // ------------------------------------------------------------------
    // Garder le processeur et le Wi-Fi éveillés pendant la session
    // ------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    private void acquireLocks() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HotRelay:session");
            wakeLock.acquire();
        }
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) {
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "HotRelay:session");
            wifiLock.acquire();
        }
    }

    private void releaseLocks() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }
}
