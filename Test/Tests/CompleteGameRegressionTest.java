package Tests;

import Model.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** End-to-end model regression with real movement, turns, dice and landing effects. */
class CompleteGameRegressionTest {
    static Stream<Arguments> scenarios() {
        return Stream.of(Difficulty.values()).flatMap(level ->
                java.util.stream.IntStream.rangeClosed(2, 4).boxed().flatMap(players ->
                        java.util.stream.IntStream.range(0, 3).mapToObj(seed ->
                                Arguments.of(level, players, seed))));
    }

    @ParameterizedTest
    @MethodSource("scenarios")
    void fixedScenariosCompleteWithConsistentPositionsAndRanking(
            Difficulty difficulty, int count, int seed) {
        Random random = new Random(777 + seed);
        Dice dice = new Dice(random);
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        MovementService movement = new MovementService(routes, blocks, new CaptureService());
        List<Question> bank = new ArrayList<>();
        for (int i = 1; i <= 42; i++) {
            bank.add(new Question(i, "Fixture question " + i,
                    List.of("A", "B", "C", "D"), 0, Difficulty.values()[(i - 1) % 3]));
        }
        QuestionRepository repository = new QuestionRepository() {
            public List<Question> loadAll() { return List.copyOf(bank); }
            public void saveAll(List<Question> questions) { fail("Gameplay must not modify the bank"); }
        };
        LandingResolver resolver = new LandingResolver(movement,
                new QuestionService(repository, random), new SurpriseService(random, movement),
                routes, blocks);
        List<Player> players = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            players.add(new Player("Player " + index, PlayerColor.values()[index], 1 + 4 * index));
        }
        Game game = new Game(players, new BoardGenerator(random).createBoard(difficulty),
                difficulty, movement);
        TurnManager turns = game.getTurnManager();
        List<Player> observedFinishOrder = new ArrayList<>();
        int rolls = 0;
        while (!game.isFinished()) {
            assertTrue(++rolls <= 30_000, "Fixed regression scenario must terminate");
            assertStableState(game);
            assertTrue(turns.canRoll());
            boolean special = turns.isSpecialTurnActive();
            DiceRollResult roll = special ? dice.rollSpecial(difficulty) : dice.roll(difficulty);
            TurnOutcome outcome = turns.registerRoll(game, roll);
            if (special && outcome == TurnOutcome.WAIT_FOR_EVENT) {
                turns.completeSpecialTurn(game);
                turns.completeSpecialEvents(game);
                continue;
            }
            if (outcome != TurnOutcome.WAIT_FOR_SELECTION) continue;
            Move move = choose(movement.getLegalMoves(game, roll), random);
            assertTrue(game.getCurrentPlayer().ownsToken(move.getToken()));
            LandingResolution resolution;
            if (special) {
                PendingEvent event = resolver.beginSpecialTurnSelection(game).getPendingEvent();
                resolution = resolver.resolveSpecialTurnMove(game, event, move);
            } else {
                MoveResult moved = movement.executeMove(game, move);
                turns.registerCompletedMovement(game, moved);
                resolution = resolver.resolveMovement(game, moved);
            }
            rememberFinishers(players, observedFinishOrder);
            int steps = 0;
            while (resolution.getStatus() == LandingStatus.CONTINUE_CHAIN
                    || resolution.getStatus() == LandingStatus.WAITING_FOR_INPUT) {
                assertTrue(++steps <= 1000, "One landing chain must make progress");
                if (resolution.getStatus() == LandingStatus.CONTINUE_CHAIN) {
                    resolution = resolver.continueChain(game, resolution);
                } else {
                    PendingEvent event = resolution.getPendingEvent();
                    resolution = switch (event.getEventType()) {
                        case QUESTION -> resolver.submitAnswer(game, event, random.nextInt(4));
                        case OPPONENT_SELECTION -> resolver.submitOpponentChoice(game, event,
                                choose(resolver.getEligibleOpponents(game), random));
                        case OPPONENT_ROLL -> resolver.submitOpponentRoll(game, event, random.nextInt(6) + 1);
                        case OPPONENT_TOKEN_SELECTION -> resolver.submitOpponentTokenChoice(game, event,
                                choose(resolver.getEligibleOpponentTokens(game, event), random));
                        default -> throw new AssertionError("Unexpected pending event");
                    };
                }
                rememberFinishers(players, observedFinishOrder);
            }
            if (!game.isFinished()) turns.completeSpecialEvents(game);
        }
        assertEquals(count - 1, observedFinishOrder.size());
        assertEquals(count - 1, players.stream().filter(Player::isFinished).count());
        List<Player> ranking = game.getFinalRanking();
        assertEquals(observedFinishOrder, ranking.subList(0, count - 1));
        assertFalse(ranking.getLast().isFinished());
        assertEquals(new HashSet<>(players), new HashSet<>(ranking));
        assertFalse(turns.canRoll());
        assertEquals(TurnPhase.GAME_FINISHED, turns.getPhase());
        assertEquals(42, bank.size());
    }

    private static void rememberFinishers(List<Player> players, List<Player> observed) {
        for (Player player : players) {
            if (player.getTokens().stream().allMatch(Token::isFinished) && !observed.contains(player)) {
                observed.add(player);
            }
        }
    }

    private static void assertStableState(Game game) {
        assertFalse(game.getCurrentPlayer().isFinished());
        Set<Integer> identifiers = new HashSet<>();
        for (Player player : game.getPlayers()) {
            assertEquals(4, player.getTokens().size());
            for (Token token : player.getTokens()) {
                assertTrue(identifiers.add(token.getId()));
                if (token.isInCastle() || token.isFinished()) {
                    assertNull(token.getPosition());
                } else {
                    assertNotNull(token.getPosition());
                    assertTrue(game.getBoard().containsPosition(token.getPosition()));
                    if (token.isOnHomePath()) {
                        assertEquals(BoardPath.homeId(player.getColor()), token.getPosition().pathId());
                    }
                }
            }
        }
    }

    private static <T> T choose(List<T> candidates, Random random) {
        assertFalse(candidates.isEmpty());
        return candidates.get(random.nextInt(candidates.size()));
    }
}
