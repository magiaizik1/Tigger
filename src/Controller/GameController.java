package Controller;

import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import javax.swing.SwingUtilities;

import Model.Board;
import Model.BoardGenerator;
import Model.Dice;
import Model.DiceRollResult;
import Model.Game;
import Model.GameSettings;
import Model.MoveAvailability;
import Model.Player;
import Model.PlayerConfig;
import Model.Token;
import Model.TurnManager;
import Model.TurnOutcome;
import Model.TurnPhase;
import View.GameView;

/**
 * Coordinates game setup, dice rolls and token selection for Iteration 1.
 * TurnManager owns turn rules and completes simulated moves.
 */
public final class GameController {

    private final Dice dice;
    private final BoardGenerator boardGenerator;
    private final MoveAvailability moveAvailability;

    private final HierarchyListener visibilityListener =
            this::handleViewVisibilityChange;

    private Game game;
    private GameView gameView;

    public GameController(
            Dice dice,
            BoardGenerator boardGenerator,
            MoveAvailability moveAvailability) {

        this.dice = Objects.requireNonNull(
                dice, "dice is required");

        this.boardGenerator = Objects.requireNonNull(
                boardGenerator, "boardGenerator is required");

        this.moveAvailability = Objects.requireNonNull(
                moveAvailability, "moveAvailability is required");
    }

    public Game getGame() {
        return game;
    }

    /**
     * Attaches the view and its callbacks. Passing null disconnects it.
     * Call on the Swing EDT whenever a view is involved.
     */
    public void setGameView(GameView newView) {
        if (gameView != null || newView != null) {
            requireEventDispatchThread();
        }

        if (gameView == newView) {
            refreshGameView();
            return;
        }

        if (gameView != null) {
            gameView.removeHierarchyListener(visibilityListener);
            gameView.stopDisplayTimer();
            gameView.setRollAction(null);
            gameView.setTokenSelectionAction(null);
            gameView.setRollEnabled(false);
            gameView.setTokenSelectionEnabled(false);
        }

        gameView = newView;

        if (gameView == null) {
            return;
        }

        gameView.setRollAction(this::handleDiceRoll);
        gameView.setTokenSelectionAction(this::handleTokenSelection);
        gameView.addHierarchyListener(visibilityListener);

        gameView.showDiceResult(
                game == null ? null : game.getCurrentRoll());

        refreshGameView();

        if (game != null && gameView.isShowing()) {
            gameView.startDisplayTimer(game::getElapsedSeconds);
        }
    }

    /**
     * Initializes players, their four tokens, the board and one TurnManager.
     * The previous game is retained if model construction fails.
     */
    public void startGame(GameSettings settings) {
        requireViewThread();

        if (settings == null) {
            throw new IllegalArgumentException(
                    "Game settings are required");
        }

        settings.validate();

        List<Player> players = new ArrayList<>();
        int firstTokenId = 1;

        for (PlayerConfig config : settings.getPlayers()) {
            Player player = new Player(
                    config.getName(),
                    config.getColor(),
                    firstTokenId);

            players.add(player);
            firstTokenId += player.getTokens().size();
        }

        Board board = boardGenerator.createBoard(
                settings.getDifficulty());

        if (board == null
                || board.getDifficulty() != settings.getDifficulty()) {

            throw new IllegalStateException(
                    "Board must match the selected difficulty");
        }

        Game newGame = new Game(
                players,
                board,
                settings.getDifficulty(),
                moveAvailability);

        if (gameView != null) {
            gameView.stopDisplayTimer();
        }

        game = newGame;

        if (gameView != null) {
            gameView.showDiceResult(null);
            refreshGameView();
            gameView.showMessage("Game started. Roll the dice.");

            if (gameView.isShowing()) {
                gameView.startDisplayTimer(game::getElapsedSeconds);
            }
        }
    }

    public void handleDiceRoll() {
        requireViewThread();

        if (game == null) {
            showMessage("Start a game before rolling the dice.");
            return;
        }

        TurnManager turnManager = game.getTurnManager();

        if (!turnManager.canRoll()) {
            showMessage("Select a token before rolling again.");
            return;
        }

        DiceRollResult result;
        TurnOutcome outcome;

        try {
            result = dice.roll(game.getDifficulty());
            outcome = turnManager.registerRoll(game, result);

        } catch (IllegalArgumentException
                 | IllegalStateException exception) {

            refreshGameView();
            showError(exception, "Unable to process the dice roll.");
            return;
        }

        // registerRoll may clear the active roll before returning.
        if (gameView != null) {
            gameView.showDiceResult(result);
        }

        refreshGameView();
        showOutcome(outcome);
    }

    public void handleTokenSelection(int tokenId) {
        requireViewThread();

        if (game == null) {
            showMessage("Start a game before selecting a token.");
            return;
        }

        TurnOutcome outcome;

        try {
            Token token = game.findTokenById(tokenId);
            TurnManager turnManager = game.getTurnManager();

            if (!turnManager.canSelectToken(game, token)) {
                showMessage(
                        "Select an unfinished token belonging to the "
                        + "current player. A regular six is required "
                        + "for a token in the castle.");
                return;
            }

            // Complete exactly once; TurnManager handles the next turn.
            outcome = turnManager.completeMockMove(game);

        } catch (IllegalArgumentException
                 | IllegalStateException exception) {

            refreshGameView();
            showError(exception, "Unable to process token selection.");
            return;
        }

        refreshGameView();
        showOutcome(outcome);
    }

    /**
     * Updates the display and enabled controls from the current model.
     * The last displayed dice result is retained until the next roll.
     */
    public void refreshGameView() {
        requireViewThread();

        if (gameView == null) {
            return;
        }

        if (game == null) {
            gameView.setRollEnabled(false);
            gameView.setTokenSelectionEnabled(false);
            return;
        }

        List<Token> tokens = new ArrayList<>();

        for (Player player : game.getPlayers()) {
            tokens.addAll(player.getTokens());
        }

        TurnManager turnManager = game.getTurnManager();

        gameView.setBoard(game.getBoard());
        gameView.setTokens(List.copyOf(tokens));
        gameView.setCurrentPlayer(turnManager.getCurrentPlayer());
        gameView.updateElapsedTime(game.getElapsedSeconds());

        gameView.setRollEnabled(turnManager.canRoll());

        gameView.setTokenSelectionEnabled(
                turnManager.getPhase()
                        == TurnPhase.WAITING_FOR_SELECTION);

        gameView.refreshGame();
    }

    private void handleViewVisibilityChange(HierarchyEvent event) {
        if ((event.getChangeFlags()
                & HierarchyEvent.SHOWING_CHANGED) == 0
                || event.getSource() != gameView) {
            return;
        }

        if (game != null && gameView.isShowing()) {
            refreshGameView();
            gameView.startDisplayTimer(game::getElapsedSeconds);
        } else {
            gameView.stopDisplayTimer();
        }
    }

    private void showOutcome(TurnOutcome outcome) {
        String message = switch (outcome) {
            case WAIT_FOR_SELECTION ->
                    "Select a token. The move will be simulated "
                    + "without changing its position.";

            case EXTRA_ROLL ->
                    "You have another roll. Roll the dice.";

            case NEXT_PLAYER ->
                    "No selectable move. The turn has passed "
                    + "to the next player.";

            case THIRD_SIX_CANCELLED ->
                    "Third consecutive six: the roll was cancelled "
                    + "and the turn has passed to the next player.";

            case MOCK_MOVE_COMPLETED ->
                    "Simulated move completed without moving a token. "
                    + "The turn has passed to the next player.";
        };

        showMessage(message);
    }

    private void showError(
            RuntimeException exception,
            String defaultMessage) {

        String message = exception.getMessage();

        showMessage(
                message == null || message.isBlank()
                        ? defaultMessage
                        : message);
    }

    private void showMessage(String message) {
        if (gameView != null) {
            gameView.showMessage(message);
        }
    }

    private void requireViewThread() {
        if (gameView != null) {
            requireEventDispatchThread();
        }
    }

    private void requireEventDispatchThread() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException(
                    "Game view actions must run on the Swing EDT");
        }
    }
}