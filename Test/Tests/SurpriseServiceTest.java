package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.*;

/**
 * FR-27: unit/contract checks for the six surprises.
 * TurnManager transitions are checked separately in SurpriseLandingIntegrationTest.
 */
class SurpriseServiceTest {

    private static MovementService movement() {
        return new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
    }

    private static Game game(MovementService movement) {
        return new Game(
                List.of(new Player("Red", PlayerColor.RED, 0),
                        new Player("Blue", PlayerColor.BLUE, 4)),
                new BoardGenerator(new Random(13)).createBoard(Difficulty.MEDIUM),
                Difficulty.MEDIUM, movement);
    }

    private static Token activeToken(Game game) {
        Token token = game.getPlayers().get(0).getTokens().get(0);
        token.enterCommonPath(game.getBoard().getStartPosition(PlayerColor.RED));
        return token;
    }

    /**
     * Enter RESOLVING by performing and registering a real normal move.
     * Do NOT change TurnManager's phase through reflection or mock movement.
     */
    private static Token finishNormalMove(Game game, MovementService movement) {
        Token token = activeToken(game);
        DiceRollResult roll = new DiceRollResult(Difficulty.MEDIUM, 1, 2);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                game.getTurnManager().registerRoll(game, roll));
        Move move = movement.getLegalMoves(game, roll).stream()
                .filter(candidate -> candidate.getToken() == token)
                .findFirst().orElseThrow();
        MoveResult completed = movement.executeMove(game, move);
        game.getTurnManager().registerCompletedMovement(game, completed);
        assertEquals(TurnPhase.RESOLVING, game.getTurnManager().getPhase());
        assertNull(game.getCurrentRoll());
        return token;
    }

    @Test
    void drawsAllSixSurprisesWithinSpecifiedProbabilityTolerance() {
        SurpriseService service = new SurpriseService(new Random(20261119), movement());
        Map<SurpriseType, Integer> counts = new EnumMap<>(SurpriseType.class);
        int trials = 100_000;
        for (int i = 0; i < trials; i++) {
            SurpriseType result = service.drawSurprise();
            assertNotNull(result);
            counts.merge(result, 1, Integer::sum);
        }
        assertEquals(6, counts.size(), "All six surprises must be reachable");
        Map<SurpriseType, Double> expected = Map.of(
                SurpriseType.DIRECT_FINISH, 0.10,
                SurpriseType.MOVE_OPPONENT_BACK, 0.10,
                SurpriseType.RETURN_TO_CASTLE, 0.10,
                SurpriseType.MOVE_BACK_THREE, 0.30,
                SurpriseType.SKIP_NEXT_TURN, 0.30,
                SurpriseType.EXTRA_ULTRABOOST_ROLL, 0.10);
        for (Map.Entry<SurpriseType, Double> entry : expected.entrySet()) {
            double observed = counts.getOrDefault(entry.getKey(), 0) / (double) trials;
            assertEquals(entry.getValue(), observed, 0.01,
                    "Unexpected draw probability for " + entry.getKey());
        }
    }

    @Test
    void drawCanBeRepeatedWithoutDeletingOrChangingPreviousGameState() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition before = token.getPosition();
        SurpriseService service = new SurpriseService(new Random(3), movement);
        for (int i = 0; i < 100; i++) {
            assertNotNull(service.drawSurprise());
        }
        assertEquals(before, token.getPosition());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, game.getTurnManager().getPhase());
    }

    @Test
    void directFinishMovesOnlyTheSourceTokenToFinished() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = finishNormalMove(game, movement);
        Token other = game.getPlayers().get(0).getTokens().get(1);
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.DIRECT_FINISH);
        assertEquals(SurpriseType.DIRECT_FINISH, result.getType());
        assertFalse(result.requiresInput());
        assertNotNull(result.getMovementResult());
        assertSame(token, result.getMovementResult().getMove().getToken());
        assertTrue(token.isFinished());
        assertNull(token.getPosition());
        assertTrue(other.isInCastle());
        assertEquals(TurnPhase.RESOLVING, game.getTurnManager().getPhase());
    }

    @Test
    void returnToCastleReturnsOnlyAffectedToken() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = finishNormalMove(game, movement);
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.RETURN_TO_CASTLE);
        assertEquals(SurpriseType.RETURN_TO_CASTLE, result.getType());
        assertFalse(result.requiresInput());
        assertNotNull(result.getMovementResult());
        assertTrue(token.isInCastle());
        assertNull(token.getPosition());
        assertTrue(game.getPlayers().get(1).getTokens().stream()
                .allMatch(Token::isInCastle));
    }

    @Test
    void moveBackThreeRetreatsButNeverIntoCastleOrBelowStart() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = finishNormalMove(game, movement);
        BoardPosition start = game.getBoard().getStartPosition(PlayerColor.RED);
        assertNotEquals(start, token.getPosition(),
                "The fixture must actually move before testing the retreat");
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.MOVE_BACK_THREE);
        assertEquals(SurpriseType.MOVE_BACK_THREE, result.getType());
        assertFalse(result.requiresInput());
        assertNotNull(result.getMovementResult());
        assertEquals(MoveKind.SURPRISE_EFFECT,
                result.getMovementResult().getMove().getMoveKind());
        assertFalse(token.isInCastle());
        assertEquals(start, token.getPosition(),
                "Backward movement is clamped at the route start");
    }

    @Test
    void skipNextTurnReturnsInstructionWithoutMovingOrChangingTurnManager() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition before = token.getPosition();
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.SKIP_NEXT_TURN);
        assertEquals(SurpriseType.SKIP_NEXT_TURN, result.getType());
        assertFalse(result.requiresInput());
        assertNull(result.getMovementResult());
        assertEquals(before, token.getPosition());
        assertFalse(game.getCurrentPlayer().consumeSkippedTurn(),
                "Scheduling a skip is LandingResolver's responsibility");
        assertEquals(TurnPhase.WAITING_FOR_ROLL, game.getTurnManager().getPhase());
    }

    @Test
    void opponentChoiceDoesNotMoveAnOpponentBeforeValidSelectionAndRoll() {
        MovementService movement = movement();
        Game game = game(movement);
        Token source = activeToken(game);
        Token opponent = game.getPlayers().get(1).getTokens().get(0);
        BoardPosition before = source.getPosition();
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, source, SurpriseType.MOVE_OPPONENT_BACK);
        assertEquals(SurpriseType.MOVE_OPPONENT_BACK, result.getType());
        assertTrue(result.requiresInput());
        assertNull(result.getMovementResult());
        assertEquals(before, source.getPosition());
        assertTrue(opponent.isInCastle());
    }

    @Test
    void ultraBoostRequestsInputWithoutMovingOrSchedulingDirectly() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition before = token.getPosition();
        SurpriseResult result = new SurpriseService(new Random(1), movement)
                .applySurprise(game, token, SurpriseType.EXTRA_ULTRABOOST_ROLL);
        assertEquals(SurpriseType.EXTRA_ULTRABOOST_ROLL, result.getType());
        assertTrue(result.requiresInput(),
                "The resolver consumes the request and schedules the special turn");
        assertNull(result.getMovementResult());
        assertEquals(before, token.getPosition());
        assertFalse(game.getTurnManager().isSpecialTurnPending(),
                "SurpriseService must not schedule turns directly");
        assertFalse(game.getTurnManager().isSpecialTurnActive());
    }

    @Test
    void opponentRetreatUsesCeilingOfHalfRegularRollForEveryFace() {
        for (int roll = 1; roll <= 6; roll++) {
            MovementService movement = movement();
            Game game = game(movement);
            finishNormalMove(game, movement);
            Token opponent = game.getPlayers().get(1).getTokens().get(0);
            opponent.enterCommonPath(new BoardPosition(BoardPath.COMMON_64, 54));
            int originalIndex = opponent.getPosition().squareIndex();
            SurpriseResult result = new SurpriseService(new Random(1), movement)
                    .resolveOpponentMove(game, opponent, roll);
            assertEquals(SurpriseType.MOVE_OPPONENT_BACK, result.getType());
            assertFalse(result.requiresInput());
            assertNotNull(result.getMovementResult());
            assertEquals(MoveKind.SURPRISE_EFFECT,
                    result.getMovementResult().getMove().getMoveKind());
            assertSame(opponent, result.getMovementResult().getMove().getToken());
            assertEquals(originalIndex - (roll + 1) / 2,
                    opponent.getPosition().squareIndex(),
                    "Incorrect rounded retreat for die result " + roll);
        }
    }

    @Test
    void movementEffectsCannotExecuteOutsideLandingResolution() {
        MovementService movement = movement();
        Game game = game(movement);
        Token token = activeToken(game);
        BoardPosition before = token.getPosition();
        SurpriseService service = new SurpriseService(new Random(1), movement);
        for (SurpriseType type : List.of(
                SurpriseType.DIRECT_FINISH,
                SurpriseType.RETURN_TO_CASTLE,
                SurpriseType.MOVE_BACK_THREE)) {
            assertThrows(IllegalStateException.class,
                    () -> service.applySurprise(game, token, type));
            assertEquals(before, token.getPosition(), "Rejected effects must not mutate tokens");
        }
    }

    @Test
    void invalidOpponentRollAndForeignTokenMustNotChangeGameState() {
        MovementService movement = movement();
        Game game = game(movement);
        Token source = activeToken(game);
        BoardPosition before = source.getPosition();
        SurpriseService service = new SurpriseService(new Random(1), movement);
        for (int invalid : new int[] {-1, 0, 7, 100}) {
            assertThrows(IllegalArgumentException.class,
                    () -> service.resolveOpponentMove(game, source, invalid));
            assertEquals(before, source.getPosition());
        }
        Player outsider = new Player("Outsider", PlayerColor.GREEN, 8);
        assertThrows(IllegalArgumentException.class,
                () -> service.applySurprise(game,
                        outsider.getTokens().get(0), SurpriseType.RETURN_TO_CASTLE));
        assertEquals(before, source.getPosition());
    }
}
