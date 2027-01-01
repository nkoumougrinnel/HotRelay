package com.example.hotrelay.ui.journal;

import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;

import android.content.res.ColorStateList;

import com.example.hotrelay.R;
import com.example.hotrelay.logging.HttpSender;
import com.example.hotrelay.logging.JournalClient;
import com.example.hotrelay.logging.JournalUrl;
import com.example.hotrelay.network.LocalNetworkPermission;
import com.google.android.material.materialswitch.MaterialSwitch;

/**
 * Réglage de la journalisation (maquette app-3) : activer, adresse du PC, clé, « Tester »,
 * « Enregistrer ». Le test ne fait qu'un {@code GET /api/health}, sur le thread du journal.
 */
public class JournalSettingsActivity extends AppCompatActivity {

    private JournalClient journal;
    private MaterialSwitch swEnabled;
    private EditText etUrl, etKey;
    private TextView btnTest, tvResult;

    /** Android 17 : joindre le PC demande la permission « réseau local ». */
    private final ActivityResultLauncher<String> askLocalNetwork =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) test();
                else showResult(R.string.local_network_denied, R.color.status_red, R.drawable.ic_error_circle);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_journal_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        journal = JournalClient.get(this);
        swEnabled = findViewById(R.id.swEnabled);
        etUrl = findViewById(R.id.etUrl);
        etKey = findViewById(R.id.etKey);
        btnTest = findViewById(R.id.btnTest);
        tvResult = findViewById(R.id.tvTestResult);

        swEnabled.setChecked(journal.isEnabled());
        etUrl.setText(journal.getUrl());
        etUrl.setHint(R.string.journal_url_hint);
        etKey.setText(journal.getApiKey());

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnTest.setOnClickListener(v -> {
            if (LocalNetworkPermission.isGranted(this)) test();
            else askLocalNetwork.launch(LocalNetworkPermission.NAME);
        });
        findViewById(R.id.btnSave).setOnClickListener(v -> save());
    }

    private void test() {
        String url = JournalUrl.normalize(etUrl.getText().toString());
        if (!JournalUrl.isValid(url)) {
            showResult(R.string.journal_url_invalid, R.color.status_red, R.drawable.ic_error_circle);
            return;
        }
        btnTest.setEnabled(false);
        btnTest.setText(R.string.journal_testing);
        tvResult.setVisibility(View.GONE);
        journal.test(url, code -> {
            if (isFinishing()) return;
            btnTest.setEnabled(true);
            btnTest.setText(R.string.journal_test);
            if (code == 200) {
                showResult(R.string.journal_test_ok, R.color.status_green, R.drawable.ic_check_circle);
            } else if (code == 503) {
                showResult(R.string.journal_test_db_down, R.color.primary, R.drawable.ic_error_circle);
            } else if (code == HttpSender.NO_RESPONSE) {
                showResult(R.string.journal_test_no_answer, R.color.status_red, R.drawable.ic_error_circle);
            } else {
                showResult(getString(R.string.journal_test_unexpected, code), R.color.status_red,
                        R.drawable.ic_error_circle);
            }
        });
    }

    private void save() {
        String url = JournalUrl.normalize(etUrl.getText().toString());
        // Une adresse vide est permise (journal non configuré) ; une adresse fausse, non.
        if (!url.isEmpty() && !JournalUrl.isValid(url)) {
            showResult(R.string.journal_url_invalid, R.color.status_red, R.drawable.ic_error_circle);
            return;
        }
        journal.saveSettings(url, etKey.getText().toString(), swEnabled.isChecked());
        finish();
    }

    private void showResult(int textRes, @ColorRes int color, @DrawableRes int icon) {
        showResult(getString(textRes), color, icon);
    }

    private void showResult(String text, @ColorRes int color, @DrawableRes int icon) {
        int c = ContextCompat.getColor(this, color);
        tvResult.setText(text);
        tvResult.setTextColor(c);
        tvResult.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        TextViewCompat.setCompoundDrawableTintList(tvResult, ColorStateList.valueOf(c));
        tvResult.setVisibility(View.VISIBLE);
    }
}
