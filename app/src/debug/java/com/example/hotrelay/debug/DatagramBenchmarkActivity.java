package com.example.hotrelay.debug;

import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.example.hotrelay.R;
import com.example.hotrelay.network.NetworkUtils;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * Banc de mesure UDP (#12) : envoie 1 000 datagrammes d'une taille donnée et compte
 * ceux qui arrivent sur l'autre téléphone.
 *
 * <p>Écran de debug uniquement. On utilise un DatagramSocket brut plutôt que
 * {@code UdpTransport} : son tampon de réception est plafonné à 2 048 octets, alors
 * qu'on doit aussi tester 4 000 octets. Le protocole HRP, lui, ne dépasse pas 1 044 octets.</p>
 *
 * <p>Format d'un paquet : MAGIC(4) · run(4) · total(4) · seq(4) · bourrage.
 * {@code seq == total} marque la fin de l'envoi. Le récepteur renvoie un résumé
 * à l'émetteur pour qu'il puisse afficher le résultat sans regarder l'autre écran.</p>
 */
public class DatagramBenchmarkActivity extends AppCompatActivity {

    private static final int MAGIC = 0x48524231; // "HRB1"
    private static final int HEADER = 16;
    private static final int PORT_DEFAUT = 50001;
    private static final int PAQUETS = 1000;
    private static final int[] TAILLES = {512, 1024, 1400, 4000};

    private EditText etIp;
    private EditText etPort;
    private Spinner spTaille;
    private TextView tvEtat;
    private TextView tvLog;

    private DatagramSocket ecoute;
    private volatile boolean running;

    private int runId = -1;
    private BitSet recus;
    private long debut;
    private int taillePaquet;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_datagram_benchmark);

        etIp = findViewById(R.id.etBenchIp);
        etPort = findViewById(R.id.etBenchPort);
        spTaille = findViewById(R.id.spBenchTaille);
        tvEtat = findViewById(R.id.tvBenchEtat);
        tvLog = findViewById(R.id.tvBenchLog);

        etPort.setText(String.valueOf(PORT_DEFAUT));
        ArrayAdapter<String> tailles = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                new String[]{"512 o", "1 024 o", "1 400 o", "4 000 o"});
        tailles.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spTaille.setAdapter(tailles);
        spTaille.setSelection(1);

        findViewById(R.id.btnBenchEcouter).setOnClickListener(v -> demarrerEcoute());
        findViewById(R.id.btnBenchEnvoyer).setOnClickListener(v -> envoyer());
        findViewById(R.id.btnBenchArreter).setOnClickListener(v -> arreter());

        etat("Prêt. Téléphone A : Écouter. Téléphone B : IP de A, puis Envoyer.");
    }

    // ------------------------------------------------------------------
    // Réception
    // ------------------------------------------------------------------

    private void demarrerEcoute() {
        arreter();
        int port = port();
        if (port < 0) return;
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.setReceiveBufferSize(1 << 20);
            s.bind(new InetSocketAddress(port));
            ecoute = s;
            running = true;
            new Thread(() -> boucleEcoute(s), "bench-ecoute").start();
            etat("Écoute sur le port " + port + "…");
            log("écoute démarrée sur le port " + port);
        } catch (IOException e) {
            etat("Impossible d'écouter : " + e.getMessage());
        }
    }

    private void boucleEcoute(DatagramSocket s) {
        byte[] tampon = new byte[65535];
        DatagramPacket paquet = new DatagramPacket(tampon, tampon.length);
        while (running) {
            try {
                paquet.setLength(tampon.length);
                s.receive(paquet);
                traiter(Arrays.copyOf(tampon, paquet.getLength()),
                        paquet.getAddress(), paquet.getPort(), s);
            } catch (IOException e) {
                if (running) log("réception : " + e.getMessage());
            }
        }
    }

    private void traiter(byte[] data, InetAddress from, int port, DatagramSocket s) {
        if (data.length < HEADER) return;
        ByteBuffer b = ByteBuffer.wrap(data);
        if (b.getInt() != MAGIC) return;
        int run = b.getInt();
        int total = b.getInt();
        int seq = b.getInt();
        if (total <= 0 || total > 100_000) return;

        String resume = null;
        synchronized (this) {
            if (run != runId) {
                runId = run;
                recus = new BitSet(total);
                debut = System.currentTimeMillis();
                taillePaquet = data.length;
                log("run " + Integer.toHexString(run) + " : " + total + " paquets de "
                        + data.length + " o depuis " + from.getHostAddress());
            }
            if (seq < total) {
                recus.set(seq);
                if (seq % 100 == 0) {
                    int n = recus.cardinality();
                    etat("Reçu " + n + " / " + total + " (" + pourcent(n, total) + " %)");
                }
            } else if (seq == total) {
                int n = recus.cardinality();
                long ms = Math.max(1, System.currentTimeMillis() - debut);
                resume = "RESULT " + Integer.toHexString(run) + " " + n + " " + total
                        + " " + taillePaquet + " " + ms;
                etat("Terminé : " + n + " / " + total + " (" + pourcent(n, total)
                        + " %), " + ms + " ms");
                log("fin : " + n + " reçus sur " + total + " paquets de "
                        + taillePaquet + " o en " + ms + " ms");
            }
        }

        if (resume != null) {
            try {
                byte[] r = resume.getBytes(StandardCharsets.UTF_8);
                s.send(new DatagramPacket(r, r.length, from, port));
            } catch (IOException e) {
                log("retour impossible : " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------
    // Envoi
    // ------------------------------------------------------------------

    private void envoyer() {
        InetAddress ip = NetworkUtils.parseIpv4(etIp.getText().toString());
        if (ip == null) {
            etat("IP invalide.");
            return;
        }
        int port = port();
        if (port < 0) return;
        int taille = TAILLES[spTaille.getSelectedItemPosition()];
        int run = new Random().nextInt();
        etat("Envoi de " + PAQUETS + " paquets de " + taille + " o vers "
                + ip.getHostAddress() + "…");
        log("envoi run " + Integer.toHexString(run) + " vers "
                + ip.getHostAddress() + ":" + port);

        new Thread(() -> {
            try (DatagramSocket s = new DatagramSocket()) {
                s.setSendBufferSize(1 << 20);
                byte[] data = new byte[taille];
                ByteBuffer b = ByteBuffer.wrap(data);
                b.putInt(MAGIC);
                b.putInt(run);
                b.putInt(PAQUETS);
                for (int i = 0; i < PAQUETS; i++) {
                    b.putInt(HEADER - 4, i);
                    s.send(new DatagramPacket(data, data.length, ip, port));
                    if (i > 0 && i % 100 == 0) {
                        int n = i;
                        runOnUiThread(() -> etat("Envoyé " + n + " / " + PAQUETS + "…"));
                    }
                    Thread.sleep(2);
                }
                b.putInt(HEADER - 4, PAQUETS);
                s.send(new DatagramPacket(data, data.length, ip, port));
                log("envoi terminé, attente du retour…");

                s.setSoTimeout(5000);
                byte[] tampon = new byte[256];
                DatagramPacket retour = new DatagramPacket(tampon, tampon.length);
                s.receive(retour);
                String resume = new String(tampon, 0, retour.getLength(), StandardCharsets.UTF_8);
                runOnUiThread(() -> {
                    etat("Retour : " + resume);
                    log("retour : " + resume);
                });
            } catch (SocketTimeoutException e) {
                runOnUiThread(() -> etat("Pas de retour. Vérifier que l'autre téléphone écoute."));
            } catch (Exception e) {
                runOnUiThread(() -> etat("Envoi impossible : " + e.getMessage()));
            }
        }, "bench-envoi").start();
    }

    // ------------------------------------------------------------------
    // Outils
    // ------------------------------------------------------------------

    private int port() {
        try {
            int p = Integer.parseInt(etPort.getText().toString().trim());
            if (p < 1 || p > 65535) throw new NumberFormatException();
            return p;
        } catch (NumberFormatException e) {
            etat("Port invalide.");
            return -1;
        }
    }

    private void arreter() {
        running = false;
        DatagramSocket s = ecoute;
        ecoute = null;
        if (s != null) s.close();
    }

    private void etat(String texte) {
        runOnUiThread(() -> tvEtat.setText(texte));
    }

    private void log(String texte) {
        String ligne = new SimpleDateFormat("HH:mm:ss.SSS", Locale.FRANCE)
                .format(new Date()) + "  " + texte + "\n";
        runOnUiThread(() -> tvLog.append(ligne));
    }

    private static int pourcent(int n, int total) {
        return total == 0 ? 0 : Math.round(100f * n / total);
    }

    @Override
    protected void onDestroy() {
        arreter();
        super.onDestroy();
    }
}
