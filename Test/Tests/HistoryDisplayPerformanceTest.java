package Tests;

import Model.*;
import Controller.MainTestAccess;
import View.GameHistoryView;
import View.StartView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.awt.GraphicsEnvironment;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.*;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class HistoryDisplayPerformanceTest {
    @TempDir Path temp;

    @Test void PR03_historyWith1000RecordsDisplayedWithinTwoSeconds() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a visible desktop; run before submission.");
        Path csv = temp.resolve("Game.csv");
        GameHistoryRepository repo = new CsvGameHistoryRepository(csv, ZoneOffset.UTC);
        // Build the real on-disk fixture before measurement.
        for (int i = 0; i < 1000; i++) repo.append(result());
        assertEquals(1000, repo.loadAll().size());

        JFrame frame = edt(() -> MainTestAccess.openHistoryWindow(repo));
        try {
            long requestedAt = edt(() -> {
                StartView start = find(frame, StartView.class, v -> v.isShowing());
                assertNotNull(start);
                JButton history = button(start, "Game History");
                assertTrue(history.isEnabled());
                long startTime = System.nanoTime();
                history.doClick(0); // actual application action, including screen navigation
                return startTime;
            });

            AtomicLong paintedAt = new AtomicLong();
            await(() -> {
                GameHistoryView view = find(frame, GameHistoryView.class, v -> v.isShowing());
                if (view == null) return false;
                JTable table = find(view, JTable.class, t -> t.isShowing());
                if (table == null || table.getRowCount() != 1000) return false;
                view.paintImmediately(view.getVisibleRect());
                paintedAt.set(System.nanoTime());
                return true;
            });

            long elapsed = paintedAt.get() - requestedAt;
            System.out.printf("PR-03: %.2f ms for 1000 records%n", elapsed / 1_000_000.0);
            assertTrue(elapsed <= 2_000_000_000L, "History exceeded 2000 ms");
            edt(() -> {
                GameHistoryView view = find(frame, GameHistoryView.class, v -> v.isShowing());
                button(view, "Back").doClick(0);
                assertNotNull(find(frame, StartView.class, v -> v.isShowing()));
            });
        } finally {
            edt(() -> frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING)));
        }
    }
}
