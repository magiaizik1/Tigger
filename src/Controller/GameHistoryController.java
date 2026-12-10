package Controller;

import Model.GameHistoryRepository;
import Model.GameResult;
import View.GameHistoryView;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;

/** Loads saved games without blocking the Swing event queue. */
public final class GameHistoryController {
    private final GameHistoryRepository repository;
    private final GameHistoryView view;
    private long requestVersion;

    public GameHistoryController(GameHistoryRepository repository, GameHistoryView view) {
        this.repository = Objects.requireNonNull(repository);
        this.view = Objects.requireNonNull(view);
        view.setRefreshAction(this::refreshHistory);
    }
    public void showHistory() { refreshHistory(); }
    public void refreshHistory() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::refreshHistory); return;
        }
        startRefresh();
    }

    // Package-private so tests can observe completion after done() has run.
    SwingWorker<List<GameResult>, Void> startRefresh() {
        long version = ++requestVersion;
        view.showLoading();
        SwingWorker<List<GameResult>, Void> worker = new SwingWorker<>() {
            @Override protected List<GameResult> doInBackground() { return List.copyOf(repository.loadAll()); }
            @Override protected void done() {
                if (version != requestVersion) return;
                try {
                    List<GameResult> results = get();
                    view.setResults(results);
                    if (results.isEmpty()) view.showEmptyState();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    view.setResults(List.of());
                    view.showError("History loading interrupted.");
                } catch (ExecutionException ex) {
                    view.setResults(List.of());
                    view.showError("Unable to load game history.");
                }
            }
        };
        worker.execute();
        return worker;
    }
    public void closeHistory() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::closeHistory); return;
        }
        ++requestVersion;
        view.setResults(List.of());
    }
}
