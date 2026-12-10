package View;

import Model.GameResult;
import javax.swing.*;
import java.awt.*;
import java.time.ZoneId;
import java.util.List;

/** Displays persisted history using the shared table model. */
public class GameHistoryView extends JPanel {
    private final GameHistoryTableModel tableModel;
    private final JTable resultsTable;
    private final JLabel statusLabel = new JLabel(" ");
    private final JButton refreshButton = new JButton("Refresh");
    private final JButton backButton = new JButton("Back");
    private Runnable refreshAction, backAction;

    public GameHistoryView() { this(ZoneId.systemDefault()); }
    public GameHistoryView(ZoneId zone) {
        super(new BorderLayout(10, 10));
        tableModel = new GameHistoryTableModel(zone);
        resultsTable = new JTable(tableModel);
        resultsTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        resultsTable.setAutoCreateRowSorter(true);
        int[] widths = {270, 90, 160, 120, 120, 120, 120, 100};
        for (int i = 0; i < Math.min(widths.length, resultsTable.getColumnCount()); i++)
            resultsTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JLabel title = new JLabel("Game History");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        add(title, BorderLayout.NORTH);
        add(new JScrollPane(resultsTable), BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(refreshButton);
        actions.add(backButton);
        footer.add(statusLabel, BorderLayout.CENTER);
        footer.add(actions, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        refreshButton.addActionListener(e -> { if (refreshAction != null) refreshAction.run(); });
        backButton.addActionListener(e -> { if (backAction != null) backAction.run(); });
    }
    public void setResults(List<GameResult> results) {
        tableModel.setResults(List.copyOf(results));
        statusLabel.setText(results.size() + " saved games.");
        refreshButton.setEnabled(true);
    }
    public void showError(String message) {
        statusLabel.setText("Error: " + message);
        refreshButton.setEnabled(true);
    }
    public void showLoading() {
        tableModel.setResults(List.of());
        statusLabel.setText("Loading history...");
        refreshButton.setEnabled(false);
    }
    public void showEmptyState() {
        statusLabel.setText("No completed games have been saved.");
        refreshButton.setEnabled(true);
    }
    public void setRefreshAction(Runnable action) { refreshAction = action; }
    public void setBackAction(Runnable action) { backAction = action; }
}
