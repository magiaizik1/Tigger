package Controller;

import java.util.List;

import javax.swing.SwingUtilities;

import Model.GameSettings;
import Model.GameEngine;
import Model.BonusContracts.SessionSpec;
import Model.PlayerConfig;
import Model.StorageException;
import View.GameSetupView;

public class GameSetupController {

    private final GameSetupView setupView;
    private final GameController gameController;
    private Runnable onGameStarted;
    private boolean asyncPreparation;
    private boolean preparing;
    private volatile long preparationVersion;
    private final Object preparationLock = new Object();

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

    /** Main enables the non-blocking desktop flow; legacy API remains synchronous. */
    public GameSetupController(GameSetupView setupView, GameController gameController,
                               boolean asyncPreparation) {
        this(setupView, gameController);
        this.asyncPreparation = asyncPreparation;
    }

    public void cancelPreparation() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::cancelPreparation);
            return;
        }
        ++preparationVersion;
        preparing = false;
        setupView.setBusy(false);
    }

    // Package-private so the cancelled-worker test can wait for the actual done callback.
    javax.swing.SwingWorker<GameController.PreparedGame, Void> prepareAsync(GameSettings settings) {
        preparing = true;
        long version = ++preparationVersion;
        setupView.setBusy(true);
        javax.swing.SwingWorker<GameController.PreparedGame, Void> worker = new javax.swing.SwingWorker<>() {
            @Override protected GameController.PreparedGame doInBackground() {
                synchronized (preparationLock) {
                    if (version != preparationVersion) return null; // already cancelled while queued
                    return gameController.prepareGame(settings);
                }
            }
            @Override protected void done() {
                if (version != preparationVersion) return;
                preparing = false;
                setupView.setBusy(false);
                try {
                    gameController.commitPreparedGame(get());
                    if (onGameStarted != null) onGameStarted.run();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setupView.showValidationError("Game preparation interrupted.");
                } catch (java.util.concurrent.ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    if (cause instanceof StorageException || cause instanceof IllegalArgumentException
                            || cause instanceof IllegalStateException) {
                        showError((RuntimeException) cause, "Unable to prepare game.");
                    } else {
                        setupView.showValidationError("Unable to prepare game.");
                    }
                } catch (StorageException | IllegalArgumentException | IllegalStateException ex) {
                    showError(ex, "Unable to start the game.");
                }
            }
        };
        worker.execute();
        return worker;
    }

    /** Capture the complete seat configuration on EDT, then build the engine off EDT. */
    javax.swing.SwingWorker<GameEngine, Void> prepareBonusAsync(SessionSpec spec) {
        preparing = true;
        long version = ++preparationVersion;
        setupView.setBusy(true);
        var worker = new javax.swing.SwingWorker<GameEngine, Void>() {
            @Override protected GameEngine doInBackground() {
                synchronized (preparationLock) {
                    if (version != preparationVersion) return null;
                    return gameController.prepareBonusGame(spec);
                }
            }
            @Override protected void done() {
                if (version != preparationVersion) return;
                preparing = false;
                setupView.setBusy(false);
                try {
                    gameController.installBonusGame(get());
                    if (onGameStarted != null) onGameStarted.run();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    setupView.showValidationError("Game preparation interrupted.");
                } catch (java.util.concurrent.ExecutionException failure) {
                    Throwable cause = failure.getCause();
                    if (cause instanceof RuntimeException runtime) showError(runtime, "Unable to prepare game.");
                    else setupView.showValidationError("Unable to prepare game.");
                } catch (RuntimeException failure) {
                    showError(failure, "Unable to start the game.");
                }
            }
        };
        worker.execute();
        return worker;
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

        if (preparing) return;
        setupView.clearValidationError();
        if (gameController.isBonusEnabled()) {
            try {
                prepareBonusAsync(setupView.getSessionSpec());
            } catch (IllegalArgumentException | IllegalStateException failure) {
                showError(failure, "Invalid game settings.");
            }
            return;
        }

        GameSettings settings;

        // Validate the user input before starting the game.
        try {
            settings = buildSettings();
            settings.validate();

        } catch (IllegalArgumentException exception) {
            showError(exception, "Invalid game settings.");
            return;
        }

        if (asyncPreparation) {
            prepareAsync(settings);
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
