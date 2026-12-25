package SystemTests;

import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.TutorRequest;
import Web.OnlineJsonCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises actual model, persistence, learning, tutor and Web serialization contracts together. */
class BonusContractIntegrationTest {
    @TempDir Path root;

    private record EngineSession(GameEngine engine) implements SessionEventCoordinator.Session {
        @Override public boolean live() { return engine.live(); }
        @Override public GameJournal journal() { return engine.journal(); }
        @Override public Optional<Question> answeredQuestion(UUID id) { return engine.answeredQuestion(id); }
        @Override public Optional<GameResult> finalResult() { return engine.finalResult(); }
        @Override public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        @Override public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }

    @Test void realAnswerJsonTutorPersistenceAndReadOnlyReplayShareOneVersionedSession() throws Exception {
        Clock wall = Clock.systemUTC();
        var questions = new FileQuestionRepository();
        var learning = new LearningAnalyticsService(root.resolve("learning.sqlite"));
        var achievements = new AchievementService(root.resolve("learning.sqlite"), wall);
        var profiles = new PlayerProfileRepository(root.resolve("profiles"), wall);
        var red = profiles.create("Alice", "fox", "ring");
        var blue = profiles.create("Bob", "owl", "star");
        var factory = new EngineFactory(questions, wall, System::nanoTime, learning);
        var saves = new SavedGameRepository(root.resolve("saves"));
        var replays = new ReplayService(factory, saves);
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var codec = new OnlineJsonCodec();
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.HARD, List.of(
                new PlayerSpec(red.profileId(), red.name(), PlayerColor.RED, PlayerKind.HUMAN, null,
                        List.of(TopicId.REVIEWS), red.avatarId(), red.tokenStyle()),
                new PlayerSpec(blue.profileId(), blue.name(), PlayerColor.BLUE, PlayerKind.HUMAN, null,
                        List.of(), blue.avatarId(), blue.tokenStyle())));
        var engine = factory.create(spec, 42L);
        var session = new EngineSession(engine);
        ExecutorService storage = Executors.newSingleThreadExecutor();
        var updates = new LinkedBlockingQueue<SessionEventCoordinator.Update>();
        var coordinator = new SessionEventCoordinator(learning, achievements, history, saves,
                (gameId, ranking) -> fail("An unfinished game must not complete a tournament"), storage);
        coordinator.setStatusAction(updates::add);
        coordinator.attach(session);
        try {
            var initial = engine.snapshot();
            coordinator.onAccepted(session, new Result(true, null, "", initial, List.of()));
            assertEquals(initial, codec.decode(codec.encode(initial), GameSnapshot.class));
            GameSnapshot questionFrame = null;
            for (int i = 0; i < 240; i++) {
                GameSnapshot current = engine.snapshot();
                if (current.allowedCommands().contains(CommandType.ANSWER)) { questionFrame = current; break; }
                Command command = nextAction(current);
                assertTrue(engine.dispatch(command).accepted(), () -> "Rejected legal command " + command);
            }
            assertNotNull(questionFrame, "Seeded game must reach an actual board question");
            String pendingJson = codec.encode(questionFrame);
            assertFalse(pendingJson.contains("\"correctIndex\"") && questionFrame.lastAnswer() == null);
            assertEquals(questionFrame, codec.decode(pendingJson, GameSnapshot.class));
            var question = questionFrame.pending().question();
            assertFalse(codec.encode(question).contains("correctIndex"));
            PlayerColor actor = questionFrame.pending().actor();
            UUID profileId = questionFrame.players().stream()
                    .filter(p -> p.color() == actor).findFirst().orElseThrow().profileId();
            Command answer = new Command(UUID.randomUUID(), questionFrame.version(), questionFrame.pending().actor(),
                    CommandType.ANSWER, 0, null);
            assertEquals(answer, codec.decode(codec.encode(answer), Command.class));
            Result result = engine.dispatch(answer);
            assertTrue(result.accepted());
            assertEquals(result, engine.dispatch(answer), "Retry must not create a second answer");
            var answered = result.events().stream().filter(event -> event.kind() == EventKind.ANSWERED).findFirst().orElseThrow();
            assertEquals(result.snapshot().lastAnswerEventId(), answered.eventId());
            assertNotEquals(questionFrame.pending().eventId(), answered.eventId());
            var realQuestion = engine.answeredQuestion(answered.eventId()).orElseThrow();
            assertEquals(question.id(), realQuestion.getId());
            assertTrue(engine.answeredQuestion(questionFrame.pending().eventId()).isEmpty());
            var tutor = new TutorService(new OfflineTutorProvider(CourseCorpus.loadBundled()));
            UUID conversation = UUID.randomUUID();
            var explanation = tutor.ask(profileId, realQuestion, new TutorRequest(conversation, answered.eventId(), "Explain this answer"));
            assertFalse(explanation.answer().isBlank());
            assertEquals(conversation, tutor.ask(profileId, realQuestion,
                    new TutorRequest(conversation, answered.eventId(), "Explain the topic further")).conversationId());

            GameSnapshot active = engine.snapshot();
            Result paused = engine.dispatch(new Command(UUID.randomUUID(), active.version(), null, CommandType.PAUSE, null, null));
            assertTrue(paused.accepted());
            awaitSaved(updates, paused.snapshot().version());
            assertEquals(1, learning.report(profileId).attempts());
            assertEquals(0, history.loadAll().size());

            UUID id = paused.snapshot().gameId();
            List<GameSnapshot> frames = replays.frames(id);
            assertEquals(paused.snapshot().version() + 1, frames.size());
            assertEquals(GameJournal.digest(paused.snapshot()), GameJournal.digest(frames.getLast()));
            GameEngine restored = replays.resume(id);
            assertEquals(id, restored.snapshot().gameId());
            assertTrue(restored.snapshot().paused());
            assertEquals(paused.snapshot().version(), restored.snapshot().version());
            assertEquals(GameJournal.digest(paused.snapshot()), GameJournal.digest(restored.snapshot()));
            assertEquals(1, learning.report(profileId).attempts(), "Replay/restore must not record a second answer");
            assertEquals(0, history.loadAll().size());
        } finally {
            coordinator.detach(session);
            storage.shutdown();
            assertTrue(storage.awaitTermination(30, TimeUnit.SECONDS));
        }
    }

    private static Command nextAction(GameSnapshot state) {
        PlayerColor actor = state.pending() == null ? state.activePlayer() : state.pending().actor();
        var allowed = state.allowedCommands();
        CommandType type;
        Integer value = null; PlayerColor target = null;
        if (allowed.contains(CommandType.ACK)) type = CommandType.ACK;
        else if (allowed.contains(CommandType.SPECIAL_ROLL)) type = CommandType.SPECIAL_ROLL;
        else if (allowed.contains(CommandType.ROLL)) type = CommandType.ROLL;
        else if (allowed.contains(CommandType.SELECT_TOKEN)) {
            type = CommandType.SELECT_TOKEN;
            value = state.legalMoves().stream().min(Comparator.comparingInt(MoveDto::tokenId)).orElseThrow().tokenId();
        } else if (allowed.contains(CommandType.SELECT_OPPONENT)) {
            type = CommandType.SELECT_OPPONENT; target = state.pending().opponents().getFirst();
        } else if (allowed.contains(CommandType.OPPONENT_ROLL)) type = CommandType.OPPONENT_ROLL;
        else if (allowed.contains(CommandType.SELECT_OPPONENT_TOKEN)) {
            type = CommandType.SELECT_OPPONENT_TOKEN; value = state.pending().eligibleTokenIds().getFirst();
        } else throw new AssertionError("Unexpected phase " + state.phase() + " " + allowed);
        return new Command(UUID.randomUUID(), state.version(), actor, type, value, target);
    }

    private static void awaitSaved(BlockingQueue<SessionEventCoordinator.Update> updates, long version) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            var update = updates.poll(1, TimeUnit.SECONDS);
            if (update == null) continue;
            if (update.status() == SessionEventCoordinator.Status.FAILED) fail("Storage failed", update.failure());
            if (update.status() == SessionEventCoordinator.Status.SAVED && update.version() == version) return;
        }
        fail("Final version was not saved");
    }
}
