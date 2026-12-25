package Model;

import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class EngineFactoryTest {
    @TempDir Path dir;
    private final AtomicLong nanos = new AtomicLong();
    private List<Question> bank = GameEngineTest.bank();
    private int reads;
    private final QuestionRepository repository = new QuestionRepository() {
        public List<Question> loadAll() { reads++; return bank; }
        public void saveAll(List<Question> questions) { throw new AssertionError(); }
    };

    private EngineFactory factory() {
        return new EngineFactory(repository, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), nanos::get,
                new LearningAnalyticsService(dir.resolve("factory.db")));
    }

    @Test void sameSeedAndSpecProduceSameInitialBoardButIndependentIds() {
        var f = factory();
        var spec = GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.BOT);
        var first = f.create(spec, 13);
        var other = f.create(spec, 13);
        assertNotEquals(first.snapshot().gameId(), other.snapshot().gameId());
        assertEquals(first.snapshot().cells(), other.snapshot().cells());
        assertEquals(first.snapshot().tokens(), other.snapshot().tokens());
        first.dispatch(GameEngineTest.command(first.snapshot(), CommandType.ROLL, null, null));
        assertEquals(0, other.snapshot().version());
    }

    @Test void replayVerifiesLongSeededGameAndEveryRecordedVersion() {
        var f = factory();
        for (long seed : List.of(7L, 43L, 101L)) {
            var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.BOT), seed);
            var random = new Random(seed);
            for (int i = 0; i < 350 && e.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
                nanos.addAndGet(3_000_000L);
                var result = e.dispatch(GameEngineTest.next(e.snapshot(), random));
                assertTrue(result.accepted(), result.message());
            }
            int count = e.journal().entries().size();
            var frames = f.replayFrames(e.journal());
            assertEquals(count + 1, frames.size());
            for (int i = 1; i <= count; i++) e.journal().verifyState(i, frames.get(i));
            var readOnly = f.replay(e.journal(), count);
            assertFalse(readOnly.live());
            assertEquals(frames.getLast(), readOnly.snapshot());
        }
    }

    @Test void restoredEnginePreservesVersionAndExcludesOfflineTime() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 19);
        nanos.set(3_000_000_000L);
        var result = e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.ROLL, null, null));
        nanos.set(90_000_000_000L);
        var restored = f.restore(e.journal());
        assertEquals(result.snapshot(), restored.snapshot());
        nanos.addAndGet(1_000_000_000L);
        assertEquals(4000, restored.snapshot().elapsedMillis());
        assertTrue(restored.live());
    }

    @Test void replayAndRestoreNeverReadChangedQuestionBank() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 24);
        e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.ROLL, null, null));
        var saved = e.journal();
        int before = reads;
        bank = List.of();
        assertEquals(saved.gameId(), f.restore(saved).snapshot().gameId());
        assertFalse(f.replay(saved, 1).live());
        assertEquals(before, reads);
        assertEquals(saved.frozenBank(), f.restore(saved).journal().frozenBank());
    }

    @Test void pauseAndResumeAreReplayedWithRecordedActiveTime() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 7);
        nanos.set(5_000_000_000L);
        e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.PAUSE, null, null));
        nanos.addAndGet(100_000_000_000L);
        e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.RESUME, null, null));
        nanos.addAndGet(2_000_000_000L);
        var result = e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.ROLL, null, null));
        var frames = f.replayFrames(e.journal());
        assertTrue(frames.get(1).paused());
        assertFalse(frames.get(2).paused());
        assertEquals(5000, frames.get(2).elapsedMillis());
        assertEquals(result.snapshot(), frames.getLast());
    }

    @Test void malformedDigestFailsClosed() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 21);
        e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.ROLL, null, null));
        GameJournal good = e.journal();
        GameJournal corrupted = good.copyThrough(0);
        var entry = good.entries().getFirst();
        corrupted.append(new GameJournal.Entry(entry.command(), entry.activeMillis(), "0".repeat(64)));
        assertThrows(IllegalStateException.class, () -> f.restore(corrupted));
    }

    @Test void unsupportedRulesVersionIsRejected() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 1);
        var j = e.journal();
        var wrong = new GameJournal(99, j.gameId(), j.startedAt(), j.seed(), j.spec(), j.frozenBank(), j.statsAtStart());
        assertThrows(IllegalArgumentException.class, () -> f.restore(wrong));
    }

    @Test void invalidReplayPositionRejected() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 2);
        assertThrows(IllegalArgumentException.class, () -> f.replay(e.journal(), -1));
        assertThrows(IllegalArgumentException.class, () -> f.replay(e.journal(), 1));
    }

    @Test void replayCannotDispatchEvenIfSnapshotWouldAllowRoll() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 1);
        GameEngine replay = f.replay(e.journal(), 0);
        assertEquals("REPLAY_ONLY", replay.dispatch(GameEngineTest.command(replay.snapshot(),
                CommandType.ROLL, null, null)).errorCode());
        assertEquals(0, replay.snapshot().version());
    }

    @Test void terminalAbandonmentRestoresAsTerminal() {
        var f = factory();
        var e = f.create(GameEngineTest.spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 5);
        e.dispatch(GameEngineTest.command(e.snapshot(), CommandType.ABANDON, null, null));
        var restored = f.restore(e.journal());
        assertTrue(restored.snapshot().abandoned());
        assertTrue(restored.journal().isFinished());
        assertTrue(restored.finalResult().isEmpty());
    }
}
