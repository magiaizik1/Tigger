package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.*;

/** FR-27: acceptance tests for the six surprises, not a test of the drawing algorithm. */
class SurpriseServiceTest {

    private static MovementService movement() {
        return new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
    }

    private static Game game(MovementService movement) {
        return new Game(
                java.util.List.of(new Player("Red", PlayerColor.RED, 0),
                        new Player("Blue", PlayerColor.BLUE, 4)),
                new BoardGenerator(new Random(13)).createBoard(Difficulty.MEDIUM),
                Difficulty.MEDIUM, movement);
    }

    private static Token activeToken(Game game) {
        Token token = game.getPlayers().get(0).getTokens().get(0);
        BoardPosition start = game.getBoard().getStartPosition(token.getOwner().getColor());
        token.enterCommonPath(start);
        return token;
    }

    @Test
    void drawsAllSixSurprisesWithExactlyTheSpecifiedPercentages() {
        // Large fixed-seed sample verifies the published distribution independently
        // of the implementation's RNG method, interval order or internal strategy map.
        SurpriseService service = new SurpriseService(new Random(20261119), movement());
        Map<SurpriseType, Integer> counts = new EnumMap<>(SurpriseType.class);
        final int trials = 100_000;
        for (int i = 0; i < trials; i++) {
            SurpriseType result = service.drawSurprise();
            assertNotNull(result);
            counts.merge(result, 1, Integer::sum);
        }
        assertEquals(6, counts.size(), "Every surprise must be reachable");
        Map<SurpriseType, Double> expected = Map.of(
                SurpriseType.DIRECT_FINISH, 0.10,
                SurpriseType.MOVE_OPPONENT_BACK, 0.10,
                SurpriseType.RETURN_TO_CASTLE, 0.10,
                SurpriseType.MOVE_BACK_THREE, 0.30,
                SurpriseType.SKIP_NEXT_TURN, 0.30,
                SurpriseType.EXTRA_ULTRABOOST_ROLL, 0.10);
        for (var expectation : expected.entrySet()) {
            double observed = counts.getOrDefault(expectation.getKey(), 0) / (double) trials;
            assertEquals(expectation.getValue(), observed, 0.01,
                    "Unexpected draw rate for " + expectation.getKey());
        }
    }

    @Test
    void drawCanBeRepeatedWithoutDeletingOrChangingPreviousGameState() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition before = token.getPosition();
        SurpriseService service = new SurpriseService(new Random(3), movement);
        for (int i = 0; i < 100; i++) assertNotNull(service.drawSurprise());
        assertEquals(before, token.getPosition());
    }

    @Test
    void directFinishMovesOnlyTheSourceTokenToFinished() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        Token other = game.getPlayers().get(0).getTokens().get(1);
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.DIRECT_FINISH);
        assertFalse(result.requiresInput());
        assertEquals(SurpriseType.DIRECT_FINISH, result.getType());
        assertTrue(token.isFinished());
        assertNull(token.getPosition());
        assertTrue(other.isInCastle());
    }

    @Test
    void returnToCastleReturnsOnlyAffectedToken() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.RETURN_TO_CASTLE);
        assertFalse(result.requiresInput());
        assertTrue(token.isInCastle());
        assertNull(token.getPosition());
        assertTrue(game.getPlayers().get(1).getTokens().stream().allMatch(Token::isInCastle));
    }

    @Test
    void moveBackThreeRetreatsButNeverIntoCastleOrBelowStart() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition start = token.getPosition();
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.MOVE_BACK_THREE);
        assertEquals(SurpriseType.MOVE_BACK_THREE, result.getType());
        assertFalse(token.isInCastle());
        assertEquals(start, token.getPosition(), "Backward movement is clamped at path start");
    }

    @Test
    void skipNextTurnAccumulatesExactlyOneSkippedTurnWithoutMovingToken() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition start = token.getPosition();
        SurpriseService service = new SurpriseService(new Random(1), movement);
        SurpriseResult result = service.applySurprise(game, token, SurpriseType.SKIP_NEXT_TURN);
        assertEquals(SurpriseType.SKIP_NEXT_TURN, result.getType());
        assertFalse(result.requiresInput());
        assertEquals(start, token.getPosition());
        assertTrue(game.getPlayers().get(0).consumeSkippedTurn());
        assertFalse(game.getPlayers().get(0).consumeSkippedTurn(), "Skip should be consumed once");
    }

    @Test
    void opponentChoiceDoesNotMoveAnOpponentBeforeValidSelectionAndRoll() {
        MovementService movement = movement();
        Game game = game(movement);
        Token source = activeToken(game);
        Token opponent = game.getPlayers().get(1).getTokens().get(0);
        BoardPosition oldPosition = source.getPosition();
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, source, SurpriseType.MOVE_OPPONENT_BACK);
        assertTrue(result.requiresInput());
        assertNull(result.getMovementResult());
        assertEquals(oldPosition, source.getPosition());
        assertTrue(opponent.isInCastle());
    }

    @Test
    void ultraBoostSchedulesExtraSpecialTurnWithoutMovingTokenImmediately() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition oldPosition = token.getPosition();
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.EXTRA_ULTRABOOST_ROLL);
        assertEquals(SurpriseType.EXTRA_ULTRABOOST_ROLL, result.getType());
        assertEquals(oldPosition, token.getPosition());
        assertFalse(result.requiresInput(), "A special turn is scheduled by TurnManager, not opponent input");
    }

    @Test
    void opponentRetreatUsesCeilingOfHalfRegularRollForEveryFace() {
        for (int roll = 1; roll <= 6; roll++) {
            MovementService movement = movement();
            Game game = game(movement);
            Token token = game.getPlayers().get(1).getTokens().get(0);
            // Position the opponent sufficiently far from the start so clamping cannot hide errors.
            token.enterCommonPath(new BoardPosition(BoardPath.COMMON_64, 54));
            int initialIndex = token.getPosition().squareIndex();
            SurpriseService service = new SurpriseService(new Random(1), movement);
            SurpriseResult result = service.resolveOpponentMove(game, token, roll);
            assertEquals(SurpriseType.MOVE_OPPONENT_BACK, result.getType());
            assertEquals(initialIndex - (roll + 1) / 2, token.getPosition().squareIndex(),
                    "Incorrect rounded retreat for die result " + roll);
        }
    }

    @Test
    void invalidOpponentRollAndForeignTokenMustNotChangeGameState() {
        MovementService movement = movement();
        Game game = game(movement);
        Token source = activeToken(game);
        BoardPosition before = source.getPosition();
        SurpriseService service = new SurpriseService(new Random(1), movement);
        for (int invalid : new int[]{-1, 0, 7, 100}) {
            assertThrows(IllegalArgumentException.class,
                    () -> service.resolveOpponentMove(game, source, invalid));
            assertEquals(before, source.getPosition());
        }
        Player outsider = new Player("Outsider", PlayerColor.GREEN, 8);
        assertThrows(IllegalArgumentException.class,
                () -> service.applySurprise(game, outsider.getTokens().get(0), SurpriseType.RETURN_TO_CASTLE));
        assertEquals(before, source.getPosition());
    }
}
