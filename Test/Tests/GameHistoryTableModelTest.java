
package Tests;

import Model.Difficulty;
import Model.GameResult;
import View.GameHistoryTableModel;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the GameHistoryTableModel.
 * Developer: Adi Yedid
 */
class GameHistoryTableModelTest {

    private GameHistoryTableModel tableModel;
    private UUID id;
    private Instant start;
    private Duration duration;

    @BeforeEach
    void setUp() throws Exception {
        id = UUID.fromString(
            "00000000-0000-0000-0000-000000000001"
        );

        start = Instant.parse("2026-12-07T10:00:00Z");
        duration = Duration.ofSeconds(75);

        SwingUtilities.invokeAndWait(() -> {
            tableModel = new GameHistoryTableModel(
                ZoneId.of("UTC")
            );
        });
    }

    /**
     * Creates a game result using the default test fixture.
     */
    private GameResult make(List<String> ranking, Duration d) {
        return new GameResult(
            id, Difficulty.MEDIUM, start, ranking, d
        );
    }

    // UT-A-18
    @Test
    void emptyTableHas8Columns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(8, tableModel.getColumnCount());
            assertEquals(0, tableModel.getRowCount());
        });
    }

    // UT-A-19
    @Test
    void twoPlayersMissingPlacesShowDash() throws Exception {
        GameResult result = make(
            List.of("Adi", "Roni"), duration
        );

        SwingUtilities.invokeAndWait(() -> {
            tableModel.setResults(List.of(result));

            assertEquals("Adi", tableModel.getValueAt(0, 3));
            assertEquals("Roni", tableModel.getValueAt(0, 4));
            assertEquals("\u2014", tableModel.getValueAt(0, 5));
            assertEquals("\u2014", tableModel.getValueAt(0, 6));
        });
    }

    // UT-A-20
    @Test
    void setResultsUpdatesRowCount() throws Exception {
        GameResult first = make(
            List.of("A", "B"), duration
        );

        GameResult second = new GameResult(
            UUID.randomUUID(),
            Difficulty.HARD,
            start,
            List.of("C", "D"),
            duration
        );

        SwingUtilities.invokeAndWait(() -> {
            assertEquals(0, tableModel.getRowCount());

            tableModel.setResults(List.of(first, second));

            assertEquals(2, tableModel.getRowCount());
        });
    }

    // UT-A-21
    @Test
    void valuesMatchResult() throws Exception {
        GameResult result = make(
            List.of("D", "B", "A", "C"), duration
        );

        SwingUtilities.invokeAndWait(() -> {
            tableModel.setResults(List.of(result));

            assertEquals(id.toString(),
                tableModel.getValueAt(0, 0));

            assertEquals("MEDIUM",
                tableModel.getValueAt(0, 1));

            assertEquals("07/12/2026; 10:00:00",
                tableModel.getValueAt(0, 2));

            assertEquals("D", tableModel.getValueAt(0, 3));
            assertEquals("B", tableModel.getValueAt(0, 4));
            assertEquals("A", tableModel.getValueAt(0, 5));
            assertEquals("C", tableModel.getValueAt(0, 6));

            assertEquals("00:01:15",
                tableModel.getValueAt(0, 7));
        });
    }

    // UT-A-22
    @Test
    void cellsNeverEditable() throws Exception {
        GameResult result = make(
            List.of("A", "B"), duration
        );

        SwingUtilities.invokeAndWait(() -> {
            tableModel.setResults(List.of(result));

            for (int column = 0;
                    column < tableModel.getColumnCount();
                    column++) {

                assertFalse(
                    tableModel.isCellEditable(0, column)
                );
            }
        });
    }

    // UT-A-23
    @Test
    void columnNamesMatchExpected() throws Exception {
        String[] expected = {
            "Game ID",
            "Difficulty",
            "Date/Time",
            "1st",
            "2nd",
            "3rd",
            "4th",
            "Duration"
        };

        SwingUtilities.invokeAndWait(() -> {
            assertEquals(
                expected.length,
                tableModel.getColumnCount()
            );

            for (int i = 0; i < expected.length; i++) {
                assertEquals(
                    expected[i],
                    tableModel.getColumnName(i)
                );
            }
        });
    }

    // UT-A-24
    @Test
    void setResultsReplacesPreviousData() throws Exception {
        GameResult first = make(
            List.of("A", "B"), duration
        );

        GameResult second = new GameResult(
            UUID.randomUUID(),
            Difficulty.HARD,
            start,
            List.of("C", "D"),
            duration
        );

        SwingUtilities.invokeAndWait(() -> {
            tableModel.setResults(List.of(first));
            tableModel.setResults(List.of(second));

            assertEquals(1, tableModel.getRowCount());
            assertEquals("C", tableModel.getValueAt(0, 3));
            assertEquals("HARD", tableModel.getValueAt(0, 1));

            tableModel.setResults(List.of());

            assertEquals(0, tableModel.getRowCount());
        });
    }

    // UT-A-25
    @Test
    void durationOver24HoursDisplayedCorrectly()
            throws Exception {

        GameResult result = make(
            List.of("A", "B"),
            Duration.ofSeconds(90061)
        );

        SwingUtilities.invokeAndWait(() -> {
            tableModel.setResults(List.of(result));

            assertEquals(
                "25:01:01",
                tableModel.getValueAt(0, 7)
            );
        });
    }

    // UT-A-26
    @Test
    void setResultsDefensiveCopy() throws Exception {
        GameResult result = make(
            List.of("A", "B"), duration
        );

        List<GameResult> results =
            new ArrayList<>(List.of(result));

        SwingUtilities.invokeAndWait(() -> {
            tableModel.setResults(results);

            results.clear();

            assertEquals(1, tableModel.getRowCount());
            assertEquals("A", tableModel.getValueAt(0, 3));
        });
    }

    // UT-A-27
    @Test
    void setResultsFiresTableDataChanged() throws Exception {
        GameResult result = make(
            List.of("A", "B"), duration
        );

        AtomicInteger eventCount = new AtomicInteger(0);

        SwingUtilities.invokeAndWait(() -> {
            tableModel.addTableModelListener(
                event -> eventCount.incrementAndGet()
            );

            tableModel.setResults(List.of(result));

            assertEquals(1, eventCount.get());
        });
    }
}
