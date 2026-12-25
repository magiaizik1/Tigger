package Controller;

import Controller.SessionEventCoordinator.*;
import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.SourceRef;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class SessionEventCoordinatorTest {
    @TempDir Path directory;
    private final UUID game = UUID.randomUUID(), red = UUID.randomUUID(), blue = UUID.randomUUID();
    private final Question question = new Question(1, "Review type?", List.of("A","B","C","D"), 0,
            Difficulty.HARD, TopicId.REVIEWS, List.of(new SourceRef("test.pdf", 1, "Reviews")));
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final BlockingQueue<Update> updates = new LinkedBlockingQueue<>();
    private final AtomicInteger finishes = new AtomicInteger();
    private LearningAnalyticsService learning;
    private AchievementService achievements;
    private GameHistoryRepository history;
    private SavedGameRepository saves;
    private SessionEventCoordinator coordinator;
    private boolean failTournament;
    private List<UUID> ranking;

    @BeforeEach void setup() {
        var db = directory.resolve("learning.db");
        learning = new LearningAnalyticsService(db);
        achievements = new AchievementService(db, Clock.systemUTC());
        history = new CsvGameHistoryRepository(directory.resolve("history.csv"), ZoneOffset.UTC);
        saves = new SavedGameRepository(directory.resolve("saves"));
        coordinator = new SessionEventCoordinator(learning, achievements, history, saves, (id, players) -> {
            if (failTournament && finishes.getAndIncrement() == 0) throw new IllegalStateException("Transient");
            if (!failTournament) finishes.incrementAndGet();
            ranking = players;
        }, io);
        coordinator.setStatusAction(updates::add);
    }

    @AfterEach void close() throws InterruptedException {
        io.shutdown();
        assertTrue(io.awaitTermination(10, TimeUnit.SECONDS));
    }

    private final class Engine implements Session {
        final List<Consumer<Result>> listeners = new ArrayList<>();
        final GameJournal journal = new GameJournal(1, game, Instant.EPOCH, 17,
                new SessionSpec(GameMode.LOCAL, Difficulty.HARD, List.of(
                    new PlayerSpec(red, "Alex", PlayerColor.RED, PlayerKind.HUMAN, null, List.of(), "default", "default"),
                    new PlayerSpec(blue, "Alex", PlayerColor.BLUE, PlayerKind.BOT, BotLevel.EASY, List.of(), "default", "default"))),
                List.of(question), Map.of());
        boolean live = true;
        public boolean live() { return live; }
        public GameJournal journal() { return journal; }
        public Optional<Question> answeredQuestion(UUID eventId) { return Optional.of(question); }
        public Optional<GameResult> finalResult() {
            return Optional.of(new GameResult(game, Difficulty.HARD, Instant.EPOCH,
                    List.of("Alex","Alex"), Duration.ofSeconds(1)));
        }
        public void addListener(Consumer<Result> listener) { listeners.add(listener); }
        public void removeListener(Consumer<Result> listener) { listeners.remove(listener); }

        Result publish(boolean finish, boolean abandon, PlayerColor actor) {
            int version = journal.entries().size()+1;
            var command = new Command(UUID.randomUUID(), version-1, actor,
                    abandon ? CommandType.ABANDON : CommandType.ANSWER, abandon ? null : 0, null);
            var answer = abandon ? null : new AnswerDto(1, 0, 0, true, 3);
            var event = new GameEvent(UUID.randomUUID(), abandon ? EventKind.ABANDONED : EventKind.ANSWERED,
                    actor, null, abandon ? null : 1, "", answer);
            var snapshot = new GameSnapshot(game, version, Difficulty.HARD, List.of(), List.of(), List.of(), actor,
                    finish ? TurnPhase.GAME_FINISHED : TurnPhase.RESOLVING, null, List.of(), Set.of(), null,
                    answer, abandon ? null : event.eventId(), finish ? List.of(PlayerColor.RED, PlayerColor.BLUE) : List.of(),
                    false, abandon, 1000L * version, "", Instant.EPOCH);
            journal.append(command, snapshot);
            var result = new Result(true, null, "", snapshot, List.of(event, event));
            for (var listener : listeners) listener.accept(result);
            return result;
        }
    }

    private void expect(Status status, long version) throws Exception {
        var next = updates.poll(10, TimeUnit.SECONDS);
        assertNotNull(next);
        assertEquals(status, next.status(), () -> String.valueOf(next.failure()));
        assertEquals(version, next.version());
        assertEquals(game, next.gameId());
    }

    @Test void oneListenerAndOneRecordPerHumanAnswerAndFinish() throws Exception {
        var engine = new Engine();
        coordinator.attach(engine);
        coordinator.attach(engine);
        assertEquals(1, engine.listeners.size());
        var result = engine.publish(true, false, PlayerColor.RED);
        coordinator.onAccepted(engine, result);
        expect(Status.PENDING, 1);
        expect(Status.SAVED, 1);
        assertEquals(1, learning.report(red).attempts());
        assertEquals(1, learning.report(red).correct());
        assertEquals(1, history.loadAll().size());
        assertTrue(saves.load(game).orElseThrow().isFinished());
        assertFalse(achievements.list(red).isEmpty());
        assertTrue(achievements.list(blue).isEmpty());
        assertEquals(List.of(red, blue), ranking);
        assertEquals(1, finishes.get());
        coordinator.detach(engine);
        assertTrue(engine.listeners.isEmpty());
    }

    @Test void failureRetriesOnlyUnfinishedEffectsEvenAfterDetach() throws Exception {
        failTournament = true;
        var engine = new Engine();
        coordinator.attach(engine);
        engine.publish(true, false, PlayerColor.RED);
        expect(Status.PENDING, 1);
        expect(Status.FAILED, 1);
        coordinator.detach(engine);
        coordinator.retryPending(game);
        expect(Status.PENDING, 1);
        expect(Status.SAVED, 1);
        assertEquals(2, finishes.get());
        assertEquals(1, history.loadAll().size());
        assertEquals(1, learning.report(red).attempts());
        assertEquals(List.of(red, blue), ranking);
    }

    @Test void replayTutorialAndRejectedCommandsAreReadOnly() {
        var engine = new Engine();
        engine.live = false;
        coordinator.attach(engine);
        assertTrue(engine.listeners.isEmpty());
        coordinator.onAccepted(engine, engine.publish(true, false, PlayerColor.RED));
        coordinator.onAccepted(engine, new Result(false, "INVALID", "Rejected", null, List.of()));
        assertTrue(updates.isEmpty());
        assertTrue(saves.list().isEmpty());
        assertTrue(history.loadAll().isEmpty());
        assertEquals(0, learning.report(red).attempts());
    }

    @Test void botAndAbandonmentNeverWriteHumanAttemptsOrFinishHistory() throws Exception {
        var engine = new Engine();
        coordinator.attach(engine);
        engine.publish(false, false, PlayerColor.BLUE);
        engine.publish(false, true, null);
        expect(Status.PENDING, 1);
        expect(Status.SAVED, 1);
        expect(Status.PENDING, 2);
        expect(Status.SAVED, 2);
        assertEquals(0, learning.report(blue).attempts());
        assertTrue(history.loadAll().isEmpty());
        assertEquals(0, finishes.get());
        assertTrue(saves.load(game).orElseThrow().isFinished());
    }
}
