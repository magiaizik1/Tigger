
package Model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Validates and executes movement.
 *
 * Turn progression belongs to TurnManager.
 * Landing-event progression belongs to LandingResolver.
 */
public final class MovementService implements MoveAvailability {

    private static final Logger LOGGER =
            Logger.getLogger(MovementService.class.getName());

    private final RouteResolver routeResolver;
    private final BlockService blockService;
    private final CaptureService captureService;

    public MovementService(
            RouteResolver routeResolver,
            BlockService blockService,
            CaptureService captureService) {

        this.routeResolver = Objects.requireNonNull(
                routeResolver, "routeResolver is required");

        this.blockService = Objects.requireNonNull(
                blockService, "blockService is required");

        this.captureService = Objects.requireNonNull(
                captureService, "captureService is required");
    }

    @Override
    public boolean hasLegalMove(
            Game game, DiceRollResult roll) {

        return !getLegalMoves(game, roll).isEmpty();
    }

    /**
     * Also used by registerRoll before the turn manager enters
     * WAITING_FOR_SELECTION.
     */
    public List<Move> getLegalMoves(
            Game game, DiceRollResult roll) {

        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(roll, "roll is required");

        if (roll.getDifficulty() != game.getDifficulty()) {
            throw new IllegalArgumentException(
                    "Roll difficulty must match the game");
        }

        List<Move> full = new ArrayList<>();
        List<Move> partial = new ArrayList<>();

        for (Token token : game.getCurrentPlayer().getTokens()) {
            if (token.isFinished()
                    || (token.isInCastle()
                            && !roll.canExitCastle())) {
                continue;
            }

            MovePath path;

            MoveKind kind = roll.isSpecialRoll()
                    ? MoveKind.SPECIAL_TURN
                    : MoveKind.NORMAL;

            if (token.isInCastle()) {
                path = routeResolver.resolveCastleExit(
                        game.getBoard(), token);

                if (!roll.isSpecialRoll()) {
                    kind = MoveKind.CASTLE_EXIT;
                }
            } else {
                int steps = token.isOnHomePath()
                        ? roll.getHomePathSteps()
                        : roll.getCommonPathSteps();

                if (steps == 0
                        || steps > routeResolver.stepsToFinish(
                                game.getBoard(), token)) {
                    continue;
                }

                path = routeResolver.resolveForward(
                        game.getBoard(), token, steps);
            }

            Optional<BoardPosition> block =
                    blockService.findFirstBlock(
                            game,
                            token.getOwner(),
                            path);

            if (block.isEmpty()) {
                full.add(new Move(token, path, kind));
            } else if (!token.isInCastle()) {
                MovePath stopped = stopBeforeBlock(
                        game, token, path, block.get());

                if (!stopped.getTraversedPositions().isEmpty()) {
                    partial.add(new Move(token, stopped, kind));
                }
            }
        }

        // FR-22: offer partial movement only when no full
        // legal alternative exists.
        return List.copyOf(
                full.isEmpty() ? partial : full);
    }

    /**
     * Explains why a token cannot be selected.
     * This method does not modify the game or turn state.
     */
    public MoveValidation validateTokenSelection(
            Game game, Token token) {

        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(token, "token is required");

        if (!belongsToGame(game, token)
                || !game.getCurrentPlayer().ownsToken(token)) {

            return MoveValidation.failure(
                    MoveFailureReason.WRONG_PLAYER);
        }

        DiceRollResult roll = game.getCurrentRoll();

        if (game.getTurnManager().getPhase()
                    != TurnPhase.WAITING_FOR_SELECTION
                || roll == null
                || roll.isSpecialRoll()
                    != game.getTurnManager().isSpecialTurnActive()) {

            return MoveValidation.failure(
                    MoveFailureReason.WRONG_PHASE);
        }

        if (token.isFinished()) {
            return MoveValidation.failure(
                    MoveFailureReason.TOKEN_FINISHED);
        }

        if (token.isInCastle() && !roll.canExitCastle()) {
            return MoveValidation.failure(
                    MoveFailureReason.SIX_REQUIRED);
        }

        MovePath path;

        if (token.isInCastle()) {
            path = routeResolver.resolveCastleExit(
                    game.getBoard(), token);
        } else {
            int steps = token.isOnHomePath()
                    ? roll.getHomePathSteps()
                    : roll.getCommonPathSteps();

            if (steps > routeResolver.stepsToFinish(
                    game.getBoard(), token)) {

                return MoveValidation.failure(
                        MoveFailureReason.EXCEEDS_FINISH);
            }

            if (steps == 0) {
                return MoveValidation.failure(
                        MoveFailureReason.NO_LEGAL_MOVE);
            }

            path = routeResolver.resolveForward(
                    game.getBoard(), token, steps);
        }

        // A partial move offered by getLegalMoves is legal
        // even if the original full path contains a block.
        boolean selectable = getLegalMoves(game, roll)
                .stream()
                .anyMatch(move -> move.getToken() == token);

        if (selectable) {
            return MoveValidation.success();
        }

        if (blockService.findFirstBlock(
                game,
                token.getOwner(),
                path).isPresent()) {

            return MoveValidation.failure(
                    MoveFailureReason.BLOCKED);
        }

        return MoveValidation.failure(
                MoveFailureReason.NO_LEGAL_MOVE);
    }

    public MoveValidation validateMove(
            Game game, Move move) {

        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(move, "move is required");

        Token token = move.getToken();

        if (!belongsToGame(game, token)
                || !game.getCurrentPlayer().ownsToken(token)) {

            return MoveValidation.failure(
                    MoveFailureReason.WRONG_PLAYER);
        }

        if (token.isFinished()) {
            return MoveValidation.failure(
                    MoveFailureReason.TOKEN_FINISHED);
        }

        DiceRollResult roll = game.getCurrentRoll();

        if (game.getTurnManager().getPhase()
                    != TurnPhase.WAITING_FOR_SELECTION
                || roll == null
                || roll.isSpecialRoll()
                    != game.getTurnManager().isSpecialTurnActive()) {

            return MoveValidation.failure(
                    MoveFailureReason.WRONG_PHASE);
        }

        if (token.isInCastle() && !roll.canExitCastle()) {
            return MoveValidation.failure(
                    MoveFailureReason.SIX_REQUIRED);
        }

        // Invalid caller-supplied coordinates are an expected rejection.
        // Exceptions while calculating legal moves indicate broken model
        // state and must not be disguised as an ordinary invalid path.
        MovePath suppliedPath = move.getPath();
        if (suppliedPath.getTraversedPositions().stream()
                    .anyMatch(position -> !game.getBoard().containsPosition(position))
                || suppliedPath.getDestinationPosition() != null
                    && !game.getBoard().containsPosition(
                            suppliedPath.getDestinationPosition())) {
            return MoveValidation.failure(MoveFailureReason.INVALID_PATH);
        }

        try {
            if (!token.isInCastle()) {
                int steps = token.isOnHomePath()
                        ? roll.getHomePathSteps()
                        : roll.getCommonPathSteps();

                if (steps > routeResolver.stepsToFinish(
                        game.getBoard(), token)) {

                    return MoveValidation.failure(
                            MoveFailureReason.EXCEEDS_FINISH);
                }
            }

            List<Move> legal = getLegalMoves(game, roll);

            if (legal.stream().anyMatch(
                    candidate -> sameMove(candidate, move))) {

                return MoveValidation.success();
            }

            if (blockService.findFirstBlock(
                    game,
                    token.getOwner(),
                    move.getPath()).isPresent()) {

                return MoveValidation.failure(
                        MoveFailureReason.BLOCKED);
            }

            return MoveValidation.failure(
                    legal.isEmpty()
                            ? MoveFailureReason.NO_LEGAL_MOVE
                            : MoveFailureReason.INVALID_PATH);

        } catch (IllegalArgumentException
                | IllegalStateException exception) {
            LOGGER.log(Level.WARNING,
                    "Unexpected failure while validating a move", exception);
            throw exception;
        }
    }

    public MoveResult executeMove(Game game, Move move) {
        MoveValidation validation = validateMove(game, move);

        if (!validation.isValid()) {
            if (validation.getFailureReason()
                    == MoveFailureReason.WRONG_PHASE) {

                throw new IllegalStateException(
                        "Move rejected: "
                                + validation.getFailureReason());
            }

            throw new IllegalArgumentException(
                    "Move rejected: "
                            + validation.getFailureReason());
        }

        return apply(game, move);
    }

    /**
     * The planned three-argument API is retained for question effects.
     * Forced movement may move an opponent token.
     */
    public MoveResult executeEffectMove(
            Game game, Token token, int signedSteps) {

        return executeEffectMove(
                game,
                token,
                signedSteps,
                MoveKind.QUESTION_EFFECT);
    }

    /**
     * Allows surprise callers to identify the movement's origin.
     */
    public MoveResult executeEffectMove(
            Game game,
            Token token,
            int signedSteps,
            MoveKind kind) {

        if (kind != MoveKind.QUESTION_EFFECT
                && kind != MoveKind.SURPRISE_EFFECT) {

            throw new IllegalArgumentException(
                    "An effect move must identify a question or surprise");
        }

        requireEffect(game, token);

        if (token.isInCastle() || token.isFinished()) {
            throw new IllegalStateException(
                    "Effect movement requires a token on the board");
        }

        if (signedSteps == Integer.MIN_VALUE) {
            throw new IllegalArgumentException(
                    "Step magnitude is too large");
        }

        // D1: a forced movement exceeding the finish
        // completes without displacement or capture.
        if (signedSteps > 0
                && signedSteps > routeResolver.stepsToFinish(
                        game.getBoard(), token)) {

            MovePath unchangedPath = new MovePath(
                    List.of(),
                    token.getPosition(),
                    token.getState());

            return apply(
                    game,
                    new Move(token, unchangedPath, kind));
        }

        MovePath path = signedSteps < 0
                ? routeResolver.resolveBackward(
                        game.getBoard(),
                        token,
                        -signedSteps)
                : routeResolver.resolveForward(
                        game.getBoard(),
                        token,
                        signedSteps);

        Optional<BoardPosition> block =
                blockService.findFirstBlock(
                        game,
                        token.getOwner(),
                        path);

        if (block.isPresent()) {
            path = stopBeforeBlock(
                    game, token, path, block.get());
        }

        return apply(game, new Move(token, path, kind));
    }

    public MoveResult sendToCastle(Game game, Token token) {
        requireEffect(game, token);

        if (token.isFinished()) {
            throw new IllegalStateException(
                    "A finished token cannot return to its castle");
        }

        return apply(
                game,
                new Move(
                        token,
                        new MovePath(
                                List.of(),
                                null,
                                TokenState.CASTLE),
                        MoveKind.SURPRISE_EFFECT));
    }

    public MoveResult sendToFinish(Game game, Token token) {
        requireEffect(game, token);

        if (token.isInCastle() || token.isFinished()) {
            throw new IllegalStateException(
                    "Direct finish requires an active token");
        }

        return apply(
                game,
                new Move(
                        token,
                        new MovePath(
                                List.of(),
                                null,
                                TokenState.FINISHED),
                        MoveKind.SURPRISE_EFFECT));
    }

    private void requireEffect(Game game, Token token) {
        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(token, "token is required");

        if (!belongsToGame(game, token)) {
            throw new IllegalArgumentException(
                    "Token does not belong to this game");
        }

        TurnPhase phase = game.getTurnManager().getPhase();

        if (phase != TurnPhase.RESOLVING
                && phase != TurnPhase.WAITING_FOR_EVENT) {

            throw new IllegalStateException(
                    "Effects require an active landing-event phase");
        }
    }

    private boolean belongsToGame(Game game, Token token) {
        return game.getPlayers()
                .stream()
                .anyMatch(player ->
                        player == token.getOwner()
                                && player.getTokens()
                                        .stream()
                                        .anyMatch(candidate ->
                                                candidate == token));
    }

    private MovePath stopBeforeBlock(
            Game game,
            Token token,
            MovePath path,
            BoardPosition block) {

        int index = path.getTraversedPositions().indexOf(block);

        if (index < 0) {
            throw new IllegalArgumentException(
                    "Block is missing from the traversal");
        }

        List<BoardPosition> prefix =
                path.getTraversedPositions().subList(0, index);

        BoardPosition destination = prefix.isEmpty()
                ? token.getPosition()
                : prefix.get(prefix.size() - 1);

        TokenState state = prefix.isEmpty()
                ? token.getState()
                : game.getBoard()
                        .getPath(destination.pathId())
                        .isHomePath()
                                ? TokenState.HOME_PATH
                                : TokenState.COMMON_PATH;

        return new MovePath(prefix, destination, state);
    }

    private boolean sameMove(Move first, Move second) {
        MovePath a = first.getPath();
        MovePath b = second.getPath();

        return first.getToken() == second.getToken()
                && first.getMoveKind() == second.getMoveKind()
                && a.getDestinationState()
                        == b.getDestinationState()
                && Objects.equals(
                        a.getDestinationPosition(),
                        b.getDestinationPosition())
                && a.getTraversedPositions().equals(
                        b.getTraversedPositions());
    }

    private MoveResult apply(Game game, Move move) {
        Token token = move.getToken();
        MovePath path = move.getPath();

        boolean changed =
                token.getState() != path.getDestinationState()
                        || !Objects.equals(
                                token.getPosition(),
                                path.getDestinationPosition());

        switch (path.getDestinationState()) {
            case CASTLE ->
                    token.returnToCastle();

            case COMMON_PATH ->
                    token.enterCommonPath(
                            path.getDestinationPosition());

            case HOME_PATH ->
                    token.enterHomePath(
                            path.getDestinationPosition());

            case FINISHED ->
                    token.finish();
        }

        List<Token> captured =
                changed && token.isOnCommonPath()
                        ? captureService.captureAtDestination(
                                game, token)
                        : List.of();

        return new MoveResult(
                move,
                captured,
                token.getState(),
                token.getPosition());
    }
}
