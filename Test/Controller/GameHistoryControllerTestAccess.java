package Controller;

import Model.GameResult;
import javax.swing.SwingWorker;
import java.util.List;

/** Allows tests to observe the actual worker's DONE event. */
public final class GameHistoryControllerTestAccess {
    private GameHistoryControllerTestAccess() {}
    public static SwingWorker<List<GameResult>, Void> startRefresh(GameHistoryController controller) {
        return controller.startRefresh();
    }
}
