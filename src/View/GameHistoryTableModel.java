
package View;

import Model.GameResult;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;

/**
 * Provides completed game results for the game history table.
 * The table is read-only and does not perform storage operations.
 */
public final class GameHistoryTableModel extends AbstractTableModel {

    private static final long serialVersionUID = 1L;

    private static final String[] COLUMN_NAMES = {
        "Game ID",
        "Difficulty",
        "Date/Time",
        "1st",
        "2nd",
        "3rd",
        "4th",
        "Duration"
    };

    private static final DateTimeFormatter DATE_FORMATTER =
        DateTimeFormatter.ofPattern("dd/MM/uuuu; HH:mm:ss", Locale.ROOT);

    private List<GameResult> results = List.of();

    private final ZoneId zone;

    /**
     * Creates an empty game history table model.
     *
     * @param zone the time zone used to display game dates
     */
    public GameHistoryTableModel(ZoneId zone) {
        this.zone = Objects.requireNonNull(zone, "Zone is required.");
    }

    /**
     * Replaces the displayed game results.
     * Must be called on the Event Dispatch Thread.
     *
     * @param results the game results to display
     */
    public void setResults(List<GameResult> results) {

        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException(
                "Table updates must occur on the EDT."
            );
        }

        this.results = List.copyOf(results);
        fireTableDataChanged();
    }

    @Override
    public int getRowCount() {
        return results.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMN_NAMES.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMN_NAMES[column];
    }

    @Override
    public Object getValueAt(int row, int column) {

        GameResult result = results.get(row);

        return switch (column) {
            case 0 -> result.getGameId().toString();
            case 1 -> result.getDifficulty().name();
            case 2 -> DATE_FORMATTER.format(
                result.getStartedAt().atZone(zone)
            );
            case 3 -> getRankedPlayerName(result, 0);
            case 4 -> getRankedPlayerName(result, 1);
            case 5 -> getRankedPlayerName(result, 2);
            case 6 -> getRankedPlayerName(result, 3);
            case 7 -> formatDuration(result.getDuration());

            default -> throw new IndexOutOfBoundsException(
                "Invalid column index: " + column
            );
        };
    }

    @Override
    public boolean isCellEditable(int row, int column) {
        return false;
    }

    /**
     * Returns the player name at the requested ranking position.
     * Missing ranking positions are displayed as a dash.
     */
    private String getRankedPlayerName(GameResult result, int index) {

        List<String> names = result.getRankedPlayerNames();

        if (index >= names.size()) {
            return "\u2014";
        }

        return names.get(index);
    }

    /**
     * Formats a game duration using accumulated hours.
     */
    private String formatDuration(Duration duration) {

        long totalSeconds = duration.getSeconds();

        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        return String.format(
            Locale.ROOT,
            "%02d:%02d:%02d",
            hours,
            minutes,
            seconds
        );
    }
}
