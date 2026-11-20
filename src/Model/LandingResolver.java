package Model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Coordinates one game's landing-event chains.
 *
 * MovementService owns movement and capture rules.
 * TurnManager owns turn eligibility and advancement.
 *
 * Calls must be serialized by the controller.
 * UI callbacks should use the expected-event overloads.
 */
public final class LandingResolver {

    private final MovementService movementService;
    private final QuestionService questionService;
    private final SurpriseService surpriseService;
    private final RouteResolver routeResolver;
    private final BlockService blockService;

    private PendingEvent pendingEvent;
    private Game activeGame;
    private Player actingPlayer;

    private Token continuation;
    private LandingResolution lastContinuation;
    private LandingResolution latestResolution;

    private Token initialToken;
    private BoardPosition initialPosition;
    private TokenState initialState;

    private boolean chainActive;
    private boolean hadEvent;

    private final Set<ChainState> deterministicStates =
            new HashSet<>();

    private final Set<MoveResult> dispatchedMovements =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private record TokenSnapshot(
            int id,
            PlayerColor owner,
            TokenState state,
            BoardPosition position) {
    }

    private record ChainState(
            List<TokenSnapshot> tokens,
            PlayerColor actingColor,
            int sourceId,
            String nextAction,
            TurnPhase turnPhase,
            int consecutiveSixes,
            boolean extraRoll,
            Integer regularRoll,
            Integer multiplierRoll,
            boolean specialRoll) {
    }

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

        this.movementService =
                Objects.requireNonNull(movementService);

        this.questionService =
                Objects.requireNonNull(questionService);

        this.surpriseService =
                Objects.requireNonNull(surpriseService);

        this.routeResolver =
                Objects.requireNonNull(routeResolver);

        this.blockService =
                Objects.requireNonNull(blockService);
    }

    public boolean hasPendingEvent() {
        return pendingEvent != null;
    }

    public PendingEvent getPendingEvent() {
        return pendingEvent;
    }

    public boolean hasActiveChain() {
        return chainActive;
    }

    public boolean isCurrentResolution(
            Game game,
            LandingResolution resolution) {

        return game != null
                && activeGame == game
                && resolution != null
                && latestResolution == resolution;
    }

    /**
     * Called after a new normal movement and its captures
     * have completed.
     */
    public LandingResolution resolveLanding(
            Game game,
            Token token) {

        SurpriseService.requireGameToken(game, token);

        if (chainActive) {
            throw new IllegalStateException(
                    "A landing chain is already active.");
        }

        if (activeGame != null && activeGame != game) {
            throw new IllegalStateException(
                    "Reset the resolver before using another game.");
        }

        if (initialToken == token
                && initialState == token.getState()
                && Objects.equals(
                        initialPosition,
                        token.getPosition())) {

            throw new IllegalStateException(
                    "This landing was already processed. "
                    + "Register a new movement first.");
        }

        activeGame = game;
        actingPlayer = game.getCurrentPlayer();

        initialToken = token;
        initialState = token.getState();
        initialPosition = token.getPosition();

        chainActive = true;
        hadEvent = false;
        deterministicStates.clear();

        return inspectLanding(game, token, List.of(), null);
    }

    /**
     * Preferred entry point for a completed normal movement.
     * Rejects redispatch of the same MoveResult.
     */
    public LandingResolution resolveMovement(
            Game game,
            MoveResult result) {

        Objects.requireNonNull(
                result,
                "Movement result is required.");

        if (chainActive) {
            throw new IllegalStateException(
                    "Finish the previous landing chain first.");
        }

        if (dispatchedMovements.contains(result)) {
            throw new IllegalStateException(
                    "This movement result was already dispatched.");
        }

        if (activeGame != null && activeGame != game) {
            throw new IllegalStateException(
                    "Reset before using another game.");
        }

        Token token = result.getMove().getToken();

        SurpriseService.requireGameToken(game, token);

        if (result.getResultingState() != token.getState()
                || !Objects.equals(
                        result.getResultingPosition(),
                        token.getPosition())) {

            throw new IllegalStateException(
                    "Movement result no longer matches the token.");
        }

        initialToken = null;

        LandingResolution resolution =
                resolveLanding(game, token);

        dispatchedMovements.add(result);

        return resolution;
    }

    /**
     * Processes one queued landing without recursive calls.
     */
    public LandingResolution continueChain(
            Game game,
            LandingResolution expected) {

        requireGame(game);

        if (expected == null
                || expected != lastContinuation
                || continuation == null
                || pendingEvent != null) {

            throw new IllegalStateException(
                    "Stale or already consumed chain continuation.");
        }

        Token token = continuation;

        continuation = null;
        lastContinuation = null;

        return inspectLanding(game, token, List.of(), null);
    }

    public LandingResolution submitAnswer(
            Game game,
            int answerIndex) {

        return submitAnswer(game, pendingEvent, answerIndex);
    }

    public LandingResolution submitAnswer(
            Game game,
            PendingEvent expected,
            int answerIndex) {

        PendingEvent event = requireEvent(
                game,
                expected,
                PendingEventType.QUESTION);

        QuestionAnswerResult answer =
                questionService.checkAnswer(
                        event.getQuestion(),
                        answerIndex);

        Token token = event.getSourceToken();

        BoardPosition before = token.getPosition();
        TokenState beforeState = token.getState();

        MoveResult movement =
                movementService.executeEffectMove(
                        game,
                        token,
                        answer.getMovementDelta());

        complete(event);
        deterministicStates.clear();

        return afterMovement(
                token,
                before,
                beforeState,
                movement,
                answer);
    }

    public List<Player> getEligibleOpponents(Game game) {
        return game.getPlayers().stream()
                .filter(player ->
                        !getEligibleOpponentTokens(
                                game,
                                player).isEmpty())
                .toList();
    }

    public List<Token> getEligibleOpponentTokens(
            Game game,
            Player opponent) {

        Objects.requireNonNull(game, "Game is required.");

        Player actor = chainActive && activeGame == game
                ? actingPlayer
                : game.getCurrentPlayer();

        if (opponent == null
                || opponent == actor
                || !game.getPlayers().contains(opponent)) {

            return List.of();
        }

        List<Token> eligible = new ArrayList<>();

        for (Token token : opponent.getTokens()) {
            if (token.isInCastle() || token.isFinished()) {
                continue;
            }

            MovePath path = routeResolver.resolveBackward(
                    game.getBoard(),
                    token,
                    1);

            BoardPosition destination =
                    path.getDestinationPosition();

            if (destination != null
                    && !destination.equals(token.getPosition())
                    && !blockService.blocksOpponent(
                            game,
                            opponent,
                            destination)) {

                eligible.add(token);
            }
        }

        return List.copyOf(eligible);
    }

    public LandingResolution submitOpponentChoice(
            Game game,
            Player opponent) {

        return submitOpponentChoice(
                game,
                pendingEvent,
                opponent);
    }

    public LandingResolution submitOpponentChoice(
            Game game,
            PendingEvent expected,
            Player opponent) {

        PendingEvent event = requireEvent(
                game,
                expected,
                PendingEventType.OPPONENT_SELECTION);

        if (!getEligibleOpponents(game).contains(opponent)) {
            throw new IllegalArgumentException(
                    "Select an opponent with a movable token.");
        }

        event.selectOpponent(opponent);
        complete(event);

        PendingEvent next = new PendingEvent(
                PendingEventType.OPPONENT_ROLL,
                actingPlayer,
                event.getSourceToken(),
                null,
                opponent,
                null);

        return waitFor(next, List.of(), null, List.of());
    }

    public LandingResolution submitOpponentRoll(
            Game game,
            int regularRoll) {

        return submitOpponentRoll(
                game,
                pendingEvent,
                regularRoll);
    }

    public LandingResolution submitOpponentRoll(
            Game game,
            PendingEvent expected,
            int regularRoll) {

        PendingEvent event = requireEvent(
                game,
                expected,
                PendingEventType.OPPONENT_ROLL);

        event.setOpponentRoll(regularRoll);
        complete(event);

        PendingEvent next = new PendingEvent(
                PendingEventType.OPPONENT_TOKEN_SELECTION,
                actingPlayer,
                event.getSourceToken(),
                null,
                event.getSelectedOpponent(),
                regularRoll);

        return waitFor(next, List.of(), null, List.of());
    }

    public LandingResolution submitOpponentTokenChoice(
            Game game,
            Token token) {

        return submitOpponentTokenChoice(
                game,
                pendingEvent,
                token);
    }

    public LandingResolution submitOpponentTokenChoice(
            Game game,
            PendingEvent expected,
            Token token) {

        PendingEvent event = requireEvent(
                game,
                expected,
                PendingEventType.OPPONENT_TOKEN_SELECTION);

        if (!getEligibleOpponentTokens(
                game,
                event.getSelectedOpponent()).contains(token)) {

            throw new IllegalArgumentException(
                    "Select a movable token of the selected opponent.");
        }

        BoardPosition before = token.getPosition();
        TokenState beforeState = token.getState();

        SurpriseResult result =
                surpriseService.resolveOpponentMove(
                        game,
                        token,
                        event.getOpponentRoll());

        complete(event);
        deterministicStates.clear();

        return afterMovement(
                token,
                before,
                beforeState,
                result.getMovementResult(),
                null);
    }

    /**
     * The main controller registers a special roll
     * with TurnManager before this method is called.
     */
    public LandingResolution resolveSpecialTurnMove(
            Game game,
            Move move) {

        return resolveSpecialTurnMove(game, pendingEvent, move);
    }

    public LandingResolution resolveSpecialTurnMove(
            Game game,
            PendingEvent expected,
            Move move) {

        PendingEvent event = requireEvent(
                game,
                expected,
                PendingEventType.SPECIAL_TURN);

        Objects.requireNonNull(move, "Move is required.");

        if (move.getToken().getOwner() != actingPlayer) {
            throw new IllegalArgumentException(
                    "Special move must use the acting player's token.");
        }

        requireSpecialRoll(game);

        Token token = move.getToken();

        SurpriseService.requireGameToken(game, token);

        BoardPosition before = token.getPosition();
        TokenState beforeState = token.getState();

        MoveResult movement =
                movementService.executeMove(game, move);

        complete(event);
        deterministicStates.clear();

        return afterMovement(
                token,
                before,
                beforeState,
                movement,
                null);
    }

    public LandingResolution completeSpecialTurnWithoutMove(
            Game game,
            PendingEvent expected) {

        PendingEvent event = requireEvent(
                game,
                expected,
                PendingEventType.SPECIAL_TURN);

        requireSpecialRoll(game);

        if (!movementService.getLegalMoves(
                game,
                game.getCurrentRoll()).isEmpty()) {

            throw new IllegalStateException(
                    "A legal special move is available.");
        }

        complete(event);

        return finish(
                List.of(),
                null,
                List.of("No legal move for the special roll."));
    }

    private static void requireSpecialRoll(Game game) {
        if (game.getCurrentRoll() == null
                || !game.getCurrentRoll().isSpecialRoll()) {

            throw new IllegalStateException(
                    "A registered special UltraBoost roll is required.");
        }
    }

    private LandingResolution inspectLanding(
            Game game,
            Token token,
            List<MoveResult> moves,
            QuestionAnswerResult answer) {

        if (token.getPosition() == null) {
            return finish(moves, answer, List.of());
        }

        if (!deterministicStates.add(
                snapshot(token, "INSPECT_LANDING"))) {

            return finish(
                    moves,
                    answer,
                    List.of(
                            "Deterministic landing cycle detected; "
                            + "the chain has ended."));
        }

        initialToken = token;
        initialState = token.getState();
        initialPosition = token.getPosition();

        Square square = game.getBoard().getSquare(
                token.getPosition());

        if (square.getType() == SquareType.QUESTION) {
            hadEvent = true;

            Optional<Question> question;

            try {
                question = questionService.selectQuestion(
                        square.getQuestionDifficulty());

            } catch (StorageException failure) {
                return finish(
                        moves,
                        answer,
                        List.of(
                                "Question unavailable: "
                                + failure.getMessage()));
            }

            if (question.isEmpty()) {
                return finish(
                        moves,
                        answer,
                        List.of(
                                "No question available for this level."));
            }

            // A fresh question draw starts a new segment.
            deterministicStates.clear();

            game.getTurnManager().beginSpecialEvent();

            PendingEvent next = new PendingEvent(
                    PendingEventType.QUESTION,
                    actingPlayer,
                    token,
                    question.get(),
                    null,
                    null);

            return waitFor(next, moves, answer, List.of());
        }

        if (square.getType() != SquareType.SURPRISE) {
            return finish(moves, answer, List.of());
        }

        hadEvent = true;

        SurpriseType type = surpriseService.drawSurprise();

        // A repeated square after a fresh draw is not
        // proof of a deterministic cycle.
        deterministicStates.clear();

        BoardPosition before = token.getPosition();
        TokenState beforeState = token.getState();

        game.getTurnManager().beginSpecialEvent();

        SurpriseResult surprise =
                surpriseService.applySurprise(
                        game,
                        token,
                        type);

        switch (type) {
            case MOVE_OPPONENT_BACK:
                if (getEligibleOpponents(game).isEmpty()) {
                    return finish(
                            moves,
                            answer,
                            List.of(
                                    "No opponent has a movable token."));
                }

                return waitFor(
                        new PendingEvent(
                                PendingEventType.OPPONENT_SELECTION,
                                actingPlayer,
                                token,
                                null,
                                null,
                                null),
                        moves,
                        answer,
                        List.of());

            case EXTRA_ULTRABOOST_ROLL:
                return waitFor(
                        new PendingEvent(
                                PendingEventType.SPECIAL_TURN,
                                actingPlayer,
                                token,
                                null,
                                null,
                                null),
                        moves,
                        answer,
                        List.of());

            case SKIP_NEXT_TURN:
                game.getTurnManager().scheduleSkipNextTurn(
                        actingPlayer);

                return finish(
                        moves,
                        answer,
                        List.of(
                                "The acting player will skip "
                                + "the next turn."));

            default:
                return afterMovement(
                        token,
                        before,
                        beforeState,
                        surprise.getMovementResult(),
                        answer);
        }
    }

    private LandingResolution afterMovement(
            Token token,
            BoardPosition before,
            TokenState beforeState,
            MoveResult movement,
            QuestionAnswerResult answer) {

        List<MoveResult> moves = movement == null
                ? List.of()
                : List.of(movement);

        boolean changed =
                beforeState != token.getState()
                || !Objects.equals(before, token.getPosition());

        if (!changed || token.getPosition() == null) {
            initialToken = token;
            initialState = token.getState();
            initialPosition = token.getPosition();

            return finish(moves, answer, List.of());
        }

        continuation = token;

        LandingResolution result = new LandingResolution(
                LandingStatus.CONTINUE_CHAIN,
                null,
                moves,
                answer,
                List.of());

        lastContinuation = result;

        return remember(result);
    }

    private LandingResolution waitFor(
            PendingEvent event,
            List<MoveResult> moves,
            QuestionAnswerResult answer,
            List<String> notices) {

        pendingEvent = event;

        return remember(new LandingResolution(
                LandingStatus.WAITING_FOR_INPUT,
                event,
                moves,
                answer,
                notices));
    }

    private LandingResolution finish(
            List<MoveResult> moves,
            QuestionAnswerResult answer,
            List<String> notices) {

        pendingEvent = null;
        continuation = null;
        lastContinuation = null;
        chainActive = false;

        LandingStatus status = hadEvent
                ? LandingStatus.CHAIN_COMPLETED
                : LandingStatus.NO_EVENT;

        return remember(new LandingResolution(
                status,
                null,
                moves,
                answer,
                notices));
    }

    private PendingEvent requireEvent(
            Game game,
            PendingEvent expected,
            PendingEventType type) {

        requireGame(game);

        if (pendingEvent == null
                || expected != pendingEvent
                || pendingEvent.getEventType() != type
                || pendingEvent.getPhase()
                        != PendingEventPhase.WAITING_FOR_INPUT) {

            throw new IllegalStateException(
                    "Wrong, stale or already completed event.");
        }

        return pendingEvent;
    }

    private void requireGame(Game game) {
        if (!chainActive
                || game == null
                || game != activeGame
                || game.getCurrentPlayer() != actingPlayer) {

            throw new IllegalStateException(
                    "This input does not belong to "
                    + "the active game and turn.");
        }
    }

    private void complete(PendingEvent event) {
        event.markResolving();
        event.markCompleted();
        pendingEvent = null;
    }

    private LandingResolution remember(
            LandingResolution resolution) {

        latestResolution = resolution;

        return resolution;
    }

    private ChainState snapshot(Token token, String action) {
        List<TokenSnapshot> tokens =
                activeGame.getPlayers().stream()
                        .flatMap(player ->
                                player.getTokens().stream())
                        .map(t -> new TokenSnapshot(
                                t.getId(),
                                t.getOwner().getColor(),
                                t.getState(),
                                t.getPosition()))
                        .toList();

        DiceRollResult roll = activeGame.getCurrentRoll();
        TurnManager turns = activeGame.getTurnManager();

        return new ChainState(
                tokens,
                actingPlayer.getColor(),
                token.getId(),
                action,
                turns.getPhase(),
                turns.getConsecutiveSixes(),
                turns.hasExtraRoll(),
                roll == null ? null : roll.getRegularValue(),
                roll == null ? null : roll.getMultiplierValue(),
                roll != null && roll.isSpecialRoll());
    }

    public void reset() {
        pendingEvent = null;
        latestResolution = null;
        activeGame = null;
        actingPlayer = null;

        continuation = null;
        lastContinuation = null;

        initialToken = null;
        initialPosition = null;
        initialState = null;

        chainActive = false;
        hadEvent = false;

        deterministicStates.clear();
        dispatchedMovements.clear();
    }
}