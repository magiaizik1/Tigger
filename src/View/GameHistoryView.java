package View;

import Model.GameResult;
import javax.swing.*;
import java.awt.*;
import java.time.ZoneId;
import java.util.List;
import java.util.Comparator;
import javax.swing.table.TableRowSorter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;

import static View.GameGuidePanel.label;
import static View.NavigationButtonStyle.*;

/** Displays persisted history using the shared table model. */
public class GameHistoryView extends JPanel {
    private final GameHistoryTableModel tableModel;
    private final JTable resultsTable;
    private List<GameResult> displayedResults = List.of();
    private final ContrastStatusLabel statusLabel = new ContrastStatusLabel();
    private final JButton refreshButton = new JButton("Refresh");
    private final JButton backButton = new JButton("Back");
    private Runnable refreshAction, backAction;

    public GameHistoryView() { this(ZoneId.systemDefault()); }
    public GameHistoryView(ZoneId zone) {
        super(new BorderLayout(10, 10));
        tableModel = new GameHistoryTableModel(zone);
        resultsTable = new JTable(tableModel) {
            @Override public Component prepareRenderer(TableCellRenderer renderer, int row, int column) {
                Component cell = super.prepareRenderer(renderer, row, column);
                if (!isCellSelected(row, column)) {
                    boolean contrast = Color.BLACK.equals(getBackground());
                    cell.setBackground(contrast ? Color.BLACK : row % 2 == 0 ? CARD : SURFACE);
                    cell.setForeground(contrast ? Color.WHITE : TEXT);
                    cell.setFont(getFont().deriveFont(convertColumnIndexToModel(column) == 3 ? Font.BOLD : Font.PLAIN));
                }
                return cell;
            }

            @Override public String getToolTipText(java.awt.event.MouseEvent event) {
                int row = rowAtPoint(event.getPoint());
                int column = columnAtPoint(event.getPoint());
                if (row < 0 || column < 0) return null;
                String value = getValueAt(row, column).toString();
                return "Value · " + value;
            }
        };
        resultsTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        resultsTable.setRowHeight(40);
        resultsTable.setFont(resultsTable.getFont().deriveFont(14f));
        resultsTable.setBackground(CARD);
        resultsTable.setForeground(TEXT);
        NavigationButtonStyle.table(resultsTable);
        resultsTable.setShowGrid(false);
        resultsTable.setIntercellSpacing(new Dimension(0, 1));
        resultsTable.getAccessibleContext().setAccessibleName("Saved game results");
        resultsTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focused, int row, int column) {
                putClientProperty("html.disable", Boolean.TRUE);
                super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                setBorder(BorderFactory.createEmptyBorder(0, 11, 0, 11));
                setHorizontalAlignment(table.convertColumnIndexToModel(column) == 7
                        ? SwingConstants.TRAILING : SwingConstants.LEADING);
                return this;
            }
        });
        resultsTable.setRowSorter(new HistoryRowSorter());
        resultsTable.getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(2, SortOrder.DESCENDING)));
        String[] headings = {"Game ID", "Difficulty", "Game started", "1st · Winner", "2nd place",
                "3rd place", "4th place", "Duration"};
        int[] widths = {120, 96, 168, 132, 118, 118, 118, 90};
        for (int i = 0; i < widths.length; i++) {
            var column = resultsTable.getColumnModel().getColumn(i);
            column.setPreferredWidth(widths[i]);
            column.setHeaderValue(headings[i]);
        }
        resultsTable.getColumnModel().getColumn(0).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                String full = value == null ? "" : value.toString();
                setText(full.length() > 12 ? full.substring(0, 8) + "…" : full);
                setToolTipText(full);
                getAccessibleContext().setAccessibleName(full);
                return this;
            }
        });
        resultsTable.getTableHeader().setReorderingAllowed(false);
        resultsTable.getTableHeader().setBackground(PURPLE);
        resultsTable.getTableHeader().setForeground(Color.WHITE);
        resultsTable.getTableHeader().setFont(resultsTable.getFont().deriveFont(Font.BOLD));
        resultsTable.getTableHeader().setPreferredSize(new Dimension(0, 36));
        float baseTableFont = resultsTable.getFont().getSize2D();
        resultsTable.addPropertyChangeListener("font", event -> {
            float scale = resultsTable.getFont().getSize2D() / baseTableFont;
            for (int i = 0; i < resultsTable.getColumnCount(); i++) {
                var column = resultsTable.getColumnModel().getColumn(i);
                column.setPreferredWidth(Math.round(widths[column.getModelIndex()] * scale));
            }
            resultsTable.setRowHeight(Math.max(40, resultsTable.getFontMetrics(resultsTable.getFont()).getHeight() + 12));
            resultsTable.getTableHeader().setPreferredSize(new Dimension(0, Math.max(36, resultsTable.getFontMetrics(resultsTable.getFont()).getHeight() + 10)));
        });
        setBackground(BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(24, 24, 20, 24));

        JPanel heading = new JPanel(new BorderLayout(0, 5));
        heading.setOpaque(false);
        heading.add(label("Game History", 30, Font.BOLD, PURPLE), BorderLayout.NORTH);
        String timeZone = zone.normalized().equals(java.time.ZoneOffset.UTC) ? "UTC" : zone.getId();
        heading.add(label("Completed games · Start times in " + timeZone + " · — means no player at that rank",
                13, Font.PLAIN, MUTED), BorderLayout.CENTER);
        add(heading, BorderLayout.NORTH);

        JScrollPane tableScroll = new JScrollPane(resultsTable);
        tableScroll.setColumnHeaderView(resultsTable.getTableHeader());
        tableScroll.setBorder(cardBorder(2));
        tableScroll.getViewport().setBackground(CARD);
        add(tableScroll, BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        NavigationButtonStyle.primary(refreshButton);
        NavigationButtonStyle.shell(backButton);
        actions.add(refreshButton);
        actions.add(backButton);
        statusLabel.setStatusForeground(MUTED);
        statusLabel.getAccessibleContext().setAccessibleName("History status");
        footer.add(statusLabel, BorderLayout.CENTER);
        footer.add(actions, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        refreshButton.addActionListener(e -> { if (refreshAction != null) refreshAction.run(); });
        backButton.addActionListener(e -> { if (backAction != null) backAction.run(); });
    }
    public void setResults(List<GameResult> results) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Table updates must occur on the EDT.");
        }
        displayedResults = List.copyOf(results);
        tableModel.setResults(displayedResults);
        statusLabel.setStatusForeground(MUTED);
        statusLabel.setText(results.size() + (results.size() == 1 ? " saved game." : " saved games."));
        refreshButton.setEnabled(true);
    }
    public void showError(String message) {
        statusLabel.setStatusForeground(NavigationButtonStyle.ERROR);
        statusLabel.setText("Error: " + message);
        refreshButton.setEnabled(true);
    }
    public void showLoading() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Table updates must occur on the EDT.");
        }
        displayedResults = List.of();
        tableModel.setResults(displayedResults);
        statusLabel.setStatusForeground(MUTED);
        statusLabel.setText("Loading history...");
        refreshButton.setEnabled(false);
    }
    public void showEmptyState() {
        statusLabel.setStatusForeground(MUTED);
        statusLabel.setText("No completed games have been saved.");
        refreshButton.setEnabled(true);
    }
    /** The table still renders formatted strings; only the sort keys are typed. */
    private final class HistoryRowSorter extends TableRowSorter<GameHistoryTableModel> {
        HistoryRowSorter() {
            super(tableModel);
            setModelWrapper(new ModelWrapper<>() {
                @Override public GameHistoryTableModel getModel() { return tableModel; }
                @Override public int getColumnCount() { return tableModel.getColumnCount(); }
                @Override public int getRowCount() { return tableModel.getRowCount(); }
                @Override public Object getValueAt(int row, int column) {
                    GameResult result = displayedResults.get(row);
                    return switch (column) {
                        case 2 -> result.getStartedAt();
                        case 7 -> result.getDuration();
                        default -> tableModel.getValueAt(row, column);
                    };
                }
                @Override public Integer getIdentifier(int row) { return row; }
            });
            setComparator(2, Comparator.<java.time.Instant>naturalOrder());
            setComparator(7, Comparator.<java.time.Duration>naturalOrder());
        }
    }

    public void setRefreshAction(Runnable action) { refreshAction = action; }
    public void setBackAction(Runnable action) { backAction = action; }
}
