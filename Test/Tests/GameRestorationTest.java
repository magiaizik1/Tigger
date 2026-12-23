package Tests;

import Model.Board;
import Model.BoardGenerator;
import Model.CsvGameHistoryRepository;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Game;
import Model.GameResult;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.Token;
import Model.Bonus.ActiveGameClock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Functional coverage of identity and active time when reconstructing a session. */
class GameRestorationTest {
    private static final Instant START = Instant.parse("2026-12-22T10:00:00Z");
    private static final UUID GAME_ID = UUID.fromString("821756ad-55b3-4f11-a377-535ec8047475");
    private static final Clock WALL = Clock.fixed(START, ZoneOffset.UTC);

    private AtomicLong nanos;
    private ActiveGameClock activeClock;
    private List<Player> players;
    private Board board;
    private MockMoveAvailability availability;

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong();
        activeClock = new ActiveGameClock(WALL, nanos::get, START);
        players = List.of(new Player("First", PlayerColor.RED, 0),
                new Player("Second", PlayerColor.BLUE, 4));
        board = new BoardGenerator(new Random(42)).createBoard(Difficulty.EASY);
        availability = new MockMoveAvailability(true);
    }

    private Game reconstruct() {
        return new Game(players, board, Difficulty.EASY, availability,
                activeClock.gameClock(), GAME_ID, START);
    }

    private void advance(long millis) {
        nanos.addAndGet(millis * 1_000_000);
    }

    private void complete(Game game, Player winner) {
        winner.getTokens().forEach(Token::finish);
        game.registerFinishedPlayer(winner);
        game.finishGame();
    }

    @Test
    void sixArgumentConstructorPreservesSuppliedIdentity() {
        Game game = new Game(players, board, Difficulty.EASY, availability,
                activeClock.gameClock(), GAME_ID);
        assertEquals(GAME_ID, game.getGameId());
        assertEquals(START, game.getStartTime());
        assertEquals(Duration.ZERO, game.getDuration());
        assertSame(players.getFirst(), game.getCurrentPlayer());
    }

    @Test
    void legacyConstructorStillCreatesDistinctIdentities() {
        Game a = new Game(players, board, Difficulty.EASY, availability, WALL);
        Game b = new Game(players, board, Difficulty.EASY, availability, WALL);
        assertNotEquals(a.getGameId(), b.getGameId());
        assertEquals(START, a.getStartTime());
    }

    @Test
    void reconstructedSessionPreservesElapsedTimeAlreadyRestored() {
        activeClock.restore(75_000, false, false);
        Game game = reconstruct();
        assertEquals(GAME_ID, game.getGameId());
        assertEquals(START, game.getStartTime());
        assertEquals(Duration.ofSeconds(75), game.getDuration());
        advance(5_000);
        assertEquals(80, game.getElapsedSeconds());
    }

    @Test
    void sixArgumentReplayCanRestoreClockAfterGameConstruction() {
        Game game = new Game(players, board, Difficulty.EASY, availability,
                activeClock.gameClock(), GAME_ID);
        activeClock.restore(33_000, false, false);
        assertEquals(START, game.getStartTime());
        assertEquals(Duration.ofSeconds(33), game.getDuration());
        assertEquals(GAME_ID, game.getGameId());
    }

    @Test
    void reconstructedPausedSessionExcludesBreakAndContinuesFromSavedTime() {
        activeClock.restore(15_000, true, false);
        Game game = reconstruct();
        advance(180_000);
        assertEquals(Duration.ofSeconds(15), game.getDuration());
        activeClock.resume();
        advance(10_000);
        assertEquals(Duration.ofSeconds(25), game.getDuration());
        assertEquals(START, game.getStartTime());
    }

    @Test
    void separatelyReplayedSessionsKeepIdentityWhileRetainingIndependentState() {
        Game first = reconstruct();
        List<Player> replayPlayers = List.of(new Player("First", PlayerColor.RED, 0),
                new Player("Second", PlayerColor.BLUE, 4));
        ActiveGameClock replayClock = new ActiveGameClock(WALL, () -> 0L, START);
        Game replay = new Game(replayPlayers,
                new BoardGenerator(new Random(42)).createBoard(Difficulty.EASY), Difficulty.EASY,
                availability, replayClock.gameClock(), GAME_ID, START);
        assertEquals(first.getGameId(), replay.getGameId());
        assertNotSame(first.getTurnManager(), replay.getTurnManager());
        assertNotSame(first.findTokenById(0), replay.findTokenById(0));
        complete(first, players.getFirst());
        assertFalse(replay.isFinished());
        assertTrue(replay.getFinishedPlayers().isEmpty());
    }

    @Test
    void completionFreezesRestoredDurationAndRanking() {
        activeClock.restore(42_000, false, false);
        Game game = reconstruct();
        advance(3_000);
        activeClock.finish();
        complete(game, players.getLast());
        advance(30_000);
        game.finishGame();
        assertEquals(GAME_ID, game.getGameId());
        assertEquals(START.plusSeconds(45), game.getEndTime());
        assertEquals(Duration.ofSeconds(45), game.getDuration());
        assertEquals(List.of(players.getLast(), players.getFirst()), game.getFinalRanking());
        assertThrows(IllegalStateException.class,
                () -> game.setCurrentRoll(new DiceRollResult(Difficulty.EASY, 6, null)));
    }

    @Test
    void restoredStartInFutureCannotProduceNegativeDuration() {
        Instant future = START.plusSeconds(5);
        Game game = new Game(players, board, Difficulty.EASY, availability,
                Clock.fixed(START, ZoneOffset.UTC), GAME_ID, future);
        assertEquals(Duration.ZERO, game.getDuration());
        complete(game, players.getFirst());
        assertEquals(future, game.getEndTime());
    }

    @Test
    void restoredIdentityAndOriginalStartAreRequired() {
        assertThrows(NullPointerException.class,
                () -> new Game(players, board, Difficulty.EASY, availability, WALL, null));
        assertThrows(NullPointerException.class,
                () -> new Game(players, board, Difficulty.EASY, availability, WALL, GAME_ID, null));
        assertThrows(NullPointerException.class,
                () -> new Game(players, board, Difficulty.EASY, availability, null, GAME_ID));
    }

    @Test
    void restoredGameStillRejectsDuplicateColorsAndTokenIds() {
        List<Player> duplicateColor = List.of(players.getFirst(),
                new Player("Duplicate", PlayerColor.RED, 4));
        List<Player> duplicateIds = List.of(players.getFirst(),
                new Player("Duplicate", PlayerColor.BLUE, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new Game(duplicateColor, board, Difficulty.EASY, availability, WALL, GAME_ID));
        assertThrows(IllegalArgumentException.class,
                () -> new Game(duplicateIds, board, Difficulty.EASY, availability, WALL, GAME_ID));
    }

    @Test
    void restoredGameRetainsDefensivePlayerListAndBoardValidation() {
        List<Player> mutable = new ArrayList<>(players);
        Game game = new Game(mutable, board, Difficulty.EASY, availability, WALL, GAME_ID);
        mutable.clear();
        assertEquals(players, game.getPlayers());
        assertThrows(UnsupportedOperationException.class, () -> game.getPlayers().clear());
        assertThrows(IllegalArgumentException.class,
                () -> new Game(players, board, Difficulty.HARD, availability, WALL, GAME_ID));
    }

    @Test
    void historyRetainsOriginalIdentityStartAndActiveDuration(@TempDir Path directory)
            throws Exception {
        activeClock.restore(55_000, false, false);
        Game game = reconstruct();
        advance(20_000);
        activeClock.finish();
        complete(game, players.getFirst());
        GameResult result = new GameResult(game.getGameId(), game.getDifficulty(),
                game.getStartTime(), game.getFinalRanking().stream().map(Player::getName).toList(),
                game.getDuration());
        Path path = directory.resolve("Game.csv");
        CsvGameHistoryRepository repository = new CsvGameHistoryRepository(path, ZoneOffset.UTC);
        repository.append(result);
        repository.append(result);
        assertEquals(List.of(result), repository.loadAll());
        String row = Files.readAllLines(path).get(1);
        assertTrue(row.startsWith(GAME_ID + ",EASY,22/12/2026;10:00:00,"));
        assertTrue(row.endsWith(",00:01:15"));
    }
}
