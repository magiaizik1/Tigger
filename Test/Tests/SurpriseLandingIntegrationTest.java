package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.*;

/**
 * Iteration 2: execute a legal move onto SURPRISE and verify the complete
 * SurpriseService -> LandingResolver -> TurnManager contract.
 */
class SurpriseLandingIntegrationTest {

    private static final class FixedDrawRandom extends Random {
        private final int value;

        FixedDrawRandom(int value) {
            this.value = value;
        }

        @Override
        public int nextInt(int bound) {
            if (bound != 100) {
                throw new AssertionError("Surprise draw must use 100 equally likely values");
            }
            return value;
        }
    }

    private static final class Fixture {
        final MovementService movement = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        final Player red = new Player("Red", PlayerColor.RED, 0);
        final Player blue = new Player("Blue", PlayerColor.BLUE, 4);
        final Game game = new Game(
                List.of(red, blue), TestBoards.create(Difficulty.MEDIUM),
                Difficulty.MEDIUM, movement);
        final Token source = red.getTokens().get(0);
        final LandingResolver resolver;

        Fixture(int surpriseDraw) {
            QuestionRepository repository = new QuestionRepository() {
                @Override public List<Question> loadAll() {
                    return List.of(new Question(1, "Sample question",
                            List.of("A", "B", "C", "D"), 0, Difficulty.EASY));
                }
                @Override public void saveAll(List<Question> items) {
                    throw new UnsupportedOperationException();
                }
            };
            QuestionService questions = new QuestionService(repository, new Random(5));
            SurpriseService surprises = new SurpriseService(
                    new FixedDrawRandom(surpriseDraw), movement);
            resolver = new LandingResolver(movement, questions, surprises);
        }

        /** Exactly two legal steps from COMMON_64[5] onto SURPRISE at [7]. */
        LandingResolution landOnSurprise() {
            source.enterCommonPath(TestBoards.pos(BoardPath.COMMON_64, 5));
            assertEquals(SquareType.SURPRISE,
                    game.getBoard().getSquare(TestBoards.pos(BoardPath.COMMON_64, 7)).getType());
            DiceRollResult roll = new DiceRollResult(Difficulty.MEDIUM, 2, 2);
            assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                    game.getTurnManager().registerRoll(game, roll));
            Move move = movement.getLegalMoves(game, roll).stream()
                    .filter(candidate -> candidate.getToken() == source)
                    .findFirst().orElseThrow();
            MoveResult completed = movement.executeMove(game, move);
            assertEquals(TestBoards.pos(BoardPath.COMMON_64, 7), source.getPosition());
            game.getTurnManager().registerCompletedMovement(game, completed);
            assertEquals(TurnPhase.RESOLVING, game.getTurnManager().getPhase());
            return resolver.resolveMovement(game, completed);
        }

        LandingResolution acknowledgeSurprise(LandingResolution announcement) {
            assertEquals(LandingStatus.CONTINUE_CHAIN, announcement.getStatus());
            assertFalse(announcement.getNotices().isEmpty());
            assertTrue(announcement.getMoveResults().isEmpty());
            assertEquals(TestBoards.pos(BoardPath.COMMON_64, 7), source.getPosition());
            LandingResolution effect = resolver.continueChain(game, announcement);
            assertThrows(IllegalStateException.class,
                    () -> resolver.continueChain(game, announcement));
            return effect;
        }
    }

    @Test
    void skipNextTurnIsAppliedByResolverAndConsumedExactlyOnce() {
        Fixture f = new Fixture(75); // 60..89: SKIP_NEXT_TURN
        LandingResolution done = f.acknowledgeSurprise(f.landOnSurprise());
        assertEquals(LandingStatus.CHAIN_COMPLETED, done.getStatus());
        assertFalse(f.resolver.hasPendingEvent());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 7), f.source.getPosition());
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().completeSpecialEvents(f.game));
        assertSame(f.blue, f.game.getCurrentPlayer());

        // Blue has no token on the board; its ordinary non-six roll advances.
        DiceRollResult noMove = new DiceRollResult(Difficulty.MEDIUM, 1, 2);
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().registerRoll(f.game, noMove));
        assertSame(f.blue, f.game.getCurrentPlayer(),
                "Red's next eligible turn must be skipped exactly once");
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().registerRoll(f.game, noMove));
        assertSame(f.red, f.game.getCurrentPlayer(),
                "After the one-time skip, Red must be eligible again");
        assertTrue(f.game.getTurnManager().canRoll());
    }

    @Test
    void ultraBoostIsQueuedAndSpecialMoveUsesMultiplierExactlyOnce() {
        Fixture f = new Fixture(95); // 90..99: EXTRA_ULTRABOOST_ROLL
        LandingResolution announcement = f.landOnSurprise();
        assertFalse(f.game.getTurnManager().isSpecialTurnPending());
        LandingResolution done = f.acknowledgeSurprise(announcement);
        assertEquals(LandingStatus.CHAIN_COMPLETED, done.getStatus());
        assertTrue(f.game.getTurnManager().isSpecialTurnPending());
        assertFalse(f.game.getTurnManager().isSpecialTurnActive());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 7), f.source.getPosition(),
                "A surprise must not move the token before the special roll");

        assertEquals(TurnOutcome.EXTRA_ROLL,
                f.game.getTurnManager().completeSpecialEvents(f.game));
        assertTrue(f.game.getTurnManager().isSpecialTurnActive());
        assertFalse(f.game.getTurnManager().isSpecialTurnPending());
        assertSame(f.red, f.game.getCurrentPlayer());
        DiceRollResult special = new DiceRollResult(
                Difficulty.MEDIUM, 1, 3, RollKind.SPECIAL);
        assertEquals(2, special.getCommonPathSteps());
        assertEquals(1, special.getHomePathSteps());
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                f.game.getTurnManager().registerRoll(f.game, special));

        LandingResolution waiting = f.resolver.beginSpecialTurnSelection(f.game);
        assertEquals(LandingStatus.WAITING_FOR_INPUT, waiting.getStatus());
        assertEquals(PendingEventType.SPECIAL_TURN,
                waiting.getPendingEvent().getEventType());
        Move chosen = f.movement.getLegalMoves(f.game, special).stream()
                .filter(move -> move.getToken() == f.source)
                .findFirst().orElseThrow();
        LandingResolution result = f.resolver.resolveSpecialTurnMove(
                f.game, waiting.getPendingEvent(), chosen);
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 9), f.source.getPosition(),
                "UltraBoost should advance by regularRoll * (multiplier-1)");
        if (result.getStatus() == LandingStatus.CONTINUE_CHAIN) {
            result = f.resolver.continueChain(f.game, result);
        }
        assertEquals(LandingStatus.CHAIN_COMPLETED, result.getStatus());
        assertFalse(f.game.getTurnManager().isSpecialTurnActive());
        assertThrows(IllegalStateException.class,
                () -> f.resolver.resolveSpecialTurnMove(f.game,
                        waiting.getPendingEvent(), chosen),
                "A completed special move must not execute twice");
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 9), f.source.getPosition());
    }

    @Test
    void opponentRetreatRequiresEachInputAndRejectsDuplicateCallbacks() {
        Fixture f = new Fixture(15); // 10..19: MOVE_OPPONENT_BACK
        Token opponent = f.blue.getTokens().get(0);
        opponent.enterCommonPath(TestBoards.pos(BoardPath.COMMON_64, 54));
        LandingResolution first = f.acknowledgeSurprise(f.landOnSurprise());
        assertEquals(LandingStatus.WAITING_FOR_INPUT, first.getStatus());
        assertEquals(PendingEventType.OPPONENT_SELECTION,
                first.getPendingEvent().getEventType());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 54), opponent.getPosition(),
                "Opponent must not move until choice and roll");

        assertThrows(IllegalArgumentException.class,
                () -> f.resolver.submitOpponentChoice(
                        f.game, first.getPendingEvent(), f.red));
        LandingResolution second = f.resolver.submitOpponentChoice(
                f.game, first.getPendingEvent(), f.blue);
        assertEquals(PendingEventType.OPPONENT_ROLL,
                second.getPendingEvent().getEventType());
        assertThrows(IllegalStateException.class,
                () -> f.resolver.submitOpponentChoice(
                        f.game, first.getPendingEvent(), f.blue));
        assertThrows(IllegalArgumentException.class,
                () -> f.resolver.submitOpponentRoll(
                        f.game, second.getPendingEvent(), 7));
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 54), opponent.getPosition());

        LandingResolution third = f.resolver.submitOpponentRoll(
                f.game, second.getPendingEvent(), 5);
        assertEquals(PendingEventType.OPPONENT_TOKEN_SELECTION,
                third.getPendingEvent().getEventType());
        LandingResolution fourth = f.resolver.submitOpponentTokenChoice(
                f.game, third.getPendingEvent(), opponent);
        assertEquals(1, fourth.getMoveResults().size());
        assertEquals(MoveKind.SURPRISE_EFFECT,
                fourth.getMoveResults().get(0).getMove().getMoveKind());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 51), opponent.getPosition(),
                "Regular die 5 must retreat ceil(5/2) = 3 steps");
        assertThrows(IllegalStateException.class,
                () -> f.resolver.submitOpponentTokenChoice(
                        f.game, third.getPendingEvent(), opponent));
        if (fourth.getStatus() == LandingStatus.CONTINUE_CHAIN) {
            fourth = f.resolver.continueChain(f.game, fourth);
        }
        assertEquals(LandingStatus.CHAIN_COMPLETED, fourth.getStatus());
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().completeSpecialEvents(f.game));
        assertSame(f.blue, f.game.getCurrentPlayer());
    }

    @Test
    void opponentSurpriseWithoutEligibleOpponentEndsSafelyWithoutMoving() {
        Fixture f = new Fixture(15);
        LandingResolution result = f.acknowledgeSurprise(f.landOnSurprise());
        assertEquals(LandingStatus.CHAIN_COMPLETED, result.getStatus());
        assertFalse(f.resolver.hasPendingEvent());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 7), f.source.getPosition());
        assertTrue(f.blue.getTokens().stream().allMatch(Token::isInCastle));
        assertFalse(result.getNotices().isEmpty());
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().completeSpecialEvents(f.game));
    }

    @Test
    void directFinishFromRealSurpriseLandingFinishesOnlyTheLandedToken() {
        Fixture f = new Fixture(5); // 0..9: DIRECT_FINISH
        LandingResolution outcome = f.acknowledgeSurprise(f.landOnSurprise());
        assertEquals(LandingStatus.CHAIN_COMPLETED, outcome.getStatus());
        assertTrue(f.source.isFinished());
        assertNull(f.source.getPosition());
        assertTrue(f.red.getTokens().get(1).isInCastle());
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().completeSpecialEvents(f.game));
        assertSame(f.blue, f.game.getCurrentPlayer());
    }

    @Test
    void returnToCastleFromRealSurpriseLandingDoesNotAffectOtherTokens() {
        Fixture f = new Fixture(25); // 20..29: RETURN_TO_CASTLE
        LandingResolution outcome = f.acknowledgeSurprise(f.landOnSurprise());
        assertEquals(LandingStatus.CHAIN_COMPLETED, outcome.getStatus());
        assertTrue(f.source.isInCastle());
        assertNull(f.source.getPosition());
        assertTrue(f.red.getTokens().get(1).isInCastle());
        assertTrue(f.blue.getTokens().stream().allMatch(Token::isInCastle));
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().completeSpecialEvents(f.game));
    }

    @Test
    void backThreeFromRealSurpriseLandingContinuesThenEndsChain() {
        Fixture f = new Fixture(45); // 30..59: MOVE_BACK_THREE
        LandingResolution outcome = f.acknowledgeSurprise(f.landOnSurprise());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 4), f.source.getPosition());
        assertEquals(LandingStatus.CONTINUE_CHAIN, outcome.getStatus());
        assertEquals(1, outcome.getMoveResults().size());
        assertEquals(MoveKind.SURPRISE_EFFECT,
                outcome.getMoveResults().get(0).getMove().getMoveKind());
        outcome = f.resolver.continueChain(f.game, outcome);
        assertEquals(LandingStatus.CHAIN_COMPLETED, outcome.getStatus());
        assertFalse(f.resolver.hasPendingEvent());
        assertEquals(TestBoards.pos(BoardPath.COMMON_64, 4), f.source.getPosition());
        assertEquals(TurnOutcome.NEXT_PLAYER,
                f.game.getTurnManager().completeSpecialEvents(f.game));
    }

}
