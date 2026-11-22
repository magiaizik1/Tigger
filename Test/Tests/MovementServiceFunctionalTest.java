package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import Model.*;

/**
 * Functional component-integration tests using real movement,
 * routing, blocking and capture services.
 */
class MovementServiceFunctionalTest {

    private static final class Fixture {

        final RouteResolver routes = new RouteResolver();

        final MovementService service = new MovementService(
                routes,
                new BlockService(),
                new CaptureService());

        final Board board;

        final Player red =
                new Player("Red", PlayerColor.RED, 1);

        final Player blue =
                new Player("Blue", PlayerColor.BLUE, 5);

        final Game game;
        final Token token = red.getTokens().get(0);
        final Token opponent = blue.getTokens().get(0);
        final String outer;

        Fixture(Difficulty difficulty) {
            board = new BoardGenerator(new Random(42))
                    .createBoard(difficulty);

            game = new Game(
                    List.of(red, blue),
                    board,
                    difficulty,
                    service);

            outer = board.getStartPosition(PlayerColor.RED).pathId();
        }

        BoardPosition position(int index) {
            return new BoardPosition(outer, index);
        }

        BoardPosition home(int index) {
            return new BoardPosition(
                    BoardPath.homeId(PlayerColor.RED),
                    index);
        }

        DiceRollResult roll(int value) {
            return new DiceRollResult(
                    game.getDifficulty(),
                    value,
                    game.getDifficulty() == Difficulty.EASY ? null : 2);
        }

        Move select(Token selected) {
            return service.getLegalMoves(game, game.getCurrentRoll())
                    .stream()
                    .filter(move -> move.getToken() == selected)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError(
                            "Expected legal move for token "
                                    + selected.getId()));
        }

        void register(DiceRollResult roll) {
            assertEquals(
                    TurnOutcome.WAIT_FOR_SELECTION,
                    game.getTurnManager().registerRoll(game, roll),
                    "Fixture must have a selectable move");
        }

        // Perform a real move and enter the landing-resolution phase.
        void effectsPhase() {
            token.enterCommonPath(
                    board.getStartPosition(PlayerColor.RED));

            register(roll(1));

            MoveResult moved =
                    service.executeMove(game, select(token));

            game.getTurnManager().registerCompletedMovement(game, moved);
        }

        /**
         * Finds suitable input squares through Board's public API.
         * It does not use RouteResolver to calculate expected destinations.
         */
        BoardPosition destination(SquareType type) {
            for (BoardPath path : board.getCommonPaths()) {
                for (Square square : path.getSquares()) {
                    int index = square.getIndex();

                    if (square.getType() != type || index == 0) {
                        continue;
                    }

                    // Reachable RED intervals in the supplied board layouts.
                    boolean reachable = switch (game.getDifficulty()) {
                        case EASY ->
                                path.getId().equals(BoardPath.COMMON_52)
                                        && index >= 42
                                        && index <= 49;

                        case MEDIUM ->
                                (path.getId().equals(BoardPath.COMMON_64)
                                        && index <= 56)
                                        || path.getId().equals(
                                                BoardPath.COMMON_52);

                        case HARD ->
                                path.getId().equals(BoardPath.COMMON_72)
                                        && index <= 62;
                    };

                    Square previous = path.getSquare(index - 1);

                    if (reachable
                            && !(previous.getType() == SquareType.ARROW
                                    && previous.getOwnerColor()
                                            == PlayerColor.RED)) {

                        return square.getPosition();
                    }
                }
            }

            throw new AssertionError(
                    "Fixture contains no suitable "
                            + type + " destination");
        }
    }

    private record TokenSnapshot(
            int id,
            TokenState state,
            BoardPosition position) {
    }

    private record GameSnapshot(
            List<TokenSnapshot> tokens,
            Player player,
            TurnPhase phase,
            DiceRollResult roll,
            int sixes,
            boolean extraRoll,
            boolean specialActive,
            boolean specialPending) {
    }

    /*
     * Captures the public fields asserted by these tests.
     * This is not a complete transaction snapshot of the entire model.
     */
    private static GameSnapshot snapshot(Game game) {
        TurnManager turns = game.getTurnManager();

        return new GameSnapshot(
                game.getPlayers().stream()
                        .flatMap(player -> player.getTokens().stream())
                        .map(token -> new TokenSnapshot(
                                token.getId(),
                                token.getState(),
                                token.getPosition()))
                        .toList(),
                game.getCurrentPlayer(),
                turns.getPhase(),
                game.getCurrentRoll(),
                turns.getConsecutiveSixes(),
                turns.hasExtraRoll(),
                turns.isSpecialTurnActive(),
                turns.isSpecialTurnPending());
    }

    private static Move requested(
            Token token,
            BoardPosition destination,
            MoveKind kind) {

        return new Move(
                token,
                new MovePath(
                        List.of(destination),
                        destination,
                        TokenState.COMMON_PATH),
                kind);
    }

    @Test
    @DisplayName("FR-18: castle requires a regular six")
    void castleTokensHaveNoMoveWithoutSix() {
        for (Difficulty difficulty : Difficulty.values()) {
            castleTokensHaveNoMoveWithoutSix(difficulty);
        }
    }

    private void castleTokensHaveNoMoveWithoutSix(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        GameSnapshot before = snapshot(f.game);

        assertTrue(f.service.getLegalMoves(f.game, f.roll(5)).isEmpty());
        assertFalse(f.service.hasLegalMove(f.game, f.roll(5)));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("FR-18: six offers all four castle tokens without moving them")
    void sixOffersCastleExits() {
        for (Difficulty difficulty : Difficulty.values()) {
            sixOffersCastleExits(difficulty);
        }
    }

    private void sixOffersCastleExits(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        GameSnapshot before = snapshot(f.game);

        List<Move> moves =
                f.service.getLegalMoves(f.game, f.roll(6));

        assertEquals(4, moves.size());

        assertEquals(
                4,
                moves.stream().map(Move::getToken).distinct().count());

        for (Move move : moves) {
            assertTrue(f.red.ownsToken(move.getToken()));
            assertEquals(MoveKind.CASTLE_EXIT, move.getMoveKind());

            assertEquals(
                    f.board.getStartPosition(PlayerColor.RED),
                    move.getPath().getDestinationPosition());
        }

        assertTrue(f.service.hasLegalMove(f.game, f.roll(6)));
        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("FR-18: executing a castle exit changes only that token")
    void executeCastleExitDoesNotAdvanceTurn() {
        for (Difficulty difficulty : Difficulty.values()) {
            executeCastleExitDoesNotAdvanceTurn(difficulty);
        }
    }

    private void executeCastleExitDoesNotAdvanceTurn(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);
        f.register(f.roll(6));

        Move move = f.select(f.token);
        GameSnapshot beforeValidation = snapshot(f.game);

        assertTrue(f.service.validateMove(f.game, move).isValid());
        assertEquals(beforeValidation, snapshot(f.game));

        MoveResult result = f.service.executeMove(f.game, move);

        assertEquals(
                f.board.getStartPosition(PlayerColor.RED),
                f.token.getPosition());

        assertEquals(
                TokenState.COMMON_PATH,
                result.getResultingState());

        assertSame(move, result.getMove());
        assertTrue(result.getCapturedTokens().isEmpty());

        assertEquals(
                3,
                f.red.getTokens().stream()
                        .filter(Token::isInCastle)
                        .count());

        assertTrue(
                f.blue.getTokens().stream().allMatch(Token::isInCastle));

        assertSame(f.red, f.game.getCurrentPlayer());

        assertEquals(
                TurnPhase.WAITING_FOR_SELECTION,
                f.game.getTurnManager().getPhase());

        assertSame(beforeValidation.roll(), f.game.getCurrentRoll());
    }

    @Test
    @DisplayName("FR-10-12/18: common-path movement uses the correct multiplier")
    void commonPathMovementUsesExpectedSteps() {
        for (Difficulty difficulty : Difficulty.values()) {
            commonPathMovementUsesExpectedSteps(difficulty);
        }
    }

    private void commonPathMovementUsesExpectedSteps(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);

        f.token.enterCommonPath(new BoardPosition(
                f.outer,
                difficulty == Difficulty.EASY ? 1 : 0));

        Integer multiplier = switch (difficulty) {
            case EASY -> null;
            case MEDIUM -> 3;
            case HARD -> 4;
        };

        int expectedSteps = switch (difficulty) {
            case EASY -> 3;
            case MEDIUM -> 6;
            case HARD -> 9;
        };

        int start = f.token.getPosition().squareIndex();

        f.register(new DiceRollResult(difficulty, 3, multiplier));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(
                f.position(start + expectedSteps),
                f.token.getPosition());

        assertEquals(
                expectedSteps,
                result.getMove().getPath()
                        .getTraversedPositions().size());

        assertEquals(
                f.token.getPosition(),
                result.getResultingPosition());
    }

    @Test
    @DisplayName("FR-10-12: multiplier one gives no common-path movement")
    void zeroMultiplierOffersNoCommonMovement() {
        for (Difficulty difficulty :
                new Difficulty[] {Difficulty.MEDIUM, Difficulty.HARD}) {

            zeroMultiplierOffersNoCommonMovement(difficulty);
        }
    }

    private void zeroMultiplierOffersNoCommonMovement(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);
        f.token.enterCommonPath(f.position(1));

        DiceRollResult roll =
                new DiceRollResult(difficulty, 3, 1);

        GameSnapshot before = snapshot(f.game);

        assertTrue(f.service.getLegalMoves(f.game, roll).isEmpty());
        assertFalse(f.service.hasLegalMove(f.game, roll));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("FR-18: regular six allows castle exit with zero movement multiplier")
    void zeroMultiplierDoesNotPreventSixCastleExit() {
        for (Difficulty difficulty :
                new Difficulty[] {Difficulty.MEDIUM, Difficulty.HARD}) {

            zeroMultiplierDoesNotPreventSixCastleExit(difficulty);
        }
    }

    private void zeroMultiplierDoesNotPreventSixCastleExit(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);

        DiceRollResult roll =
                new DiceRollResult(difficulty, 6, 1);

        assertEquals(
                4,
                f.service.getLegalMoves(f.game, roll).size());

        f.register(roll);
        f.service.executeMove(f.game, f.select(f.token));

        assertEquals(
                f.board.getStartPosition(PlayerColor.RED),
                f.token.getPosition());
    }

    @Test
    @DisplayName("FR-25: home movement ignores the multiplier")
    void homeUsesRegularDieOnly() {
        for (Difficulty difficulty : Difficulty.values()) {
            homeUsesRegularDieOnly(difficulty);
        }
    }

    private void homeUsesRegularDieOnly(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        f.token.enterHomePath(f.home(0));

        Integer multiplier = switch (difficulty) {
            case EASY -> null;
            case MEDIUM -> 3;
            case HARD -> 6;
        };

        f.register(new DiceRollResult(difficulty, 2, multiplier));
        f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.home(2), f.token.getPosition());
        assertEquals(TokenState.HOME_PATH, f.token.getState());
    }

    @Test
    @DisplayName("FR-25: home movement remains available with zero movement multiplier")
    void homeMovesEvenWhenCommonMultiplierIsZero() {
        for (Difficulty difficulty :
                new Difficulty[] {Difficulty.MEDIUM, Difficulty.HARD}) {

            homeMovesEvenWhenCommonMultiplierIsZero(difficulty);
        }
    }

    private void homeMovesEvenWhenCommonMultiplierIsZero(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);
        f.token.enterHomePath(f.home(0));

        f.register(new DiceRollResult(difficulty, 2, 1));
        f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.home(2), f.token.getPosition());
    }

    @Test
    @DisplayName("FR-24: exact finish yields FINISHED and a null position")
    void exactFinishCompletesToken() {
        for (Difficulty difficulty : Difficulty.values()) {
            exactFinishCompletesToken(difficulty);
        }
    }

    private void exactFinishCompletesToken(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        f.token.enterHomePath(f.home(3));

        f.register(f.roll(2));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertTrue(f.token.isFinished());
        assertNull(f.token.getPosition());
        assertEquals(TokenState.FINISHED, result.getResultingState());
        assertNull(result.getResultingPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("FR-24: overshooting finish is not a legal move")
    void overshootDoesNotBecomeALegalMove() {
        for (Difficulty difficulty : Difficulty.values()) {
            overshootDoesNotBecomeALegalMove(difficulty);
        }
    }

    private void overshootDoesNotBecomeALegalMove(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);
        f.token.enterHomePath(f.home(3));

        GameSnapshot before = snapshot(f.game);

        assertTrue(
                f.service.getLegalMoves(f.game, f.roll(3)).isEmpty());

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("FR-22: stop before a block when no full alternative exists")
    void blockedMoveStopsBeforeBlockWithoutCapturingIt() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(43));
        f.blue.getTokens().get(1).enterCommonPath(f.position(43));

        f.register(f.roll(3));

        Move move = f.select(f.token);

        assertEquals(
                f.position(42),
                move.getPath().getDestinationPosition());

        assertEquals(
                List.of(f.position(42)),
                move.getPath().getTraversedPositions());

        MoveResult result = f.service.executeMove(f.game, move);

        assertEquals(f.position(42), f.token.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
        assertEquals(f.position(43), f.opponent.getPosition());
    }

    @Test
    @DisplayName("FR-22: a full legal alternative suppresses partial moves")
    void fullAlternativeTakesPriorityOverPartialMovement() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));

        Token alternative = f.red.getTokens().get(1);
        alternative.enterCommonPath(f.position(45));

        f.opponent.enterCommonPath(f.position(43));
        f.blue.getTokens().get(1).enterCommonPath(f.position(43));

        List<Move> moves =
                f.service.getLegalMoves(f.game, f.roll(3));

        assertEquals(1, moves.size());
        assertSame(alternative, moves.get(0).getToken());

        assertEquals(
                f.position(48),
                moves.get(0).getPath().getDestinationPosition());
    }

    @Test
    @DisplayName("FR-21-22: an adjacent block offers no zero-distance move")
    void adjacentBlockLeavesNoLegalMove() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(42));
        f.blue.getTokens().get(1).enterCommonPath(f.position(42));

        assertTrue(
                f.service.getLegalMoves(f.game, f.roll(3)).isEmpty());
    }

    @Test
    @DisplayName("FR-21-22: a player may pass through their own block")
    void ownDoubleBlockDoesNotPreventMovement() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));
        f.red.getTokens().get(1).enterCommonPath(f.position(43));
        f.red.getTokens().get(2).enterCommonPath(f.position(43));

        f.register(f.roll(3));
        f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.position(44), f.token.getPosition());

        assertEquals(
                f.position(43),
                f.red.getTokens().get(1).getPosition());
    }

    @Test
    @DisplayName("FR-19: landing captures an opponent and returns it to castle")
    void capturesAtUnprotectedDestination() {
        Fixture f = new Fixture(Difficulty.EASY);

        BoardPosition destination =
                f.destination(SquareType.NORMAL);

        f.token.enterCommonPath(
                f.position(destination.squareIndex() - 1));

        f.opponent.enterCommonPath(destination);
        f.register(f.roll(1));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(destination, f.token.getPosition());
        assertEquals(List.of(f.opponent), result.getCapturedTokens());
        assertTrue(f.opponent.isInCastle());
        assertNull(f.opponent.getPosition());
    }

    @Test
    @DisplayName("FR-19: passing an opponent does not capture it")
    void capturesOnlyAtDestination() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(42));

        f.register(f.roll(3));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.position(44), f.token.getPosition());
        assertEquals(f.position(42), f.opponent.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("FR-19/30: question squares allow capture")
    void questionDestinationAllowsCaptureBeforeLandingEvents() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        BoardPosition destination =
                f.destination(SquareType.QUESTION);

        f.token.enterCommonPath(new BoardPosition(
                destination.pathId(),
                destination.squareIndex() - 1));

        f.opponent.enterCommonPath(destination);
        f.register(f.roll(1));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(List.of(f.opponent), result.getCapturedTokens());
        assertTrue(f.opponent.isInCastle());
        assertEquals(destination, f.token.getPosition());
    }

    @Test
    @DisplayName("FR-20/27: surprise squares are protected")
    void surpriseDestinationDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        BoardPosition destination =
                f.destination(SquareType.SURPRISE);

        f.token.enterCommonPath(new BoardPosition(
                destination.pathId(),
                destination.squareIndex() - 1));

        f.opponent.enterCommonPath(destination);
        f.register(f.roll(1));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(destination, f.opponent.getPosition());
        assertEquals(destination, f.token.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("FR-20: start squares protect an opponent")
    void startDestinationDoesNotCapture() {
        for (Difficulty difficulty : Difficulty.values()) {
            startDestinationDoesNotCapture(difficulty);
        }
    }

    private void startDestinationDoesNotCapture(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);

        BoardPosition destination =
                f.board.getStartPosition(PlayerColor.BLUE);

        f.token.enterCommonPath(new BoardPosition(
                destination.pathId(),
                destination.squareIndex() - 1));

        f.opponent.enterCommonPath(destination);
        f.register(f.roll(1));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(destination, f.opponent.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("FR-20: safe squares protect an opponent")
    void safeDestinationDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        BoardPosition destination =
                f.destination(SquareType.SAFE);

        f.token.enterCommonPath(new BoardPosition(
                destination.pathId(),
                destination.squareIndex() - 1));

        f.opponent.enterCommonPath(destination);
        f.register(f.roll(1));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(destination, f.opponent.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("Rejecting an opponent's move preserves the checked state")
    void wrongPlayerMoveIsRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(45));

        f.register(f.roll(1));

        Move wrong =
                requested(f.opponent, f.position(46), MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.WRONG_PLAYER,
                f.service.validateMove(f.game, wrong).getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, wrong));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("Movement cannot execute before an active selection phase")
    void wrongPhaseMoveIsRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));

        Move move =
                requested(f.token, f.position(42), MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.WRONG_PHASE,
                f.service.validateMove(f.game, move).getFailureReason());

        assertThrows(
                IllegalStateException.class,
                () -> f.service.executeMove(f.game, move));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("A forged path is rejected without changing the checked state")
    void inventedDestinationIsRejected() {
        Fixture f = new Fixture(Difficulty.EASY);

        f.token.enterCommonPath(f.position(41));
        f.register(f.roll(1));

        Move forged =
                requested(f.token, f.position(45), MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertFalse(f.service.validateMove(f.game, forged).isValid());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, forged));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("Finished tokens are excluded while another token can move")
    void finishedTokenCannotMove() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.finish();

        Token other = f.red.getTokens().get(1);
        other.enterCommonPath(f.position(41));

        f.register(f.roll(1));

        Move request =
                requested(f.token, f.position(42), MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.TOKEN_FINISHED,
                f.service.validateMove(f.game, request).getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, request));

        assertTrue(
                f.service.getLegalMoves(f.game, f.game.getCurrentRoll())
                        .stream()
                        .noneMatch(move -> move.getToken() == f.token));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("FR-27/32: forced opponent movement stops at its start")
    void effectCanMoveOpponentAndClampsAtItsStart() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        BoardPosition blueStart =
                f.board.getStartPosition(PlayerColor.BLUE);

        f.opponent.enterCommonPath(new BoardPosition(
                blueStart.pathId(),
                blueStart.squareIndex() + 1));

        MoveResult result = f.service.executeEffectMove(
                f.game,
                f.opponent,
                -3,
                MoveKind.SURPRISE_EFFECT);

        assertEquals(blueStart, f.opponent.getPosition());
        assertEquals(TokenState.COMMON_PATH, f.opponent.getState());

        assertEquals(
                MoveKind.SURPRISE_EFFECT,
                result.getMove().getMoveKind());

        assertSame(f.red, f.game.getCurrentPlayer());

        assertEquals(
                TurnPhase.RESOLVING,
                f.game.getTurnManager().getPhase());
    }

    @Test
    @DisplayName("FR-19/32: backward effects capture on an unprotected square")
    void backwardEffectCapturesAtDestination() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        BoardPosition destination =
                f.destination(SquareType.NORMAL);

        f.token.enterCommonPath(
                f.position(destination.squareIndex() + 1));

        f.opponent.enterCommonPath(destination);

        MoveResult result =
                f.service.executeEffectMove(f.game, f.token, -1);

        assertEquals(destination, f.token.getPosition());
        assertEquals(List.of(f.opponent), result.getCapturedTokens());
        assertTrue(f.opponent.isInCastle());

        assertEquals(
                MoveKind.QUESTION_EFFECT,
                result.getMove().getMoveKind());
    }

    @Test
    @Tag("po-decision")
    @Disabled("D1 requires PO approval before becoming an acceptance criterion")
    @DisplayName("D1 proposed policy: backward effects stop before a block")
    void backwardEffectStopsBeforeBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(46));
        f.opponent.enterCommonPath(f.position(44));
        f.blue.getTokens().get(1).enterCommonPath(f.position(44));

        MoveResult result =
                f.service.executeEffectMove(f.game, f.token, -3);

        assertEquals(f.position(45), f.token.getPosition());

        assertEquals(
                List.of(f.position(45)),
                result.getMove().getPath().getTraversedPositions());

        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @Tag("po-decision")
    @Disabled("D1 requires PO approval before becoming an acceptance criterion")
    @DisplayName("D1 proposed policy: an adjacent block gives no displacement")
    void blockedEffectWithoutDisplacementDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(46));
        f.opponent.enterCommonPath(f.position(45));
        f.blue.getTokens().get(1).enterCommonPath(f.position(45));

        GameSnapshot before = snapshot(f.game);

        MoveResult result =
                f.service.executeEffectMove(f.game, f.token, -3);

        assertTrue(
                result.getMove().getPath()
                        .getTraversedPositions().isEmpty());

        assertTrue(result.getCapturedTokens().isEmpty());
        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    @DisplayName("Zero-distance effects do not cause a new capture")
    void zeroDistanceEffectDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        BoardPosition destination =
                f.destination(SquareType.NORMAL);

        f.token.enterCommonPath(destination);
        f.opponent.enterCommonPath(destination);

        GameSnapshot before = snapshot(f.game);

        MoveResult result =
                f.service.executeEffectMove(f.game, f.token, 0);

        assertTrue(result.getCapturedTokens().isEmpty());
        assertEquals(before, snapshot(f.game));
    }

    @Test
    @DisplayName("FR-27: direct finish bypasses remaining distance")
    void directFinishUsesSurpriseMovementKind() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        MoveResult result =
                f.service.sendToFinish(f.game, f.token);

        assertTrue(f.token.isFinished());
        assertNull(result.getResultingPosition());
        assertEquals(TokenState.FINISHED, result.getResultingState());

        assertEquals(
                MoveKind.SURPRISE_EFFECT,
                result.getMove().getMoveKind());

        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("FR-27: return to castle clears the token position")
    void returnToCastleClearsPosition() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        MoveResult result =
                f.service.sendToCastle(f.game, f.token);

        assertTrue(f.token.isInCastle());
        assertNull(f.token.getPosition());
        assertEquals(TokenState.CASTLE, result.getResultingState());
        assertNull(result.getResultingPosition());

        assertEquals(
                MoveKind.SURPRISE_EFFECT,
                result.getMove().getMoveKind());

        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    @DisplayName("FR-27: special UltraBoost movement works in every difficulty")
    void specialRollUsesUltraBoostInEveryDifficulty() {
        for (Difficulty difficulty : Difficulty.values()) {
            specialRollUsesUltraBoostInEveryDifficulty(difficulty);
        }
    }

    private void specialRollUsesUltraBoostInEveryDifficulty(
            Difficulty difficulty) {

        Fixture f = new Fixture(difficulty);
        f.effectsPhase();

        f.game.getTurnManager().scheduleSpecialTurn();
        f.game.getTurnManager().completeSpecialEvents(f.game);

        f.token.enterCommonPath(new BoardPosition(f.outer, 1));

        f.register(new DiceRollResult(
                difficulty,
                3,
                5,
                RollKind.SPECIAL));

        Move move = f.select(f.token);

        assertEquals(MoveKind.SPECIAL_TURN, move.getMoveKind());

        f.service.executeMove(f.game, move);

        assertEquals(f.position(13), f.token.getPosition());
    }

    @Test
    @Tag("api-contract")
    void effectsOutsideLandingPhaseAreRejected() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        GameSnapshot before = snapshot(f.game);

        assertThrows(
                IllegalStateException.class,
                () -> f.service.executeEffectMove(f.game, f.token, 1));

        assertThrows(
                IllegalStateException.class,
                () -> f.service.sendToCastle(f.game, f.token));

        assertThrows(
                IllegalStateException.class,
                () -> f.service.sendToFinish(f.game, f.token));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void foreignTokenCannotReceiveEffects() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        Token foreign = new Player(
                "Foreign",
                PlayerColor.GREEN,
                100).getTokens().get(0);

        foreign.enterCommonPath(f.position(41));

        GameSnapshot before = snapshot(f.game);

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeEffectMove(f.game, foreign, 1));

        assertEquals(f.position(41), foreign.getPosition());
        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void incompatibleRollIsRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);
        GameSnapshot before = snapshot(f.game);

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.getLegalMoves(
                        f.game,
                        new DiceRollResult(Difficulty.MEDIUM, 3, 2)));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void invalidEffectArgumentsAreRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        GameSnapshot before = snapshot(f.game);

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeEffectMove(
                        f.game,
                        f.token,
                        Integer.MIN_VALUE));

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeEffectMove(
                        f.game,
                        f.token,
                        1,
                        MoveKind.NORMAL));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void constructorRejectsMissingDependencies() {
        assertThrows(
                NullPointerException.class,
                () -> new MovementService(
                        null,
                        new BlockService(),
                        new CaptureService()));

        assertThrows(
                NullPointerException.class,
                () -> new MovementService(
                        new RouteResolver(),
                        null,
                        new CaptureService()));

        assertThrows(
                NullPointerException.class,
                () -> new MovementService(
                        new RouteResolver(),
                        new BlockService(),
                        null));
    }
}