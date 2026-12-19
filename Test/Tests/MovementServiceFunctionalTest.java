package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import Model.*;

/**
 * Black-box functional checks for MovementService's public contract.
 * Real routing, blocking and capture services participate.
 */
class MovementServiceFunctionalTest {

    @Test
    void blockAtTheIntendedDestinationStopsTheMoverBeforeBothOccupants() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(44));
        f.blue.getTokens().get(1).enterCommonPath(f.position(44));
        f.register(f.roll(3));

        MoveResult moved =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.position(43), f.token.getPosition());

        assertEquals(
                List.of(f.position(42), f.position(43)),
                moved.getMove().getPath().getTraversedPositions());

        assertTrue(moved.getCapturedTokens().isEmpty());
        assertEquals(f.position(44), f.opponent.getPosition());

        assertEquals(
                f.position(44),
                f.blue.getTokens().get(1).getPosition());
    }

    @Test
    void everyOfferedMixedStateMoveIsValidAndExecutableOnAnIndependentFixture() {
        for (boolean useHome : new boolean[] {false, true}) {
            Fixture f = new Fixture(Difficulty.EASY);
            f.token.enterCommonPath(f.position(41));

            Token home = f.red.getTokens().get(1);
            home.enterHomePath(f.home(0));

            f.red.getTokens().get(2).finish();
            f.register(f.roll(2));

            assertTrue(
                    f.service.hasLegalMove(
                            f.game, f.game.getCurrentRoll()));

            List<Move> moves = f.service.getLegalMoves(
                    f.game, f.game.getCurrentRoll());

            assertEquals(2, moves.size());

            for (Move move : moves) {
                assertTrue(
                        f.service.validateMove(f.game, move).isValid());
            }

            Token selected = useHome ? home : f.token;

            BoardPosition independentExpected =
                    useHome ? f.home(2) : f.position(43);

            Move chosen = moves.stream()
                    .filter(move -> move.getToken() == selected)
                    .findFirst()
                    .orElseThrow();

            MoveResult moved =
                    f.service.executeMove(f.game, chosen);

            assertEquals(independentExpected, selected.getPosition());
            assertEquals(independentExpected, moved.getResultingPosition());

            assertEquals(
                    useHome ? f.position(41) : f.home(0),
                    useHome ? f.token.getPosition() : home.getPosition());
        }
    }

    @Test
    void actualMovementAcrossAForeignArrowStaysOnItsRing() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.token.enterCommonPath(f.position(8));
        f.register(new DiceRollResult(Difficulty.MEDIUM, 2, 2));

        MoveResult moved =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(
                List.of(f.position(9), f.position(10)),
                moved.getMove().getPath().getTraversedPositions());

        assertEquals(f.position(10), f.token.getPosition());
        assertEquals(TokenState.COMMON_PATH, f.token.getState());
    }

    @Test
    void signedEffectsRespectHomeEntryBoundaryWithoutChangingThePlayer() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.effectsPhase();

        f.token.enterCommonPath(
                TestBoards.pos(BoardPath.COMMON_52, 51));

        MoveResult forward =
                f.service.executeEffectMove(f.game, f.token, 2);

        assertEquals(f.home(1), f.token.getPosition());

        assertEquals(
                List.of(f.home(0), f.home(1)),
                forward.getMove().getPath().getTraversedPositions());

        assertEquals(TokenState.HOME_PATH, f.token.getState());

        MoveResult backward =
                f.service.executeEffectMove(f.game, f.token, -2);

        assertEquals(f.home(0), f.token.getPosition());

        assertEquals(
                List.of(f.home(0)),
                backward.getMove().getPath().getTraversedPositions());

        assertEquals(TokenState.HOME_PATH, f.token.getState());
        assertSame(f.red, f.game.getCurrentPlayer());
    }

    @Test
    void specialMovementAppliesBothBlockingAndCaptureRules() {
        for (boolean blocked : new boolean[] {false, true}) {
            Fixture f = new Fixture(Difficulty.EASY);
            f.effectsPhase();

            f.game.getTurnManager().scheduleSpecialTurn();
            f.game.getTurnManager().completeSpecialEvents(f.game);

            f.token.enterCommonPath(f.position(41));
            f.opponent.enterCommonPath(
                    f.position(blocked ? 43 : 44));

            if (blocked) {
                f.blue.getTokens().get(1)
                        .enterCommonPath(f.position(43));
            }

            f.register(
                    new DiceRollResult(
                            Difficulty.EASY, 3, 2, RollKind.SPECIAL));

            MoveResult moved =
                    f.service.executeMove(f.game, f.select(f.token));

            assertEquals(
                    f.position(blocked ? 42 : 44),
                    f.token.getPosition());

            assertEquals(
                    blocked ? List.of() : List.of(f.opponent),
                    moved.getCapturedTokens());

            assertEquals(
                    MoveKind.SPECIAL_TURN,
                    moved.getMove().getMoveKind());

            assertSame(f.red, f.game.getCurrentPlayer());
        }
    }

    @Test
    void directTransfersFromHomeDoNotChangeUnrelatedTokens() {
        for (boolean finish : new boolean[] {false, true}) {
            Fixture f = new Fixture(Difficulty.MEDIUM);
            f.effectsPhase();

            f.token.enterHomePath(f.home(2));
            f.opponent.enterCommonPath(f.position(4));

            MoveResult moved = finish
                    ? f.service.sendToFinish(f.game, f.token)
                    : f.service.sendToCastle(f.game, f.token);

            assertEquals(
                    finish ? TokenState.FINISHED : TokenState.CASTLE,
                    f.token.getState());

            assertNull(f.token.getPosition());
            assertTrue(moved.getCapturedTokens().isEmpty());
            assertEquals(f.position(4), f.opponent.getPosition());

            assertTrue(
                    f.red.getTokens().subList(1, 4).stream()
                            .allMatch(Token::isInCastle));

            assertSame(f.red, f.game.getCurrentPlayer());
        }
    }

    @Test
    void effectsAndDirectFinishRejectIneligibleTokensWithoutMovingOtherTokens() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        Token castle = f.red.getTokens().get(1);
        Token finished = f.red.getTokens().get(2);
        finished.finish();

        Token foreign = new Player(
                "Foreign", PlayerColor.GREEN, 100)
                .getTokens().get(0);

        foreign.enterCommonPath(f.position(41));

        GameSnapshot before = snapshot(f.game);

        TokenSnapshot foreignBefore = new TokenSnapshot(
                foreign.getId(),
                foreign.getState(),
                foreign.getPosition());

        for (Token token : List.of(castle, finished, foreign)) {
            assertRejected(
                    () -> f.service.executeEffectMove(
                            f.game, token, 1));

            assertRejected(
                    () -> f.service.sendToFinish(f.game, token));
        }

        assertRejected(
                () -> f.service.sendToCastle(f.game, finished));

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.sendToCastle(f.game, foreign));

        assertEquals(
                foreignBefore,
                new TokenSnapshot(
                        foreign.getId(),
                        foreign.getState(),
                        foreign.getPosition()));

        assertEquals(before, snapshot(f.game));
    }

    /** I2-M2: independently expected moves in a mixed token population. */
    @Test
    void mixedTokenStatesOfferOnlyIndependentlyExpectedMoves() {
        for (int die : new int[] {3, 6}) {
            Fixture f = new Fixture(Difficulty.EASY);
            Token common = f.red.getTokens().get(1);
            Token home = f.red.getTokens().get(2);

            f.red.getTokens().get(3).finish();
            common.enterCommonPath(f.position(41));
            home.enterHomePath(f.home(1));
            f.opponent.enterCommonPath(f.position(45));

            List<Move> moves =
                    f.service.getLegalMoves(f.game, f.roll(die));

            assertEquals(2, moves.size());

            assertTrue(
                    moves.stream().allMatch(
                            move -> f.red.ownsToken(move.getToken())));

            assertTrue(
                    moves.stream().anyMatch(move ->
                            move.getToken() == common
                                    && move.getPath()
                                            .getDestinationPosition()
                                            .equals(f.position(41 + die))));

            if (die == 3) {
                assertTrue(
                        moves.stream().anyMatch(move ->
                                move.getToken() == home
                                        && move.getPath()
                                                .getDestinationPosition()
                                                .equals(f.home(4))));
            } else {
                assertTrue(
                        moves.stream().anyMatch(move ->
                                move.getToken() == f.token
                                        && move.getPath()
                                                .getDestinationPosition()
                                                .equals(
                                                        f.board.getStartPosition(
                                                                PlayerColor.RED))));
            }
        }
    }

    @Test
    void zeroCommonMovementStillOffersTheHomeTokenAndExcludesOpponents() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.token.enterCommonPath(f.position(1));

        Token home = f.red.getTokens().get(1);
        home.enterHomePath(f.home(0));

        f.red.getTokens().get(2).finish();
        f.opponent.enterCommonPath(f.position(4));

        DiceRollResult roll =
                new DiceRollResult(Difficulty.MEDIUM, 2, 1);

        List<Move> moves =
                f.service.getLegalMoves(f.game, roll);

        assertTrue(f.service.hasLegalMove(f.game, roll));
        assertEquals(1, moves.size());
        assertSame(home, moves.get(0).getToken());

        assertEquals(
                f.home(2),
                moves.get(0).getPath().getDestinationPosition());
    }

    @Test
    void effectiveSixStepsDoNotPermitCastleExitWithoutARegularSix() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        f.red.getTokens().get(1)
                .enterCommonPath(f.position(0));

        f.register(
                new DiceRollResult(Difficulty.MEDIUM, 3, 3));

        Move exit = new Move(
                f.token,
                new MovePath(
                        List.of(f.position(0)),
                        f.position(0),
                        TokenState.COMMON_PATH),
                MoveKind.CASTLE_EXIT);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.SIX_REQUIRED,
                f.service.validateMove(f.game, exit)
                        .getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, exit));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    void finishBoundaryWithThreeRemainingAllowsTwoStepsOfProgress() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);
            f.token.enterHomePath(f.home(2));
            f.register(f.roll(2));

            MoveResult moved =
                    f.service.executeMove(f.game, f.select(f.token));

            assertEquals(f.home(4), moved.getResultingPosition());
            assertEquals(TokenState.HOME_PATH, f.token.getState());
        }
    }

    @Test
    void anOvershootingHomeTokenDoesNotSuppressAnotherLegalMove() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterHomePath(f.home(3));

        Token alternative = f.red.getTokens().get(1);
        alternative.enterCommonPath(f.position(41));

        List<Move> moves =
                f.service.getLegalMoves(f.game, f.roll(3));

        assertEquals(1, moves.size());
        assertSame(alternative, moves.get(0).getToken());

        assertEquals(
                f.position(44),
                moves.get(0).getPath().getDestinationPosition());
    }

    @Test
    void staleForeignAndWrongKindMovesAreRejectedWithoutChangingCheckedState() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));
        f.register(f.roll(1));

        Move stale = f.select(f.token);
        f.token.enterCommonPath(f.position(43));

        Token outsider = new Player(
                "Outsider", PlayerColor.GREEN, 100)
                .getTokens().get(0);

        outsider.enterCommonPath(f.position(41));

        Move valid = f.select(f.token);

        List<Move> rejected = List.of(
                stale,
                requested(
                        outsider,
                        f.position(42),
                        MoveKind.NORMAL),
                new Move(
                        valid.getToken(),
                        valid.getPath(),
                        MoveKind.QUESTION_EFFECT));

        List<MoveFailureReason> reasons = List.of(
                MoveFailureReason.INVALID_PATH,
                MoveFailureReason.WRONG_PLAYER,
                MoveFailureReason.INVALID_PATH);

        for (int i = 0; i < rejected.size(); i++) {
            Move move = rejected.get(i);
            GameSnapshot before = snapshot(f.game);

            TokenSnapshot foreignBefore = new TokenSnapshot(
                    outsider.getId(),
                    outsider.getState(),
                    outsider.getPosition());

            assertEquals(
                    reasons.get(i),
                    f.service.validateMove(f.game, move)
                            .getFailureReason());

            assertThrows(
                    IllegalArgumentException.class,
                    () -> f.service.executeMove(f.game, move));

            assertEquals(before, snapshot(f.game));

            assertEquals(
                    foreignBefore,
                    new TokenSnapshot(
                            outsider.getId(),
                            outsider.getState(),
                            outsider.getPosition()));
        }
    }

    @Test
    void aForgedIntermediateRouteCannotBypassAnOpponentBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(43));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(43));

        f.register(f.roll(3));

        // Geometry is valid. The opponent block rejects the full move.
        Move throughBlock = new Move(
                f.token,
                new MovePath(
                        List.of(
                                f.position(42),
                                f.position(43),
                                f.position(44)),
                        f.position(44),
                        TokenState.COMMON_PATH),
                MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.BLOCKED,
                f.service.validateMove(f.game, throughBlock)
                        .getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, throughBlock));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    void firstOfMultipleBlocksDeterminesTheStoppingSquare() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        for (int i = 1; i < 4; i++) {
            f.red.getTokens().get(i).finish();
        }

        for (int i = 0; i < 4; i++) {
            f.blue.getTokens().get(i)
                    .enterCommonPath(
                            f.position(i < 2 ? 43 : 45));
        }

        f.register(f.roll(6));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.position(42), f.token.getPosition());

        assertEquals(
                List.of(f.position(42)),
                result.getMove().getPath().getTraversedPositions());

        assertTrue(result.getCapturedTokens().isEmpty());

        for (int i = 0; i < 4; i++) {
            assertEquals(
                    f.position(i < 2 ? 43 : 45),
                    f.blue.getTokens().get(i).getPosition());
        }
    }

    @Test
    void illegalAlternativeDoesNotSuppressAnOtherwiseValidPartialMove() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        f.red.getTokens().get(1)
                .enterHomePath(f.home(4));

        f.opponent.enterCommonPath(f.position(43));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(43));

        List<Move> moves =
                f.service.getLegalMoves(f.game, f.roll(3));

        assertEquals(1, moves.size());
        assertSame(f.token, moves.get(0).getToken());

        assertEquals(
                f.position(42),
                moves.get(0).getPath().getDestinationPosition());
    }

    @Test
    void formingAndBreakingAFriendlyBlockChangesTheNextOpponentsMove() {
        for (boolean breakExisting : new boolean[] {false, true}) {
            Fixture f = new Fixture(Difficulty.EASY);

            f.token.enterCommonPath(
                    f.position(breakExisting ? 42 : 41));

            f.red.getTokens().get(1)
                    .enterCommonPath(f.position(42));

            f.opponent.enterCommonPath(f.position(40));
            f.register(f.roll(1));

            MoveResult moved =
                    f.service.executeMove(f.game, f.select(f.token));

            assertEquals(
                    !breakExisting,
                    new BlockService().isDoubleBlock(
                            f.game, f.position(42)));

            assertTrue(moved.getCapturedTokens().isEmpty());

            f.game.getTurnManager()
                    .registerCompletedMovement(f.game, moved);

            f.game.getTurnManager()
                    .completeSpecialEvents(f.game);

            assertSame(f.blue, f.game.getCurrentPlayer());

            f.register(f.roll(3));

            Move opponentMove = f.select(f.opponent);

            assertEquals(
                    f.position(breakExisting ? 43 : 41),
                    opponentMove.getPath().getDestinationPosition());
        }
    }

    @Test
    void castleExitOntoAnOccupiedProtectedStartDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.EASY);

        BoardPosition start =
                f.board.getStartPosition(PlayerColor.RED);

        f.opponent.enterCommonPath(start);
        f.register(f.roll(6));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(start, f.token.getPosition());
        assertEquals(start, f.opponent.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    void actualMovesApplyExactMultiRingArrowRoutes() {
        for (Difficulty difficulty : new Difficulty[] {
                Difficulty.MEDIUM,
                Difficulty.HARD}) {

            Fixture f = new Fixture(difficulty);

            int origin =
                    difficulty == Difficulty.MEDIUM ? 56 : 64;

            // Start one square before RED's outer arrow in each difficulty.
            f.token.enterCommonPath(f.position(origin));

            f.register(
                    new DiceRollResult(difficulty, 3, 2));

            MoveResult moved =
                    f.service.executeMove(f.game, f.select(f.token));

            List<BoardPosition> expected =
                    difficulty == Difficulty.MEDIUM
                            ? List.of(
                                    f.position(57),
                                    TestBoards.pos(
                                            BoardPath.COMMON_52, 0),
                                    TestBoards.pos(
                                            BoardPath.COMMON_52, 1))
                            : List.of(
                                    f.position(65),
                                    TestBoards.pos(
                                            BoardPath.COMMON_64, 58),
                                    TestBoards.pos(
                                            BoardPath.COMMON_64, 59));

            assertEquals(
                    expected,
                    moved.getMove().getPath().getTraversedPositions());

            assertEquals(expected.get(2), f.token.getPosition());
            assertEquals(TokenState.COMMON_PATH, f.token.getState());
        }
    }

    @Test
    void positiveMinimumAndMaximumMultipliersProduceExpectedActualDisplacement() {
        for (Difficulty difficulty : new Difficulty[] {
                Difficulty.MEDIUM,
                Difficulty.HARD}) {

            for (int multiplier : new int[] {
                    2,
                    difficulty == Difficulty.MEDIUM ? 3 : 6}) {

                Fixture f = new Fixture(difficulty);
                f.token.enterCommonPath(f.position(0));

                f.register(
                        new DiceRollResult(
                                difficulty, 1, multiplier));

                MoveResult moved =
                        f.service.executeMove(f.game, f.select(f.token));

                assertEquals(
                        f.position(multiplier - 1),
                        moved.getResultingPosition());

                assertEquals(
                        multiplier - 1,
                        moved.getMove().getPath()
                                .getTraversedPositions().size());
            }
        }
    }

    @Test
    void positiveEffectCapturesAtDestinationWithoutConsumingSkippedTurnsOrAdvancingTurn() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.red.addSkippedTurn();
        f.opponent.enterCommonPath(f.position(43));

        MoveResult moved =
                f.service.executeEffectMove(f.game, f.token, 2);

        assertEquals(f.position(43), moved.getResultingPosition());

        assertEquals(
                List.of(f.position(42), f.position(43)),
                moved.getMove().getPath().getTraversedPositions());

        assertEquals(
                List.of(f.opponent),
                moved.getCapturedTokens());

        assertTrue(f.opponent.isInCastle());
        assertNull(f.opponent.getPosition());
        assertSame(f.red, f.game.getCurrentPlayer());

        assertEquals(
                TurnPhase.RESOLVING,
                f.game.getTurnManager().getPhase());

        assertTrue(f.red.consumeSkippedTurn());
        assertFalse(f.red.consumeSkippedTurn());
    }

    @Test
    void threeStepBackwardEffectDoesNotCaptureAnOpponentItOnlyPasses() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(46));
        f.opponent.enterCommonPath(f.position(45));

        MoveResult moved =
                f.service.executeEffectMove(f.game, f.token, -3);

        assertEquals(f.position(43), f.token.getPosition());

        assertEquals(
                List.of(
                        f.position(45),
                        f.position(44),
                        f.position(43)),
                moved.getMove().getPath().getTraversedPositions());

        assertEquals(f.position(45), f.opponent.getPosition());
        assertTrue(moved.getCapturedTokens().isEmpty());
    }

    @Test
    void backwardEffectOnTheActingTokenClampsAtStartAndRespectsSafeProtection() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(41));

        f.service.executeEffectMove(f.game, f.token, -3);

        assertEquals(f.position(40), f.token.getPosition());

        BoardPosition safe = f.destination(SquareType.SAFE);

        f.token.enterCommonPath(
                f.position(safe.squareIndex() + 1));

        f.opponent.enterCommonPath(safe);

        MoveResult moved =
                f.service.executeEffectMove(f.game, f.token, -1);

        assertEquals(safe, f.token.getPosition());
        assertEquals(safe, f.opponent.getPosition());
        assertTrue(moved.getCapturedTokens().isEmpty());
    }

    @Test
    void specialHomeMovementUsesTheRegularDieAndCanFinishExactly() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.effectsPhase();

        f.game.getTurnManager().scheduleSpecialTurn();
        f.game.getTurnManager().completeSpecialEvents(f.game);

        f.token.enterHomePath(f.home(3));

        f.register(
                new DiceRollResult(
                        Difficulty.MEDIUM,
                        2,
                        6,
                        RollKind.SPECIAL));

        MoveResult moved =
                f.service.executeMove(f.game, f.select(f.token));

        assertTrue(f.token.isFinished());
        assertNull(moved.getResultingPosition());

        assertEquals(
                List.of(f.home(4), f.home(5)),
                moved.getMove().getPath().getTraversedPositions());

        assertSame(f.red, f.game.getCurrentPlayer());
    }

    @Test
    void specialZeroCommonMovementHasNoLegalMoveUnlessAHomeTokenCanMove() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.effectsPhase();

        f.game.getTurnManager().scheduleSpecialTurn();
        f.game.getTurnManager().completeSpecialEvents(f.game);

        DiceRollResult roll = new DiceRollResult(
                Difficulty.MEDIUM,
                2,
                1,
                RollKind.SPECIAL);

        assertFalse(f.service.hasLegalMove(f.game, roll));

        assertTrue(
                f.service.getLegalMoves(f.game, roll).isEmpty());

        Token home = f.red.getTokens().get(1);
        home.enterHomePath(f.home(0));

        List<Move> moves =
                f.service.getLegalMoves(f.game, roll);

        assertEquals(1, moves.size());
        assertSame(home, moves.get(0).getToken());

        assertEquals(
                f.home(2),
                moves.get(0).getPath().getDestinationPosition());
    }

    private static void assertMissingDependency(
            org.junit.jupiter.api.function.Executable action) {

        RuntimeException failure =
                assertThrows(RuntimeException.class, action);

        assertTrue(
                failure instanceof NullPointerException
                        || failure instanceof IllegalArgumentException);
    }

    private static void assertRejected(
            org.junit.jupiter.api.function.Executable action) {

        RuntimeException failure =
                assertThrows(RuntimeException.class, action);

        assertTrue(
                failure instanceof IllegalArgumentException
                        || failure instanceof IllegalStateException,
                "Expected an intentional argument/state rejection, not "
                        + failure.getClass().getSimpleName());
    }

    @Test
    void rejectedOperationsPreservePendingSkippedTurns() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        f.red.addSkippedTurn();
        f.red.addSkippedTurn();
        f.blue.addSkippedTurn();

        f.register(f.roll(1));

        Move wrong = requested(
                f.opponent,
                f.position(42),
                MoveKind.NORMAL);

        assertEquals(
                MoveFailureReason.WRONG_PLAYER,
                f.service.validateMove(f.game, wrong)
                        .getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, wrong));

        assertTrue(f.red.consumeSkippedTurn());
        assertTrue(f.red.consumeSkippedTurn());
        assertFalse(f.red.consumeSkippedTurn());

        assertTrue(f.blue.consumeSkippedTurn());
        assertFalse(f.blue.consumeSkippedTurn());
    }

    @Test
    void fourPlayerCaptureAffectsOnlyTheOpponentAtTheDestination() {
        for (int victimIndex : new int[] {1, 2, 3}) {
            MovementService service = new MovementService(
                    new RouteResolver(),
                    new BlockService(),
                    new CaptureService());

            List<Player> players = List.of(
                    new Player("Red", PlayerColor.RED, 1),
                    new Player("Blue", PlayerColor.BLUE, 5),
                    new Player("Green", PlayerColor.GREEN, 9),
                    new Player("Yellow", PlayerColor.YELLOW, 13));

            Game game = new Game(
                    players,
                    TestBoards.create(Difficulty.EASY),
                    Difficulty.EASY,
                    service);

            Token mover =
                    players.get(0).getTokens().get(0);

            mover.enterCommonPath(
                    TestBoards.pos(BoardPath.COMMON_52, 41));

            for (int i = 1; i < 4; i++) {
                players.get(i).getTokens().get(0)
                        .enterCommonPath(
                                TestBoards.pos(
                                        BoardPath.COMMON_52,
                                        i == victimIndex ? 44 : 46 + i));
            }

            game.getTurnManager().registerRoll(
                    game,
                    new DiceRollResult(Difficulty.EASY, 3, null));

            List<Move> offered =
                    service.getLegalMoves(
                            game, game.getCurrentRoll());

            assertEquals(1, offered.size());
            assertSame(mover, offered.get(0).getToken());

            Token victim =
                    players.get(victimIndex).getTokens().get(0);

            MoveResult moved =
                    service.executeMove(game, offered.get(0));

            assertEquals(
                    TestBoards.pos(BoardPath.COMMON_52, 44),
                    mover.getPosition());

            assertEquals(
                    List.of(victim),
                    moved.getCapturedTokens());

            assertTrue(victim.isInCastle());
            assertNull(victim.getPosition());

            for (int i = 1; i < 4; i++) {
                if (i != victimIndex) {
                    assertEquals(
                            TestBoards.pos(
                                    BoardPath.COMMON_52, 46 + i),
                            players.get(i).getTokens().get(0)
                                    .getPosition());
                }
            }

            assertSame(
                    players.get(0),
                    game.getCurrentPlayer());
        }
    }

    @Test
    void threePlayerMovementStopsAtTheNearestOpponentsBlock() {
        MovementService service = new MovementService(
                new RouteResolver(),
                new BlockService(),
                new CaptureService());

        Player red =
                new Player("Red", PlayerColor.RED, 1);

        Player blue =
                new Player("Blue", PlayerColor.BLUE, 5);

        Player green =
                new Player("Green", PlayerColor.GREEN, 9);

        Game game = new Game(
                List.of(red, blue, green),
                TestBoards.create(Difficulty.EASY),
                Difficulty.EASY,
                service);

        Token mover = red.getTokens().get(0);

        mover.enterCommonPath(
                TestBoards.pos(BoardPath.COMMON_52, 41));

        for (int i = 0; i < 2; i++) {
            blue.getTokens().get(i).enterCommonPath(
                    TestBoards.pos(BoardPath.COMMON_52, 43));

            green.getTokens().get(i).enterCommonPath(
                    TestBoards.pos(BoardPath.COMMON_52, 45));
        }

        game.getTurnManager().registerRoll(
                game,
                new DiceRollResult(Difficulty.EASY, 5, null));

        List<Move> moves =
                service.getLegalMoves(
                        game, game.getCurrentRoll());

        assertEquals(1, moves.size());
        assertSame(mover, moves.get(0).getToken());

        MoveResult result =
                service.executeMove(game, moves.get(0));

        assertEquals(
                TestBoards.pos(BoardPath.COMMON_52, 42),
                mover.getPosition());

        assertTrue(result.getCapturedTokens().isEmpty());

        assertTrue(
                new BlockService().isDoubleBlock(
                        game,
                        TestBoards.pos(BoardPath.COMMON_52, 43)));

        assertTrue(
                new BlockService().isDoubleBlock(
                        game,
                        TestBoards.pos(BoardPath.COMMON_52, 45)));
    }

    @Test
    void forwardEffectStopsBeforeAnOpponentBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(43));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(43));

        MoveResult moved =
                f.service.executeEffectMove(f.game, f.token, 3);

        assertEquals(f.position(42), f.token.getPosition());

        assertEquals(
                List.of(f.position(42)),
                moved.getMove().getPath().getTraversedPositions());

        assertTrue(moved.getCapturedTokens().isEmpty());
    }

    @Test
    void adjacentForwardBlockLeavesAnEffectWithoutDisplacementOrCapture() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(42));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(42));

        GameSnapshot before = snapshot(f.game);

        MoveResult moved =
                f.service.executeEffectMove(f.game, f.token, 3);

        assertEquals(before, snapshot(f.game));

        assertTrue(
                moved.getMove().getPath()
                        .getTraversedPositions().isEmpty());

        assertTrue(moved.getCapturedTokens().isEmpty());
    }

    @Test
    void forcedOvershootLeavesPositionAndGameStateUnchanged() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterHomePath(f.home(3));

        GameSnapshot before = snapshot(f.game);

        MoveResult result = f.service.executeEffectMove(f.game, f.token, 3);

        assertEquals(before, snapshot(f.game));
        assertEquals(f.home(3), f.token.getPosition());
        assertTrue(result.getMove().getPath().getTraversedPositions().isEmpty());
        assertTrue(result.getCapturedTokens().isEmpty());
        assertFalse(f.token.isFinished());
    }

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
            board = TestBoards.create(difficulty);

            game = new Game(
                    List.of(red, blue),
                    board,
                    difficulty,
                    service);

            outer = board.getStartPosition(
                    PlayerColor.RED).pathId();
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
                    game.getDifficulty() == Difficulty.EASY
                            ? null : 2);
        }

        Move select(Token selected) {
            return service.getLegalMoves(
                            game, game.getCurrentRoll())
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

        // Arrange a real move, leaving TurnManager in RESOLVING.
        void effectsPhase() {
            token.enterCommonPath(
                    board.getStartPosition(PlayerColor.RED));

            register(roll(1));

            MoveResult moved =
                    service.executeMove(game, select(token));

            game.getTurnManager()
                    .registerCompletedMovement(game, moved);
        }

        BoardPosition destination(SquareType type) {
            int index = switch (type) {
                case NORMAL ->
                    game.getDifficulty() == Difficulty.EASY
                            ? 44 : 4;
                case SAFE -> 3;
                case QUESTION -> 6;
                case SURPRISE -> 7;
                default -> throw new AssertionError(
                        "Unsupported fixture destination: " + type);
            };

            BoardPosition position = position(index);

            assertEquals(
                    type,
                    board.getSquare(position).getType(),
                    "Fixture precondition");

            return position;
        }
    }

    // These snapshots cover the listed fields, not a complete transaction.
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
    void castleTokensHaveNoMoveWithoutSix() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);

            GameSnapshot before = snapshot(f.game);

            assertTrue(
                    f.service.getLegalMoves(
                            f.game, f.roll(5)).isEmpty());

            assertFalse(
                    f.service.hasLegalMove(f.game, f.roll(5)));

            assertEquals(before, snapshot(f.game));
        }
    }

    @Test
    void sixOffersCastleExits() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);

            GameSnapshot before = snapshot(f.game);

            List<Move> moves =
                    f.service.getLegalMoves(f.game, f.roll(6));

            assertEquals(4, moves.size());

            assertEquals(
                    4,
                    moves.stream()
                            .map(Move::getToken)
                            .distinct()
                            .count());

            for (Move move : moves) {
                assertTrue(f.red.ownsToken(move.getToken()));

                assertEquals(
                        MoveKind.CASTLE_EXIT,
                        move.getMoveKind());

                assertEquals(
                        f.board.getStartPosition(PlayerColor.RED),
                        move.getPath().getDestinationPosition());
            }

            assertTrue(
                    f.service.hasLegalMove(f.game, f.roll(6)));

            assertEquals(before, snapshot(f.game));
        }
    }

    @Test
    void executeCastleExitDoesNotAdvanceTurn() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);

            f.register(f.roll(6));

            Move move = f.select(f.token);
            GameSnapshot beforeValidation = snapshot(f.game);

            assertTrue(
                    f.service.validateMove(f.game, move).isValid());

            assertEquals(beforeValidation, snapshot(f.game));

            MoveResult result =
                    f.service.executeMove(f.game, move);

            assertEquals(
                    f.board.getStartPosition(PlayerColor.RED),
                    f.token.getPosition());

            assertEquals(
                    TokenState.COMMON_PATH,
                    result.getResultingState());

            assertEquals(
                    move.getToken(),
                    result.getMove().getToken());

            assertEquals(
                    move.getMoveKind(),
                    result.getMove().getMoveKind());

            assertEquals(
                    move.getPath().getDestinationPosition(),
                    result.getMove().getPath().getDestinationPosition());

            assertEquals(
                    move.getPath().getTraversedPositions(),
                    result.getMove().getPath().getTraversedPositions());

            assertTrue(result.getCapturedTokens().isEmpty());

            assertEquals(
                    3,
                    f.red.getTokens().stream()
                            .filter(Token::isInCastle)
                            .count());

            assertTrue(
                    f.blue.getTokens().stream()
                            .allMatch(Token::isInCastle));

            assertSame(f.red, f.game.getCurrentPlayer());

            assertEquals(
                    TurnPhase.WAITING_FOR_SELECTION,
                    f.game.getTurnManager().getPhase());

            assertSame(
                    beforeValidation.roll(),
                    f.game.getCurrentRoll());
        }
    }

    @Test
    void commonPathMovementUsesExpectedSteps() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);

            f.token.enterCommonPath(
                    new BoardPosition(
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

            f.register(
                    new DiceRollResult(
                            difficulty, 3, multiplier));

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
    }

    @Test
    void zeroMultiplierOffersNoCommonMovement() {
        for (Difficulty difficulty : new Difficulty[] {
                Difficulty.MEDIUM,
                Difficulty.HARD}) {

            Fixture f = new Fixture(difficulty);
            f.token.enterCommonPath(f.position(1));

            DiceRollResult roll =
                    new DiceRollResult(difficulty, 3, 1);

            GameSnapshot before = snapshot(f.game);

            assertTrue(
                    f.service.getLegalMoves(f.game, roll).isEmpty());

            assertFalse(f.service.hasLegalMove(f.game, roll));
            assertEquals(before, snapshot(f.game));
        }
    }

    @Test
    void zeroMultiplierDoesNotPreventSixCastleExit() {
        for (Difficulty difficulty : new Difficulty[] {
                Difficulty.MEDIUM,
                Difficulty.HARD}) {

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
    }

    @Test
    void homeUsesRegularDieOnly() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);
            f.token.enterHomePath(f.home(0));

            Integer multiplier = switch (difficulty) {
                case EASY -> null;
                case MEDIUM -> 3;
                case HARD -> 6;
            };

            f.register(
                    new DiceRollResult(
                            difficulty, 2, multiplier));

            f.service.executeMove(f.game, f.select(f.token));

            assertEquals(f.home(2), f.token.getPosition());
            assertEquals(TokenState.HOME_PATH, f.token.getState());
        }
    }

    @Test
    void homeMovesEvenWhenCommonMultiplierIsZero() {
        for (Difficulty difficulty : new Difficulty[] {
                Difficulty.MEDIUM,
                Difficulty.HARD}) {

            Fixture f = new Fixture(difficulty);
            f.token.enterHomePath(f.home(0));

            f.register(
                    new DiceRollResult(difficulty, 2, 1));

            f.service.executeMove(f.game, f.select(f.token));

            assertEquals(f.home(2), f.token.getPosition());
        }
    }

    @Test
    void exactFinishCompletesToken() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);
            f.token.enterHomePath(f.home(2));

            f.register(f.roll(3));

            MoveResult result =
                    f.service.executeMove(f.game, f.select(f.token));

            assertTrue(f.token.isFinished());
            assertNull(f.token.getPosition());

            assertEquals(
                    TokenState.FINISHED,
                    result.getResultingState());

            assertNull(result.getResultingPosition());
            assertTrue(result.getCapturedTokens().isEmpty());
        }
    }

    @Test
    void overshootDoesNotBecomeALegalMove() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);
            f.token.enterHomePath(f.home(2));

            GameSnapshot before = snapshot(f.game);

            assertTrue(
                    f.service.getLegalMoves(
                            f.game, f.roll(4)).isEmpty());

            assertEquals(before, snapshot(f.game));
        }
    }

    @Test
    void blockedMoveStopsBeforeBlockWithoutCapturingIt() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(43));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(43));

        f.register(f.roll(3));

        Move move = f.select(f.token);

        assertEquals(
                f.position(42),
                move.getPath().getDestinationPosition());

        assertEquals(
                List.of(f.position(42)),
                move.getPath().getTraversedPositions());

        MoveResult result =
                f.service.executeMove(f.game, move);

        assertEquals(f.position(42), f.token.getPosition());
        assertTrue(result.getCapturedTokens().isEmpty());
        assertEquals(f.position(43), f.opponent.getPosition());
    }

    @Test
    void fullAlternativeTakesPriorityOverPartialMovement() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        Token alternative = f.red.getTokens().get(1);
        alternative.enterCommonPath(f.position(45));

        f.opponent.enterCommonPath(f.position(43));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(43));

        List<Move> moves =
                f.service.getLegalMoves(f.game, f.roll(3));

        assertEquals(1, moves.size());
        assertSame(alternative, moves.get(0).getToken());

        assertEquals(
                f.position(48),
                moves.get(0).getPath().getDestinationPosition());
    }

    @Test
    void adjacentBlockLeavesNoLegalMove() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(42));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(42));

        assertTrue(
                f.service.getLegalMoves(
                        f.game, f.roll(3)).isEmpty());
    }

    @Test
    void ownDoubleBlockDoesNotPreventMovement() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        f.red.getTokens().get(1)
                .enterCommonPath(f.position(43));

        f.red.getTokens().get(2)
                .enterCommonPath(f.position(43));

        f.register(f.roll(3));

        f.service.executeMove(f.game, f.select(f.token));

        assertEquals(f.position(44), f.token.getPosition());

        assertEquals(
                f.position(43),
                f.red.getTokens().get(1).getPosition());
    }

    @Test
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

        assertEquals(
                List.of(f.opponent),
                result.getCapturedTokens());

        assertTrue(f.opponent.isInCastle());
        assertNull(f.opponent.getPosition());
    }

    @Test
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

    /**
     * Verifies capture eligibility on a question square.
     * Landing-event ordering belongs to LandingResolver integration tests.
     */
    @Test
    void questionDestinationAllowsCapture() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        BoardPosition destination =
                f.destination(SquareType.QUESTION);

        f.token.enterCommonPath(
                new BoardPosition(
                        destination.pathId(),
                        destination.squareIndex() - 1));

        f.opponent.enterCommonPath(destination);

        f.register(f.roll(1));

        MoveResult result =
                f.service.executeMove(f.game, f.select(f.token));

        assertEquals(
                List.of(f.opponent),
                result.getCapturedTokens());

        assertTrue(f.opponent.isInCastle());
        assertEquals(destination, f.token.getPosition());
    }

    @Test
    void surpriseDestinationDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        BoardPosition destination =
                f.destination(SquareType.SURPRISE);

        f.token.enterCommonPath(
                new BoardPosition(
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
    void startDestinationDoesNotCapture() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);

            BoardPosition destination =
                    f.board.getStartPosition(PlayerColor.BLUE);

            f.token.enterCommonPath(
                    new BoardPosition(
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
    }

    @Test
    void safeDestinationDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.MEDIUM);

        BoardPosition destination =
                f.destination(SquareType.SAFE);

        f.token.enterCommonPath(
                new BoardPosition(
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
    void wrongPlayerMoveIsRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));
        f.opponent.enterCommonPath(f.position(45));

        f.register(f.roll(1));

        Move wrong = requested(
                f.opponent,
                f.position(46),
                MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.WRONG_PLAYER,
                f.service.validateMove(f.game, wrong)
                        .getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, wrong));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    void wrongPhaseMoveIsRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        Move move = requested(
                f.token,
                f.position(42),
                MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.WRONG_PHASE,
                f.service.validateMove(f.game, move)
                        .getFailureReason());

        assertThrows(
                IllegalStateException.class,
                () -> f.service.executeMove(f.game, move));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    void inventedDestinationIsRejected() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        f.register(f.roll(1));

        Move forged = requested(
                f.token,
                f.position(45),
                MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.INVALID_PATH,
                f.service.validateMove(f.game, forged)
                        .getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, forged));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    void finishedTokenCannotMove() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.finish();

        Token other = f.red.getTokens().get(1);
        other.enterCommonPath(f.position(41));

        f.register(f.roll(1));

        Move request = requested(
                f.token,
                f.position(42),
                MoveKind.NORMAL);

        GameSnapshot before = snapshot(f.game);

        assertEquals(
                MoveFailureReason.TOKEN_FINISHED,
                f.service.validateMove(f.game, request)
                        .getFailureReason());

        assertThrows(
                IllegalArgumentException.class,
                () -> f.service.executeMove(f.game, request));

        assertTrue(
                f.service.getLegalMoves(
                                f.game, f.game.getCurrentRoll())
                        .stream()
                        .noneMatch(move -> move.getToken() == f.token));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    void effectCanMoveOpponentAndClampsAtItsStart() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        BoardPosition blueStart =
                f.board.getStartPosition(PlayerColor.BLUE);

        f.opponent.enterCommonPath(
                new BoardPosition(
                        blueStart.pathId(),
                        blueStart.squareIndex() + 1));

        MoveResult result =
                f.service.executeEffectMove(
                        f.game, f.opponent, -3);

        assertEquals(blueStart, f.opponent.getPosition());
        assertEquals(blueStart, result.getResultingPosition());

        assertEquals(
                TokenState.COMMON_PATH,
                f.opponent.getState());

        assertSame(f.red, f.game.getCurrentPlayer());

        assertEquals(
                TurnPhase.RESOLVING,
                f.game.getTurnManager().getPhase());
    }

    @Test
    void backwardEffectCapturesAtDestination() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        BoardPosition destination =
                f.destination(SquareType.NORMAL);

        f.token.enterCommonPath(
                f.position(destination.squareIndex() + 1));

        f.opponent.enterCommonPath(destination);

        MoveResult result =
                f.service.executeEffectMove(
                        f.game, f.token, -1);

        assertEquals(destination, f.token.getPosition());

        assertEquals(
                List.of(f.opponent),
                result.getCapturedTokens());

        assertTrue(f.opponent.isInCastle());

        assertEquals(
                MoveKind.QUESTION_EFFECT,
                result.getMove().getMoveKind());
    }

    @Test
    void backwardEffectStopsBeforeBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(46));
        f.opponent.enterCommonPath(f.position(44));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(44));

        MoveResult result =
                f.service.executeEffectMove(
                        f.game, f.token, -3);

        assertEquals(f.position(45), f.token.getPosition());

        assertEquals(
                List.of(f.position(45)),
                result.getMove().getPath().getTraversedPositions());

        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    void blockedEffectWithoutDisplacementDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        f.token.enterCommonPath(f.position(46));
        f.opponent.enterCommonPath(f.position(45));

        f.blue.getTokens().get(1)
                .enterCommonPath(f.position(45));

        GameSnapshot before = snapshot(f.game);

        MoveResult result =
                f.service.executeEffectMove(
                        f.game, f.token, -3);

        assertTrue(
                result.getMove().getPath()
                        .getTraversedPositions().isEmpty());

        assertTrue(result.getCapturedTokens().isEmpty());
        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void zeroDistanceEffectDoesNotCapture() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        BoardPosition destination =
                f.destination(SquareType.NORMAL);

        f.token.enterCommonPath(destination);
        f.opponent.enterCommonPath(destination);

        GameSnapshot before = snapshot(f.game);

        MoveResult result =
                f.service.executeEffectMove(
                        f.game, f.token, 0);

        assertTrue(result.getCapturedTokens().isEmpty());
        assertEquals(before, snapshot(f.game));
    }

    @Test
    void directFinishUsesSurpriseMovementKind() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        MoveResult result =
                f.service.sendToFinish(f.game, f.token);

        assertTrue(f.token.isFinished());
        assertNull(result.getResultingPosition());

        assertEquals(
                TokenState.FINISHED,
                result.getResultingState());

        assertEquals(
                MoveKind.SURPRISE_EFFECT,
                result.getMove().getMoveKind());

        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    void returnToCastleClearsPosition() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        MoveResult result =
                f.service.sendToCastle(f.game, f.token);

        assertTrue(f.token.isInCastle());
        assertNull(f.token.getPosition());

        assertEquals(
                TokenState.CASTLE,
                result.getResultingState());

        assertNull(result.getResultingPosition());

        assertEquals(
                MoveKind.SURPRISE_EFFECT,
                result.getMove().getMoveKind());

        assertTrue(result.getCapturedTokens().isEmpty());
    }

    @Test
    void specialRollUsesUltraBoostInEveryDifficulty() {
        for (Difficulty difficulty : Difficulty.values()) {
            Fixture f = new Fixture(difficulty);
            f.effectsPhase();

            f.game.getTurnManager().scheduleSpecialTurn();
            f.game.getTurnManager().completeSpecialEvents(f.game);

            f.token.enterCommonPath(
                    new BoardPosition(f.outer, 1));

            f.register(
                    new DiceRollResult(
                            difficulty,
                            3,
                            5,
                            RollKind.SPECIAL));

            Move move = f.select(f.token);

            assertEquals(
                    MoveKind.SPECIAL_TURN,
                    move.getMoveKind());

            f.service.executeMove(f.game, move);

            assertEquals(f.position(13), f.token.getPosition());
        }
    }

    @Test
    @Tag("api-contract")
    void effectsOutsideLandingPhaseAreRejected() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.token.enterCommonPath(f.position(41));

        GameSnapshot before = snapshot(f.game);

        assertRejected(
                () -> f.service.executeEffectMove(
                        f.game, f.token, 1));

        assertRejected(
                () -> f.service.sendToCastle(
                        f.game, f.token));

        assertRejected(
                () -> f.service.sendToFinish(
                        f.game, f.token));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void foreignTokenCannotReceiveEffects() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        Token foreign = new Player(
                "Foreign", PlayerColor.GREEN, 100)
                .getTokens().get(0);

        foreign.enterCommonPath(f.position(41));

        GameSnapshot before = snapshot(f.game);

        assertRejected(
                () -> f.service.executeEffectMove(
                        f.game, foreign, 1));

        assertEquals(f.position(41), foreign.getPosition());
        assertEquals(TokenState.COMMON_PATH, foreign.getState());
        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void incompatibleRollIsRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);

        GameSnapshot before = snapshot(f.game);

        assertRejected(
                () -> f.service.getLegalMoves(
                        f.game,
                        new DiceRollResult(
                                Difficulty.MEDIUM, 3, 2)));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void invalidEffectArgumentsAreRejectedWithoutMutation() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.effectsPhase();

        GameSnapshot before = snapshot(f.game);

        assertRejected(
                () -> f.service.executeEffectMove(
                        f.game,
                        f.token,
                        Integer.MIN_VALUE));

        assertEquals(before, snapshot(f.game));
    }

    @Test
    @Tag("api-contract")
    void constructorRejectsMissingDependencies() {
        assertMissingDependency(
                () -> new MovementService(
                        null,
                        new BlockService(),
                        new CaptureService()));

        assertMissingDependency(
                () -> new MovementService(
                        new RouteResolver(),
                        null,
                        new CaptureService()));

        assertMissingDependency(
                () -> new MovementService(
                        new RouteResolver(),
                        new BlockService(),
                        null));
    }

    @Test
    void mixedCastleCommonHomeFinishedChoicesMatchIndependentRuleTableAcrossModes() {
        for (Difficulty level : Difficulty.values()) {
            for (int regular : new int[] {1, 6}) {
                Integer[] multipliers = switch (level) {
                    case EASY -> new Integer[] {null};
                    case MEDIUM -> new Integer[] {1, 3};
                    case HARD -> new Integer[] {1, 6};
                };
                for (Integer multiplier : multipliers) {
                    Fixture f = new Fixture(level);
                    Token castle = f.red.getTokens().get(0);
                    Token common = f.red.getTokens().get(1);
                    Token home = f.red.getTokens().get(2);
                    Token finished = f.red.getTokens().get(3);
                    int origin = level == Difficulty.EASY ? 41 : 1;
                    common.enterCommonPath(f.position(origin));
                    home.enterHomePath(f.home(3));
                    finished.finish();
                    f.opponent.enterCommonPath(f.position(35));
                    DiceRollResult roll = new DiceRollResult(level, regular, multiplier);

                    java.util.Map<Integer, BoardPosition> expected = new java.util.HashMap<>();
                    if (regular == 6) {
                        // Start positions fixed by the layout specification, not route calculation.
                        expected.put(castle.getId(), f.position(level == Difficulty.EASY ? 40 : 0));
                    }
                    int commonSteps = multiplier == null ? regular : regular * (multiplier - 1);
                    if (commonSteps > 0) expected.put(common.getId(), f.position(origin + commonSteps));
                    if (regular == 1) expected.put(home.getId(), f.home(4));

                    java.util.Map<Integer, BoardPosition> actual = new java.util.HashMap<>();
                    for (Move move : f.service.getLegalMoves(f.game, roll)) {
                        assertFalse(actual.containsKey(move.getToken().getId()), "Duplicate choice");
                        actual.put(move.getToken().getId(), move.getPath().getDestinationPosition());
                    }
                    assertEquals(expected, actual, level + " / " + regular + " / " + multiplier);
                    assertEquals(!expected.isEmpty(), f.service.hasLegalMove(f.game, roll));
                    assertEquals(f.position(origin), common.getPosition());
                    assertEquals(f.home(3), home.getPosition());
                    assertTrue(castle.isInCastle());
                    assertTrue(finished.isFinished());
                }
            }
        }
    }

    @Test
    void opponentBlockAllowsPartialOnlyWhenNoOtherFullChoiceAcrossModes() {
        for (Difficulty level : Difficulty.values()) {
            for (boolean hasFullAlternative : new boolean[] {false, true}) {
                Fixture f = new Fixture(level);
                int origin = level == Difficulty.EASY ? 41 : 1;
                f.token.enterCommonPath(f.position(origin));
                Token home = f.red.getTokens().get(1);
                home.enterHomePath(f.home(hasFullAlternative ? 0 : 4));
                f.opponent.enterCommonPath(f.position(origin + 2));
                f.blue.getTokens().get(1).enterCommonPath(f.position(origin + 2));
                f.register(f.roll(3));

                Token expected = hasFullAlternative ? home : f.token;
                BoardPosition target = hasFullAlternative ? f.home(3) : f.position(origin + 1);
                List<Move> choices = f.service.getLegalMoves(f.game, f.game.getCurrentRoll());
                assertEquals(1, choices.size());
                assertEquals(expected.getId(), choices.getFirst().getToken().getId());
                assertEquals(target, choices.getFirst().getPath().getDestinationPosition());
                MoveResult result = f.service.executeMove(f.game, choices.getFirst());
                assertEquals(target, expected.getPosition());
                assertTrue(result.getCapturedTokens().isEmpty());
                assertEquals(f.position(origin + 2), f.opponent.getPosition());
                assertEquals(f.position(origin + 2), f.blue.getTokens().get(1).getPosition());
            }
        }
    }
}