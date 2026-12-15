package Tests;

import Model.Difficulty;
import Model.GameResult;
import View.GameHistoryView;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.swing.JTable;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import org.junit.jupiter.api.Test;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class GameHistoryViewSortingTest {
    @Test void historyDefaultsToNewestFirstOnLoadAndRefresh() throws Exception {
        GameResult oldest = result("2026-11-30T09:00:00Z", 1);
        GameResult middle = result("2026-12-01T09:00:00Z", 1);
        GameResult newest = result("2026-12-02T09:00:00Z", 1);
        edt(() -> {
            GameHistoryView view = new GameHistoryView(ZoneOffset.UTC);
            JTable table = find(view, JTable.class, t -> true);
            view.showLoading();
            view.setResults(List.of(oldest, middle));
            assertEquals(middle.getGameId().toString(), table.getValueAt(0, 0));
            assertEquals(oldest.getGameId().toString(), table.getValueAt(1, 0));

            view.showLoading();
            view.setResults(List.of(middle, oldest, newest));
            assertEquals(newest.getGameId().toString(), table.getValueAt(0, 0));
            assertEquals(middle.getGameId().toString(), table.getValueAt(1, 0));
            assertEquals(oldest.getGameId().toString(), table.getValueAt(2, 0));
        });
    }

    @Test void datesSortChronologicallyAcrossMonthBoundary() throws Exception {
        GameResult later = result("2026-12-01T09:00:00Z", 99);
        GameResult earlier = result("2026-11-30T09:00:00Z", 100);
        edt(() -> {
            GameHistoryView view = new GameHistoryView(ZoneOffset.UTC);
            view.setResults(List.of(later, earlier));
            JTable table = find(view, JTable.class, t -> true);
            sort(table, 2, SortOrder.ASCENDING);
            assertEquals(earlier.getGameId().toString(), table.getValueAt(0, 0));
            assertEquals("30/11/2026; 09:00:00", table.getValueAt(0, 2));
            sort(table, 2, SortOrder.DESCENDING);
            assertEquals(later.getGameId().toString(), table.getValueAt(0, 0));
        });
    }

    @Test void durationsSortNumericallyBeyondTwoDigitHoursAndAfterRefresh() throws Exception {
        GameResult longGame = result("2026-12-01T09:00:00Z", 100);
        GameResult shortGame = result("2026-12-01T09:00:00Z", 99);
        edt(() -> {
            GameHistoryView view = new GameHistoryView(ZoneOffset.UTC);
            view.setResults(List.of(longGame, shortGame));
            JTable table = find(view, JTable.class, t -> true);
            sort(table, 7, SortOrder.ASCENDING);
            assertEquals(shortGame.getGameId().toString(), table.getValueAt(0, 0));
            assertEquals("99:00:00", table.getValueAt(0, 7));
            view.showLoading();
            view.setResults(List.of(shortGame, longGame));
            assertEquals(shortGame.getGameId().toString(), table.getValueAt(0, 0));
            sort(table, 7, SortOrder.DESCENDING);
            assertEquals("100:00:00", table.getValueAt(0, 7));
        });
    }

    private static void sort(JTable table, int column, SortOrder order) {
        table.getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(column, order)));
    }

    private static GameResult result(String startedAt, long hours) {
        return new GameResult(UUID.randomUUID(), Difficulty.EASY, Instant.parse(startedAt),
                List.of("Alice", "Bob"), Duration.ofHours(hours));
    }
}
