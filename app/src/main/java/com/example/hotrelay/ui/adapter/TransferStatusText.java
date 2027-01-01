package com.example.hotrelay.ui.adapter;

import android.content.Context;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;

import com.example.hotrelay.R;
import com.example.hotrelay.transfer.Transfer;

/**
 * Le composant « Statut » de DESIGN.md : une icône et un mot, identiques dans l'app et sur le
 * serveur. Jamais la couleur seule ; la raison d'un échec suit toujours le mot.
 *
 * <pre>
 * WAITING_ACCEPT → En attente        primary
 * SENDING        → En cours, n %     primary
 * VERIFYING      → Vérification      primary
 * COMPLETED      → Réussi            status_green
 * FAILED         → Échec : raison    status_red
 * CANCELLED      → Annulé            text_secondary
 * </pre>
 */
public final class TransferStatusText {

    private TransferStatusText() {}

    /** Le mot affiché pour un transfert (avec la raison pour un échec). */
    public static String word(Context c, Transfer t) {
        switch (t.state) {
            case WAITING_ACCEPT: return c.getString(R.string.status_waiting);
            case SENDING: return c.getString(R.string.status_sending, t.percent());
            case VERIFYING: return c.getString(R.string.status_verifying);
            case COMPLETED: return c.getString(R.string.status_completed);
            case FAILED: return c.getString(R.string.status_failed, t.error);
            default: return c.getString(R.string.status_cancelled);
        }
    }

    public static int colorRes(Transfer t) {
        switch (t.state) {
            case COMPLETED: return R.color.status_green;
            case FAILED: return R.color.status_red;
            case CANCELLED: return R.color.text_secondary;
            default: return R.color.primary;
        }
    }

    public static int iconRes(Transfer t) {
        switch (t.state) {
            case COMPLETED: return R.drawable.ic_check_circle;
            case FAILED: return R.drawable.ic_error_circle;
            case CANCELLED: return R.drawable.ic_remove_circle;
            case WAITING_ACCEPT: return R.drawable.ic_schedule;
            default: return R.drawable.ic_sync;
        }
    }

    /** Icône 16 + mot, dans la couleur de l'état. */
    public static void bind(TextView view, Transfer t, boolean withReason) {
        Context c = view.getContext();
        String text = withReason || t.state != Transfer.State.FAILED
                ? word(c, t) : c.getString(R.string.status_failed_short);
        view.setText(text);
        int color = ContextCompat.getColor(c, colorRes(t));
        view.setTextColor(color);
        android.graphics.drawable.Drawable icon = ContextCompat.getDrawable(c, iconRes(t));
        if (icon != null) {
            int size = Math.round(16 * c.getResources().getDisplayMetrics().density);
            icon = icon.mutate();
            icon.setBounds(0, 0, size, size);
            icon.setTint(color);
        }
        view.setCompoundDrawablesRelative(icon, null, null, null);
        TextViewCompat.setCompoundDrawableTintList(view, null);
    }
}
