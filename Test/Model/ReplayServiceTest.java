package Model;

import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import static org.junit.jupiter.api.Assertions.*;

class ReplayServiceTest {
    @TempDir Path dir;

    private record Setup(EngineFactory factory, SavedGameRepository saves, ReplayService service, GameEngine game) {}
    private Setup setup() {
        return setup(() -> 0);
    }

    private Setup setup(LongSupplier monotonic) {
        var repo = new QuestionRepository() {
            public List<Question> loadAll() { return GameEngineTest.bank(); }
            public void saveAll(List<Question> q) { throw new AssertionError(); }
        };
        var factory = new EngineFactory(repo, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), monotonic,
                new LearningAnalyticsService(dir.resolve("replay.db")));
        var saves = new SavedGameRepository(dir.resolve("saves"));
        var game = factory.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.BOT), 42);
        return new Setup(factory, saves, new ReplayService(factory, saves), game);
    }

    @Test void framesAreImmutableAndIncludeInitialAndEveryAcceptedCommand() {
        var s = setup();
        var game = s.game();
        for (int i = 0; i < 25; i++) game.dispatch(GameEngineTest.next(game.snapshot(), new Random(i)));
        s.saves().save(game.journal());
        var frames = s.service().frames(game.snapshot().gameId());
        assertEquals(26, frames.size());
        assertEquals(0, frames.getFirst().version());
        assertEquals(game.snapshot(), frames.getLast());
        assertThrows(UnsupportedOperationException.class, () -> frames.clear());
    }

    @Test void readingFramesLeavesSavedJournalUntouched() {
        var s = setup();
        var game = s.game();
        game.dispatch(GameEngineTest.command(game.snapshot(), CommandType.ROLL, null, null));
        s.saves().save(game.journal());
        var old = s.saves().load(game.snapshot().gameId()).orElseThrow();
        s.service().frames(game.snapshot().gameId());
        assertEquals(old.entries(), s.saves().load(game.snapshot().gameId()).orElseThrow().entries());
    }

    @Test void resumeUsesSameIdentityAndJournaledPause() {
        var s = setup();
        var game = s.game();
        game.dispatch(GameEngineTest.command(game.snapshot(), CommandType.ROLL, null, null));
        s.saves().save(game.journal());
        var resumed = s.service().resume(game.snapshot().gameId());
        assertEquals(game.snapshot().gameId(), resumed.snapshot().gameId());
        assertTrue(resumed.snapshot().paused());
        assertEquals(game.snapshot().version() + 1, resumed.snapshot().version());
        assertEquals(CommandType.PAUSE, resumed.journal().entries().getLast().command().type());
        assertEquals(resumed.snapshot(), s.factory().replay(resumed.journal(), 2).snapshot());
    }

    @Test void alreadyPausedSaveKeepsItsVersion() {
        var s = setup();
        var game = s.game();
        game.dispatch(GameEngineTest.command(game.snapshot(), CommandType.PAUSE, null, null));
        s.saves().save(game.journal());
        assertEquals(game.snapshot(), s.service().resume(game.snapshot().gameId()).snapshot());
    }

    @Test void restoringUnpausedSavePreservesElapsedTimeUntilExplicitResume() {
        var nanos = new AtomicLong();
        var advanceOnRead = new AtomicBoolean();
        var s = setup(() -> advanceOnRead.get() ? nanos.getAndAdd(100_000_000L) : nanos.get());
        nanos.set(2_500_000_000L);
        var saved = s.game().dispatch(GameEngineTest.command(s.game().snapshot(), CommandType.ROLL, null, null));
        assertTrue(saved.accepted());
        assertEquals(2500, saved.snapshot().elapsedMillis());
        s.saves().save(s.game().journal());

        // Advance on every live time read to expose any premature clock start,
        // independently of machine speed or thread scheduling.
        nanos.set(90_000_000_000L);
        advanceOnRead.set(true);
        var restored = s.service().resume(saved.snapshot().gameId());
        var paused = restored.snapshot();
        assertTrue(paused.paused());
        assertEquals(saved.snapshot().version() + 1, paused.version());
        assertEquals(2500, paused.elapsedMillis());
        var pauseEntry = restored.journal().entries().getLast();
        assertEquals(CommandType.PAUSE, pauseEntry.command().type());
        assertEquals(2500, pauseEntry.activeMillis());
        assertEquals(paused, s.factory().replay(restored.journal(), (int) paused.version()).snapshot());

        nanos.addAndGet(7_000_000_000L);
        assertEquals(2500, restored.snapshot().elapsedMillis());
        advanceOnRead.set(false);
        var resumed = restored.dispatch(GameEngineTest.command(restored.snapshot(), CommandType.RESUME, null, null));
        assertTrue(resumed.accepted());
        assertFalse(resumed.snapshot().paused());
        assertEquals(2500, resumed.snapshot().elapsedMillis());
        nanos.addAndGet(1_000_000_000L);
        assertEquals(3500, restored.snapshot().elapsedMillis());
    }

    @Test void restoringAlreadyPausedSavePreservesElapsedTimeAndVersionWithAdvancingClock() {
        var nanos = new AtomicLong();
        var advanceOnRead = new AtomicBoolean();
        var s = setup(() -> advanceOnRead.get() ? nanos.getAndAdd(100_000_000L) : nanos.get());
        nanos.set(2_500_000_000L);
        var saved = s.game().dispatch(GameEngineTest.command(s.game().snapshot(), CommandType.PAUSE, null, null));
        assertTrue(saved.accepted());
        assertEquals(2500, saved.snapshot().elapsedMillis());
        s.saves().save(s.game().journal());

        nanos.set(90_000_000_000L);
        advanceOnRead.set(true);
        var restored = s.service().resume(saved.snapshot().gameId());
        assertEquals(saved.snapshot(), restored.snapshot());
        nanos.addAndGet(8_000_000_000L);
        assertEquals(2500, restored.snapshot().elapsedMillis());
        assertEquals(saved.snapshot().version(), restored.snapshot().version());
        assertEquals(1, restored.journal().entries().size());
    }

    @Test void terminalSaveCanBeReplayedButNotResumed() {
        var s = setup();
        var game = s.game();
        game.dispatch(GameEngineTest.command(game.snapshot(), CommandType.ABANDON, null, null));
        s.saves().save(game.journal());
        assertTrue(s.service().frames(game.snapshot().gameId()).getLast().abandoned());
        assertThrows(IllegalStateException.class, () -> s.service().resume(game.snapshot().gameId()));
    }

    @Test void individuallyRequestedFramesMatchFullReplayAndDoNotMutateLiveSessionOrStorage() throws Exception {
        var nanos = new AtomicLong();
        var s = setup(nanos::get);
        var game = s.game();
        for (int i = 0; i < 30; i++) {
            nanos.addAndGet(100_000_000L);
            assertTrue(game.dispatch(GameEngineTest.next(game.snapshot(), new Random(i))).accepted());
        }
        var live = game.snapshot();
        var id = live.gameId();
        s.saves().save(game.journal());
        var stored = s.saves().load(id).orElseThrow();
        var path = dir.resolve("saves").resolve(id + ".tgrsave");
        byte[] original = java.nio.file.Files.readAllBytes(path);
        var all = s.service().frames(id);
        assertEquals(live.version() + 1, all.size());
        LastRollDto previous = null;
        for (int i = 1; i < all.size(); i++) {
            var frame = all.get(i);
            var command = stored.entries().get(i - 1).command();
            if (Set.of(CommandType.ROLL, CommandType.SPECIAL_ROLL, CommandType.OPPONENT_ROLL)
                    .contains(command.type())) {
                assertNotNull(frame.lastRoll());
                assertEquals(i, frame.lastRoll().version());
                assertEquals(command.type(), frame.lastRoll().commandType());
                if (previous != null) assertNotEquals(previous.eventId(), frame.lastRoll().eventId());
            } else {
                assertEquals(previous, frame.lastRoll());
            }
            assertNull(frame.saveStatus(), "Historical frames are not new save receipts.");
            previous = frame.lastRoll();
        }
        for (int i = all.size() - 1; i >= 0; i--) {
            var frame = s.service().frame(stored, i);
            assertEquals(i, frame.version());
            assertEquals(all.get(i), frame);
            assertEquals(id, frame.gameId());
        }
        assertThrows(IllegalArgumentException.class, () -> s.service().frame(stored, -1));
        assertThrows(IllegalArgumentException.class, () -> s.service().frame(stored, all.size()));
        assertEquals(live, game.snapshot());
        assertArrayEquals(original, java.nio.file.Files.readAllBytes(path));
        assertEquals(stored.effectsConfirmedThrough(), s.saves().load(id).orElseThrow().effectsConfirmedThrough());
    }

    @Test void absentSaveReturnsExplicitError() {
        var s = setup();
        assertThrows(IllegalArgumentException.class, () -> s.service().frames(UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> s.service().resume(UUID.randomUUID()));
    }
}
