package Tests;

import Model.*;
import View.GameHistoryView;
import Controller.GameHistoryController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.awt.GraphicsEnvironment;
import java.awt.Robot;
import java.nio.file.*;
import java.time.ZoneId;
import javax.swing.*;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class HistoryDisplayPerformanceTest {
    @TempDir Path temp;
    @Test void PR03_historyWith1000RecordsDisplayedWithinTwoSeconds() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a visible desktop; run before submission.");
        Path csv = temp.resolve("Game.csv");
        // Fixture is produced outside timing using the real repository and its exact schema.
        GameHistoryRepository repo = new CsvGameHistoryRepository(csv, ZoneId.systemDefault());
        for (int i = 0; i < 1000; i++) repo.append(result());
        assertEquals(1000, repo.loadAll().size());
        Robot robot = new Robot();
        GameHistoryView view = edt(() -> { return new GameHistoryView(); });
        GameHistoryController controller = edt(() -> new GameHistoryController(repo, view));
        JFrame frame = edt(() -> {
            JFrame f = new JFrame("PR-03"); f.setContentPane(view); f.setSize(1000, 760);
            f.setVisible(true); return f;
        });
        try {
            long start = System.nanoTime();
            edt(controller::showHistory);
            await(() -> {
                JTable table = find(view, JTable.class, t -> true);
                return table != null && table.isShowing() && table.getRowCount() == 1000;
            });
            edt(() -> view.paintImmediately(view.getVisibleRect()));
            robot.waitForIdle();
            java.awt.Toolkit.getDefaultToolkit().sync();
            long millis = (System.nanoTime() - start) / 1_000_000;
            System.out.println("PR-03: " + millis + " ms for 1000 records");
            assertTrue(millis <= 2000, "History took " + millis + " ms");
        } finally { edt(() -> { controller.closeHistory(); frame.dispose(); }); }
    }
}
