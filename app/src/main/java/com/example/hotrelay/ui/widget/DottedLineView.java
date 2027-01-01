package com.example.hotrelay.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.hotrelay.R;

/**
 * Pointillés ronds entre deux nœuds du trajet (expéditeur ⋯ hôte ⋯ destinataire) :
 * les « paquets » qui circulent. Une forme XML ne sait pas faire des points ronds.
 *
 * <p>{@link #setCut(boolean)} grise le segment qui n'aboutit pas (participant parti).</p>
 */
public class DottedLineView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dot;
    private final float step;

    public DottedLineView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        dot = 4 * d;        // diamètre d'un point
        step = 8 * d;       // d'un centre au suivant
        paint.setColor(ContextCompat.getColor(context, R.color.primary));
    }

    /** true : segment grisé (le paquet n'arrive pas). */
    public void setCut(boolean cut) {
        paint.setColor(ContextCompat.getColor(getContext(), cut ? R.color.card_stroke : R.color.primary));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float r = dot / 2;
        float cy = getHeight() / 2f;
        int count = (int) ((getWidth() - dot) / step) + 1;
        if (count <= 0) return;
        float used = (count - 1) * step + dot;
        float x = (getWidth() - used) / 2 + r; // centré
        for (int i = 0; i < count; i++, x += step) canvas.drawCircle(x, cy, r, paint);
    }
}
