package Controller;

import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

import Model.Board;
import Model.BoardGenerator;
import Model.Dice;
import Model.DiceRollResult;
import Model.Game;
import Model.GameSettings;
import Model.LandingResolution;
import Model.LandingResolver;
import Model.LandingStatus;
import Model.Move;
import Model.MoveAvailability;
import Model.MoveResult;
import Model.MovementService;
import Model.PendingEvent;
import Model.PendingEventType;
import Model.Player;
import Model.PlayerConfig;
import Model.QuestionService;
import Model.Token;
import Model.TurnManager;
import Model.TurnOutcome;
import Model.TurnPhase;
import View.GameView;
import View.QuestionView;

/**
 * Coordinates game setup and user actions without implementing game rules.
 *
 * <p>Iteration 1 public API is retained. Iteration 2 delegates movement,
 * landing events, questions and turn decisions to their Model services.</p>
 *
 * <p>All interactions with Swing views must occur on the EDT.</p>
 */
public final class GameController {

    private final Dice dice;
    private final BoardGenerator boardGenerator;
    private final MoveAvailability moveAvailability;

    // Optional until the Iteration 2 services are integrated in Main.
    private MovementService movementService;
    private LandingResolver landingResolver;
    private QuestionService questionService;
    private QuestionView questionView;
    private Consumer<PendingEvent> pendingEventAction;
    private Runnable stateChangedAction;

    private final HierarchyListener visibilityListener =
            this::handleViewVisibilityChange;

    private Game game;
    private GameView gameView;
    private boolean processingAction;
    private PendingEvent activePendingEvent;

    /** Preserves the original Iteration 1 constructor and tests. */
    public GameController(Dice dice, BoardGenerator boardGenerator,
                          MoveAvailability moveAvailability) {
        this.dice = Objects.requireNonNull(dice, "dice is required");
        this.boardGenerator = Objects.requireNonNull(
                boardGenerator, "boardGenerator is required");
        this.moveAvailability = Objects.requireNonNull(
                moveAvailability, "moveAvailability is required");
    }

    /** Installs the real Iteration 2 services before a game is started. */
    public void configureIteration2(MovementService movementService,
                                    LandingResolver landingResolver,
                                    QuestionService questionService) {
        requireViewThread();
        this.movementService = Objects.requireNonNull(
                movementService, "movementService is required");
        this.landingResolver = Objects.requireNonNull(
                landingResolver, "landingResolver is required");
        this.questionService = Objects.requireNonNull(
                questionService, "questionService is required");
        if (this.moveAvailability != movementService) {
            throw new IllegalArgumentException(
                    "The controller and Game must use the same MovementService");
        }
    }

    /** Receives the existing styled question panel, hosted by Main. */
    public void setQuestionView(QuestionView questionView) {
        requireViewThread();
        this.questionView = questionView;
    }

    /** Allows Main to present opponent selection in the existing UI style. */
    public void setPendingEventAction(Consumer<PendingEvent> action) {
        requireViewThread();
        this.pendingEventAction = action;
    }

    /** Connects the game-state publisher without coupling Model to Swing. */
    public void setStateChangedAction(Runnable action) {
        requireViewThread();
        this.stateChangedAction = action;
    }

    public Game getGame() {
        return game;
    }

    /** Attaches the view and its callbacks. Passing null disconnects it. */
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
        gameView.showDiceResult(game == null ? null : game.getCurrentRoll());
        refreshGameView();
        if (game != null && gameView.isShowing()) {
            gameView.startDisplayTimer(game::getElapsedSeconds);
        }
    }

    /** Constructs a new game only after configuration and repository checks. */
    public void startGame(GameSettings settings) {
        requireViewThread();
        Objects.requireNonNull(settings, "Game settings are required");
        settings.validate();

        List<Player> players = new ArrayList<>();
        int firstTokenId = 1;
        for (PlayerConfig config : settings.getPlayers()) {
            Player player = new Player(config.getName(), config.getColor(), firstTokenId);
            players.add(player);
            firstTokenId += player.getTokens().size();
        }
        Board board = boardGenerator.createBoard(settings.getDifficulty());
        if (board == null || board.getDifficulty() != settings.getDifficulty()) {
            throw new IllegalStateException("Board must match selected difficulty");
        }
        // FR-49: validate only the question levels actually used by this board.
        // StorageException propagates to GameSetupController for display.
        if (questionService != null) {
            questionService.validateRepositoryForGame(board);
        }

        Game newGame = new Game(players, board,
                settings.getDifficulty(), moveAvailability);
        if (gameView != null) {
            gameView.stopDisplayTimer();
        }
        if (landingResolver != null) {
            landingResolver.reset();
        }
        game = newGame;
        processingAction = false;
        activePendingEvent = null;
        if (questionView != null) {
            questionView.closeQuestion();
        }
        if (gameView != null) {
            gameView.showDiceResult(null);
            refreshGameView();
            gameView.showMessage("Game started. Roll the dice.");
            if (gameView.isShowing()) {
                gameView.startDisplayTimer(game::getElapsedSeconds);
            }
        }
        publishStateChange();
    }

    /** Preserves the existing normal-roll entry point. */
    public void handleDiceRoll() {
        // The existing GameView roll button also serves queued special turns.
        performRoll(game != null
                && game.getTurnManager().isSpecialTurnActive());
    }

    /** Handles a queued UltraBoost turn without changing the normal six count. */
    public void handleSpecialRoll() {
        performRoll(true);
    }

    private void performRoll(boolean special) {
        requireViewThread();
        if (game == null) {
            showMessage("Start a game before rolling the dice.");
            return;
        }
        if (processingAction) {
            return;
        }
        TurnManager manager = game.getTurnManager();
        if (!manager.canRoll() || manager.isSpecialTurnActive() != special) {
            showMessage("This dice roll is not available right now.");
            return;
        }
        processingAction = true;
        try {
            DiceRollResult result = special
                    ? dice.rollSpecial(game.getDifficulty())
                    : dice.roll(game.getDifficulty());
            TurnOutcome outcome = manager.registerRoll(game, result);
            if (gameView != null) {
                gameView.showDiceResult(result);
            }
            refreshGameView();
            showOutcome(outcome);
            publishStateChange();
        } catch (IllegalArgumentException | IllegalStateException exception) {
            refreshGameView();
            showError(exception, "Unable to process the dice roll.");
        } finally {
            processingAction = false;
        }
    }

    /** Selects an existing legal Move; never constructs a fake movement path. */
    public void handleTokenSelection(int tokenId) {
        requireViewThread();
        if (game == null) {
            showMessage("Start a game before selecting a token.");
            return;
        }
        if (processingAction) {
            return;
        }
        processingAction = true;
        try {
            Token token = game.findTokenById(tokenId);
            TurnManager manager = game.getTurnManager();
            if (!manager.canSelectToken(game, token)) {
                showMessage("This token cannot be selected now.");
                return;
            }

            // Retained only for Iteration 1 compatibility tests.
            if (movementService == null) {
                TurnOutcome outcome = manager.completeMockMove(game);
                refreshGameView();
                showOutcome(outcome);
                publishStateChange();
                return;
            }

            DiceRollResult currentRoll = game.getCurrentRoll();
            Move chosenMove = movementService.getLegalMoves(game, currentRoll)
                    .stream()
                    .filter(move -> move.getToken() == token)
                    .findFirst()
                    .orElse(null);
            if (chosenMove == null) {
                showMessage("No legal move is available for this token.");
                return;
            }

            MoveResult result = movementService.executeMove(game, chosenMove);
            manager.registerCompletedMovement(game, result);
            publishStateChange();
            if (landingResolver == null) {
                finishMovementEvents();
            } else {
                processLandingResolution(
                        landingResolver.resolveLanding(game, token));
            }
        } catch (IllegalArgumentException | IllegalStateException exception) {
            refreshGameView();
            showError(exception, "Unable to process token selection.");
        } finally {
            processingAction = false;
        }
    }

    /** Required Iteration 2 callback for question answers. */
    public void handleQuestionAnswer(int answerIndex) {
        runEventAction(PendingEventType.QUESTION,
                () -> landingResolver.submitAnswer(game, answerIndex));
    }

    /** Required Iteration 2 callback for opponent selection. */
    public void handleOpponentSelection(int playerIndex) {
        runEventAction(PendingEventType.OPPONENT_SELECTION, () -> {
            if (playerIndex < 0 || playerIndex >= game.getPlayers().size()) {
                throw new IllegalArgumentException("Invalid opponent index");
            }
            return landingResolver.submitOpponentChoice(
                    game, game.getPlayers().get(playerIndex));
        });
    }

    /** Required Iteration 2 callback for the opponent die roll. */
    public void handleOpponentRoll() {
        runEventAction(PendingEventType.OPPONENT_ROLL, () -> {
            // Opponent-roll events do not touch TurnManager's six counter.
            int roll = dice.roll(game.getDifficulty()).getRegularValue();
            return landingResolver.submitOpponentRoll(game, roll);
        });
    }

    /** Required Iteration 2 callback for selecting an opponent token. */
    public void handleOpponentTokenSelection(int tokenId) {
        runEventAction(PendingEventType.OPPONENT_TOKEN_SELECTION, () -> {
            Token token = game.findTokenById(tokenId);
            if (token == null) {
                throw new IllegalArgumentException("Unknown opponent token");
            }
            return landingResolver.submitOpponentTokenChoice(game, token);
        });
    }

    private void runEventAction(PendingEventType type,
                                java.util.function.Supplier<LandingResolution> action) {
        requireViewThread();
        if (processingAction || game == null || landingResolver == null
                || activePendingEvent == null
                || activePendingEvent.getEventType() != type
                || !landingResolver.hasPendingEvent()) {
            showMessage("There is no pending event for this action.");
            return;
        }
        processingAction = true;
        try {
            // The resolver owns event-phase and event-identity validation.
            LandingResolution resolution = action.get();
            activePendingEvent = null;
            processLandingResolution(resolution);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            refreshGameView();
            showError(exception, "Unable to process landing event.");
        } finally {
            processingAction = false;
        }
    }

    /** Presents resolver feedback, then waits for input or completes the chain. */
    private void processLandingResolution(LandingResolution resolution) {
        Objects.requireNonNull(resolution, "resolution is required");
        for (String notice : resolution.getNotices()) {
            showMessage(notice);
        }
        if (resolution.getAnswerResult() != null && questionView != null) {
            questionView.showFeedback(resolution.getAnswerResult().isCorrect());
        }
        refreshGameView();
        publishStateChange();

        if (resolution.getStatus() == LandingStatus.WAITING_FOR_INPUT) {
            game.getTurnManager().beginSpecialEvent();
            PendingEvent event = resolution.getPendingEvent();
            activePendingEvent = event;
            if (event.getEventType() == PendingEventType.QUESTION) {
                if (questionView == null) {
                    throw new IllegalStateException("QuestionView is not attached");
                }
                questionView.showQuestion(
                        event.getQuestion().getText(),
                        event.getQuestion().getOptions());
            }
            if (pendingEventAction != null) {
                pendingEventAction.accept(event);
            }
            return;
        }
        activePendingEvent = null;
        if (resolution.getStatus() == LandingStatus.CONTINUE_CHAIN) {
            // LandingResolver owns chain progression. Do not replay a landing
            // in the controller; it could trigger the same event twice.
            return;
        }
        finishMovementEvents();
    }

    /** Turn progression happens once, only after the chain is complete. */
    private void finishMovementEvents() {
        TurnManager manager = game.getTurnManager();
        if (manager.isSpecialTurnActive()) {
            manager.completeSpecialTurn(game);
        }
        TurnOutcome outcome = manager.completeSpecialEvents(game);
        refreshGameView();
        showOutcome(outcome);
        publishStateChange();
    }

    /** Existing Iteration 1 rendering and state enablement. */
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
        TurnManager manager = game.getTurnManager();
        gameView.setBoard(game.getBoard());
        gameView.setTokens(List.copyOf(tokens));
        gameView.setCurrentPlayer(manager.getCurrentPlayer());
        gameView.updateElapsedTime(game.getElapsedSeconds());
        gameView.setRollEnabled(manager.canRoll());
        gameView.setTokenSelectionEnabled(
                manager.getPhase() == TurnPhase.WAITING_FOR_SELECTION);
        gameView.refreshGame();
    }

    private void publishStateChange() {
        if (stateChangedAction != null) {
            stateChangedAction.run();
        }
    }

    private void handleViewVisibilityChange(HierarchyEvent event) {
        if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0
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
                    "Select a token to move.";
            case EXTRA_ROLL -> game.getTurnManager().isSpecialTurnActive()
                    ? "Special UltraBoost turn available. Roll the dice."
                    : "You have another roll. Roll the dice.";
            case NEXT_PLAYER ->
                    "The turn has passed to the next player.";
            case THIRD_SIX_CANCELLED ->
                    "Third consecutive six: the roll was cancelled.";
            case MOCK_MOVE_COMPLETED ->
                    "Simulated move completed. The turn has passed.";
        };
        showMessage(message);
    }

    private void showError(RuntimeException exception, String fallback) {
        String message = exception.getMessage();
        showMessage(message == null || message.isBlank() ? fallback : message);
    }

    private void showMessage(String message) {
        if (gameView != null) {
            gameView.showMessage(message);
        }
    }

    private void requireViewThread() {
        if (gameView != null || questionView != null) {
            requireEventDispatchThread();
        }
    }

    private static void requireEventDispatchThread() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Game view actions must run on the Swing EDT");
        }
    }
}
