package Model;

import java.util.Collections;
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
 * Input callbacks must retain the PendingEvent originally displayed.
 * Continuation callbacks must retain their original LandingResolution.
 * These identities allow stale and duplicate callbacks to be rejected.
 *
 * This class is confined to the game thread, normally the Swing EDT.
 * It does not access Swing components directly.
 */
public final class LandingResolver {

    private final MovementService movementService;
    private final QuestionService questionService;
    private final SurpriseService surpriseService;

    /*
     * Results are tracked by object identity, not value equality.
     * Two distinct moves may legitimately have identical contents.
     */
    private final Set<MoveResult> acceptedMovements =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private Game boundGame;
    private Player actingPlayer;

    private PendingEvent pendingEvent;
    private LandingResolution currentResolution;

    private Token nextLandingToken;
    private TokenLocation nextLandingLocation;

    private boolean chainActive;
    private boolean eventEncountered;
    private boolean specialMovementChain;

    public LandingResolver(
            MovementService movementService,
            QuestionService questionService,
            SurpriseService surpriseService) {

        this.movementService = Objects.requireNonNull(
                movementService,
                "Movement service is required.");

        this.questionService = Objects.requireNonNull(
                questionService,
                "Question service is required.");

        this.surpriseService = Objects.requireNonNull(
                surpriseService,
                "Surprise service is required.");
    }

    /**
     * Resolves the landing of a completed normal move.
     *
     * The controller must first execute the move and call
     * TurnManager.registerCompletedMovement().
     *
     * The supplied move is not executed again or included in the returned
     * effect-movement list.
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
     * Processes the next landing after an effect movement.
     *
     * The caller can display answer feedback and movement results before
     * invoking this method. The exact resolution is required so an old
     * callback cannot continue a newer chain.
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

        // Consume the continuation before processing another landing.
        currentResolution = null;
        nextLandingToken = null;
        nextLandingLocation = null;

        return processLanding(game, token);
    }

    /**
     * Evaluates one answer and applies its movement effect.
     *
     * Invalid input or rejected movement leaves the event waiting.
     * MovementService must preserve game state when rejecting a move.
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

        // Complete only after the effect has executed successfully.
        completeEvent(event);

        return afterMovement(
                game,
                token,
                before,
                moved,
                answer,
                List.of());
    }

    /**
     * Accepts the opponent selection for MOVE_OPPONENT_BACK.
     */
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
        completeEvent(event);

        return waitFor(
                game,
                next,
                List.of(
                        "Roll the regular die for the selected opponent."));
    }

    /**
     * Records the regular die value used by the opponent-movement effect.
     *
     * This roll must not be passed to TurnManager.registerRoll():
     * it does not affect the active player's consecutive-six counter.
     */
    public LandingResolution submitOpponentRoll(
            Game game,
            PendingEvent expectedEvent,
            int regularRoll) {

        PendingEvent event = requireEvent(
                game,
                expectedEvent,
                PendingEventType.OPPONENT_ROLL);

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
        completeEvent(event);

        return waitFor(
                game,
                next,
                List.of(
                        "Choose a token of the selected opponent."));
    }

    /**
     * Moves the selected opponent token through SurpriseService.
     *
     * SurpriseService calculates ceil(regularRoll / 2), and
     * MovementService applies route, blocking and capture rules.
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

        if (surprise.getType() != SurpriseType.MOVE_OPPONENT_BACK
                || surprise.requiresInput()) {

            throw new IllegalStateException(
                    "Invalid resolved opponent surprise result.");
        }

        MoveResult moved = surprise.getMovementResult();

        validateEffectResult(game, moved, token);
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
     * Opens token selection after a special roll has returned
     * WAIT_FOR_SELECTION from TurnManager.registerRoll().
     *
     * A special roll without a legal move is already completed by
     * TurnManager. Do not open a resolver event for that case.
     */
    public LandingResolution beginSpecialTurnSelection(Game game) {

        requireIdle(game);

        TurnManager turns = game.getTurnManager();
        DiceRollResult roll = game.getCurrentRoll();

        if (!turns.isSpecialTurnActive()
                || turns.getPhase() != TurnPhase.WAITING_FOR_SELECTION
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
         * PendingEvent requires a source token. This token provides event
         * context; the player may select any legal active-player move.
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
         * Keep WAITING_FOR_SELECTION so MovementService can validate the
         * selected move. Question and opponent events use WAITING_FOR_EVENT.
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
     * The controller must not execute the move before calling this method.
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

        MoveValidation validation = movementService.validateMove(
                game,
                move);

        if (!validation.isValid()) {
            throw new IllegalArgumentException(
                    "Illegal special move: "
                            + validation.getFailureReason());
        }

        TokenLocation before = TokenLocation.of(token);

        MoveResult moved = movementService.executeMove(
                game,
                move);

        validateEffectResult(game, moved, token);

        game.getTurnManager().registerCompletedMovement(
                game,
                moved);

        completeEvent(event);

        return afterMovement(
                game,
                token,
                before,
                moved,
                null,
                List.of());
    }

    public boolean hasPendingEvent() {
        return pendingEvent != null;
    }

    public Optional<PendingEvent> getPendingEvent() {
        return Optional.ofNullable(pendingEvent);
    }

    /**
     * Includes both input-waiting events and queued landing continuations.
     */
    public boolean hasActiveChain() {
        return chainActive;
    }

    /**
     * Returns an immutable snapshot of opponents with backward candidates.
     */
    public List<Player> getEligibleOpponents(Game game) {

        requireSameGameIfBound(game);

        Player active = game.getCurrentPlayer();

        return game.getPlayers().stream()
                .filter(player -> player != active)
                .filter(player ->
                        !backwardCandidates(game, player).isEmpty())
                .toList();
    }

    /**
     * Returns candidates for the currently displayed token-selection event.
     */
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

    /**
     * Discards resolver state when leaving a game.
     *
     * This method does not modify tokens or TurnManager. Old callbacks
     * become invalid because their event and resolution identities are
     * no longer current.
     */
    public void reset() {

        boundGame = null;
        actingPlayer = null;

        pendingEvent = null;
        currentResolution = null;

        nextLandingToken = null;
        nextLandingLocation = null;

        chainActive = false;
        eventEncountered = false;
        specialMovementChain = false;

        acceptedMovements.clear();
    }

    private LandingResolution processLanding(
            Game game,
            Token token) {

        requireActiveGame(game);
        requireGameToken(game, token);

        if (token.isInCastle() || token.isFinished()) {
            return finishChain(
                    game,
                    List.of(),
                    null,
                    List.of());
        }

        Square square = game.getBoard().getSquare(
                token.getPosition());

        return switch (square.getType()) {

            case QUESTION ->
                    openQuestion(game, token, square);

            case SURPRISE ->
                    applySurprise(game, token);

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

            /*
             * FR-33: a bank failure during an active game ends the question
             * event without applying a bonus or penalty.
             */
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
         * D2 assumption: the active player answers, even when an opponent's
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

    private LandingResolution applySurprise(
            Game game,
            Token token) {

        eventEncountered = true;

        SurpriseType type = Objects.requireNonNull(
                surpriseService.drawSurprise());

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

        List<String> notices = List.of(surpriseNotice(type));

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
                        notices);
            }

            case MOVE_OPPONENT_BACK -> {

                requireNonMovementResult(result, true);

                if (getEligibleOpponents(game).isEmpty()) {
                    yield finishChain(
                            game,
                            List.of(),
                            null,
                            List.of(
                                    surpriseNotice(type),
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
                        notices);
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
                        notices);
            }

            case EXTRA_ULTRABOOST_ROLL -> {

                requireNonMovementResult(result, true);

                /*
                 * Queue entitlement instead of starting another turn here.
                 * After this chain ends, the controller calls
                 * completeSpecialEvents() once to activate the queued turn.
                 */
                game.getTurnManager().scheduleSpecialTurn();

                yield finishChain(
                        game,
                        List.of(),
                        null,
                        notices);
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

        if (before.equals(TokenLocation.of(token))
                || token.isInCastle()
                || token.isFinished()) {

            // Staying on the same square must not trigger its event again.
            return finishChain(
                    game,
                    List.of(moved),
                    answer,
                    notices);
        }

        nextLandingToken = token;
        nextLandingLocation = TokenLocation.of(token);

        /*
         * Return control to the controller before the next landing.
         * This preserves the opportunity to display answer feedback.
         */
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

        LandingStatus status = eventEncountered
                ? LandingStatus.CHAIN_COMPLETED
                : LandingStatus.NO_EVENT;

        pendingEvent = null;
        nextLandingToken = null;
        nextLandingLocation = null;

        chainActive = false;
        specialMovementChain = false;

        /*
         * The controller owns the single completeSpecialEvents() call
         * after receiving this terminal resolution.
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

        pendingEvent = null;
        currentResolution = null;
        nextLandingToken = null;
        nextLandingLocation = null;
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
     * Filters candidates without modifying the board.
     *
     * Route restrictions and blocking remain MovementService concerns.
     * A blocked effect may legally result in no displacement, according
     * to the forced-movement policy agreed by the team.
     */
    private static List<Token> backwardCandidates(
            Game game,
            Player opponent) {

        return opponent.getTokens().stream()
                .filter(token ->
                        token.isOnCommonPath()
                                || token.isOnHomePath())
                .filter(token ->
                        !Objects.equals(
                                token.getPosition(),
                                game.getBoard().getStartPosition(
                                        opponent.getColor())))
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

    /**
     * Immutable location snapshot used to detect displacement between
     * effect execution and subsequent landing processing.
     */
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