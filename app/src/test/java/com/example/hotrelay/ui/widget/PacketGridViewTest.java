package com.example.hotrelay.ui.widget;

import static org.junit.Assert.assertEquals;

import com.example.hotrelay.transfer.Transfer;
import com.example.hotrelay.ui.widget.PacketGridView.Cell;

import org.junit.Test;

/** État des cases de la grille des paquets, sans écran. */
public class PacketGridViewTest {

    private static Transfer transfer(long done, long total, Transfer.State state, long retriedCells) {
        return new Transfer(0x01000001, true, 2, "f.bin", total * 1024, done, total, state,
                null, null, done, 0, 0, 0, retriedCells);
    }

    @Test
    public void smallFileOneCellPerBlock() {
        Cell[] c = PacketGridView.cellsOf(transfer(2, 5, Transfer.State.SENDING, 0));
        assertEquals(5, c.length);
        assertEquals(Cell.DONE, c[0]);
        assertEquals(Cell.DONE, c[1]);
        assertEquals(Cell.CURRENT, c[2]);
        assertEquals(Cell.PENDING, c[3]);
        assertEquals(Cell.PENDING, c[4]);
    }

    @Test
    public void bigFileIsCappedAtSixtyCells() {
        Cell[] c = PacketGridView.cellsOf(transfer(900, 1843, Transfer.State.SENDING, 0));
        assertEquals(60, c.length);
        assertEquals(Cell.DONE, c[28]);      // 900 × 60 / 1843 = 29 cases pleines
        assertEquals(Cell.CURRENT, c[29]);
        assertEquals(Cell.PENDING, c[59]);
    }

    @Test
    public void retriedCellsAreMarked() {
        long retried = (1L << 1) | (1L << 3);
        Cell[] c = PacketGridView.cellsOf(transfer(4, 5, Transfer.State.SENDING, retried));
        assertEquals(Cell.DONE, c[0]);
        assertEquals(Cell.RETRIED, c[1]);
        assertEquals(Cell.RETRIED, c[3]);
        assertEquals(Cell.CURRENT, c[4]);
    }

    @Test
    public void completedFillsEverything() {
        for (Cell cell : PacketGridView.cellsOf(transfer(5, 5, Transfer.State.COMPLETED, 0))) {
            assertEquals(Cell.DONE, cell);
        }
    }

    @Test
    public void failedHasNoCurrentCell() {
        Cell[] c = PacketGridView.cellsOf(transfer(2, 5, Transfer.State.FAILED, 0));
        assertEquals(Cell.DONE, c[1]);
        assertEquals(Cell.PENDING, c[2]); // plus rien « en cours »
    }

    @Test
    public void emptyFileIsOneDoneCell() {
        Cell[] c = PacketGridView.cellsOf(transfer(0, 0, Transfer.State.COMPLETED, 0));
        assertEquals(1, c.length);
        assertEquals(Cell.DONE, c[0]);
    }
}
