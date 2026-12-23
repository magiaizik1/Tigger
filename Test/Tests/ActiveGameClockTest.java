package Tests;

import Model.BoardGenerator;
import Model.CsvGameHistoryRepository;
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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ActiveGameClockTest {
    private static final Instant START = Instant.parse("2026-12-22T10:00:00Z");
    private AtomicLong nanos;
    private ActiveGameClock clock;

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong(42);
        clock = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC), nanos::get, START);
    }

    private void advance(long millis) {
        nanos.addAndGet(millis * 1_000_000);
    }

    @Test
    void startsAtZeroAndCountsOnlyMonotonicProgress() {
        assertEquals(0, clock.elapsedMillis());
        assertEquals(START, clock.gameClock().instant());
        advance(1_250);
        assertEquals(1_250, clock.elapsedMillis());
        assertEquals(START.plusMillis(1_250), clock.gameClock().instant());
    }

    @Test
    void pauseFreezesTimeAndResumeExcludesBreak() {
        advance(1_000);
        clock.pause();
        advance(180_000);
        assertEquals(1_000, clock.elapsedMillis());
        assertEquals(START.plusSeconds(1), clock.gameClock().instant());
        clock.resume();
        advance(2_000);
        assertEquals(3_000, clock.elapsedMillis());
    }

    @Test
    void pauseStateReflectsTransitionsWithoutAdvancingOrResumingTheClock() {
        assertFalse(clock.isPaused());
        advance(500);
        clock.pause();
        advance(8_000);
        assertTrue(clock.isPaused());
        assertTrue(clock.isPaused());
        assertEquals(500, clock.elapsedMillis());

        clock.resume();
        assertFalse(clock.isPaused());
        advance(250);
        assertEquals(750, clock.elapsedMillis());
        clock.finish();
        assertFalse(clock.isPaused());
        clock.pause();
        assertFalse(clock.isPaused());
    }

    @Test
    void pauseStateIsRestoredAndClearedWhenFinishing() {
        clock.restore(1_200, true, false);
        assertTrue(clock.isPaused());
        advance(50_000);
        assertEquals(1_200, clock.elapsedMillis());
        clock.finish();
        assertFalse(clock.isPaused());
        clock.restore(2_300, true, true);
        assertFalse(clock.isPaused());
        clock.restore(3_400, false, false);
        assertFalse(clock.isPaused());
    }

    @Test
    void repeatedPauseAndResumeAreIdempotentAcrossBreaks() {
        advance(500);
        clock.pause();
        advance(3_000);
        clock.pause();
        clock.resume();
        advance(700);
        clock.resume();
        advance(300);
        clock.pause();
        advance(4_000);
        clock.resume();
        advance(500);
        assertEquals(2_000, clock.elapsedMillis());
    }

    @Test
    void fractionalMillisecondsSurvivePollingAndPause() {
        nanos.addAndGet(600_000);
        assertEquals(0, clock.elapsedMillis());
        clock.pause();
        advance(100);
        clock.resume();
        nanos.addAndGet(400_000);
        assertEquals(1, clock.elapsedMillis());
        nanos.addAndGet(1_250_000);
        assertEquals(2, clock.elapsedMillis());
        nanos.addAndGet(750_000);
        assertEquals(3, clock.elapsedMillis());
    }

    @Test
    void finishWhileActiveFreezesTimeEvenAfterResume() {
        advance(2_500);
        clock.finish();
        advance(10_000);
        clock.resume();
        clock.pause();
        clock.finish();
        assertEquals(2_500, clock.elapsedMillis());
        assertEquals(START.plusMillis(2_500), clock.gameClock().instant());
    }

    @Test
    void finishingWhilePausedDoesNotIncludeBreak() {
        advance(750);
        clock.pause();
        advance(15_000);
        clock.finish();
        advance(2_000);
        clock.resume();
        assertEquals(750, clock.elapsedMillis());
    }

    @Test
    void restorePausedUsesRecordedDurationAndFreshMonotonicOrigin() {
        advance(20_000);
        clock.restore(4_500, true, false);
        advance(80_000);
        assertEquals(4_500, clock.elapsedMillis());
        clock.resume();
        advance(500);
        assertEquals(5_000, clock.elapsedMillis());
    }

    @Test
    void restoreActiveAndCompletedSessions() {
        advance(40_000);
        clock.restore(7_000, false, false);
        advance(1_000);
        assertEquals(8_000, clock.elapsedMillis());
        clock.restore(12_000, false, true);
        advance(90_000);
        clock.resume();
        assertEquals(12_000, clock.elapsedMillis());
    }

    @Test
    void negativeRestoreIsRejectedWithoutChangingState() {
        advance(1_000);
        assertThrows(IllegalArgumentException.class, () -> clock.restore(-1, false, false));
        advance(500);
        assertEquals(1_500, clock.elapsedMillis());
    }

    @Test
    void wallClockJumpsDoNotAffectDuration() {
        AtomicLong wallMillis = new AtomicLong(START.toEpochMilli());
        Clock changingWall = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) {
                return Clock.fixed(instant(), zone);
            }
            @Override public Instant instant() { return Instant.ofEpochMilli(wallMillis.get()); }
        };
        ActiveGameClock session = new ActiveGameClock(changingWall, nanos::get, START);
        wallMillis.addAndGet(86_400_000);
        advance(2_000);
        assertEquals(START.plusSeconds(2), session.gameClock().instant());
        wallMillis.addAndGet(-172_800_000);
        advance(1_000);
        assertEquals(3_000, session.elapsedMillis());
    }

    @Test
    void regressingSourceDoesNotDoubleCountRecoveredInterval() {
        advance(100);
        assertEquals(100, clock.elapsedMillis());
        advance(-50);
        assertEquals(100, clock.elapsedMillis());
        advance(50);
        assertEquals(100, clock.elapsedMillis());
        advance(25);
        assertEquals(125, clock.elapsedMillis());
    }

    @Test
    void nanoTimeWraparoundDoesNotLoseActiveInterval() {
        nanos.set(Long.MAX_VALUE - 500_000);
        clock = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC), nanos::get, START);
        advance(2);
        assertEquals(2, clock.elapsedMillis());
    }

    @Test
    void clockZoneViewsShareTheSameSession() {
        Clock alternate = clock.gameClock().withZone(ZoneId.of("Asia/Jerusalem"));
        advance(1_000);
        assertEquals(ZoneId.of("Asia/Jerusalem"), alternate.getZone());
        assertEquals(clock.gameClock().instant(), alternate.instant());
        clock.pause();
        advance(10_000);
        assertEquals(START.plusSeconds(1), alternate.instant());
    }

    @Test
    void independentSessionsDoNotPauseEachOther() {
        ActiveGameClock other = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC),
                nanos::get, START);
        advance(1_000);
        clock.pause();
        advance(2_000);
        assertEquals(1_000, clock.elapsedMillis());
        assertEquals(3_000, other.elapsedMillis());
    }

    @Test
    void existingGameAndCsvUseActiveDurationNotBreakTime(@TempDir Path directory) throws Exception {
        Player first = new Player("First", PlayerColor.RED, 0);
        Player second = new Player("Second", PlayerColor.BLUE, 4);
        Game game = new Game(List.of(first, second),
                new BoardGenerator(new Random(42)).createBoard(Difficulty.EASY),
                Difficulty.EASY, new MockMoveAvailability(true), clock.gameClock());
        advance(60_000);
        clock.pause();
        advance(300_000);
        clock.resume();
        advance(15_000);
        first.getTokens().forEach(Token::finish);
        game.registerFinishedPlayer(first);
        clock.finish();
        game.finishGame();
        assertEquals(START, game.getStartTime());
        assertEquals(Duration.ofSeconds(75), game.getDuration());
        GameResult result = new GameResult(game.getGameId(), game.getDifficulty(),
                game.getStartTime(), List.of(first.getName(), second.getName()), game.getDuration());
        Path csv = directory.resolve("Game.csv");
        CsvGameHistoryRepository repository = new CsvGameHistoryRepository(csv, ZoneOffset.UTC);
        repository.append(result);
        assertEquals(List.of(result), repository.loadAll());
        assertTrue(Files.readAllLines(csv).get(1).endsWith(",00:01:15"));
    }
}
