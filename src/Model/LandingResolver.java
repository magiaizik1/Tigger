package Model;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Coordinates question and surprise events for a single game.
 *
 * MovementService executes movement and captures.
 * SurpriseService draws and applies surprise effects.
 * TurnManager controls turn progression and roll eligibility.
 *
 * Normal movement must be executed and registered with TurnManager
 * before calling resolveMovement().
 *
 * UI callbacks must retain the original PendingEvent or
 * LandingResolution so stale and duplicate callbacks can be rejected.
 *
 * Calls must be serialized on one game thread, normally the Swing EDT.
 */
public final class LandingResolver {

    private final MovementService movementService;
    private final QuestionService questionService;
    private final SurpriseService surpriseService;
    private final RouteResolver routeResolver;
    private final BlockService blockService;

    /*
     * Identity is intentional: two different moves can have equal values.
     */
    private final Set<MoveResult> acceptedMovements =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private final Set<ChainState> deterministicStates =
            new HashSet<>();

    private Game boundGame;
    private Player actingPlayer;

    private PendingEvent pendingEvent;
    private LandingResolution currentResolution;

    private Token nextLandingToken;
    private TokenLocation nextLandingLocation;
    private SurpriseType queuedSurprise;

    private boolean chainActive;
    private boolean eventEncountered;
    private boolean specialMovementChain;

    public LandingResolver(
            MovementService movementService,
            QuestionService questionService,
            SurpriseService surpriseService) {

        this(
                movementService,
                questionService,
                surpriseService,
                new RouteResolver(),
                new BlockService());
    }

    public LandingResolver(
            MovementService movementService,
            QuestionService questionService,
            SurpriseService surpriseService,
            RouteResolver routeResolver,
            BlockService blockService) {

        this.movementService = Objects.requireNonNull(
                movementService,
                "Movement service is required.");

        this.questionService = Objects.requireNonNull(
                questionService,
                "Question service is required.");

        this.surpriseService = Objects.requireNonNull(
                surpriseService,
                "Surprise service is required.");

        this.routeResolver = Objects.requireNonNull(
                routeResolver,
                "Route resolver is required.");

        this.blockService = Objects.requireNonNull(
                blockService,
                "Block service is required.");
    }

    /**
     * Resolves a normal movement already executed and registered.
     *
     * The supplied normal move is not executed again or included
     * in the returned effect-movement list.
     */
    public LandingResolution resolveMovement(
            Game game,
            MoveResult result) {

        requireIdle(game);

        Objects.requireNonNull(
                result,
                "Completed movement is required.");

        Token token = resultToken(game, result);
        TurnManager turns = game.getTurnManager();

        if (turns.getPhase() != TurnPhase.RESOLVING
                || turns.isSpecialTurnActive()
                || game.getCurrentRoll() != null
                || !game.getCurrentPlayer().ownsToken(token)) {

            throw new IllegalStateException(
                    "Register a completed normal move "
                            + "before resolving its landing.");
        }

        requireResultMatchesToken(result, token);

        if (acceptedMovements.contains(result)) {
            throw new IllegalStateException(
                    "This movement was already processed.");
        }

        startChain(game, false);
        acceptedMovements.add(result);

        return processLanding(game, token);
    }

    /**
     * Processes a queued landing or applies an already-announced surprise.
     */
    public LandingResolution continueChain(
            Game game,
            LandingResolution expectedResolution) {

        requireActiveGame(game);

        if (expectedResolution == null
                || expectedResolution != currentResolution
                || expectedResolution.getStatus()
                        != LandingStatus.CONTINUE_CHAIN
                || nextLandingToken == null
                || pendingEvent != null) {

            throw new IllegalStateException(
                    "Stale or duplicate continuation.");
        }

        Token token = nextLandingToken;

        if (!nextLandingLocation.equals(TokenLocation.of(token))) {
            throw new IllegalStateException(
                    "The landing token changed before continuation.");
        }

        SurpriseType surprise = queuedSurprise;

        // Consume the continuation before modifying the game.
        currentResolution = null;
        clearContinuation();

        return surprise == null
                ? processLanding(game, token)
                : applySurprise(game, token, surprise);
    }

    /**
     * Evaluates an answer and applies its movement effect.
     *
     * MovementService must preserve state when rejecting movement.
     */
    public LandingResolution submitAnswer(
            Game game,
            PendingEvent expectedEvent,
            int answerIndex) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.QUESTION);

        QuestionAnswerResult answer = questionService.checkAnswer(
                event.getQuestion(),
                answerIndex);

        Token token = event.getSourceToken();
        TokenLocation before = TokenLocation.of(token);

        MoveResult moved = movementService.executeEffectMove(
                game,
                token,
                answer.getMovementDelta());

        validateEffectResult(game, moved, token);

        // Close the event only after successful effect execution.
        deterministicStates.clear();
        completeEvent(event);

        return afterMovement(
                game,
                token,
                before,
                moved,
                answer,
                List.of());
    }

    public LandingResolution submitOpponentChoice(
            Game game,
            PendingEvent expectedEvent,
            Player opponent) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.OPPONENT_SELECTION);

        if (!getEligibleOpponents(game).contains(opponent)) {
            throw new IllegalArgumentException(
                    "Choose an opponent with a movable token.");
        }

        PendingEvent next = new PendingEvent(
                PendingEventType.OPPONENT_ROLL,
                actingPlayer,
                event.getSourceToken(),
                null,
                opponent,
                null);

        event.selectOpponent(opponent);

        deterministicStates.clear();
        completeEvent(event);

        return waitFor(
                game,
                next,
                List.of(
                        "Roll the regular die for the selected opponent."));
    }

    /**
     * Records the die value used by the opponent-movement effect.
     *
     * This roll must not be registered with TurnManager.
     */
    public LandingResolution submitOpponentRoll(
            Game game,
            PendingEvent expectedEvent,
            int regularRoll) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.OPPONENT_ROLL);

        if (backwardCandidates(
                game,
                event.getSelectedOpponent()).isEmpty()) {

            return recoverOpponentSelection(game, event);
        }

        if (regularRoll < 1 || regularRoll > 6) {
            throw new IllegalArgumentException(
                    "Regular roll must be between 1 and 6.");
        }

        PendingEvent next = new PendingEvent(
                PendingEventType.OPPONENT_TOKEN_SELECTION,
                actingPlayer,
                event.getSourceToken(),
                null,
                event.getSelectedOpponent(),
                regularRoll);

        event.setOpponentRoll(regularRoll);

        deterministicStates.clear();
        completeEvent(event);

        return waitFor(
                game,
                next,
                List.of(
                        "Choose a token of the selected opponent."));
    }

    /**
     * SurpriseService calculates the backward distance.
     * MovementService applies route, block and capture rules.
     */
    public LandingResolution submitOpponentTokenChoice(
            Game game,
            PendingEvent expectedEvent,
            Token token) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.OPPONENT_TOKEN_SELECTION);

        List<Token> candidates = backwardCandidates(
                game,
                event.getSelectedOpponent());

        if (candidates.isEmpty()) {
            return recoverOpponentSelection(game, event);
        }

        if (!candidates.contains(token)) {
            throw new IllegalArgumentException(
                    "Choose an eligible token of that opponent.");
        }

        TokenLocation before = TokenLocation.of(token);

        SurpriseResult surprise = Objects.requireNonNull(
                surpriseService.resolveOpponentMove(
                        game,
                        token,
                        event.getOpponentRoll()),
                "Opponent movement result is required.");

        if (surprise.getType()
                != SurpriseType.MOVE_OPPONENT_BACK
                || surprise.requiresInput()) {

            throw new IllegalStateException(
                    "Invalid resolved opponent surprise result.");
        }

        MoveResult moved = surprise.getMovementResult();

        validateEffectResult(game, moved, token);

        deterministicStates.clear();
        completeEvent(event);

        return afterMovement(
                game,
                token,
                before,
                moved,
                null,
                List.of());
    }

    /**
     * Opens selection after a registered special roll returns
     * WAIT_FOR_SELECTION.
     *
     * GameController completes a special roll with no legal move through
     * TurnManager without opening a pending event.
     */
    public LandingResolution beginSpecialTurnSelection(
            Game game) {

        requireIdle(game);

        TurnManager turns = game.getTurnManager();
        DiceRollResult roll = game.getCurrentRoll();

        if (!turns.isSpecialTurnActive()
                || turns.getPhase()
                        != TurnPhase.WAITING_FOR_SELECTION
                || roll == null
                || !roll.isSpecialRoll()) {

            throw new IllegalStateException(
                    "A selectable special roll is required.");
        }

        List<Move> legalMoves = movementService.getLegalMoves(
                game,
                roll);

        if (legalMoves.isEmpty()) {
            throw new IllegalStateException(
                    "The special roll has no legal moves.");
        }

        /*
         * PendingEvent needs a source token for context.
         * The actual selection may be any legal active-player move.
         */
        Token contextToken = Objects.requireNonNull(
                legalMoves.get(0)).getToken();

        requireGameToken(game, contextToken);

        PendingEvent event = new PendingEvent(
                PendingEventType.SPECIAL_TURN,
                game.getCurrentPlayer(),
                contextToken,
                null,
                null,
                null);

        startChain(game, true);

        eventEncountered = true;
        pendingEvent = event;

        /*
         * Keep WAITING_FOR_SELECTION because MovementService
         * validates the selected move in that phase.
         */
        return publish(
                LandingStatus.WAITING_FOR_INPUT,
                event,
                List.of(),
                null,
                List.of(
                        "Choose a token for the special UltraBoost move."));
    }

    /**
     * Executes and registers a selected special move exactly once.
     *
     * The controller must not execute the move beforehand.
     */
    public LandingResolution resolveSpecialTurnMove(
            Game game,
            PendingEvent expectedEvent,
            Move move) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.SPECIAL_TURN);

        Objects.requireNonNull(
                move,
                "Special move is required.");

        Token token = move.getToken();
        requireGameToken(game, token);

        if (!actingPlayer.ownsToken(token)
                || !game.getTurnManager().isSpecialTurnActive()
                || game.getCurrentRoll() == null
                || !game.getCurrentRoll().isSpecialRoll()) {

            throw new IllegalArgumentException(
                    "This is not an active-player special move.");
        }

        MoveValidation validation =
                movementService.validateMove(game, move);

        if (!validation.isValid()) {
            throw new IllegalArgumentException(
                    "Illegal special move: "
                            + validation.getFailureReason());
        }

        TokenLocation before = TokenLocation.of(token);

        MoveResult moved =
                movementService.executeMove(game, move);

        validateEffectResult(game, moved, token);

        game.getTurnManager().registerCompletedMovement(
                game,
                moved);

        deterministicStates.clear();
        completeEvent(event);

        return afterMovement(
                game,
                token,
                before,
                moved,
                null,
                List.of());
    }

    public boolean isCurrentResolution(
            Game game,
            LandingResolution resolution) {

        return game != null
                && boundGame == game
                && resolution != null
                && currentResolution == resolution;
    }

    /**
     * Returns the latest result for display recovery.
     * Callers must never re-execute a completed effect.
     */
    public Optional<LandingResolution> getCurrentResolution(
            Game game) {

        requireSameGameIfBound(game);

        return boundGame == game
                ? Optional.ofNullable(currentResolution)
                : Optional.empty();
    }

    /**
     * Original I2-R11 entry point retained for synchronous callers.
     *
     * Prefer resolveMovement: a token alone cannot identify a replayed move.
     */
    @Deprecated
    public LandingResolution resolveLanding(
            Game game,
            Token token) {

        requireIdle(game);
        requireGameToken(game, token);

        TurnManager turns = game.getTurnManager();

        if (turns.getPhase() != TurnPhase.RESOLVING
                || turns.isSpecialTurnActive()
                || game.getCurrentRoll() != null
                || !game.getCurrentPlayer().ownsToken(token)) {

            throw new IllegalStateException(
                    "Register a completed normal move first.");
        }

        startChain(game, false);

        return processLanding(game, token);
    }

    /*
     * Compatibility overloads are for synchronous calls only.
     * UI callbacks must pass the event originally displayed.
     */

    @Deprecated
    public LandingResolution submitAnswer(
            Game game,
            int answerIndex) {

        return submitAnswer(
                game,
                pendingEvent,
                answerIndex);
    }

    @Deprecated
    public LandingResolution submitOpponentChoice(
            Game game,
            Player opponent) {

        return submitOpponentChoice(
                game,
                pendingEvent,
                opponent);
    }

    @Deprecated
    public LandingResolution submitOpponentRoll(
            Game game,
            int regularRoll) {

        return submitOpponentRoll(
                game,
                pendingEvent,
                regularRoll);
    }

    @Deprecated
    public LandingResolution submitOpponentTokenChoice(
            Game game,
            Token token) {

        return submitOpponentTokenChoice(
                game,
                pendingEvent,
                token);
    }

    @Deprecated
    public LandingResolution resolveSpecialTurnMove(
            Game game,
            Move move) {

        return resolveSpecialTurnMove(
                game,
                pendingEvent,
                move);
    }

    /**
     * D2 recovery: reselect an opponent or finish without movement.
     *
     * A previous opponent roll is discarded when reselection is necessary.
     */
    public LandingResolution recoverOpponentSelection(
            Game game,
            PendingEvent expected) {

        requireActiveGame(game);

        if (expected == null
                || expected != pendingEvent
                || expected.getPhase()
                        != PendingEventPhase.WAITING_FOR_INPUT
                || (expected.getEventType()
                        != PendingEventType.OPPONENT_SELECTION
                    && expected.getEventType()
                        != PendingEventType.OPPONENT_ROLL
                    && expected.getEventType()
                        != PendingEventType.OPPONENT_TOKEN_SELECTION)) {

            throw new IllegalStateException(
                    "No current opponent-selection event.");
        }

        if (game.getTurnManager().getPhase()
                != TurnPhase.WAITING_FOR_EVENT) {

            throw new IllegalStateException(
                    "The turn is not waiting for opponent input.");
        }

        List<Player> opponents = getEligibleOpponents(game);

        if (expected.getEventType()
                == PendingEventType.OPPONENT_SELECTION
                && !opponents.isEmpty()) {

            return publish(
                    LandingStatus.WAITING_FOR_INPUT,
                    expected,
                    List.of(),
                    null,
                    List.of("Choose an available opponent."));
        }

        if (expected.getEventType()
                != PendingEventType.OPPONENT_SELECTION
                && !backwardCandidates(
                        game,
                        expected.getSelectedOpponent()).isEmpty()) {

            throw new IllegalStateException(
                    "The selected opponent still has candidates.");
        }

        Token source = expected.getSourceToken();

        expected.cancelWithoutEffect();

        pendingEvent = null;
        deterministicStates.clear();

        if (opponents.isEmpty()) {

            return finishChain(
                    game,
                    List.of(),
                    null,
                    List.of(
                            "No opponent has an eligible token. "
                                    + "The surprise ends without movement."));
        }

        PendingEvent next = new PendingEvent(
                PendingEventType.OPPONENT_SELECTION,
                actingPlayer,
                source,
                null,
                null,
                null);

        return waitFor(
                game,
                next,
                List.of(
                        "The selected opponent has no eligible tokens. "
                                + "Choose another opponent."));
    }

    public boolean hasPendingEvent() {
        return pendingEvent != null;
    }

    public Optional<PendingEvent> getPendingEvent() {
        return Optional.ofNullable(pendingEvent);
    }

    /**
     * Includes waiting events and queued landing continuations.
     */
    public boolean hasActiveChain() {
        return chainActive;
    }

    public List<Player> getEligibleOpponents(Game game) {

        requireSameGameIfBound(game);

        Player active = game.getCurrentPlayer();

        return game.getPlayers()
                .stream()
                .filter(player -> player != active)
                .filter(player ->
                        !backwardCandidates(game, player).isEmpty())
                .toList();
    }

    public List<Token> getEligibleOpponentTokens(
            Game game,
            PendingEvent expectedEvent) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.OPPONENT_TOKEN_SELECTION);

        return backwardCandidates(
                game,
                event.getSelectedOpponent());
    }

    public List<Token> getEligibleOpponentTokens(
            Game game,
            Player opponent) {

        requireSameGameIfBound(game);

        if (opponent == null
                || !game.getPlayers().contains(opponent)
                || opponent == game.getCurrentPlayer()) {

            return List.of();
        }

        return backwardCandidates(game, opponent);
    }

    /**
     * Discards resolver state when leaving a game.
     *
     * This does not modify tokens or TurnManager.
     */
    public void reset() {

        boundGame = null;
        actingPlayer = null;

        pendingEvent = null;
        currentResolution = null;

        clearContinuation();

        chainActive = false;
        eventEncountered = false;
        specialMovementChain = false;

        acceptedMovements.clear();
        deterministicStates.clear();
    }

    private LandingResolution processLanding(
            Game game,
            Token token) {

        requireActiveGame(game);
        requireGameToken(game, token);

        if (game.isReadyToFinish() || token.isInCastle() || token.isFinished()) {
            return finishChain(
                    game,
                    List.of(),
                    null,
                    List.of());
        }

        if (!deterministicStates.add(snapshot(game, token))) {

            eventEncountered = true;

            return finishChain(
                    game,
                    List.of(),
                    null,
                    List.of(
                            "A deterministic event cycle was detected. "
                                    + "The chain has ended."));
        }

        Square square = game.getBoard().getSquare(
                token.getPosition());

        return switch (square.getType()) {

            case QUESTION ->
                    openQuestion(game, token, square);

            case SURPRISE ->
                    announceSurprise(token);

            default ->
                    finishChain(
                            game,
                            List.of(),
                            null,
                            List.of());
        };
    }

    private LandingResolution openQuestion(
            Game game,
            Token token,
            Square square) {

        eventEncountered = true;

        Optional<Question> question;

        try {

            question = questionService.selectQuestion(
                    square.getQuestionDifficulty());

        } catch (StorageException failure) {

            // FR-33: no answer means no question bonus or penalty.
            return finishChain(
                    game,
                    List.of(),
                    null,
                    List.of(
                            "The question bank is unavailable. "
                                    + "No question bonus or penalty "
                                    + "was applied."));
        }

        if (question.isEmpty()) {

            return finishChain(
                    game,
                    List.of(),
                    null,
                    List.of(
                            "No question is available at this level. "
                                    + "No question bonus or penalty "
                                    + "was applied."));
        }

        /*
         * D2 assumption: the active player answers even when an opponent's
         * token caused the landing. The effect applies to the source token.
         */
        PendingEvent event = new PendingEvent(
                PendingEventType.QUESTION,
                actingPlayer,
                token,
                question.get(),
                null,
                null);

        return waitFor(
                game,
                event,
                List.of());
    }

    private LandingResolution announceSurprise(Token token) {
        eventEncountered = true;
        queuedSurprise = Objects.requireNonNull(surpriseService.drawSurprise());
        deterministicStates.clear();

        nextLandingToken = token;
        nextLandingLocation = TokenLocation.of(token);

        // Continue is shown with the notice before the model applies the effect.
        return publish(
                LandingStatus.CONTINUE_CHAIN,
                null,
                List.of(),
                null,
                List.of(surpriseNotice(queuedSurprise)));
    }

    private LandingResolution applySurprise(
            Game game, Token token, SurpriseType type) {

        TokenLocation before = TokenLocation.of(token);

        SurpriseResult result = Objects.requireNonNull(
                surpriseService.applySurprise(
                        game,
                        token,
                        type));

        if (result.getType() != type) {
            throw new IllegalStateException(
                    "Surprise type does not match its result.");
        }

        return switch (type) {

            case DIRECT_FINISH,
                 RETURN_TO_CASTLE,
                 MOVE_BACK_THREE -> {

                if (result.requiresInput()) {
                    throw new IllegalStateException(
                            "Immediate movement cannot require input.");
                }

                MoveResult moved = result.getMovementResult();

                validateEffectResult(game, moved, token);

                yield afterMovement(
                        game,
                        token,
                        before,
                        moved,
                        null,
                        List.of());
            }

            case MOVE_OPPONENT_BACK -> {

                requireNonMovementResult(result, true);

                if (getEligibleOpponents(game).isEmpty()) {

                    yield finishChain(
                            game,
                            List.of(),
                            null,
                            List.of(
                                    "No opponent has a backward candidate. "
                                            + "The surprise ends "
                                            + "without movement."));
                }

                PendingEvent event = new PendingEvent(
                        PendingEventType.OPPONENT_SELECTION,
                        actingPlayer,
                        token,
                        null,
                        null,
                        null);

                yield waitFor(
                        game,
                        event,
                        List.of());
            }

            case SKIP_NEXT_TURN -> {

                requireNonMovementResult(result, false);

                // TurnManager also cancels the applicable normal extra roll.
                game.getTurnManager().scheduleSkipNextTurn(
                        actingPlayer);

                yield finishChain(
                        game,
                        List.of(),
                        null,
                        List.of());
            }

            case EXTRA_ULTRABOOST_ROLL -> {

                requireNonMovementResult(result, true);

                /*
                 * Queue entitlement. GameController activates it through
                 * completeSpecialEvents after the chain is acknowledged.
                 */
                game.getTurnManager().scheduleSpecialTurn();

                yield finishChain(
                        game,
                        List.of(),
                        null,
                        List.of());
            }
        };
    }

    private LandingResolution afterMovement(
            Game game,
            Token token,
            TokenLocation before,
            MoveResult moved,
            QuestionAnswerResult answer,
            List<String> notices) {

        if (token.isFinished() && token.getOwner().isFinished()) {
            game.registerFinishedPlayer(token.getOwner());
        }

        if (before.equals(TokenLocation.of(token))) {
            notices = new java.util.ArrayList<>(notices);
            notices.add("The movement effect could not be applied. "
                    + "The token remains in its current position.");
            return finishChain(game, List.of(moved), answer, notices);
        }

        if (game.isReadyToFinish() || token.isInCastle() || token.isFinished()) {
            return finishChain(
                    game,
                    List.of(moved),
                    answer,
                    notices);
        }

        nextLandingToken = token;
        nextLandingLocation = TokenLocation.of(token);

        return publish(
                LandingStatus.CONTINUE_CHAIN,
                null,
                List.of(moved),
                answer,
                notices);
    }

    private LandingResolution waitFor(
            Game game,
            PendingEvent event,
            List<String> notices) {

        game.getTurnManager().beginSpecialEvent();
        pendingEvent = event;

        return publish(
                LandingStatus.WAITING_FOR_INPUT,
                event,
                List.of(),
                null,
                notices);
    }

    private LandingResolution finishChain(
            Game game,
            List<MoveResult> moves,
            QuestionAnswerResult answer,
            List<String> notices) {

        if (specialMovementChain) {

            /*
             * Close the active special turn after all its landing effects.
             * This does not advance the player or consume a queued turn.
             */
            game.getTurnManager().completeSpecialTurn(game);
        }

        // Finalize model and turn state together before publishing the result.
        if (game.isReadyToFinish()) {
            game.getTurnManager().markGameFinished(game);
        }

        LandingStatus status = eventEncountered
                ? LandingStatus.CHAIN_COMPLETED
                : LandingStatus.NO_EVENT;

        pendingEvent = null;
        clearContinuation();

        chainActive = false;
        specialMovementChain = false;

        /*
         * QuestionController sends one terminal callback.
         * GameController then calls completeSpecialEvents once.
         */
        return publish(
                status,
                null,
                moves,
                answer,
                notices);
    }

    private LandingResolution publish(
            LandingStatus status,
            PendingEvent event,
            List<MoveResult> moves,
            QuestionAnswerResult answer,
            List<String> notices) {

        currentResolution = new LandingResolution(
                status,
                event,
                moves,
                answer,
                notices);

        return currentResolution;
    }

    private void startChain(
            Game game,
            boolean special) {

        boundGame = game;
        actingPlayer = game.getCurrentPlayer();

        chainActive = true;
        eventEncountered = false;
        specialMovementChain = special;

        deterministicStates.clear();

        pendingEvent = null;
        currentResolution = null;
        clearContinuation();
    }

    private void clearContinuation() {
        nextLandingToken = null;
        nextLandingLocation = null;
        queuedSurprise = null;
    }

    private void completeEvent(PendingEvent event) {

        event.markResolving();
        event.markCompleted();

        pendingEvent = null;
        currentResolution = null;
    }

    private PendingEvent requireEvent(
            Game game,
            PendingEvent expected,
            PendingEventType type) {

        requireActiveGame(game);

        if (expected == null
                || expected != pendingEvent
                || expected.getEventType() != type
                || expected.getPhase()
                        != PendingEventPhase.WAITING_FOR_INPUT) {

            throw new IllegalStateException(
                    "Stale, duplicate or unexpected event input.");
        }

        TurnPhase requiredPhase =
                type == PendingEventType.SPECIAL_TURN
                        ? TurnPhase.WAITING_FOR_SELECTION
                        : TurnPhase.WAITING_FOR_EVENT;

        if (game.getTurnManager().getPhase() != requiredPhase) {
            throw new IllegalStateException(
                    "The turn is not waiting for this input.");
        }

        return expected;
    }

    private void requireIdle(Game game) {

        requireSameGameIfBound(game);

        if (chainActive) {
            throw new IllegalStateException(
                    "Finish the active landing chain first.");
        }
    }

    private void requireSameGameIfBound(Game game) {

        Objects.requireNonNull(
                game,
                "Game is required.");

        if (boundGame != null && boundGame != game) {
            throw new IllegalStateException(
                    "Reset the resolver before using another game.");
        }
    }

    private void requireActiveGame(Game game) {

        Objects.requireNonNull(
                game,
                "Game is required.");

        if (!chainActive
                || boundGame != game
                || game.getCurrentPlayer() != actingPlayer) {

            throw new IllegalStateException(
                    "No matching active landing chain.");
        }
    }

    private static void requireGameToken(
            Game game,
            Token token) {

        Objects.requireNonNull(
                token,
                "Token is required.");

        if (!game.getPlayers().contains(token.getOwner())
                || !token.getOwner().ownsToken(token)) {

            throw new IllegalArgumentException(
                    "Token does not belong to this game.");
        }

        if (token.getPosition() != null
                && !game.getBoard().containsPosition(
                        token.getPosition())) {

            throw new IllegalArgumentException(
                    "Token position is outside this board.");
        }
    }

    private static Token resultToken(
            Game game,
            MoveResult result) {

        Move move = Objects.requireNonNull(
                result.getMove(),
                "Result move is required.");

        Token token = move.getToken();

        requireGameToken(game, token);

        return token;
    }

    private static void requireResultMatchesToken(
            MoveResult result,
            Token token) {

        if (result.getResultingState() != token.getState()
                || !Objects.equals(
                        result.getResultingPosition(),
                        token.getPosition())) {

            throw new IllegalStateException(
                    "Movement result does not match the token state.");
        }
    }

    private static void validateEffectResult(
            Game game,
            MoveResult result,
            Token expectedToken) {

        Objects.requireNonNull(
                result,
                "Successful effect must return a MoveResult.");

        if (resultToken(game, result) != expectedToken) {
            throw new IllegalStateException(
                    "Effect moved a different token.");
        }

        requireResultMatchesToken(result, expectedToken);
    }

    private static void requireNonMovementResult(
            SurpriseResult result,
            boolean requiresInput) {

        if (result.getMovementResult() != null
                || result.requiresInput() != requiresInput) {

            throw new IllegalStateException(
                    "Invalid non-movement surprise result.");
        }
    }

    /**
     * Eligibility is read-only. A candidate must be able to take
     * at least one backward step.
     *
     * Actual movement and captures remain in MovementService.
     */
    private List<Token> backwardCandidates(
            Game game,
            Player opponent) {

        return opponent.getTokens()
                .stream()
                .filter(token ->
                        token.isOnCommonPath()
                                || token.isOnHomePath())
                .filter(token -> {

                    MovePath firstStep =
                            routeResolver.resolveBackward(
                                    game.getBoard(),
                                    token,
                                    1);

                    return firstStep.getDestinationPosition() != null
                            && !Objects.equals(
                                    token.getPosition(),
                                    firstStep.getDestinationPosition())
                            && blockService.findFirstBlock(
                                    game,
                                    opponent,
                                    firstStep).isEmpty();
                })
                .toList();
    }

    private static String surpriseNotice(SurpriseType type) {

        return switch (type) {

            case DIRECT_FINISH ->
                    "Surprise: the token goes directly to finish.";

            case MOVE_OPPONENT_BACK ->
                    "Surprise: choose an opponent to move backward.";

            case RETURN_TO_CASTLE ->
                    "Surprise: the token returns to its castle.";

            case MOVE_BACK_THREE ->
                    "Surprise: move backward up to three steps.";

            case SKIP_NEXT_TURN ->
                    "Surprise: your next turn will be skipped.";

            case EXTRA_ULTRABOOST_ROLL ->
                    "Surprise: an immediate UltraBoost turn is queued.";
        };
    }

    private record TokenSnapshot(
            int id,
            PlayerColor owner,
            TokenState state,
            BoardPosition position) {
    }

    private record ChainState(
            List<TokenSnapshot> tokens,
            PlayerColor actor,
            int sourceId,
            TurnPhase phase,
            int sixes,
            boolean extraRoll,
            boolean specialActive,
            boolean specialPending,
            Integer regular,
            Integer multiplier,
            boolean specialRoll) {
    }

    private ChainState snapshot(
            Game game,
            Token source) {

        List<TokenSnapshot> tokens =
                game.getPlayers()
                        .stream()
                        .flatMap(player ->
                                player.getTokens().stream())
                        .map(token ->
                                new TokenSnapshot(
                                        token.getId(),
                                        token.getOwner().getColor(),
                                        token.getState(),
                                        token.getPosition()))
                        .toList();

        TurnManager turns = game.getTurnManager();
        DiceRollResult roll = game.getCurrentRoll();

        return new ChainState(
                tokens,
                actingPlayer.getColor(),
                source.getId(),
                turns.getPhase(),
                turns.getConsecutiveSixes(),
                turns.hasExtraRoll(),
                turns.isSpecialTurnActive(),
                turns.isSpecialTurnPending(),
                roll == null ? null : roll.getRegularValue(),
                roll == null ? null : roll.getMultiplierValue(),
                roll != null && roll.isSpecialRoll());
    }

    private record TokenLocation(
            TokenState state,
            BoardPosition position) {

        static TokenLocation of(Token token) {
            return new TokenLocation(
                    token.getState(),
                    token.getPosition());
        }
    }
}
