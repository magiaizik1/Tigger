package Tests;

import Model.Board;
import Model.BoardGenerator;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Game;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.Token;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for game completion, ranking, identity and elapsed time.
 * Covers UT-R-01 through UT-R-10 from the Iteration 3 plan and
 * additional regression cases for the Game model's defensive checks.
 * Movement, turn transitions and persistence are tested separately.
 */
class GameCompletionTest {

    private static final Instant START = Instant.parse("2026-12-07T10:00:00Z");
    private AdjustableClock clock;

    @BeforeEach
    void setUp() {
        clock = new AdjustableClock(START);
    }

    private Game newGame(int count) {
        List<Player> players = new ArrayList<>();
        PlayerColor[] colors = PlayerColor.values();
        for (int i = 0; i < count; i++) {
            players.add(new Player("Player " + (i + 1), colors[i], i * Player.TOKEN_COUNT));
        }
        return newGame(players);
    }

    /** Creates an independent board and game for each fixture. */
    private Game newGame(List<Player> players) {
        Board board = new BoardGenerator(new Random(42)).createBoard(Difficulty.EASY);
        return new Game(players, board, Difficulty.EASY,
                new MockMoveAvailability(true), clock);
    }

    /** Sets up a finished player using the existing token API. */
    private void finishTokens(Player player) {
        player.getTokens().forEach(Token::finish);
    }

    @Test // UT-R-01
    void uniqueGameIds() {
        Game first = newGame(2);
        Game second = newGame(2);
        assertNotNull(first.getGameId());
        assertNotNull(second.getGameId());
        assertNotEquals(first.getGameId(), second.getGameId());
    }

    @Test // UT-R-02
    void unfinishedPlayerCannotRegister() {
        Game game = newGame(2);
        Player player = game.getPlayers().get(0);
        player.getTokens().subList(0, 3).forEach(Token::finish);
        assertThrows(IllegalArgumentException.class, () -> game.registerFinishedPlayer(player));
        assertTrue(game.getFinishedPlayers().isEmpty());
        assertFalse(game.isReadyToFinish());
    }

    @Test // UT-R-03
    void foreignPlayerRejected() {
        Game game = newGame(2);
        Player original = game.getPlayers().get(0);
        Player foreign = new Player(original.getName(), original.getColor(), 0);
        finishTokens(foreign);
        assertThrows(IllegalArgumentException.class, () -> game.registerFinishedPlayer(foreign));
        assertTrue(game.getFinishedPlayers().isEmpty());
    }

    @Test // UT-R-04
    void finishedPlayerRegistersOnlyOnce() {
        Game game = newGame(3);
        Player player = game.getPlayers().get(0);
        finishTokens(player);
        game.registerFinishedPlayer(player);
        game.registerFinishedPlayer(player);
        assertEquals(List.of(player), game.getFinishedPlayers());
        assertFalse(game.isReadyToFinish());
    }

    @Test // UT-R-05
    void twoPlayerGameFinishesAfterOne() {
        Game game = newGame(2);
        Player first = game.getPlayers().get(0);
        Player second = game.getPlayers().get(1);
        finishTokens(second);
        game.registerFinishedPlayer(second);
        assertTrue(game.isReadyToFinish());
        game.finishGame();
        assertTrue(game.isFinished());
        assertEquals(List.of(second, first), game.getFinalRanking());
        assertFalse(first.isFinished());
    }

    @Test // UT-R-06
    void threePlayerGameNotReadyAfterOne() {
        Game game = newGame(3);
        Player player = game.getPlayers().get(1);
        finishTokens(player);
        game.registerFinishedPlayer(player);
        assertFalse(game.isReadyToFinish());
        assertThrows(IllegalStateException.class, game::finishGame);
        assertFalse(game.isFinished());
        assertNull(game.getEndTime());
    }

    @Test // UT-R-07
    void fourPlayerRankingPreservesFinishOrder() {
        Game game = newGame(4);
        List<Player> p = game.getPlayers();
        for (Player player : List.of(p.get(2), p.get(0), p.get(3))) {
            finishTokens(player);
            game.registerFinishedPlayer(player);
        }
        assertTrue(game.isReadyToFinish());
        game.finishGame();
        assertTrue(game.isFinished());
        assertEquals(List.of(p.get(2), p.get(0), p.get(3), p.get(1)), game.getFinalRanking());
    }

    @Test // UT-R-08
    void finalRankingUnavailableBeforeFinish() {
        Game game = newGame(2);
        assertThrows(IllegalStateException.class, game::getFinalRanking);
    }

    @Test // UT-R-09
    void resultListsImmutable() {
        Game game = newGame(2);
        Player player = game.getPlayers().get(0);
        finishTokens(player);
        game.registerFinishedPlayer(player);
        game.finishGame();
        assertThrows(UnsupportedOperationException.class, () -> game.getFinishedPlayers().clear());
        assertThrows(UnsupportedOperationException.class, () -> game.getFinalRanking().clear());
        assertEquals(1, game.getFinishedPlayers().size());
        assertEquals(2, game.getFinalRanking().size());
    }

    @Test // UT-R-10
    void durationFrozenAndFinishIdempotent() {
        Game game = newGame(2);
        assertEquals(START, game.getStartTime());
        assertNull(game.getEndTime());
        assertEquals(Duration.ZERO, game.getDuration());
        clock.advance(Duration.ofSeconds(75));
        assertEquals(75L, game.getElapsedSeconds());
        Player player = game.getPlayers().get(0);
        finishTokens(player);
        game.registerFinishedPlayer(player);
        game.finishGame();
        clock.advance(Duration.ofSeconds(20));
        // Time must already be frozen, before a repeated finish request.
        assertEquals(Duration.ofSeconds(75), game.getDuration());
        game.finishGame();
        assertEquals(START.plusSeconds(75), game.getEndTime());
        assertEquals(Duration.ofSeconds(75), game.getDuration());
        assertEquals(75L, game.getElapsedSeconds());
    }

    // Additional regression tests for the implemented Game contract.

    @Test
    void identicalPlayerNamesDoNotAffectRanking() {
        Player first = new Player("Same name", PlayerColor.RED, 0);
        Player second = new Player("Same name", PlayerColor.BLUE, 4);
        Game game = newGame(List.of(first, second));

        finishTokens(second);
        game.registerFinishedPlayer(second);
        game.finishGame();

        assertSame(second, game.getFinalRanking().get(0));
        assertSame(first, game.getFinalRanking().get(1));
    }

    @Test
    void additionalRegistrationCannotChangeCompletedRanking() {
        Game game = newGame(2);
        Player winner = game.getPlayers().get(1);
        Player remaining = game.getPlayers().get(0);
        finishTokens(winner);
        game.registerFinishedPlayer(winner);

        // Simulate a late or invalid attempt to register the last player.
        finishTokens(remaining);
        assertThrows(IllegalStateException.class,
                () -> game.registerFinishedPlayer(remaining));
        assertEquals(List.of(winner), game.getFinishedPlayers());

        game.finishGame();
        assertThrows(IllegalStateException.class,
                () -> game.registerFinishedPlayer(remaining));
        // Re-registering the original winner remains harmless.
        game.registerFinishedPlayer(winner);
        assertEquals(List.of(winner), game.getFinishedPlayers());
        assertEquals(List.of(winner, remaining), game.getFinalRanking());
    }

    @Test
    void backwardClockCannotProduceNegativeDuration() {
        Game game = newGame(2);
        clock.advance(Duration.ofSeconds(-10));
        assertEquals(Duration.ZERO, game.getDuration());

        Player winner = game.getPlayers().get(0);
        finishTokens(winner);
        game.registerFinishedPlayer(winner);
        game.finishGame();

        assertEquals(START, game.getEndTime());
        assertEquals(Duration.ZERO, game.getDuration());
        assertEquals(0L, game.getElapsedSeconds());
    }

    @Test
    void settingRollAfterGameCompletionIsRejected() {
        Game game = newGame(2);
        Player winner = game.getPlayers().get(0);
        finishTokens(winner);
        game.registerFinishedPlayer(winner);
        game.finishGame();

        DiceRollResult roll = new DiceRollResult(Difficulty.EASY, 6, null);
        assertNull(game.getCurrentRoll());
        assertThrows(IllegalStateException.class, () -> game.setCurrentRoll(roll));
        assertNull(game.getCurrentRoll());
        assertTrue(game.isFinished());
    }

    private static final class AdjustableClock extends Clock {
        private Instant current;
        private final ZoneId zone;

        AdjustableClock(Instant initial) {
            this(initial, ZoneOffset.UTC);
        }

        private AdjustableClock(Instant initial, ZoneId zone) {
            this.current = initial;
            this.zone = zone;
        }

        void advance(Duration amount) {
            current = current.plus(amount);
        }

        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new AdjustableClock(current, zone); }
        @Override public Instant instant() { return current; }
    }
}
