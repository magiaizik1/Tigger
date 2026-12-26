package SystemTests;

import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import View.GameFeedbackPanel;
import Web.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** End-to-end save/restart/replay contracts, using real accepted game commands,
 * durable journals, the ordered effects queue, CSV, SQLite and room services. */
class BonusSaveReplayFlowTest {
    @TempDir Path root;
    private static final Instant START = Instant.parse("2026-12-26T08:00:00Z");
    private static final Clock WALL = Clock.fixed(START, ZoneOffset.UTC);
    private static final long SECOND = 1_000_000_000L;

    private record LocalAdapter(GameEngine engine) implements SessionEventCoordinator.Session {
        public boolean live() { return engine.live(); }
        public GameJournal journal() { return engine.journal(); }
        public Optional<Question> answeredQuestion(UUID id) { return engine.answeredQuestion(id); }
        public Optional<GameResult> finalResult() { return engine.finalResult(); }
        public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }

    /** A new instance represents a restarted process, not a cached engine. */
    private static final class Runtime implements AutoCloseable {
        final Path root, db, historyPath;
        final AtomicLong nanos;
        final LearningAnalyticsService learning;
        final AchievementService achievements;
        final SavedGameRepository saves, roomJournals;
        final CsvGameHistoryRepository history;
        final EngineFactory factory;
        final ReplayService replays, roomReplays;
        final TournamentService tournaments;
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final Queue<SessionEventCoordinator.Update> updates = new ConcurrentLinkedQueue<>();
        final SessionEventCoordinator coordinator;
        final RoomPersistence roomPersistence;
        final RoomRegistry registry;
        final OnlineRoomService rooms;
        final Map<Integer, Question> answerKey = new HashMap<>();
        final List<LocalAdapter> attachments = new ArrayList<>();

        Runtime(Path root, long initialNanos, boolean restarted) {
            this.root = root;
            this.nanos = new AtomicLong(initialNanos);
            db = root.resolve("learning.sqlite");
            historyPath = root.resolve("history.csv");
            learning = new LearningAnalyticsService(db);
            achievements = new AchievementService(db, WALL);
            saves = new SavedGameRepository(root.resolve("checkpoints"));
            roomJournals = new SavedGameRepository(root.resolve("room-journals"));
            history = new CsvGameHistoryRepository(historyPath, ZoneOffset.UTC);
            var bundled = new FileQuestionRepository();
            bundled.loadAll().forEach(q -> answerKey.put(q.getId(), q));
            // On restart the running bank could have been replaced or removed:
            // resume and replay must depend only on the original frozen inputs.
            QuestionRepository questionSource = restarted ? new QuestionRepository() {
                public List<Question> loadAll() { throw new AssertionError("Restoration consulted the changed bank"); }
                public void saveAll(List<Question> questions) { throw new AssertionError("Replay edited the bank"); }
            } : bundled;
            factory = new EngineFactory(questionSource, WALL, nanos::get, learning);
            replays = new ReplayService(factory, saves);
            roomReplays = new ReplayService(factory, roomJournals);
            tournaments = new TournamentService(root.resolve("tournaments"), factory, achievements);
            coordinator = new SessionEventCoordinator(learning, achievements, history, saves,
                    tournaments::confirmGameResult, io);
            coordinator.setStatusAction(updates::add);
            var random = new SecureRandom();
            roomPersistence = new RoomPersistence(root.resolve("rooms"), roomJournals, factory);
            registry = new RoomRegistry(random, roomPersistence);
            rooms = new OnlineRoomService(registry, factory, new RoomAuthenticator(random, WALL),
                    coordinator, tournaments, roomPersistence, saves);
        }

        void attach(GameEngine game) {
            var session = new LocalAdapter(game);
            coordinator.attach(session);
            attachments.add(session);
            // Production's initial/newly restored checkpoint notification.
            coordinator.onAccepted(session, new Result(true, null, "", game.snapshot(), List.of()));
        }

        void drain() throws Exception {
            io.submit(() -> {}).get(120, TimeUnit.SECONDS);
        }

        void confirmed(GameSnapshot frame) throws Exception {
            drain();
            GameJournal stored = saves.load(frame.gameId()).orElseThrow();
            assertEquals(frame.version(), stored.entries().size());
            assertEquals(frame.version(), stored.effectsConfirmedThrough());
            assertTrue(stored.pendingEffectEntries().isEmpty());
            assertTrue(saves.listPendingEffects().isEmpty());
            assertTrue(updates.stream().anyMatch(u -> u.gameId().equals(frame.gameId())
                    && u.version() == frame.version() && u.status() == SessionEventCoordinator.Status.SAVED));
        }

        SessionEventCoordinator.Update failed(GameSnapshot frame) throws Exception {
            drain();
            var failure = updates.stream().filter(u -> u.gameId().equals(frame.gameId())
                    && u.version() == frame.version() && u.status() == SessionEventCoordinator.Status.FAILED)
                    .reduce((a, b) -> b).orElseThrow(() -> new AssertionError("No failure for version " + frame.version()));
            var journal = saves.load(frame.gameId()).orElseThrow();
            assertEquals(frame.version(), journal.entries().size());
            assertEquals(frame.version() - 1, journal.effectsConfirmedThrough());
            assertEquals(List.of(journal.entries().getLast()), journal.pendingEffectEntries());
            assertTrue(saves.listPendingEffects().stream().anyMatch(s -> s.gameId().equals(frame.gameId())));
            assertNotNull(failure.failure());
            assertTrue(updates.stream().noneMatch(u -> u.gameId().equals(frame.gameId())
                    && u.version() == frame.version() && u.status() == SessionEventCoordinator.Status.SAVED));
            return failure;
        }

        @Override public void close() throws Exception {
            rooms.close();
            attachments.forEach(coordinator::detach);
            io.shutdown();
            if (!io.awaitTermination(120, TimeUnit.SECONDS)) {
                io.shutdownNow();
                fail("Persistence executor did not shut down");
            }
        }
    }

    private static SessionSpec spec(GameMode mode, Difficulty difficulty, int count) {
        List<PlayerSpec> seats = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            seats.add(new PlayerSpec(UUID.randomUUID(), "Player " + i, PlayerColor.values()[i],
                    PlayerKind.HUMAN, null, List.of(), "avatar-" + i, "style-" + i));
        }
        return new SessionSpec(mode, difficulty, seats);
    }

    private static PlayerColor actor(GameSnapshot state) {
        return state.pending() == null ? state.activePlayer() : state.pending().actor();
    }

    /** Legal human decisions, including deliberately correct and incorrect
     * answers from the real question bank. No scripted dice or state writes. */
    private static final class Choices {
        final Random random;
        final Map<Integer, Question> key;
        int answered;
        Choices(long seed, Map<Integer, Question> key) { random = new Random(seed); this.key = key; }

        Command choose(GameSnapshot state) {
            for (var type : List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                    CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                    CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
                if (!state.allowedCommands().contains(type)) continue;
                Integer value = switch (type) {
                    case ANSWER -> {
                        int right = key.get(state.pending().question().id()).getCorrectOptionIndex();
                        yield answered++ % 3 == 0 ? (right + 1) % 4 : right;
                    }
                    case SELECT_TOKEN -> state.legalMoves().get(random.nextInt(state.legalMoves().size())).tokenId();
                    case SELECT_OPPONENT_TOKEN -> state.pending().eligibleTokenIds().getFirst();
                    default -> null;
                };
                return new Command(UUID.randomUUID(), state.version(), actor(state), type, value,
                        type == CommandType.SELECT_OPPONENT ? state.pending().opponents().getFirst() : null);
            }
            throw new AssertionError("No legal progress at " + state.version() + ": " + state.allowedCommands());
        }
    }

    private static Result accepted(GameEngine game, Command command) {
        var result = game.dispatch(command);
        assertTrue(result.accepted(), () -> command + ": " + result.message());
        assertEquals(command.expectedVersion() + 1, result.snapshot().version());
        assertEquals(game.snapshot(), result.snapshot());
        return result;
    }

    private static Result step(Runtime runtime, GameEngine game, Choices choices) {
        var command = choices.choose(game.snapshot());
        runtime.nanos.addAndGet(SECOND);
        return accepted(game, command);
    }

    private static Result control(GameEngine game, CommandType type) {
        return accepted(game, new Command(UUID.randomUUID(), game.snapshot().version(), null, type, null, null));
    }

    private static void verifyJournal(GameJournal expected, GameJournal actual) {
        assertEquals(expected.gameId(), actual.gameId());
        assertEquals(expected.rulesVersion(), actual.rulesVersion());
        assertEquals(expected.startedAt(), actual.startedAt());
        assertEquals(expected.seed(), actual.seed());
        assertEquals(expected.spec(), actual.spec());
        assertEquals(expected.statsAtStart(), actual.statsAtStart());
        assertEquals(expected.entries(), actual.entries());
        assertEquals(expected.isFinished(), actual.isFinished());
        assertEquals(expected.frozenBank().size(), actual.frozenBank().size());
        for (int i = 0; i < expected.frozenBank().size(); i++) {
            var a = expected.frozenBank().get(i); var b = actual.frozenBank().get(i);
            assertEquals(a.getId(), b.getId());
            assertEquals(a.getText(), b.getText());
            assertEquals(a.getOptions(), b.getOptions());
            assertEquals(a.getCorrectOptionIndex(), b.getCorrectOptionIndex());
            assertEquals(a.getDifficulty(), b.getDifficulty());
            assertEquals(a.getTopic(), b.getTopic());
            assertEquals(a.getSources(), b.getSources());
        }
    }

    private enum Point {
        ROLL, MOVE, QUESTION, ANSWER_ACK, SURPRISE_ACK, SPECIAL_ROLL, SPECIAL_MOVE,
        OPPONENT, OPPONENT_ROLL, OPPONENT_TOKEN;
        boolean reached(GameSnapshot state) {
            var p = state.pending();
            return switch (this) {
                case ROLL -> state.version() > 0 && state.allowedCommands().contains(CommandType.ROLL);
                case MOVE -> p == null && state.allowedCommands().contains(CommandType.SELECT_TOKEN);
                case QUESTION -> p != null && state.allowedCommands().contains(CommandType.ANSWER);
                case ANSWER_ACK -> p != null && p.type() == PendingEventType.QUESTION && p.requiresAck();
                case SURPRISE_ACK -> p != null && p.type() == null && p.requiresAck();
                case SPECIAL_ROLL -> state.allowedCommands().contains(CommandType.SPECIAL_ROLL);
                case SPECIAL_MOVE -> p != null && p.type() == PendingEventType.SPECIAL_TURN
                        && state.allowedCommands().contains(CommandType.SELECT_TOKEN);
                case OPPONENT -> state.allowedCommands().contains(CommandType.SELECT_OPPONENT);
                case OPPONENT_ROLL -> state.allowedCommands().contains(CommandType.OPPONENT_ROLL);
                case OPPONENT_TOKEN -> state.allowedCommands().contains(CommandType.SELECT_OPPONENT_TOKEN);
            };
        }
    }

    record SavePoint(Point point, long seed, boolean pauseFirst) {
        @Override public String toString() { return point + (pauseFirst ? " / already paused" : " / active"); }
    }

    static Stream<SavePoint> savePoints() {
        return Stream.of(new SavePoint(Point.ROLL, 7, false), new SavePoint(Point.MOVE, 43, false),
                new SavePoint(Point.MOVE, 43, true), new SavePoint(Point.QUESTION, 43, false),
                new SavePoint(Point.QUESTION, 43, true), new SavePoint(Point.ANSWER_ACK, 43, false),
                new SavePoint(Point.ANSWER_ACK, 43, true), new SavePoint(Point.SURPRISE_ACK, 7, false),
                new SavePoint(Point.SPECIAL_ROLL, 43, false), new SavePoint(Point.SPECIAL_MOVE, 43, true),
                new SavePoint(Point.OPPONENT, 7, false), new SavePoint(Point.OPPONENT_ROLL, 7, true),
                new SavePoint(Point.OPPONENT_TOKEN, 7, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("savePoints")
    void localRestartRestoresEveryInputGateClockAndExactContinuation(SavePoint point) throws Exception {
        GameSnapshot savedFrame;
        GameJournal savedJournal;
        List<GameSnapshot> frames = new ArrayList<>();
        List<Result> published = new ArrayList<>();
        Choices choices;
        try (var first = new Runtime(root, 0, false)) {
            var game = first.factory.create(spec(GameMode.LOCAL, Difficulty.HARD, 3), point.seed());
            first.attach(game);
            game.addListener(published::add);
            frames.add(game.snapshot());
            choices = new Choices(point.seed(), first.answerKey);
            for (int i = 0; i < 6000 && !point.point().reached(game.snapshot())
                    && game.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
                frames.add(step(first, game, choices).snapshot());
            }
            assertTrue(point.point().reached(game.snapshot()), () -> "Seed did not reach " + point.point());
            if (point.pauseFirst()) frames.add(control(game, CommandType.PAUSE).snapshot());
            savedFrame = game.snapshot();
            first.confirmed(savedFrame);
            savedJournal = first.saves.load(savedFrame.gameId()).orElseThrow();
            verifyJournal(game.journal(), savedJournal);
            assertEquals(savedFrame.elapsedMillis(), savedJournal.entries().getLast().activeMillis());
            assertEquals(savedFrame.version() + 1, frames.size());
            assertLearning(first, game.spec(), published);
            assertTrue(first.history.loadAll().isEmpty());
            assertReadOnlyLocalReplay(first, savedJournal, frames);
        }

        try (var restarted = new Runtime(root, 3_600 * SECOND, true)) {
            assertEquals(0, restarted.coordinator.recoverPending(), "Confirmed effects need no recovery");
            var game = restarted.replays.resume(savedFrame.gameId());
            var restored = game.snapshot();
            assertTrue(restored.paused());
            assertEquals(savedFrame.elapsedMillis(), restored.elapsedMillis());
            assertEquals(savedFrame.gameId(), restored.gameId());
            assertEquals(savedFrame.version() + (point.pauseFirst() ? 0 : 1), restored.version());
            verifyJournal(savedJournal, game.journal().copyThrough(savedJournal.entries().size()));

            // Reconstruct an independent reference from exactly the committed
            // history. Apply the same actual automatic PAUSE (if any), then
            // compare complete results through the next several accepted turns.
            var reference = restarted.factory.restore(savedJournal);
            if (point.pauseFirst()) assertEquals(savedFrame, restored);
            else {
                var autoPause = game.journal().entries().getLast();
                assertEquals(CommandType.PAUSE, autoPause.command().type());
                assertEquals(savedFrame.elapsedMillis(), autoPause.activeMillis());
                assertEquals(restored, accepted(reference, autoPause.command()).snapshot());
                frames.add(restored);
            }
            assertEquals(savedFrame.tokens(), restored.tokens());
            assertEquals(savedFrame.ranking(), restored.ranking());
            assertEquals(savedFrame.lastRoll(), restored.lastRoll());
            assertEquals(savedFrame.lastAnswer(), restored.lastAnswer());
            assertEquals(savedFrame.lastAnswerEventId(), restored.lastAnswerEventId());
            assertEquals(savedFrame.pending() == null ? null : savedFrame.pending().eventId(),
                    restored.pending() == null ? null : restored.pending().eventId());
            restarted.attach(game);
            restarted.confirmed(restored);
            assertLearning(restarted, game.spec(), published);

            // Downtime does not belong to active playing time.
            restarted.nanos.addAndGet(5_400 * SECOND);
            assertEquals(restored, game.snapshot());
            assertEquals(restored, reference.snapshot());
            assertTrue(restored.allowedCommands().contains(CommandType.RESUME));
            var blocked = new Command(UUID.randomUUID(), restored.version(), actor(restored), CommandType.ROLL, null, null);
            var rejected = game.dispatch(blocked);
            assertFalse(rejected.accepted());
            assertEquals("ILLEGAL_COMMAND", rejected.errorCode());
            assertEquals(restored, game.snapshot());

            // The same accepted pre-restart command is idempotent, even at an
            // automatic-pause version. No answer/capture is delivered again.
            var old = savedJournal.entries().getLast().command();
            assertTrue(game.dispatch(old).accepted());
            assertEquals(restored, game.snapshot());
            assertLearning(restarted, game.spec(), published);
            game.addListener(published::add);
            var resume = new Command(UUID.randomUUID(), restored.version(), null, CommandType.RESUME, null, null);
            var actualResume = accepted(game, resume);
            assertEquals(accepted(reference, resume), actualResume);
            assertEquals(savedFrame.elapsedMillis(), actualResume.snapshot().elapsedMillis());
            frames.add(actualResume.snapshot());
            assertTrue(point.point().reached(actualResume.snapshot()), "Resume must restore the original input gate");
            for (int i = 0; i < 18 && game.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
                var command = choices.choose(game.snapshot());
                restarted.nanos.addAndGet(SECOND);
                var actual = accepted(game, command);
                assertEquals(accepted(reference, command), actual, "Restored dice/question/turn streams diverged");
                assertSame(actual, game.dispatch(command));
                frames.add(actual.snapshot());
            }
            restarted.confirmed(game.snapshot());
            verifyJournal(reference.journal(), game.journal());
            assertLearning(restarted, game.spec(), published);
            var journal = restarted.saves.load(game.snapshot().gameId()).orElseThrow();
            verifyJournal(game.journal(), journal);
            assertReadOnlyLocalReplay(restarted, journal, frames);
        }
    }

    @Test
    void newGameAtVersionZeroCanBeSavedReplayedAndResumedWithoutInventingCommands() throws Exception {
        GameSnapshot initial;
        try (var first = new Runtime(root, 0, false)) {
            var game = first.factory.create(spec(GameMode.LOCAL, Difficulty.EASY, 2), 7);
            first.attach(game);
            initial = game.snapshot();
            assertEquals(0, initial.version());
            first.confirmed(initial);
            var journal = first.saves.load(initial.gameId()).orElseThrow();
            assertTrue(journal.entries().isEmpty());
            assertFalse(journal.isFinished());
            assertReadOnlyLocalReplay(first, journal, List.of(initial));
        }
        try (var restarted = new Runtime(root, 9_000 * SECOND, true)) {
            var game = restarted.replays.resume(initial.gameId());
            var paused = game.snapshot();
            assertEquals(1, paused.version());
            assertTrue(paused.paused());
            assertEquals(0, paused.elapsedMillis());
            assertEquals(initial.tokens(), paused.tokens());
            assertNull(paused.lastRoll());
            restarted.attach(game);
            restarted.confirmed(paused);
            var resumed = control(game, CommandType.RESUME).snapshot();
            restarted.confirmed(resumed);
            assertEquals(0, resumed.elapsedMillis());
            assertEquals(List.of(initial, paused, resumed), restarted.replays.frames(initial.gameId()));
            assertTrue(restarted.history.loadAll().isEmpty());
            assertEquals(0, countAttempts(restarted));
        }
    }

    @Test
    void abandonedPausedGameRemainsReplayOnlyAcrossRestartWithoutFinalRankingEffects() throws Exception {
        GameSnapshot abandoned;
        List<GameSnapshot> frames = new ArrayList<>();
        List<Result> events = new ArrayList<>();
        GameJournal saved;
        try (var first = new Runtime(root, 0, false)) {
            var game = first.factory.create(spec(GameMode.LOCAL, Difficulty.HARD, 3), 43);
            first.attach(game);
            game.addListener(events::add);
            frames.add(game.snapshot());
            var choices = new Choices(43, first.answerKey);
            for (int i = 0; i < 1000; i++) {
                var result = step(first, game, choices);
                frames.add(result.snapshot());
                if (result.events().stream().anyMatch(e -> e.kind() == EventKind.ANSWERED)) break;
            }
            assertTrue(game.snapshot().pending().requiresAck());
            assertNotNull(game.snapshot().lastAnswer());
            var paused = control(game, CommandType.PAUSE).snapshot();
            frames.add(paused);
            first.nanos.addAndGet(40 * SECOND);
            abandoned = control(game, CommandType.ABANDON).snapshot();
            frames.add(abandoned);
            assertTrue(abandoned.abandoned());
            assertEquals(paused.elapsedMillis(), abandoned.elapsedMillis());
            assertTrue(game.finalResult().isEmpty());
            first.confirmed(abandoned);
            saved = first.saves.load(abandoned.gameId()).orElseThrow();
            assertTrue(saved.isFinished());
            assertThrows(IllegalStateException.class, () -> first.replays.resume(abandoned.gameId()));
        }
        try (var restarted = new Runtime(root, 9_000 * SECOND, true)) {
            assertEquals(0, restarted.coordinator.recoverPending());
            assertThrows(IllegalStateException.class, () -> restarted.replays.resume(abandoned.gameId()));
            assertReadOnlyLocalReplay(restarted, saved, frames);
            assertLearning(restarted, saved.spec(), events);
            assertTrue(restarted.history.loadAll().isEmpty());
            assertTrue(placements(restarted, abandoned.gameId()).isEmpty());
            for (var player : saved.spec().players()) assertTrue(restarted.achievements.list(player.profileId()).isEmpty());
        }
    }

    private static void assertReadOnlyLocalReplay(Runtime runtime, GameJournal journal,
                                                List<GameSnapshot> frames) throws Exception {
        runtime.drain();
        var before = fingerprint(runtime.root);
        assertEquals(frames, runtime.replays.frames(journal.gameId()));
        var index = (int) (journal.entries().size() / 2);
        assertEquals(frames.get(index), runtime.replays.frame(journal, index));
        assertEquals(frames.getFirst(), runtime.replays.frame(journal, 0));
        assertEquals(frames.getLast(), runtime.replays.frame(journal, journal.entries().size()));
        assertThrows(IllegalArgumentException.class, () -> runtime.replays.frame(journal, -1));
        assertThrows(IllegalArgumentException.class, () -> runtime.replays.frame(journal, journal.entries().size() + 1));
        var isolated = runtime.factory.replay(journal, index);
        assertFalse(isolated.live());
        AtomicInteger calls = new AtomicInteger();
        isolated.addListener(r -> calls.incrementAndGet());
        var frozen = isolated.snapshot();
        var denied = isolated.dispatch(new Command(UUID.randomUUID(), frozen.version(), null, CommandType.ABANDON, null, null));
        assertFalse(denied.accepted());
        assertEquals("REPLAY_ONLY", denied.errorCode());
        assertEquals(frozen, isolated.snapshot());
        assertEquals(0, calls.get());
        assertEquals(index, isolated.journal().entries().size());
        assertEquals(before, fingerprint(runtime.root), "Viewing replay must not write a save, history or SQLite");
    }

    private record Attempt(UUID profile, int questionId, TopicId topic, Difficulty difficulty,
                           boolean correct, Instant timestamp) {}

    private static void assertLearning(Runtime runtime, SessionSpec spec, List<Result> published) throws Exception {
        Map<UUID, Attempt> expected = new HashMap<>();
        for (Result result : published) for (GameEvent event : result.events()) {
            if (event.kind() != EventKind.ANSWERED) continue;
            var player = spec.players().stream().filter(p -> p.color() == event.actor()).findFirst().orElseThrow();
            if (player.kind() != PlayerKind.HUMAN) continue;
            var q = runtime.answerKey.get(event.answer().questionId());
            var attempt = new Attempt(player.profileId(), q.getId(), q.getTopic(), q.getDifficulty(),
                    event.answer().correct(), result.snapshot().startedAt().plusMillis(result.snapshot().elapsedMillis()));
            assertNull(expected.put(event.eventId(), attempt), "A real answer was published twice");
        }
        Map<UUID, Attempt> actual = new HashMap<>();
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.db);
             var sql = c.createStatement(); var rows = sql.executeQuery("SELECT * FROM attempts")) {
            while (rows.next()) {
                assertEquals(0, rows.getInt("practice"));
                assertNull(actual.put(UUID.fromString(rows.getString("attempt_id")),
                        new Attempt(UUID.fromString(rows.getString("profile_id")), rows.getInt("question_id"),
                                TopicId.valueOf(rows.getString("topic_id")), Difficulty.valueOf(rows.getString("difficulty")),
                                rows.getInt("correct") == 1, Instant.parse(rows.getString("answered_at")))));
            }
        }
        assertEquals(expected, actual, "Recovery must record one attempt per real human answer, with the original timestamp");
        for (PlayerSpec player : spec.players()) {
            var own = expected.values().stream().filter(a -> a.profile().equals(player.profileId())).toList();
            var report = runtime.learning.report(player.profileId());
            assertEquals(own.size(), report.attempts());
            assertEquals(own.stream().filter(Attempt::correct).count(), report.correct());
        }
    }

    private static Map<UUID, Integer> placements(Runtime runtime, UUID game) throws Exception {
        Map<UUID, Integer> result = new HashMap<>();
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.db);
             var query = c.prepareStatement("SELECT profile_id, placement FROM achievement_game_finishes WHERE game_id=?")) {
            query.setString(1, game.toString());
            try (var rows = query.executeQuery()) {
                while (rows.next()) assertNull(result.put(UUID.fromString(rows.getString(1)), rows.getInt(2)));
            }
        }
        return result;
    }

    private static void assertCompletion(Runtime runtime, SessionSpec spec, GameSnapshot terminal,
                                         GameResult expected, List<Result> published) throws Exception {
        runtime.confirmed(terminal);
        assertEquals(List.of(expected), runtime.history.loadAll());
        assertLearning(runtime, spec, published);
        Map<UUID, Integer> ranking = new HashMap<>();
        for (int i = 0; i < terminal.ranking().size(); i++) {
            var color = terminal.ranking().get(i);
            var p = spec.players().stream().filter(seat -> seat.color() == color).findFirst().orElseThrow();
            if (p.kind() == PlayerKind.HUMAN) ranking.put(p.profileId(), i + 1);
        }
        assertEquals(ranking, placements(runtime, terminal.gameId()));
        for (var entry : ranking.entrySet()) {
            assertEquals(entry.getValue() == 1, runtime.achievements.list(entry.getKey()).stream()
                    .anyMatch(a -> a.id().equals("first_win")));
        }
        assertTrue(runtime.tournaments.list().isEmpty());
    }

    private static SortedMap<String, String> fingerprint(Path directory) throws Exception {
        SortedMap<String, String> hashes = new TreeMap<>();
        try (var files = Files.walk(directory)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                hashes.put(directory.relativize(file).toString(), HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
            }
        }
        return hashes;
    }

    private static void sql(Runtime runtime, String statement) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.db); var s = c.createStatement()) {
            s.execute(statement);
        }
    }

    @Test
    void failedAnswerAndQueuedAckAreRetriedInOrderWithoutDuplicatingLearning() throws Exception {
        try (var runtime = new Runtime(root, 0, false)) {
            var game = runtime.factory.create(spec(GameMode.LOCAL, Difficulty.HARD, 3), 43);
            runtime.attach(game);
            var published = new ArrayList<Result>();
            game.addListener(published::add);
            var choices = new Choices(43, runtime.answerKey);
            while (!game.snapshot().allowedCommands().contains(CommandType.ANSWER)) {
                assertTrue(game.snapshot().version() < 1000);
                step(runtime, game, choices);
            }
            runtime.confirmed(game.snapshot());
            int oldAttempts = countAttempts(runtime);
            sql(runtime, "CREATE TRIGGER fail_answer BEFORE INSERT ON attempts BEGIN SELECT RAISE(ABORT, 'answer storage offline'); END");
            var command = choices.choose(game.snapshot());
            assertEquals(CommandType.ANSWER, command.type());
            runtime.nanos.addAndGet(SECOND);
            var answer = accepted(game, command);
            runtime.failed(answer.snapshot());
            assertEquals(oldAttempts, countAttempts(runtime));
            assertSame(answer, game.dispatch(command));
            var ack = choices.choose(game.snapshot());
            assertEquals(CommandType.ACK, ack.type());
            runtime.nanos.addAndGet(SECOND);
            var afterAck = accepted(game, ack);
            runtime.drain();
            assertEquals(answer.snapshot().version(), runtime.saves.load(afterAck.snapshot().gameId()).orElseThrow().entries().size());
            assertTrue(runtime.updates.stream().noneMatch(u -> u.version() == afterAck.snapshot().version()
                    && u.status() == SessionEventCoordinator.Status.SAVED));
            sql(runtime, "DROP TRIGGER fail_answer");
            runtime.coordinator.retryPending(game.snapshot().gameId());
            runtime.confirmed(afterAck.snapshot());
            assertEquals(oldAttempts + 1, countAttempts(runtime));
            assertLearning(runtime, game.spec(), published);
            var before = fingerprint(root);
            runtime.coordinator.retryPending(game.snapshot().gameId());
            runtime.drain();
            assertSame(answer, game.dispatch(command));
            assertEquals(before, fingerprint(root));
        }
    }

    private static int countAttempts(Runtime runtime) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.db);
             var sql = c.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM attempts")) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    private enum Failure { HISTORY, SECOND_PLACEMENT }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void realTerminalFailureRetryAndRestartConfirmOnlyAfterEveryEffect(Failure failure) throws Exception {
        GameSnapshot terminal;
        GameResult result;
        SessionSpec session;
        GameJournal stored;
        List<Result> events = new ArrayList<>();
        List<GameSnapshot> frames = new ArrayList<>();
        try (var first = new Runtime(root, 0, false)) {
            session = spec(GameMode.LOCAL, Difficulty.HARD, 2);
            var game = first.factory.create(session, 43);
            first.attach(game);
            game.addListener(events::add);
            frames.add(game.snapshot());
            if (failure == Failure.HISTORY) Files.createDirectory(first.historyPath);
            else sql(first, "CREATE TRIGGER fail_second_place BEFORE INSERT ON achievement_game_finishes "
                    + "WHEN NEW.placement=2 BEGIN SELECT RAISE(ABORT, 'placement storage offline'); END");
            var choices = new Choices(43, first.answerKey);
            for (int i = 0; i < 6000 && game.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
                frames.add(step(first, game, choices).snapshot());
            }
            terminal = game.snapshot();
            assertEquals(TurnPhase.GAME_FINISHED, terminal.phase());
            assertFalse(terminal.abandoned());
            result = game.finalResult().orElseThrow();
            var failed = first.failed(terminal);
            stored = first.saves.load(terminal.gameId()).orElseThrow();
            assertTrue(stored.isFinished());
            assertLearning(first, session, events);
            if (failure == Failure.HISTORY) {
                assertTrue(Files.isDirectory(first.historyPath));
                assertTrue(placements(first, terminal.gameId()).isEmpty());
            } else {
                assertEquals(List.of(result), first.history.loadAll());
                assertEquals(Set.of(1), new HashSet<>(placements(first, terminal.gameId()).values()));
            }
            assertThrows(IllegalStateException.class, () -> first.replays.resume(terminal.gameId()));
            assertReadOnlyLocalReplay(first, stored, frames);

            var clicks = new AtomicInteger();
            var panel = feedbackPanel(clicks);
            SwingUtilities.invokeAndWait(() -> panel.render(terminal, events.getLast().events()));
            // A real earlier durable confirmation must not unlock terminal Replay.
            var previous = first.updates.stream().filter(u -> u.status() == SessionEventCoordinator.Status.SAVED
                    && u.version() == terminal.version() - 1).findFirst().orElseThrow();
            publish(panel, previous);
            publish(panel, failed);
            assertReplay(panel, false, clicks, 0);

            if (failure == Failure.HISTORY) {
                Files.delete(first.historyPath);
                first.coordinator.retryPending(terminal.gameId());
                assertCompletion(first, session, terminal, result, events);
                var confirmation = first.updates.stream().filter(u -> u.status() == SessionEventCoordinator.Status.SAVED
                        && u.version() == terminal.version()).findFirst().orElseThrow();
                publish(panel, confirmation);
                publish(panel, failed); // even a delayed genuine error cannot revoke durable success
                assertReplay(panel, true, clicks, 1);
                assertReadOnlyLocalReplay(first, first.saves.load(terminal.gameId()).orElseThrow(), frames);
                var bytes = fingerprint(root);
                first.coordinator.retryPending(terminal.gameId());
                first.drain();
                assertEquals(bytes, fingerprint(root));
            }
        }

        // Recover a real pending terminal journal after process restart, or
        // verify that an already confirmed terminal save is not reprocessed.
        try (var restarted = new Runtime(root, 7_200 * SECOND, true)) {
            int recovered = restarted.coordinator.recoverPending();
            if (failure == Failure.SECOND_PLACEMENT) {
                assertEquals(1, recovered);
                restarted.failed(terminal);
                assertEquals(List.of(result), restarted.history.loadAll());
                assertEquals(1, placements(restarted, terminal.gameId()).size());
                var bytes = fingerprint(root);
                assertEquals(frames, restarted.replays.frames(terminal.gameId()));
                assertEquals(bytes, fingerprint(root));
                sql(restarted, "DROP TRIGGER fail_second_place");
                restarted.coordinator.retryPending(terminal.gameId());
                assertCompletion(restarted, session, terminal, result, events);
            } else {
                assertEquals(0, recovered);
                assertEquals(List.of(result), restarted.history.loadAll());
                assertEquals(terminal.version(), restarted.saves.load(terminal.gameId()).orElseThrow().effectsConfirmedThrough());
                assertLearning(restarted, session, events);
            }
            var confirmed = restarted.saves.load(terminal.gameId()).orElseThrow();
            verifyJournal(stored, confirmed);
            assertEquals(terminal.version(), confirmed.effectsConfirmedThrough());
            assertThrows(IllegalStateException.class, () -> restarted.replays.resume(terminal.gameId()));
            assertReadOnlyLocalReplay(restarted, confirmed, frames);
            assertEquals(0, restarted.coordinator.recoverPending());
        }
    }

    private static GameFeedbackPanel feedbackPanel(AtomicInteger clicks) throws Exception {
        var reference = new java.util.concurrent.atomic.AtomicReference<GameFeedbackPanel>();
        SwingUtilities.invokeAndWait(() -> {
            var panel = new GameFeedbackPanel();
            panel.setReplayAction(clicks::incrementAndGet);
            panel.setReportAction(() -> {});
            panel.setReturnAction(() -> {});
            reference.set(panel);
        });
        return reference.get();
    }

    private static void publish(GameFeedbackPanel panel, SessionEventCoordinator.Update update) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            switch (update.status()) {
                case PENDING -> panel.showSavePending(update.gameId(), update.version());
                case SAVED -> panel.showSaveSuccess(update.gameId(), update.version());
                case FAILED -> panel.showSaveError(update.gameId(), update.version(), "Storage failed");
            }
        });
    }

    private static JButton button(Container parent, String label) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JButton b && b.getText().equals(label)) return b;
            if (component instanceof Container c) {
                JButton nested = button(c, label);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static void assertReplay(GameFeedbackPanel panel, boolean enabled, AtomicInteger clicks,
                                     int expectedClicks) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var replay = button(panel, "Replay");
            assertNotNull(replay);
            assertEquals(enabled, replay.isEnabled());
            replay.doClick();
            assertEquals(expectedClicks, clicks.get());
            assertEquals(enabled, button(panel, "Learning report").isEnabled());
        });
    }
    private record RoomPlayers(String code, OnlineRoomService.JoinReceipt owner, OnlineRoomService.JoinReceipt guest, boolean reportsSaveStatus) {
        String credential(PlayerColor actor) {
            if (actor == owner.color()) return owner.token();
            if (actor == guest.color()) return guest.token();
            throw new AssertionError("No human credential for " + actor);
        }
    }

    private static RoomPlayers startRoom(Runtime runtime, Difficulty difficulty) {
        var participants = spec(GameMode.ONLINE, difficulty, 2);
        var owner = runtime.rooms.createRoom(new OnlineRoomService.LobbySpec(difficulty, 2, List.of()),
                participants.players().getFirst());
        var guest = runtime.rooms.join(owner.code(), participants.players().getLast());
        runtime.rooms.setReady(owner.code(), owner.token(), true);
        runtime.rooms.setReady(owner.code(), guest.token(), true);
        var started = runtime.rooms.start(owner.code(), owner.token());
        assertTrue(started.started());
        assertEquals(0, started.game().version());
        assertEquals(Set.of(owner.color(), guest.color()), started.connected());
        // The initial response is a genuine public transport DTO.
        var codec = new OnlineJsonCodec();
        assertEquals(started, codec.decode(codec.encode(started), OnlineRoomService.RoomSnapshot.class));
        var players = new RoomPlayers(owner.code(), owner, guest, started.game().saveStatus() != null);
        assertSaveStatus(players, started.game(), SaveState.PENDING);
        return players;
    }

    private static OnlineRoomService.RoomSnapshot room(Runtime runtime, RoomPlayers players) {
        return runtime.registry.find(players.code()).orElseThrow().snapshotFor(players.owner().profileId());
    }

    // The engine/replay state does not contain presentation-only storage receipts.
    // Full equality of every gameplay field is retained, and the receipt is checked
    // separately on service responses. Older standalone room services expose no receipt.
    private static void assertGameplay(GameSnapshot expected, GameSnapshot actual) {
        assertEquals(expected.withSaveStatus(null), actual.withSaveStatus(null));
    }

    private static void assertSaveStatus(RoomPlayers players, GameSnapshot actual, SaveState state) {
        if (players.reportsSaveStatus())
            assertEquals(new SaveStatusDto(actual.gameId(), actual.version(), state), actual.saveStatus());
        else
            assertNull(actual.saveStatus());
    }

    private static void assertSaved(RoomPlayers players, GameSnapshot expected, GameSnapshot actual) {
        assertGameplay(expected, actual);
        assertSaveStatus(players, actual, SaveState.SUCCESS);
    }

    private static Result onlineStep(Runtime runtime, RoomPlayers players, Choices choices) {
        var before = room(runtime, players).game();
        var command = choices.choose(before);
        // Commands cross the actual public serialization contract even when
        // the service is invoked directly rather than through a network socket.
        var codec = new OnlineJsonCodec();
        var decoded = codec.decode(codec.encode(command), Command.class);
        assertEquals(command, decoded);
        runtime.nanos.addAndGet(SECOND);
        var result = runtime.rooms.dispatch(players.code(), players.credential(command.actor()), decoded);
        assertTrue(result.accepted(), () -> command + ": " + result.message());
        assertEquals(before.version() + 1, result.snapshot().version());
        assertEquals(result.snapshot(), room(runtime, players).game());
        return result;
    }

    @ParameterizedTest(name = "online save already paused: {0}")
    @ValueSource(booleans = {false, true})
    void onlineRoomRestartRequiresOriginalCredentialsPreservesClockAndContinuesExactVersion(boolean pauseFirst) throws Exception {
        RoomPlayers players;
        GameSnapshot saved;
        GameJournal journal;
        List<Result> events = new ArrayList<>();
        Choices choices;
        try (var first = new Runtime(root, 0, false)) {
            players = startRoom(first, pauseFirst ? Difficulty.HARD : Difficulty.EASY);
            choices = new Choices(29, first.answerKey);
            if (pauseFirst) {
                // Save at an actual answered-question gate in a real room,
                // not a hand-built pending event. The accepted answer must
                // remain private, recoverable and idempotent after reconnect.
                boolean answered = false;
                for (int i = 0; i < 2_000; i++) {
                    Result result = onlineStep(first, players, choices);
                    events.add(result);
                    if (result.events().stream().anyMatch(e -> e.kind() == EventKind.ANSWERED)) {
                        answered = true;
                        break;
                    }
                }
                assertTrue(answered, "Real HARD room must encounter a question");
                assertTrue(room(first, players).game().pending().requiresAck());
            } else {
                for (int i = 0; i < 16; i++) events.add(onlineStep(first, players, choices));
            }
            var current = room(first, players).game();
            // The other valid member cannot impersonate the active seat, nor
            // can a room command manufacture a system pause.
            var action = choices.choose(current);
            var other = action.actor() == players.owner().color() ? players.guest() : players.owner();
            var denied = first.rooms.dispatch(players.code(), other.token(), action);
            assertFalse(denied.accepted());
            assertEquals("UNAUTHORIZED", denied.errorCode());
            var system = first.rooms.dispatch(players.code(), players.owner().token(),
                    new Command(UUID.randomUUID(), current.version(), players.owner().color(), CommandType.PAUSE, null, null));
            assertFalse(system.accepted());
            assertEquals("UNAUTHORIZED", system.errorCode());
            assertEquals(current, room(first, players).game());

            if (pauseFirst) {
                var one = first.rooms.votePause(players.code(), players.owner().token(), true);
                assertFalse(one.game().paused());
                var both = first.rooms.votePause(players.code(), players.guest().token(), true);
                assertTrue(both.game().paused());
                assertEquals(current.version() + 1, both.game().version());
            }
            saved = room(first, players).game();
            first.confirmed(saved);
            assertSaved(players, saved, first.rooms.save(players.code(), players.owner().token()).game());
            journal = first.saves.load(saved.gameId()).orElseThrow();
            verifyJournal(journal, first.roomJournals.load(saved.gameId()).orElseThrow());
            assertEquals(saved.version(), journal.effectsConfirmedThrough());
            var hashes = fingerprint(root);
            assertThrows(IllegalStateException.class, () -> first.rooms.replay(players.code(),
                    players.owner().token(), 0, first.roomReplays));
            assertEquals(hashes, fingerprint(root));
        }

        try (var restarted = new Runtime(root, 8_000 * SECOND, true)) {
            restarted.rooms.restoreSavedRooms();
            restarted.drain();
            var restoredRoom = room(restarted, players);
            var restored = restoredRoom.game();
            assertTrue(restoredRoom.connected().isEmpty(), "No network seat is silently reconnected");
            assertTrue(restored.paused());
            assertEquals(saved.gameId(), restored.gameId());
            assertEquals(saved.version() + (pauseFirst ? 0 : 1), restored.version());
            assertEquals(saved.elapsedMillis(), restored.elapsedMillis());
            assertEquals(saved.tokens(), restored.tokens());
            assertEquals(saved.lastRoll(), restored.lastRoll());
            assertEquals(saved.ranking(), restored.ranking());
            assertEquals(pauseFirst ? Set.of(players.owner().color(), players.guest().color()) : Set.of(),
                    restoredRoom.pauseVotes());
            assertThrows(SecurityException.class, () -> restarted.rooms.reconnect(players.code(), "invalid-token"));
            var one = restarted.rooms.reconnect(players.code(), players.owner().token());
            assertEquals(Set.of(players.owner().color()), one.connected());
            assertTrue(one.game().paused());
            assertGameplay(restored, one.game());
            assertSaveStatus(players, one.game(), pauseFirst ? SaveState.SUCCESS : SaveState.PENDING);
            restarted.nanos.addAndGet(900 * SECOND);
            assertEquals(restored.elapsedMillis(), room(restarted, players).game().elapsedMillis());
            var both = restarted.rooms.reconnect(players.code(), players.guest().token());
            assertEquals(Set.of(players.owner().color(), players.guest().color()), both.connected());
            assertEquals(players.owner().profileId(), restarted.rooms.profileId(players.code(), players.owner().token()));
            assertEquals(players.guest().profileId(), restarted.rooms.profileId(players.code(), players.guest().token()));
            if (pauseFirst) {
                assertTrue(both.game().paused());
                assertTrue(restarted.rooms.votePause(players.code(), players.owner().token(), false).game().paused());
                both = restarted.rooms.votePause(players.code(), players.guest().token(), false);
            }
            assertFalse(both.game().paused());
            assertEquals(restored.version() + 1, both.game().version());
            assertEquals(saved.elapsedMillis(), both.game().elapsedMillis());
            assertGameplay(room(restarted, players).game(), both.game());
            assertSaveStatus(players, both.game(), SaveState.PENDING);
            restarted.confirmed(both.game());
            if (pauseFirst) {
                assertEquals(saved.pending().eventId(), both.game().pending().eventId());
                assertEquals(saved.lastAnswerEventId(), both.game().lastAnswerEventId());
                assertTrue(both.game().allowedCommands().contains(CommandType.ACK));
                assertLearning(restarted, journal.spec(), events);
                assertEquals(1, countAttempts(restarted));
            }

            // Previous accepted command can be retried by its original seat
            // after restoration, but cannot mutate the resumed live game.
            var old = journal.entries().stream().map(GameJournal.Entry::command)
                    .filter(c -> c.actor() != null).reduce((a, b) -> b).orElseThrow();
            var atResume = room(restarted, players).game();
            var retry = restarted.rooms.dispatch(players.code(), players.credential(old.actor()), old);
            assertTrue(retry.accepted());
            assertEquals(old.expectedVersion() + 1, retry.snapshot().version());
            assertEquals(atResume, room(restarted, players).game());
            if (pauseFirst) assertEquals(1, countAttempts(restarted));
            for (int i = 0; i < 16; i++) events.add(onlineStep(restarted, players, choices));
            var latest = room(restarted, players).game();
            restarted.confirmed(latest);
            var newJournal = restarted.saves.load(saved.gameId()).orElseThrow();
            verifyJournal(journal, newJournal.copyThrough(journal.entries().size()));
            assertSaved(players, latest, restarted.rooms.save(players.code(), players.guest().token()).game());
            verifyJournal(newJournal, restarted.roomJournals.load(saved.gameId()).orElseThrow());
            assertEquals(latest.version() + 1, restarted.roomReplays.frames(saved.gameId()).size());
            assertEquals(latest, restarted.roomReplays.frames(saved.gameId()).getLast());
            assertLearning(restarted, newJournal.spec(), events);
            assertTrue(restarted.history.loadAll().isEmpty());
            assertTrue(placements(restarted, saved.gameId()).isEmpty());
        }
    }

    @Test
    void onlineTerminalSaveRequiresMatchingCommittedVersionAndConfirmedEffectsAcrossRestart() throws Exception {
        RoomPlayers players;
        GameSnapshot terminal;
        GameResult expected;
        GameJournal journal;
        SessionSpec session;
        var frames = new ArrayList<GameSnapshot>();
        var events = new ArrayList<Result>();
        try (var first = new Runtime(root, 0, false)) {
            players = startRoom(first, Difficulty.EASY);
            session = new SessionSpec(GameMode.ONLINE, Difficulty.EASY, room(first, players).players());
            frames.add(room(first, players).game());
            var choice = new Choices(29, first.answerKey);
            for (int i = 0; i < 12; i++) {
                var result = onlineStep(first, players, choice);
                events.add(result);
                frames.add(result.snapshot());
            }
            first.confirmed(frames.getLast());
            var early = first.rooms.save(players.code(), players.owner().token()).game();
            assertSaved(players, frames.getLast(), early);
            assertThrows(IllegalStateException.class, () -> first.rooms.replay(players.code(),
                    players.owner().token(), 0, first.roomReplays));
            Files.createDirectory(first.historyPath);

            for (int i = 0; i < 6_000 && room(first, players).game().phase() != TurnPhase.GAME_FINISHED; i++) {
                var result = onlineStep(first, players, choice);
                events.add(result);
                frames.add(result.snapshot());
            }
            terminal = room(first, players).game();
            assertEquals(TurnPhase.GAME_FINISHED, terminal.phase(), "Room must reach actual final ranking");
            assertFalse(terminal.abandoned());
            expected = new GameResult(terminal.gameId(), terminal.difficulty(), terminal.startedAt(),
                    terminal.ranking().stream().map(color -> terminal.players().stream()
                            .filter(p -> p.color() == color).findFirst().orElseThrow().name()).toList(),
                    Duration.ofMillis(terminal.elapsedMillis()));
            first.failed(terminal);
            assertSaveStatus(players, first.rooms.get(players.code(), players.owner().token()).game(), SaveState.ERROR);
            journal = first.saves.load(terminal.gameId()).orElseThrow();
            assertTrue(journal.isFinished());
            assertEquals(early.version(), first.roomJournals.load(terminal.gameId()).orElseThrow().entries().size(),
                    "An earlier explicit room save may not masquerade as the terminal checkpoint");
            assertThrows(IllegalStateException.class, () -> first.rooms.replay(players.code(),
                    players.owner().token(), 0, first.roomReplays));
            // A real terminal manifest is committed, but effects are still
            // pending because the history destination is a directory.
            assertThrows(IllegalStateException.class, () -> first.rooms.save(players.code(), players.owner().token()));
            first.drain();
            verifyJournal(journal, first.roomJournals.load(terminal.gameId()).orElseThrow());
            assertEquals(terminal.version() - 1, first.saves.load(terminal.gameId()).orElseThrow().effectsConfirmedThrough());
            var before = fingerprint(root);
            assertThrows(IllegalStateException.class, () -> first.rooms.replay(players.code(),
                    players.guest().token(), (int) terminal.version(), first.roomReplays));
            assertEquals(before, fingerprint(root), "Read-only replay must not retry failed effects");
        }

        try (var restarted = new Runtime(root, 10_000 * SECOND, true)) {
            restarted.rooms.restoreSavedRooms();
            restarted.failed(terminal);
            assertEquals(terminal, room(restarted, players).game());
            assertSaveStatus(players, restarted.rooms.get(players.code(), players.owner().token()).game(), SaveState.ERROR);
            assertTrue(Files.isDirectory(restarted.historyPath));
            assertTrue(placements(restarted, terminal.gameId()).isEmpty());
            var before = fingerprint(root);
            assertThrows(SecurityException.class, () -> restarted.rooms.replay(players.code(), "not-a-credential",
                    0, restarted.roomReplays));
            assertThrows(IllegalStateException.class, () -> restarted.rooms.replay(players.code(),
                    players.owner().token(), 0, restarted.roomReplays));
            assertEquals(before, fingerprint(root));

            Files.delete(restarted.historyPath);
            // The asynchronous recovery may or may not have finished before
            // save returns. It must not return success until the checkpoint is durable.
            try {
                var saved = restarted.rooms.save(players.code(), players.owner().token());
                assertEquals(terminal.version(), restarted.saves.load(terminal.gameId()).orElseThrow().effectsConfirmedThrough());
                assertSaved(players, terminal, saved.game());
            } catch (IllegalStateException pending) {
                assertTrue(pending.getMessage().contains("completion"));
            }
            restarted.drain();
            assertSaved(players, terminal, restarted.rooms.save(players.code(), players.guest().token()).game());
            assertCompletion(restarted, session, terminal, expected, events);
            verifyJournal(journal, restarted.saves.load(terminal.gameId()).orElseThrow());
            assertEquals(terminal.version(), restarted.saves.load(terminal.gameId()).orElseThrow().effectsConfirmedThrough());

            OnlineRoom restored = restarted.registry.find(players.code()).orElseThrow();
            var stateBefore = restored.snapshotFor(players.owner().profileId());
            long roomVersion = restored.roomVersion();
            Instant activity = restored.lastActivity();
            var bytes = fingerprint(root);
            for (int index : List.of(0, (int) terminal.version() / 2, (int) terminal.version())) {
                for (var member : List.of(players.owner(), players.guest())) {
                    var replay = restarted.rooms.replay(players.code(), member.token(), index, restarted.roomReplays);
                    assertEquals(terminal.gameId(), replay.gameId());
                    assertEquals(terminal.version(), replay.version());
                    assertEquals(terminal.version() + 1, replay.frameCount());
                    assertEquals(index, replay.index());
                    assertEquals(List.of(frames.get(index)), replay.frames());
                    if (index == 0) {
                        var codec = new OnlineJsonCodec();
                        assertEquals(replay, codec.decode(codec.encode(replay), OnlineRoomService.ReplayPage.class));
                    }
                }
            }
            assertThrows(IllegalArgumentException.class, () -> restarted.rooms.replay(players.code(),
                    players.owner().token(), -1, restarted.roomReplays));
            assertThrows(IllegalArgumentException.class, () -> restarted.rooms.replay(players.code(),
                    players.owner().token(), (int) terminal.version() + 1, restarted.roomReplays));
            assertThrows(SecurityException.class, () -> restarted.rooms.replay(players.code(), "invalid",
                    0, restarted.roomReplays));
            assertEquals(roomVersion, restored.roomVersion());
            assertEquals(activity, restored.lastActivity());
            assertEquals(stateBefore, restored.snapshotFor(players.owner().profileId()));
            assertEquals(bytes, fingerprint(root));
            assertEquals(0, restarted.coordinator.recoverPending());
            assertEquals(List.of(expected), restarted.history.loadAll());
        }
    }
}
