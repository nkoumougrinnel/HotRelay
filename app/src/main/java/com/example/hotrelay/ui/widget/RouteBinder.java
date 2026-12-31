package com.example.hotrelay.ui.widget;

import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.example.hotrelay.R;

/**
 * Remplit le trajet de {@code view_route.xml} : expéditeur ⋯ relais ⋯ destinataire.
 *
 * <p>Le relais est toujours au centre, avec le logo. Si l'hôte est lui-même expéditeur ou
 * destinataire, il n'y a que deux nœuds : passer {@code null} comme nom du relais.</p>
 */
public final class RouteBinder {

    private RouteBinder() {}

    public static void bind(View route,
                            String leftName, String leftDetail,
                            @Nullable String relayName, @Nullable String relayDetail,
                            String rightName, String rightDetail) {
        text(route, R.id.tvNode1Name, leftName);
        text(route, R.id.tvNode1Detail, leftDetail);
        text(route, R.id.tvNode3Name, rightName);
        text(route, R.id.tvNode3Detail, rightDetail);

        boolean threeNodes = relayName != null;
        route.findViewById(R.id.routeRelay).setVisibility(threeNodes ? View.VISIBLE : View.GONE);
        route.findViewById(R.id.routeLink2).setVisibility(threeNodes ? View.VISIBLE : View.GONE);
        if (threeNodes) {
            text(route, R.id.tvNode2Name, relayName);
            text(route, R.id.tvNode2Detail, relayDetail);
        }
    }

    /** Grise le dernier segment, celui qui n'aboutit pas (participant parti, échec). */
    public static void setCut(View route, boolean cut) {
        DottedLineView first = route.findViewById(R.id.routeLink1);
        DottedLineView last = route.findViewById(R.id.routeLink2);
        boolean threeNodes = last.getVisibility() == View.VISIBLE;
        first.setCut(cut && !threeNodes);
        last.setCut(cut && threeNodes);
    }

    private static void text(View root, int id, @Nullable String value) {
        ((TextView) root.findViewById(id)).setText(value == null ? "" : value);
    }
}
