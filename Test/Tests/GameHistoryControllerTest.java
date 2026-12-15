package Tests;

import Controller.GameHistoryController;
import Controller.GameHistoryControllerTestAccess;
import javax.swing.SwingWorker;
import Model.*;
import View.GameHistoryView;
import org.junit.jupiter.api.*;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class GameHistoryControllerTest {
    private TrackingView view;
    private GameHistoryController controller;
    private volatile List<GameResult> data;
    private volatile boolean fail;
    private volatile CountDownLatch started, release;
    private static class TrackingView extends GameHistoryView {
        List<GameResult> rows = List.of();
        String status = "";
        @Override public void setResults(List<GameResult> results) {
            assertTrue(javax.swing.SwingUtilities.isEventDispatchThread());
            super.setResults(results); rows = List.copyOf(results); status = "loaded";
        }
        @Override public void showLoading() { super.showLoading(); status = "loading"; }
        @Override public void showEmptyState() { super.showEmptyState(); status = "empty"; }
        @Override public void showError(String message) { super.showError(message); status = "error"; }
    }
    @BeforeEach void setUp() throws Exception {
        data = List.of(result(), result());
        edt(() -> {
            view = new TrackingView();
            controller = new GameHistoryController(new GameHistoryRepository() {
                public List<GameResult> loadAll() {
                    assertFalse(javax.swing.SwingUtilities.isEventDispatchThread());
                    List<GameResult> snapshot = data;
                    boolean shouldFail = fail;
                    CountDownLatch entered = started, unblock = release;
                    if (entered != null) {
                        entered.countDown();
                        try { if (!unblock.await(5, TimeUnit.SECONDS)) throw new AssertionError("timeout"); }
                        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
                    }
                    if (shouldFail) throw new StorageException("corrupt");
                    return snapshot;
                }
                public void append(GameResult result) { throw new UnsupportedOperationException(); }
            }, view);
        });
    }
    @Test void successfulLoadDisplaysAll() throws Exception {
        edt(controller::showHistory); await(() -> view.status.equals("loaded"));
        assertEquals(data, edt(() -> view.rows));
    }
    @Test void missingFileShowsEmpty() throws Exception {
        data = List.of(); edt(controller::showHistory); await(() -> view.status.equals("empty"));
        assertTrue(edt(() -> view.rows.isEmpty()));
    }
    @Test void corruptFileShowsErrorNotStaleRows() throws Exception {
        successfulLoadDisplaysAll(); fail = true;
        edt(controller::refreshHistory); await(() -> view.status.equals("error"));
        assertTrue(edt(() -> view.rows.isEmpty()));
    }
    @Test void refreshReplacesRows() throws Exception {
        successfulLoadDisplaysAll(); data = List.of(result());
        edt(controller::refreshHistory); await(() -> view.status.equals("loaded") && view.rows.size() == 1);
        assertEquals(data, edt(() -> view.rows));
    }
    private CountDownLatch startTrackedRefresh() throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        edt(() -> {
            SwingWorker<List<GameResult>, Void> worker =
                    GameHistoryControllerTestAccess.startRefresh(controller);
            worker.addPropertyChangeListener(e -> {
                if ("state".equals(e.getPropertyName())
                        && e.getNewValue() == SwingWorker.StateValue.DONE)
                    completed.countDown();
            });
        });
        return completed;
    }

    @Test void closingIgnoresLateWorker() throws Exception {
        started = new CountDownLatch(1);
        release = new CountDownLatch(1);
        CountDownLatch completed = startTrackedRefresh();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            edt(controller::closeHistory);
        } finally { release.countDown(); }
        // Wait for the old non-empty result AND its done callback; no second
        // refresh can mask the erroneous publication.
        assertTrue(completed.await(5, TimeUnit.SECONDS));
        assertTrue(edt(() -> view.rows.isEmpty()));
    }

    @Test void newerRefreshWinsEvenIfOlderReadFinishesLast() throws Exception {
        started = new CountDownLatch(1);
        release = new CountDownLatch(1);
        CountDownLatch oldRelease = release;
        CountDownLatch oldCompleted = startTrackedRefresh();
        List<GameResult> latest = List.of(result());
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            started = null;
            release = null;
            data = latest;
            CountDownLatch newCompleted = startTrackedRefresh();
            assertTrue(newCompleted.await(5, TimeUnit.SECONDS));
            assertEquals(latest, edt(() -> view.rows));
        } finally { oldRelease.countDown(); }
        assertTrue(oldCompleted.await(5, TimeUnit.SECONDS));
        assertEquals(latest, edt(() -> view.rows));
    }

    @Test void olderFailureCannotReplaceNewerHistory() throws Exception {
        CountDownLatch oldStarted = new CountDownLatch(1);
        CountDownLatch oldRelease = new CountDownLatch(1);
        started = oldStarted;
        release = oldRelease;
        fail = true;
        CountDownLatch oldCompleted = startTrackedRefresh();
        List<GameResult> latest = List.of(result());
        try {
            assertTrue(oldStarted.await(5, TimeUnit.SECONDS));
            started = null;
            release = null;
            fail = false;
            data = latest;
            assertTrue(startTrackedRefresh().await(5, TimeUnit.SECONDS));
            assertEquals(latest, edt(() -> view.rows));
            assertEquals("loaded", edt(() -> view.status));
        } finally {
            oldRelease.countDown();
        }

        assertTrue(oldCompleted.await(5, TimeUnit.SECONDS), "The obsolete failing worker must finish");
        assertEquals(latest, edt(() -> view.rows));
        assertEquals("loaded", edt(() -> view.status));

        List<GameResult> refreshed = List.of(result(), result());
        data = refreshed;
        assertTrue(startTrackedRefresh().await(5, TimeUnit.SECONDS));
        assertEquals(refreshed, edt(() -> view.rows));
        assertEquals("loaded", edt(() -> view.status));
    }
}
