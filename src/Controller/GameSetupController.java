package Controller;

import java.util.List;

import javax.swing.SwingUtilities;

import Model.GameSettings;
import Model.PlayerConfig;
import View.GameSetupView;

public class GameSetupController {
	package Controller;

	import java.util.List;

	import javax.swing.SwingUtilities;

	import Model.GameSettings;
	import Model.PlayerConfig;
	import Model.StorageException;
	import View.GameSetupView;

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

	        if (!SwingUtilities.isEventDispatchThread()) {
	            SwingUtilities.invokeLater(this::showSetup);
	            return;
	        }

	        setupView.clearValidationError();
	        setupView.setVisible(true);
	    }

	    public void handleStartGame() {

	        if (!SwingUtilities.isEventDispatchThread()) {
	            SwingUtilities.invokeLater(this::handleStartGame);
	            return;
	        }

	        setupView.clearValidationError();

	        GameSettings settings;

	        // Validate the user input before starting the game.
	        try {
	            settings = buildSettings();
	            settings.validate();

	        } catch (IllegalArgumentException exception) {
	            showError(exception, "Invalid game settings.");
	            return;
	        }

	        // Initialize the game using the shared controller.
	        try {
	            gameController.startGame(settings);

	        } catch (StorageException exception) {
	            showError(exception, "Unable to load the required question bank.");
	            return;

	        } catch (IllegalArgumentException |
	                 IllegalStateException exception) {
	            showError(exception, "Unable to start the game.");
	            return;
	        }

	        // Navigate only after successful initialization.
	        if (onGameStarted != null) {
	            onGameStarted.run();
	        }
	    }

	    private GameSettings buildSettings() {

	        List<PlayerConfig> players =
	                setupView.getPlayerConfigs();

	        return new GameSettings(
	                players,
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

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::showSetup);
            return;
        }

        setupView.clearValidationError();
        setupView.setVisible(true);
    }

    public void handleStartGame() {

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::handleStartGame);
            return;
        }

        setupView.clearValidationError();

        GameSettings settings;

        // Validate the user input before starting the game.
        try {
            settings = buildSettings();
            settings.validate();

        } catch (IllegalArgumentException exception) {
            showError(exception, "Invalid game settings.");
            return;
        }

        // Initialize the game using the shared controller.
        try {
            gameController.startGame(settings);

        } catch (IllegalArgumentException |
                 IllegalStateException exception) {
            showError(exception, "Unable to start the game.");
            return;
        }

        // Navigate only after successful initialization.
        if (onGameStarted != null) {
            onGameStarted.run();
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

    private void showError(
            RuntimeException exception,
            String defaultMessage) {

        String message = exception.getMessage();

        if (message == null || message.isBlank()) {
            message = defaultMessage;
        }

        setupView.showValidationError(message);
    }
}
