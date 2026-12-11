package Controller;

import Model.GameSettings;
import javax.swing.SwingWorker;

/** Allows tests to observe cancellation of the actual preparation worker. */
public final class GameSetupControllerTestAccess {
    private GameSetupControllerTestAccess() {}
    public static SwingWorker<GameController.PreparedGame, Void> prepare(
            GameSetupController controller, GameSettings settings) {
        return controller.prepareAsync(settings);
    }
}
