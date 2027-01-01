package com.example.hotrelay.ui.journal;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import com.example.hotrelay.R;
import com.example.hotrelay.logging.JournalClient;
import com.example.hotrelay.logging.JournalUrl;

import android.content.res.ColorStateList;

/**
 * Remplit la carte « Journal » (layout/view_journal_card.xml) selon l'état du client
 * (DESIGN.md, section Journal) :
 *
 * <ul>
 *   <li>rien de configuré : « Ajouter un serveur », discret ;</li>
 *   <li>tout est parti : « Journal prêt » (accueil) ou « Journal à jour » (session), vert ;</li>
 *   <li>serveur injoignable : « n événements en attente », orange, jamais rouge : ce n'est pas
 *       une erreur, les transferts continuent ;</li>
 *   <li>clé refusée (401) : « Journal arrêté », rouge.</li>
 * </ul>
 */
public final class JournalCardBinder {

    private JournalCardBinder() { }

    /** Prépare la carte : un appui ouvre le réglage. */
    public static void setup(View card) {
        card.setOnClickListener(v -> {
            Context c = v.getContext();
            c.startActivity(new Intent(c, JournalSettingsActivity.class));
        });
    }

    /** @param inSession true dans la session de l'hôte (« à jour »), false sur l'accueil (« prêt »). */
    public static void bind(View card, JournalClient journal, boolean inSession) {
        Context c = card.getContext();
        ImageView icon = card.findViewById(R.id.ivJournalIcon);
        TextView title = card.findViewById(R.id.tvJournalTitle);
        TextView detail = card.findViewById(R.id.tvJournalDetail);
        String address = JournalUrl.display(journal.getUrl());

        switch (journal.getStatus()) {
            case NOT_CONFIGURED:
                show(icon, title, detail, R.color.text_secondary,
                        c.getString(R.string.journal_add), c.getString(R.string.journal_optional), false);
                break;
            case DISABLED:
                show(icon, title, detail, R.color.text_secondary,
                        c.getString(R.string.journal_disabled), address, true);
                break;
            case STOPPED:
                show(icon, title, detail, R.color.status_red,
                        c.getString(R.string.journal_stopped), c.getString(R.string.journal_stopped_text), false);
                break;
            case PENDING: {
                int n = journal.getPendingCount();
                show(icon, title, detail, R.color.primary,
                        c.getResources().getQuantityString(R.plurals.journal_pending, n, n),
                        c.getString(R.string.journal_pending_text), false);
                break;
            }
            default:
                show(icon, title, detail, R.color.status_green,
                        c.getString(inSession ? R.string.journal_up_to_date : R.string.journal_ready),
                        address, true);
        }
    }

    private static void show(ImageView icon, TextView title, TextView detail, @ColorRes int tint,
                             String titleText, String detailText, boolean mono) {
        ImageViewCompat.setImageTintList(icon,
                ColorStateList.valueOf(ContextCompat.getColor(icon.getContext(), tint)));
        title.setText(titleText);
        detail.setText(detailText);
        TextViewCompat.setTextAppearance(detail,
                mono ? R.style.TextAppearance_HotRelay_Mono : R.style.TextAppearance_HotRelay_Body);
    }
}
