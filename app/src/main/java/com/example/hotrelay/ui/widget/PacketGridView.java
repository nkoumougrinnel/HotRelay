package com.example.hotrelay.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.hotrelay.R;
import com.example.hotrelay.transfer.Transfer;

/**
 * Grille des paquets : le Stop-and-Wait rendu visible (DESIGN.md, « Paquets »).
 *
 * <p>60 cases au plus, 20 par ligne ; chaque case regroupe un ou plusieurs blocs
 * ({@link Transfer#gridCells()}). Dessinée ici plutôt qu'avec des emojis, qui changent
 * d'un téléphone à l'autre.</p>
 *
 * <ul>
 *   <li>Confirmé : case verte pleine ;</li>
 *   <li>Renvoyé : case orange avec un point (au moins un bloc renvoyé dans la case) ;</li>
 *   <li>En cours : contour clair ;</li>
 *   <li>À envoyer : contour discret.</li>
 * </ul>
 */
public class PacketGridView extends View {

    public static final int COLUMNS = 20;

    /** État d'une case. */
    public enum Cell { DONE, RETRIED, CURRENT, PENDING }

    private final float cellHeight, gap, radius, thin, thick, dotRadius;
    private final Paint fillDone = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillRetried = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokeCurrent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePending = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private Cell[] cells = new Cell[0];

    public PacketGridView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        cellHeight = 12 * d;
        gap = 4 * d;
        radius = 4 * d;
        thin = 1.5f * d;
        thick = 2 * d;
        dotRadius = 2 * d;

        fillDone.setColor(color(R.color.status_green));
        fillRetried.setColor(color(R.color.primary));
        dot.setColor(color(R.color.background));
        strokeCurrent.setStyle(Paint.Style.STROKE);
        strokeCurrent.setStrokeWidth(thick);
        strokeCurrent.setColor(color(R.color.text_primary));
        strokePending.setStyle(Paint.Style.STROKE);
        strokePending.setStrokeWidth(thin);
        strokePending.setColor(color(R.color.control_stroke));
    }

    private int color(int res) {
        return ContextCompat.getColor(getContext(), res);
    }

    /** Met la grille à jour à partir d'un transfert. */
    public void setTransfer(Transfer t) {
        cells = cellsOf(t);
        int done = 0;
        for (Cell c : cells) if (c == Cell.DONE || c == Cell.RETRIED) done++;
        setContentDescription(getResources().getString(R.string.grid_description, done, cells.length));
        requestLayout();
        invalidate();
    }

    /**
     * Calcule l'état de chaque case. Séparé du dessin pour pouvoir le tester sans écran.
     */
    public static Cell[] cellsOf(Transfer t) {
        int n = t.gridCells();
        Cell[] out = new Cell[n];
        boolean finished = t.state == Transfer.State.COMPLETED;
        boolean active = !t.state.isFinished();
        // Cases entièrement confirmées (une case regroupe plusieurs blocs)
        int doneCells = t.blocksTotal <= 0 ? (finished ? n : 0) : (int) (t.blocksDone * n / t.blocksTotal);
        for (int i = 0; i < n; i++) {
            boolean retried = (t.retriedCells & (1L << i)) != 0;
            if (finished || i < doneCells) {
                out[i] = retried ? Cell.RETRIED : Cell.DONE;
            } else if (i == doneCells && active) {
                out[i] = Cell.CURRENT;
            } else {
                out[i] = Cell.PENDING;
            }
        }
        return out;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int rows = Math.max(1, (cells.length + COLUMNS - 1) / COLUMNS);
        int height = (int) Math.ceil(rows * cellHeight + (rows - 1) * gap);
        setMeasuredDimension(width, resolveSize(height, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cellWidth = (getWidth() - (COLUMNS - 1) * gap) / COLUMNS;
        for (int i = 0; i < cells.length; i++) {
            int col = i % COLUMNS;
            int row = i / COLUMNS;
            float left = col * (cellWidth + gap);
            float top = row * (cellHeight + gap);
            rect.set(left, top, left + cellWidth, top + cellHeight);
            switch (cells[i]) {
                case DONE:
                    canvas.drawRoundRect(rect, radius, radius, fillDone);
                    break;
                case RETRIED:
                    canvas.drawRoundRect(rect, radius, radius, fillRetried);
                    canvas.drawCircle(rect.centerX(), rect.centerY(), dotRadius, dot);
                    break;
                case CURRENT:
                    rect.inset(thick / 2, thick / 2); // le contour reste dans la case
                    canvas.drawRoundRect(rect, radius, radius, strokeCurrent);
                    break;
                default:
                    rect.inset(thin / 2, thin / 2);
                    canvas.drawRoundRect(rect, radius, radius, strokePending);
            }
        }
    }
}
