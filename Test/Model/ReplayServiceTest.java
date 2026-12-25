package Model;

import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ReplayServiceTest {
    @TempDir Path dir;

    private record Setup(EngineFactory factory, SavedGameRepository saves, ReplayService service, GameEngine game) {}
    private Setup setup() {
        var repo = new QuestionRepository() {
            public List<Question> loadAll() { return GameEngineTest.bank(); }
            public void saveAll(List<Question> q) { throw new AssertionError(); }
        };
        var factory = new EngineFactory(repo, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), () -> 0,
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

    @Test void terminalSaveCanBeReplayedButNotResumed() {
        var s = setup();
        var game = s.game();
        game.dispatch(GameEngineTest.command(game.snapshot(), CommandType.ABANDON, null, null));
        s.saves().save(game.journal());
        assertTrue(s.service().frames(game.snapshot().gameId()).getLast().abandoned());
        assertThrows(IllegalStateException.class, () -> s.service().resume(game.snapshot().gameId()));
    }

    @Test void absentSaveReturnsExplicitError() {
        var s = setup();
        assertThrows(IllegalArgumentException.class, () -> s.service().frames(UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> s.service().resume(UUID.randomUUID()));
    }
}
