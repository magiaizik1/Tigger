
package Controller;

import Model.GameSettings;
import Model.PlayerConfig;
import View.GameSetupView;

import java.util.List;

import javax.swing.SwingUtilities;

public class GameSetupController {

    private final GameSetupView setupView;
    private final GameController gameController;
    private Runnable onGameStarted;

    public GameSetupController(
            GameSetupView setupView,
            GameController gameController) {

        if (setupView == null) {
            throw new IllegalArgumentException(
                    "Game setup view cannot be null.");
        }

        if (gameController == null) {
            throw new IllegalArgumentException(
                    "Game controller cannot be null.");
        }

        this.setupView = setupView;
        this.gameController = gameController;

        this.setupView.setStartAction(this::handleStartGame);
    }

    public void showSetup() {
        setupView.clearValidationError();
        setupView.setVisible(true);
    }

    public void handleStartGame() {

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::handleStartGame);
            return;
        }

        setupView.clearValidationError();

        try {
            GameSettings settings = buildSettings();

            settings.validate();

            gameController.startGame(settings);

            if (onGameStarted != null) {
                onGameStarted.run();
            }

        } catch (IllegalArgumentException |
                 IllegalStateException exception) {

            String message = exception.getMessage();

            if (message == null || message.isBlank()) {
                message = "Unable to start the game.";
            }

            setupView.showValidationError(message);
        }
    }

    private GameSettings buildSettings() {

        List<PlayerConfig> players =
                setupView.getPlayerConfigs();

        return new GameSettings(
                players,
                setupView.getSelectedDifficulty());
    }

    public void setOnGameStarted(Runnable action) {
        this.onGameStarted = action;
    }
}
