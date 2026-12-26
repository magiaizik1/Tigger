package Controller;

import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.Optional;
import Model.BonusContracts.*;
import Model.EngineFactory;
import Model.GameEngine;
import Model.GameJournal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import Model.Board;
import Model.BoardGenerator;
import Model.Dice;
import Model.DiceRollResult;
import Model.Game;
import Model.GameHistoryRepository;
import Model.GameResult;
import Model.GameSettings;
import Model.LandingResolution;
import Model.LandingResolver;
import Model.LandingStatus;
import Model.Move;
import Model.MoveAvailability;
import Model.MoveFailureReason;
import Model.MoveValidation;
import Model.MoveResult;
import Model.MovementService;
import Model.PendingEvent;
import Model.PendingEventType;
import Model.PendingEventPhase;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.PlayerConfig;
import Model.Question;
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
 * Iteration 1 public API is retained. Iteration 2 delegates movement,
 * landing events, questions and turn decisions to their Model services.
 *
 * All interactions with Swing views must occur on the EDT.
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
    private GameHistoryRepository historyRepository;
    private UUID resultHandledGameId;
    private FinalResult finalResult;
    private SaveStatus saveStatus;

    // The legacy API remains available for Iteration 1–3 callers. A configured
    // desktop session, however, sends every action to the same engine as Web.
    private EngineFactory bonusFactory;
    private BotTurnRunner bonusBots;
    private SessionEventCoordinator bonusCoordinator;
    private Consumer<Result> bonusPresentation = result -> {};
    private Runnable bonusExitAction = () -> {};
    private volatile GameEngine bonusEngine;
    private EngineSession bonusSession;
    private Consumer<Result> bonusListener;
    private GameSnapshot bonusFrame;
    // Both watermarks belong to the installed game and are confined to the EDT.
    // A failure in an unconfirmed prefix also blocks subsequent checkpoints.
    private long savedVersion = -1;
    private long failedVersion = -1;

    private record EngineSession(GameEngine engine) implements SessionEventCoordinator.Session {
        @Override public boolean live() { return engine.live(); }
        @Override public GameJournal journal() { return engine.journal(); }
        @Override public Optional<Question> answeredQuestion(UUID id) { return engine.answeredQuestion(id); }
        @Override public Optional<GameResult> finalResult() { return engine.finalResult(); }
        @Override public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        @Override public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }

    /** Install providers once; the constructor and existing controller methods remain compatible. */
    public void configureBonus(EngineFactory factory, BotTurnRunner bots,
                               SessionEventCoordinator coordinator, Consumer<Result> presentation) {
        configureBonus(factory, bots, coordinator, presentation, () -> {});
    }

    /** The host owns narration and other presentation resources; notify it once on actual detachment. */
    public void configureBonus(EngineFactory factory, BotTurnRunner bots,
                               SessionEventCoordinator coordinator, Consumer<Result> presentation,
                               Runnable onExit) {
        requireEventDispatchThread();
        if (game != null || bonusEngine != null || bonusFactory != null)
            throw new IllegalStateException("Configure bonus services before starting a game.");
        bonusFactory = Objects.requireNonNull(factory);
        bonusBots = Objects.requireNonNull(bots);
        bonusCoordinator = Objects.requireNonNull(coordinator);
        bonusPresentation = Objects.requireNonNull(presentation);
        bonusExitAction = Objects.requireNonNull(onExit);
        coordinator.setStatusAction(update -> SwingUtilities.invokeLater(() -> onBonusSave(update)));
    }

    public boolean isBonusEnabled() { return bonusFactory != null; }
    public GameSnapshot bonusSnapshot() { return bonusFrame; }
    public Optional<Question> bonusAnsweredQuestion(UUID eventId) {
        GameEngine session = bonusEngine;
        return session == null ? Optional.empty() : session.answeredQuestion(eventId);
    }

    /** Board generation, frozen questions and profile analytics may perform I/O. */
    public GameEngine prepareBonusGame(SessionSpec spec) {
        if (bonusFactory == null) throw new IllegalStateException("Bonus services are not configured.");
        return bonusFactory.create(spec);
    }

    /** Attach only a live engine, never a replay or a discarded preparation. */
    public void installBonusGame(GameEngine engine) { installBonusGame(engine, List.of()); }

    /** Historical snapshots are used only to restore question occurrence identity, not to replay effects. */
    public void installBonusGame(GameEngine engine, List<GameSnapshot> previousFrames) {
        requireEventDispatchThread();
        Objects.requireNonNull(engine);
        List<GameSnapshot> history = List.copyOf(previousFrames);
        if (!isBonusEnabled() || !engine.live() || game != null || bonusEngine != null)
            throw new IllegalStateException("Cannot install this game session.");
        GameSnapshot initial = engine.snapshot();
        if (initial.abandoned() || initial.phase() == TurnPhase.GAME_FINISHED)
            throw new IllegalArgumentException("Completed games are replay-only.");
        if (questionController == null) throw new IllegalStateException("Attach QuestionController first.");
        bonusEngine = engine;
        bonusSession = new EngineSession(engine);
        savedVersion = -1;
        failedVersion = -1;
        bonusListener = result -> {
            Runnable present = () -> { if (bonusEngine == engine) presentBonus(result); };
            if (SwingUtilities.isEventDispatchThread()) present.run();
            else SwingUtilities.invokeLater(present);
        };
        try {
            questionController.reset();
            questionController.setDispatch(command -> dispatchBonus(engine, command));
            // A paused restored question may already be awaiting acknowledgement. Give
            // QuestionController the actual prior occurrence from verified replay frames.
            PendingDto pending = initial.pending();
            if (pending != null && pending.requiresAck() && pending.type() == PendingEventType.QUESTION) {
                history.stream().filter(old -> old.gameId().equals(initial.gameId()) && old.version() < initial.version()
                        && old.pending() != null && !old.pending().requiresAck()
                        && old.pending().eventId().equals(pending.eventId()) && old.pending().actor() == pending.actor())
                        .reduce((first, last) -> last).ifPresent(questionController::presentSnapshot);
            }
            engine.addListener(bonusListener);
            bonusCoordinator.attach(bonusSession);
            // A new or restored session has a durable checkpoint even before its first click.
            Result checkpoint = new Result(true, null, "", initial, List.of());
            if (gameView != null) {
                gameView.resetResultDisplay();
                gameView.setLocalInputEnabled(true);
            }
            presentBonus(checkpoint);
            bonusCoordinator.onAccepted(bonusSession, checkpoint);
            if (gameView != null) gameView.startDisplayTimer(() -> engine.snapshot().elapsedMillis() / 1000);
            bonusBots.start(engine);
        } catch (RuntimeException failure) {
            detachBonus();
            throw failure;
        }
    }

    private void presentBonus(Result result) {
        GameSnapshot state = result.snapshot();
        if (bonusEngine == null || state == null || !state.gameId().equals(bonusEngine.snapshot().gameId())
                || bonusFrame != null && state.version() <= bonusFrame.version()) return;
        bonusFrame = state;
        GameEngine expected = bonusEngine;
        if (gameView != null) {
            gameView.renderSnapshot(state, result.events());
            gameView.setRollAction(() -> sendBonus(expected, state, state.allowedCommands().contains(CommandType.SPECIAL_ROLL)
                    ? CommandType.SPECIAL_ROLL : CommandType.ROLL, null, null));
            gameView.setTokenSelectionAction(id -> sendBonus(expected, state,
                    state.allowedCommands().contains(CommandType.SELECT_OPPONENT_TOKEN)
                            ? CommandType.SELECT_OPPONENT_TOKEN : CommandType.SELECT_TOKEN, id, null));
            gameView.setPauseAction(() -> sendBonus(expected, state, CommandType.PAUSE, null, null));
            gameView.setResumeAction(() -> sendBonus(expected, state, CommandType.RESUME, null, null));
            gameView.setSaveAction(() -> { if (bonusEngine == expected) requestBonusSave(); });
            publishBonusSaveState();
        }
        questionController.presentSnapshot(state);
        bonusPresentation.accept(result);
    }

    private static boolean systemCommand(CommandType type) {
        return type == CommandType.PAUSE || type == CommandType.RESUME || type == CommandType.ABANDON;
    }

    private static PlayerColor actingPlayer(GameSnapshot state) {
        return state.pending() == null ? state.activePlayer() : state.pending().actor();
    }

    private void sendBonus(GameEngine expected, GameSnapshot state, CommandType type, Integer value, PlayerColor target) {
        requireEventDispatchThread();
        if (bonusEngine != expected || bonusFrame != state) return; // stale UI or old session
        try {
            Result result = dispatchBonus(expected, new Command(UUID.randomUUID(), state.version(),
                    systemCommand(type) ? null : actingPlayer(state), type, value, target));
            if (!result.accepted()) showMessage(result.message());
        } catch (RuntimeException failure) {
            showError(failure, "Unable to process the game action.");
        }
    }

    /** Human callbacks cannot impersonate a bot; the engine still validates phase, version and choice. */
    private Result dispatchBonus(GameEngine expected, Command command) {
        requireEventDispatchThread();
        GameSnapshot current = expected.snapshot();
        if (bonusEngine != expected || bonusFrame == null || command.expectedVersion() != bonusFrame.version())
            return new Result(false, "STALE_VERSION", "The game has changed.", current, List.of());
        if (!systemCommand(command.type()) && current.players().stream().noneMatch(p ->
                p.color() == command.actor() && p.kind() == PlayerKind.HUMAN))
            return new Result(false, "WRONG_ACTOR", "Wait for the computer player.", current, List.of());
        return expected.dispatch(command);
    }

    private void onBonusSave(SessionEventCoordinator.Update update) {
        requireEventDispatchThread();
        if (bonusFrame == null || !bonusFrame.gameId().equals(update.gameId())) return;
        long version = update.version();
        // A notification cannot certify an unseen turn or invalidate a version
        // whose effects have already been durably confirmed. The live engine's
        // presentation listener is registered before the persistence listener.
        if (version < 0 || version > bonusFrame.version() || version <= savedVersion) return;

        switch (update.status()) {
            case SAVED -> {
                savedVersion = version;
                if (failedVersion <= savedVersion) failedVersion = -1;
            }
            case FAILED -> {
                // Only the head of the ordered queue can fail. Retain an
                // earlier unresolved failure even if a later message arrives.
                failedVersion = failedVersion < 0 ? version : Math.min(failedVersion, version);
            }
            case PENDING -> {
                // An actual retry of the failed checkpoint clears its error,
                // but never certifies the newer, currently presented version.
                if (failedVersion == version) failedVersion = -1;
            }
        }
        publishBonusSaveState();
    }

    private boolean currentBonusSaveConfirmed() {
        return bonusFrame != null && savedVersion == bonusFrame.version() && failedVersion < 0;
    }

    private void publishBonusSaveState() {
        if (gameView == null || bonusFrame == null) return;
        UUID id = bonusFrame.gameId();
        long version = bonusFrame.version();
        if (currentBonusSaveConfirmed()) gameView.showSaveSuccess(id, version);
        else if (failedVersion >= 0) {
            gameView.showSaveError(id, version, failedVersion == version
                    ? "Please retry saving." : "An earlier checkpoint needs retry.");
        } else gameView.showSavePending(id, version);
    }

    /** Navigation can authorize replay only for the confirmed terminal version of this live session. */
    public boolean isBonusReplayAvailable() {
        requireEventDispatchThread();
        return currentBonusSaveConfirmed()
                && (bonusFrame.abandoned() || bonusFrame.phase() == TurnPhase.GAME_FINISHED);
    }

    /** Autosaves are serialized by the coordinator. Manual save retries the same version, not a second writer. */
    public void requestBonusSave() {
        requireEventDispatchThread();
        if (bonusFrame == null) return;
        if (currentBonusSaveConfirmed()) {
            publishBonusSaveState();
        } else {
            if (gameView != null) gameView.showSavePending(bonusFrame.gameId(), bonusFrame.version());
            bonusCoordinator.retryPending(bonusFrame.gameId());
        }
    }

    /** Leaving an unfinished desktop session means pause and save, not abandon. */
    private boolean tryLeaveBonus() {
        GameSnapshot state = bonusFrame;
        if (state == null) return true;
        if (state.phase() != TurnPhase.GAME_FINISHED && !state.abandoned() && !state.paused()) {
            sendBonus(bonusEngine, state, CommandType.PAUSE, null, null);
            showMessage("Game paused. Wait for the checkpoint to save, then return to the menu.");
            return false;
        }
        if (!currentBonusSaveConfirmed()) {
            requestBonusSave();
            showMessage("Please wait while the game is saved.");
            return false;
        }
        detachBonus();
        return true;
    }

    private void detachBonus() {
        GameEngine previous = bonusEngine;
        if (previous == null) return;
        bonusEngine = null; // invalidate queued callbacks before disconnecting providers
        bonusBots.stop();
        if (bonusListener != null) previous.removeListener(bonusListener);
        if (bonusSession != null) bonusCoordinator.detach(bonusSession);
        bonusSession = null;
        bonusListener = null;
        bonusFrame = null;
        savedVersion = -1;
        failedVersion = -1;
        try {
            if (questionController != null) { questionController.reset(); questionController.setDispatch(null); }
            if (gameView != null) {
                gameView.endGameDisplay();
                gameView.resetResultDisplay();
                gameView.setRollAction(null);
                gameView.setTokenSelectionAction(null);
                gameView.setPauseAction(null);
                gameView.setResumeAction(null);
                gameView.setSaveAction(null);
            }
        } finally {
            try {
                bonusExitAction.run();
            } catch (RuntimeException failure) {
                // Do not strand a successfully detached session if a host
                // presentation resource fails to stop.
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                        "Bonus session presentation cleanup failed.", failure);
            }
        }
    }

    private record FinalResult(GameResult history, List<PlayerColor> rankedColors) { }

    private enum SaveStatus {
        SAVING, SAVED, FAILED
    }

    /** Prepared input that can be passed from a background worker to the EDT. */
    public record PreparedGame(GameSettings settings, Board board, List<Question> questions) {
        public PreparedGame {
            Objects.requireNonNull(settings, "settings is required");
            Objects.requireNonNull(board, "board is required");
            questions = List.copyOf(questions);
        }
    }

    /** Sets the history storage shared with the main-menu history controller. */
    public void setGameHistoryRepository(GameHistoryRepository repository) {
        requireViewThread();
        historyRepository = Objects.requireNonNull(repository, "repository is required");
    }
    private PendingEvent activePendingEvent;
    private QuestionController questionController;
    private boolean eventChainActive;
    private LandingResolution lastProducedResolution;
    private LandingResolution lastPublishedResolution;
    private LandingResolution lastNotifiedResolution;
    private LandingResolution lastAcknowledgedResolution;

    // The selection callback is bound to the game, roll and event that enabled it.
    private Game boundSelectionGame;
    private DiceRollResult boundSelectionRoll;
    private PendingEvent boundSelectionEvent;

    /** The event UI owns feedback and schedules chain continuation. */
    public void setQuestionController(QuestionController controller) {
        requireViewThread();
        if (game != null) {
            throw new IllegalStateException("Attach event controller before starting a game");
        }
        this.questionController = Objects.requireNonNull(controller);
    }

    /**
     * Publish a resolver result before feedback or notices are acknowledged.
     * A result is marked as published only after BOTH the publisher and the
     * controller's view refresh succeed. A failed display update is therefore
     * retryable without rerunning any model operation.
     */
    public void handleResolutionProduced(LandingResolution resolution) {
        requireViewThread();
        if (!isCurrentResolution(resolution)) {
            return;
        }
        lastProducedResolution = resolution;
        activePendingEvent = resolution.getPendingEvent();
        if (resolution == lastPublishedResolution) {
            return;
        }
        // Failure propagates to QuestionController, which presents a safe,
        // display-only retry. No movement or chain continuation is repeated.
        if (lastNotifiedResolution != resolution) {
            if (stateChangedAction != null) {
                stateChangedAction.run();
            }
            lastNotifiedResolution = resolution;
        }
        refreshGameView();
        lastPublishedResolution = resolution;
    }

    /** Invoked once the event view has acknowledged a terminal result. */
    public void handleLandingResolution(LandingResolution resolution) {
        requireViewThread();
        if (!isCurrentResolution(resolution)
                || resolution == lastAcknowledgedResolution) {
            return;
        }
        handleResolutionProduced(resolution);
        lastAcknowledgedResolution = resolution;
        if (resolution.getStatus() == LandingStatus.NO_EVENT
                || resolution.getStatus() == LandingStatus.CHAIN_COMPLETED) {
            finishMovementEvents();
        } else {
            refreshGameView();
        }
    }

    /** Called by QuestionController for an already registered special move. */
    public void handleSpecialSelection(PendingEvent expectedEvent) {
        requireViewThread();
        if (isCurrentEvent(expectedEvent, PendingEventType.SPECIAL_TURN)
                && lastProducedResolution != null
                && lastProducedResolution.getPendingEvent() == expectedEvent) {
            lastAcknowledgedResolution = lastProducedResolution;
            refreshGameView();
        }
    }

    /** Discards this game's controller state when the event UI aborts it. */
    public void abandonGame() {
        tryAbandonGame();
    }

    /** Returns whether the caller may leave the current game screen. */
    public boolean tryAbandonGame() {
        requireViewThread();
        if (bonusEngine != null) return tryLeaveBonus();
        if (!canDiscardCurrentGame()) {
            return false;
        }
        if (gameView != null) {
            gameView.stopDisplayTimer();
        }
        resetLandingState();
        if (questionService != null) {
            questionService.clearGameQuestions();
        }
        game = null;
        clearResultState();
        processingAction = false;
        bindNormalRollAction();
        publishStateChange();
        return true;
    }

    private boolean canDiscardCurrentGame() {
        if (game == null || !game.isFinished()) {
            return true;
        }
        if (!game.getGameId().equals(resultHandledGameId)) {
            // An exit request can arrive before terminal feedback is acknowledged.
            handleGameFinished();
            return false;
        }
        if (saveStatus == SaveStatus.SAVING) {
            showMessage("Please wait while the game result is saved.");
            return false;
        }
        return true;
    }

    private boolean isCurrentResolution(LandingResolution resolution) {
        return resolution != null && game != null && eventChainActive
                && landingResolver != null
                && landingResolver.isCurrentResolution(game, resolution);
    }

    /** Public API retained; special rolls are available after a completed chain. */
    public void handleSpecialRoll(PendingEvent expectedEvent) {
        requireViewThread();
        if (expectedEvent != null
                && !isCurrentEvent(expectedEvent, PendingEventType.SPECIAL_TURN)) {
            return;
        }
        handleSpecialRoll();
    }

    public void handleSpecialRoll(Game expectedGame, PendingEvent expectedEvent) {
        requireViewThread();
        if (expectedGame != game) {
            return;
        }
        handleSpecialRoll(expectedEvent);
    }

    public void handleEventError(RuntimeException failure) {
        requireViewThread();
        refreshGameView();
        showError(failure, "Unable to process landing event.");
    }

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
        if (game != null) {
            throw new IllegalStateException("Configure services before starting a game");
        }
        Objects.requireNonNull(movementService, "movementService is required");
        Objects.requireNonNull(landingResolver, "landingResolver is required");
        Objects.requireNonNull(questionService, "questionService is required");
        if (this.moveAvailability != movementService) {
            throw new IllegalArgumentException(
                    "The controller and Game must use the same MovementService");
        }
        this.movementService = movementService;
        this.landingResolver = landingResolver;
        this.questionService = questionService;
    }

    /** Legacy view attachment; Iteration 2 event presentation belongs to QuestionController. */
    public void setQuestionView(QuestionView questionView) {
        requireViewThread();
        this.questionView = questionView;
    }

    /** Optional notification of an acknowledged pending event, not a second event handler. */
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
        boundSelectionGame = null;
        boundSelectionRoll = null;
        boundSelectionEvent = null;
        if (gameView == null) {
            return;
        }
        bindNormalRollAction();
        gameView.addHierarchyListener(visibilityListener);
        gameView.showDiceResult(game == null ? null : game.getCurrentRoll());
        refreshGameView();
        if (finalResult != null) {
            renderFinalResult();
        } else if (game != null && !game.isFinished() && gameView.isShowing()) {
            gameView.startDisplayTimer(game::getElapsedSeconds);
        }
    }

    private void bindNormalRollAction() {
        if (gameView == null) {
            return;
        }
        Game expectedGame = game;
        GameView expectedView = gameView;
        gameView.setRollAction(() -> {
            if (game == expectedGame && gameView == expectedView) {
                handleDiceRoll();
            }
        });
    }

    private void bindSelectionAction() {
        if (gameView == null || game == null) {
            return;
        }
        Game expectedGame = game;
        GameView expectedView = gameView;
        DiceRollResult expectedRoll = game.getCurrentRoll();
        PendingEvent expectedEvent = activePendingEvent;
        if (boundSelectionGame == expectedGame && boundSelectionRoll == expectedRoll
                && boundSelectionEvent == expectedEvent) {
            return;
        }
        boundSelectionGame = expectedGame;
        boundSelectionRoll = expectedRoll;
        boundSelectionEvent = expectedEvent;
        gameView.setTokenSelectionAction(tokenId -> {
            if (game != expectedGame || gameView != expectedView
                    || expectedRoll == null || game.getCurrentRoll() != expectedRoll
                    || activePendingEvent != expectedEvent) {
                return;
            }
            expectedView.getBoardView().setSelectedToken(null);
            handleTokenSelection(tokenId);
        });
    }

    /** Prepares the board and validates its question bank without changing the active game. */
    public PreparedGame prepareGame(GameSettings settings) {
        Objects.requireNonNull(settings, "Game settings are required");
        settings.validate();
        Board board = boardGenerator.createBoard(settings.getDifficulty());
        if (board == null || board.getDifficulty() != settings.getDifficulty()) {
            throw new IllegalStateException("Board must match selected difficulty");
        }

        List<Question> questions = questionService == null
                ? List.of() : questionService.loadValidatedQuestionsForGame(board);
        return new PreparedGame(settings, board, questions);
    }

    /** Preserves the synchronous entry point for standalone callers and tests. */
    public void startGame(GameSettings settings) {
        requireViewThread();
        commitPreparedGame(prepareGame(settings));
    }

    /** Installs prepared input and starts the clock when the game becomes active. */
    public void commitPreparedGame(PreparedGame prepared) {
        requireViewThread();
        Objects.requireNonNull(prepared, "Prepared game is required");
        GameSettings settings = prepared.settings();
        settings.validate();
        if (prepared.board().getDifficulty() != settings.getDifficulty()) {
            throw new IllegalArgumentException("Board must match selected difficulty");
        }
        if (movementService != null && questionController == null) {
            throw new IllegalStateException("Attach QuestionController before starting Iteration 2");
        }

        if (!canDiscardCurrentGame()) {
            throw new IllegalStateException("Wait for the previous game result to finish saving.");
        }

        List<Player> players = new ArrayList<>();
        int firstTokenId = 1;
        for (PlayerConfig config : settings.getPlayers()) {
            Player player = new Player(config.getName(), config.getColor(), firstTokenId);
            players.add(player);
            firstTokenId += player.getTokens().size();
        }
        resetLandingState();
        if (questionService != null) {
            questionService.setGameQuestions(prepared.questions());
        }
        game = new Game(players, prepared.board(), settings.getDifficulty(), moveAvailability);
        clearResultState();
        processingAction = false;
        if (questionView != null) {
            questionView.closeQuestion();
        }
        if (gameView != null) {
            gameView.stopDisplayTimer();
            gameView.resetResultDisplay();
            bindNormalRollAction();
            gameView.showDiceResult(null);
            refreshGameView();
            gameView.showMessage("Game started. Roll the dice.");
            if (gameView.isShowing()) {
                gameView.startDisplayTimer(game::getElapsedSeconds);
            }
        }
        publishStateChange();
    }

    private void resetLandingState() {
        if (questionController != null) {
            questionController.reset();
        } else if (landingResolver != null) {
            landingResolver.reset();
        }
        eventChainActive = false;
        activePendingEvent = null;
        lastProducedResolution = null;
        lastPublishedResolution = null;
        lastNotifiedResolution = null;
        lastAcknowledgedResolution = null;
        boundSelectionGame = null;
        boundSelectionRoll = null;
        boundSelectionEvent = null;
    }

    private void clearResultState() {
        resultHandledGameId = null;
        finalResult = null;
        saveStatus = null;
    }

    /** Preserves the existing normal-roll entry point. */
    public void handleDiceRoll() {
        requireViewThread();
        if (bonusFrame != null) { sendBonus(bonusEngine, bonusFrame, bonusFrame.allowedCommands().contains(CommandType.SPECIAL_ROLL) ? CommandType.SPECIAL_ROLL : CommandType.ROLL, null, null); return; }
        if (game == null || eventChainActive) {
            return;
        }
        performRoll(game.getTurnManager().isSpecialTurnActive());
    }

    /** Handles a queued UltraBoost turn without changing the normal six count. */
    public void handleSpecialRoll() {
        requireViewThread();
        if (bonusFrame != null) { sendBonus(bonusEngine, bonusFrame, CommandType.SPECIAL_ROLL, null, null); return; }
        if (game != null && !eventChainActive
                && game.getTurnManager().isSpecialTurnActive()) {
            performRoll(true);
        }
    }

    private void performRoll(boolean special) {
        requireViewThread();
        if (game == null) {
            showMessage("Start a game before rolling the dice.");
            return;
        }
        if (processingAction || game.isFinished()) {
            return;
        }
        TurnManager manager = game.getTurnManager();
        if (eventChainActive || manager.isSpecialTurnActive() != special
                || !manager.canRoll()) {
            showMessage("This dice roll is not available right now.");
            return;
        }
        processingAction = true;
        try {
            DiceRollResult result = special
                    ? dice.rollSpecial(game.getDifficulty())
                    : dice.roll(game.getDifficulty());
            TurnOutcome outcome = manager.registerRoll(game, result);
            if (special && outcome == TurnOutcome.WAIT_FOR_SELECTION) {
                // Finish MODEL handoff before any view operation can throw.
                // A failed refresh must not strand an unpresented special event.
                eventChainActive = true;
                lastProducedResolution = null;
                lastPublishedResolution = null;
                lastNotifiedResolution = null;
                lastAcknowledgedResolution = null;
                activePendingEvent = null;
                LandingResolution pending =
                        landingResolver.beginSpecialTurnSelection(game);
                processLandingResolution(pending);
                // QuestionController has already installed the event/recovery UI.
                // Dice presentation is best-effort and cannot interrupt handoff.
                displayRollAfterHandoff(result);
            } else if (special && outcome == TurnOutcome.WAIT_FOR_EVENT) {
                // No movement occurred and no landing chain was opened.
                manager.completeSpecialTurn(game);
                TurnOutcome next = manager.completeSpecialEvents(game);
                displayCompletedRoll(result, next);
            } else {
                displayCompletedRoll(result, outcome);
            }
        } catch (IllegalArgumentException | IllegalStateException exception) {
            reportDisplayFailure(exception);
        } finally {
            processingAction = false;
        }
    }

    /**
     * After the pending event has been handed to QuestionController, a failed
     * dice label refresh cannot undo or block the event handoff.
     */
    private void displayRollAfterHandoff(DiceRollResult roll) {
        if (gameView == null) {
            return;
        }
        try {
            gameView.showDiceResult(roll);
        } catch (RuntimeException displayFailure) {
            // The event controller already owns the pending event or its
            // recovery screen; do not propagate a display-only exception.
            reportDisplayFailure(displayFailure);
        }
    }

    /**
     * Used only after a roll reached a stable TurnManager phase without a
     * pending landing-event handoff. A view failure cannot repeat the roll.
     */
    private void displayCompletedRoll(DiceRollResult roll, TurnOutcome outcome) {
        if (gameView != null) {
            try {
                gameView.showDiceResult(roll);
            } catch (RuntimeException displayFailure) {
                reportDisplayFailure(displayFailure);
            }
        }
        try {
            showOutcome(outcome);
        } catch (RuntimeException displayFailure) {
            reportDisplayFailure(displayFailure);
        }
        try {
            publishStateChange();
        } catch (RuntimeException displayFailure) {
            reportDisplayFailure(displayFailure);
        }
    }

    private void reportDisplayFailure(RuntimeException failure) {
        // A failed observer must not turn a completed model operation into a
        // retryable dice roll or movement. Report without invoking another
        // potentially failing observer refresh.
        try {
            showError(failure, "Unable to refresh game display.");
        } catch (RuntimeException ignored) {
            // Best effort only; the original model transition is already done.
        }
    }

    /** Selects an existing legal Move; never constructs a fake movement path. */
    public void handleTokenSelection(int tokenId) {
        requireViewThread();
        if (bonusFrame != null) { sendBonus(bonusEngine, bonusFrame, bonusFrame.allowedCommands().contains(CommandType.SELECT_OPPONENT_TOKEN) ? CommandType.SELECT_OPPONENT_TOKEN : CommandType.SELECT_TOKEN, tokenId, null); return; }
        if (game == null) {
            showMessage("Start a game before selecting a token.");
            return;
        }
        if (processingAction || game.isFinished()) {
            return;
        }
        processingAction = true;
        try {
            Token token = game.findTokenById(tokenId);
            TurnManager manager = game.getTurnManager();
            if (eventChainActive && (!manager.isSpecialTurnActive()
                    || !isCurrentEvent(activePendingEvent, PendingEventType.SPECIAL_TURN)
                    || !isPendingInputAcknowledged())) {
                return;
            }
            if (token == null) {
                showMessage("Unknown token. Select a token from this game.");
                return;
            }

            // Retained only for Iteration 1 compatibility tests.
            if (movementService == null) {
                if (!manager.canSelectToken(game, token)) {
                    showMessage("This token cannot be selected now.");
                    return;
                }
                TurnOutcome outcome = manager.completeMockMove(game);
                refreshGameView();
                showOutcome(outcome);
                publishStateChange();
                return;
            }

            MoveValidation selection = movementService.validateTokenSelection(game, token);
            if (!selection.isValid()) {
                showMessage(tokenSelectionFailureMessage(selection.getFailureReason()));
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

            if (manager.isSpecialTurnActive()) {
                if (!isCurrentEvent(activePendingEvent, PendingEventType.SPECIAL_TURN)
                        || !isPendingInputAcknowledged()) {
                    return;
                }
                LandingResolution resolution = landingResolver.resolveSpecialTurnMove(
                        game, activePendingEvent, chosenMove);
                processLandingResolution(resolution);
            } else {
                MoveResult result = movementService.executeMove(game, chosenMove);
                manager.registerCompletedMovement(game, result);
                eventChainActive = true;
                activePendingEvent = null;
                lastProducedResolution = null;
                lastPublishedResolution = null;
                lastNotifiedResolution = null;
                lastAcknowledgedResolution = null;
                // The model transition must reach the resolver before any
                // display operation. QuestionController publishes the resulting
                // resolution and handles display-only failures safely.
                LandingResolution resolution = landingResolver.resolveMovement(game, result);
                processLandingResolution(resolution);
            }
        } catch (IllegalArgumentException | IllegalStateException exception) {
            reportDisplayFailure(exception);
        } finally {
            processingAction = false;
        }
    }

    /** Maps model validation results to user-facing messages without applying game rules. */
    private static String tokenSelectionFailureMessage(MoveFailureReason reason) {
        return switch (reason) {
            case WRONG_PLAYER -> "Select a token belonging to the current player.";
            case WRONG_PHASE -> "Token selection is not available now.";
            case TOKEN_FINISHED -> "This token has already finished.";
            case SIX_REQUIRED -> "A regular six is required to leave the castle.";
            case BLOCKED -> "This move is blocked by an opponent's Double Block.";
            case EXCEEDS_FINISH -> "An exact roll is required to reach the finish.";
            case NO_LEGAL_MOVE -> "This dice result does not allow this token to move.";
            case INVALID_PATH -> "The requested movement is invalid.";
        };
    }

    /** Synchronous public entry points retained from the agreed contract.
     * UI callbacks must bind the originating game and event, not invoke these
     * convenience methods at a later time. QuestionController's own callbacks
     * use the same event-bound resolver overloads.
     */
    public void handleQuestionAnswer(int answerIndex) {
        if (bonusFrame != null) { sendBonus(bonusEngine, bonusFrame, CommandType.ANSWER, answerIndex, null); return; }
        handleQuestionAnswer(game, activePendingEvent, answerIndex);
    }

    public void handleQuestionAnswer(Game expectedGame, PendingEvent expectedEvent,
                                     int answerIndex) {
        runEventAction(expectedGame, expectedEvent, PendingEventType.QUESTION,
                () -> landingResolver.submitAnswer(expectedGame, expectedEvent, answerIndex));
    }

    public void handleOpponentSelection(int playerIndex) {
        if (bonusFrame != null) {
            if (playerIndex >= 0 && playerIndex < bonusFrame.players().size())
                sendBonus(bonusEngine, bonusFrame, CommandType.SELECT_OPPONENT, null, bonusFrame.players().get(playerIndex).color());
            return;
        }
        handleOpponentSelection(game, activePendingEvent, playerIndex);
    }

    public void handleOpponentSelection(Game expectedGame, PendingEvent expectedEvent,
                                        int playerIndex) {
        runEventAction(expectedGame, expectedEvent, PendingEventType.OPPONENT_SELECTION, () -> {
            if (playerIndex < 0 || playerIndex >= expectedGame.getPlayers().size()) {
                throw new IllegalArgumentException("Invalid opponent index");
            }
            return landingResolver.submitOpponentChoice(expectedGame, expectedEvent,
                    expectedGame.getPlayers().get(playerIndex));
        });
    }

    public void handleOpponentRoll() {
        if (bonusFrame != null) { sendBonus(bonusEngine, bonusFrame, CommandType.OPPONENT_ROLL, null, null); return; }
        handleOpponentRoll(game, activePendingEvent);
    }

    public void handleOpponentRoll(Game expectedGame, PendingEvent expectedEvent) {
        runEventAction(expectedGame, expectedEvent, PendingEventType.OPPONENT_ROLL, () -> {
            // EASY is the existing regular-die-only procedure. No turn registration.
            int roll = dice.roll(Difficulty.EASY).getRegularValue();
            return landingResolver.submitOpponentRoll(expectedGame, expectedEvent, roll);
        });
    }

    public void handleOpponentTokenSelection(int tokenId) {
        if (bonusFrame != null) { sendBonus(bonusEngine, bonusFrame, CommandType.SELECT_OPPONENT_TOKEN, tokenId, null); return; }
        handleOpponentTokenSelection(game, activePendingEvent, tokenId);
    }

    public void handleOpponentTokenSelection(Game expectedGame, PendingEvent expectedEvent,
                                             int tokenId) {
        runEventAction(expectedGame, expectedEvent, PendingEventType.OPPONENT_TOKEN_SELECTION, () -> {
            Token token = expectedGame.findTokenById(tokenId);
            if (token == null) {
                throw new IllegalArgumentException("Unknown opponent token");
            }
            return landingResolver.submitOpponentTokenChoice(expectedGame, expectedEvent, token);
        });
    }

    private boolean isCurrentEvent(PendingEvent event, PendingEventType type) {
        return game != null && !game.isFinished() && eventChainActive && landingResolver != null
                && event != null && event == activePendingEvent
                && landingResolver.getPendingEvent().orElse(null) == event
                && event.getEventType() == type
                && event.getActingPlayer() == game.getCurrentPlayer()
                && event.getPhase() == PendingEventPhase.WAITING_FOR_INPUT;
    }

    private boolean isPendingInputAcknowledged() {
        return lastProducedResolution != null
                && lastProducedResolution == lastAcknowledgedResolution
                && lastProducedResolution.getStatus() == LandingStatus.WAITING_FOR_INPUT
                && lastProducedResolution.getPendingEvent() == activePendingEvent;
    }

    private void runEventAction(Game expectedGame, PendingEvent expectedEvent,
                                PendingEventType type,
                                java.util.function.Supplier<LandingResolution> action) {
        requireViewThread();
        if (game != null && game.isFinished()) {
            return;
        }
        if (processingAction || expectedGame != game
                || !isCurrentEvent(expectedEvent, type)) {
            showMessage("There is no pending event for this action.");
            return;
        }
        processingAction = true;
        try {
            processLandingResolution(action.get());
        } catch (RuntimeException exception) {
            handleEventError(exception);
        } finally {
            processingAction = false;
        }
    }

    /** Only QuestionController presents events and schedules CONTINUE_CHAIN. */
    private void processLandingResolution(LandingResolution resolution) {
        Objects.requireNonNull(resolution, "resolution is required");
        if (!isCurrentResolution(resolution)) {
            throw new IllegalStateException("The landing resolution is no longer current");
        }
        // The event UI publishes via onStateChanged before rendering. It also
        // owns the display-only recovery path if publishing fails.
        questionController.present(game, resolution);
    }

    /** Only TurnManager determines the next player or remaining normal roll. */
    private void finishMovementEvents() {
        if (!eventChainActive) {
            return;
        }
        TurnManager manager = game.getTurnManager();
        // The resolver must consume SPECIAL_TURN and complete its movement
        // before a terminal resolution is returned. Do not clear the roll a
        // second time or advance the turn while an event is still in progress.
        if (manager.isSpecialTurnActive()
                || (landingResolver != null && landingResolver.hasPendingEvent())) {
            throw new IllegalStateException("Landing chain ended before its special event was completed");
        }
        TurnOutcome outcome = manager.isGameFinished()
                ? TurnOutcome.GAME_FINISHED
                : manager.completeSpecialEvents(game);
        eventChainActive = false;
        activePendingEvent = null;
        if (outcome == TurnOutcome.GAME_FINISHED) {
            handleGameFinished();
            return;
        }
        // The turn is already complete; display errors must not repeat it.
        try {
            showOutcome(outcome);
        } catch (RuntimeException displayFailure) {
            reportDisplayFailure(displayFailure);
        }
        try {
            publishStateChange();
        } catch (RuntimeException displayFailure) {
            reportDisplayFailure(displayFailure);
        }
    }

    /** Takes one result snapshot and starts at most one save for this game. */
    private void handleGameFinished() {
        UUID gameId = game.getGameId();
        if (gameId.equals(resultHandledGameId)) {
            return;
        }

        FinalResult result = buildFinalResult();
        GameHistoryRepository repository = historyRepository;
        finalResult = result;
        resultHandledGameId = gameId;
        saveStatus = repository == null ? SaveStatus.FAILED : SaveStatus.SAVING;

        try {
            resetLandingState();
            publishStateChange();
        } catch (RuntimeException displayFailure) {
            reportDisplayFailure(displayFailure);
        }
        try {
            if (gameId.equals(resultHandledGameId)) {
                renderFinalResult();
            }
        } catch (RuntimeException displayFailure) {
            reportDisplayFailure(displayFailure);
        } finally {
            if (repository != null) {
                saveGameResult(repository, result.history());
            }
        }
    }

    private FinalResult buildFinalResult() {
        List<Player> ranking = game.getFinalRanking();
        List<String> rankedNames = ranking.stream()
                .map(Player::getName)
                .toList();
        List<PlayerColor> rankedColors = ranking.stream()
                .map(Player::getColor)
                .toList();
        GameResult history = new GameResult(game.getGameId(), game.getDifficulty(),
                game.getStartTime(), rankedNames, game.getDuration());
        return new FinalResult(history, rankedColors);
    }

    private void renderFinalResult() {
        if (gameView != null) {
            gameView.showGameResult(finalResult.history(), finalResult.rankedColors());
            renderSaveStatus();
        }
    }

    private void renderSaveStatus() {
        if (gameView == null) {
            return;
        }
        switch (saveStatus) {
            case SAVING -> gameView.showSavePending();
            case SAVED -> gameView.showSaveSuccess();
            case FAILED -> gameView.showSaveError("The game result could not be saved.");
        }
    }

    private void saveGameResult(GameHistoryRepository repository, GameResult result) {
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                repository.append(result);
                return null;
            }

            @Override
            protected void done() {
                if (!result.getGameId().equals(resultHandledGameId)) {
                    return;
                }

                try {
                    get();
                    saveStatus = SaveStatus.SAVED;
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    saveStatus = SaveStatus.FAILED;
                } catch (ExecutionException | CancellationException failure) {
                    saveStatus = SaveStatus.FAILED;
                }

                try {
                    renderSaveStatus();
                } catch (RuntimeException displayFailure) {
                    reportDisplayFailure(displayFailure);
                }
            }
        }.execute();
    }

    /** Existing Iteration 1 rendering and state enablement. */
    public void refreshGameView() {
        requireViewThread();
        if (bonusFrame != null) return; // render only authoritative versioned results
        if (gameView == null) {
            return;
        }
        if (game == null) {
            gameView.setRollEnabled(false);
            gameView.setTokenSelectionEnabled(false);
            return;
        }
        TurnManager manager = game.getTurnManager();
        if (stateChangedAction == null) {
            // Iteration 1 / standalone controller compatibility.
            List<Token> tokens = new ArrayList<>();
            for (Player player : game.getPlayers()) {
                tokens.addAll(player.getTokens());
            }
            gameView.setBoard(game.getBoard());
            gameView.setTokens(List.copyOf(tokens));
            gameView.setCurrentPlayer(manager.getCurrentPlayer());
            gameView.updateElapsedTime(game.getElapsedSeconds());
            gameView.refreshGame();
        }
        if (game.isFinished()) {
            gameView.endGameDisplay();
            gameView.setCurrentPlayer(null);
            gameView.updateElapsedTime(game.getElapsedSeconds());
            return;
        }
        bindSelectionAction();
        // Apply the controller's additional UI gate after observer refresh.
        gameView.setRollEnabled(!eventChainActive && manager.canRoll());
        boolean canSelect =
                manager.getPhase() == TurnPhase.WAITING_FOR_SELECTION
                && (!eventChainActive || (manager.isSpecialTurnActive()
                    && isCurrentEvent(activePendingEvent, PendingEventType.SPECIAL_TURN)
                    && isPendingInputAcknowledged()));
        gameView.setTokenSelectionEnabled(canSelect);
        if (canSelect && movementService != null) {
            List<Token> eligibleTokens = movementService.getLegalMoves(game, game.getCurrentRoll())
                    .stream().map(Move::getToken).toList();
            gameView.setEligibleTokens(eligibleTokens);
        }
    }

    private void publishStateChange() {
        if (stateChangedAction != null) {
            stateChangedAction.run();
        }
        refreshGameView();
    }

    private void handleViewVisibilityChange(HierarchyEvent event) {
        if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0
                || event.getSource() != gameView) {
            return;
        }
        if (bonusEngine != null) {
            GameEngine expected = bonusEngine;
            if (gameView.isShowing()) gameView.startDisplayTimer(() -> expected.snapshot().elapsedMillis() / 1000);
            else gameView.stopDisplayTimer();
            return;
        }
        if (game != null && gameView.isShowing()) {
            refreshGameView();
            if (!game.isFinished()) {
                gameView.startDisplayTimer(game::getElapsedSeconds);
            }
        } else {
            gameView.stopDisplayTimer();
        }
    }

    private void showOutcome(TurnOutcome outcome) {
        String message = switch (outcome) {
            case GAME_FINISHED -> "Game finished.";
            case WAIT_FOR_EVENT -> "Resolving the special turn.";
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
        if (gameView != null || questionView != null || questionController != null) {
            requireEventDispatchThread();
        }
    }

    private static void requireEventDispatchThread() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Game view actions must run on the Swing EDT");
        }
    }
}
