package Controller;

import Controller.SessionEventCoordinator.*;
import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.SourceRef;
import Model.ExtraContracts.Profile;
import Model.ExtraContracts.TournamentSnapshot;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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

    private Update expect(UUID gameId, Status status, long version) throws InterruptedException {
        var next = updates.poll(10, TimeUnit.SECONDS);
        assertNotNull(next, "Missing " + status + " notification for version " + version);
        assertEquals(status, next.status(), () -> String.valueOf(next.failure()));
        assertEquals(version, next.version());
        assertEquals(gameId, next.gameId());
        if (status == Status.FAILED) assertNotNull(next.failure());
        else assertNull(next.failure());
        return next;
    }

    private void expect(Status status, long version) throws InterruptedException {
        expect(game, status, version);
    }

    private GameJournal stored(UUID id) {
        return saves.load(id).orElseThrow();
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
        assertTrue(stored(game).isFinished());
        assertEquals(1, stored(game).effectsConfirmedThrough());
        assertTrue(saves.listPendingEffects().isEmpty());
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
        assertTrue(stored(game).isFinished());
        assertEquals(0, stored(game).effectsConfirmedThrough());
        assertEquals(1, saves.listPendingEffects().size());
        coordinator.detach(engine);
        coordinator.retryPending(game);
        expect(Status.PENDING, 1);
        expect(Status.SAVED, 1);
        assertEquals(2, finishes.get());
        assertEquals(1, stored(game).effectsConfirmedThrough());
        assertTrue(saves.listPendingEffects().isEmpty());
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
        assertTrue(stored(game).isFinished());
        assertEquals(2, stored(game).effectsConfirmedThrough());
    }

    // These recovery cases use genuinely accepted commands and their verified
    // digests, not the small synthetic Session used by the listener tests.
    private record LiveSession(GameEngine engine) implements Session {
        @Override public boolean live() { return engine.live(); }
        @Override public GameJournal journal() { return engine.journal(); }
        @Override public Optional<Question> answeredQuestion(UUID eventId) { return engine.answeredQuestion(eventId); }
        @Override public Optional<GameResult> finalResult() { return engine.finalResult(); }
        @Override public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        @Override public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }

    private EngineFactory factory() {
        var bank = new ArrayList<Question>();
        for (Difficulty difficulty : Difficulty.values()) {
            for (int i = 0; i < 14; i++) {
                bank.add(new Question(bank.size() + 1, "Fixture question " + (bank.size() + 1),
                        List.of("One", "Two", "Three", "Four"), i % 4, difficulty,
                        TopicId.REVIEWS, List.of(new SourceRef("fixture.pdf", 1, "Reviews"))));
            }
        }
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.copyOf(bank); }
            @Override public void saveAll(List<Question> values) {
                throw new UnsupportedOperationException("Read-only test question bank");
            }
        };
        return new EngineFactory(questions, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), () -> 0L, learning);
    }

    private GameEngine realGame(EngineFactory factory, Difficulty difficulty) {
        return factory.create(new SessionSpec(GameMode.LOCAL, difficulty, List.of(
                new PlayerSpec(red, "Red", PlayerColor.RED, PlayerKind.HUMAN, null, List.of(), "default", "default"),
                new PlayerSpec(blue, "Blue", PlayerColor.GREEN, PlayerKind.HUMAN, null, List.of(), "default", "default"))), 7);
    }

    private Result systemCommand(GameEngine engine, CommandType type) {
        var result = engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(), null, type, null, null));
        assertTrue(result.accepted(), result::message);
        return result;
    }

    /** Follow only public legal choices; no private token state or random stream mutation. */
    private Result advance(GameEngine engine, Random random) {
        var frame = engine.snapshot();
        var actor = frame.pending() == null ? frame.activePlayer() : frame.pending().actor();
        for (var type : List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
            if (!frame.allowedCommands().contains(type)) continue;
            Integer value = switch (type) {
                case ANSWER -> random.nextInt(4);
                case SELECT_TOKEN -> frame.legalMoves().get(random.nextInt(frame.legalMoves().size())).tokenId();
                case SELECT_OPPONENT_TOKEN -> frame.pending().eligibleTokenIds().getFirst();
                default -> null;
            };
            var target = type == CommandType.SELECT_OPPONENT ? frame.pending().opponents().getFirst() : null;
            var result = engine.dispatch(new Command(UUID.randomUUID(), frame.version(), actor, type, value, target));
            assertTrue(result.accepted(), result::message);
            return result;
        }
        throw new AssertionError("No legal gameplay action at version " + frame.version());
    }

    private Result firstAnswer(GameEngine engine) {
        var random = new Random(7);
        for (int i = 0; i < 1000 && engine.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
            var result = advance(engine, random);
            if (result.events().stream().anyMatch(event -> event.kind() == EventKind.ANSWERED)) return result;
        }
        throw new AssertionError("The seeded game did not reach a question");
    }

    private Result playToFinish(GameEngine engine) {
        var random = new Random(7);
        for (int i = 0; i < 5000; i++) {
            var result = advance(engine, random);
            if (result.snapshot().phase() == TurnPhase.GAME_FINISHED) return result;
        }
        throw new AssertionError("The seeded game did not finish");
    }

    /** A fresh coordinator and service objects read only the same persisted files. */
    private SessionEventCoordinator restart(TournamentResults tournament) {
        var db = directory.resolve("learning.db");
        learning = new LearningAnalyticsService(db);
        achievements = new AchievementService(db, Clock.systemUTC());
        history = new CsvGameHistoryRepository(directory.resolve("history.csv"), ZoneOffset.UTC);
        saves = new SavedGameRepository(directory.resolve("saves"));
        return coordinator(history, tournament);
    }

    private SessionEventCoordinator coordinator(GameHistoryRepository results, TournamentResults tournament) {
        var fresh = new SessionEventCoordinator(learning, achievements, results, saves, tournament, io);
        fresh.setStatusAction(updates::add);
        return fresh;
    }

    private void executeSql(String sql) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("learning.db"));
             var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private int countRows(String sql, UUID key) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("learning.db"));
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, key.toString());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }

    private void expectSaved(UUID id, long version) throws InterruptedException {
        expect(id, Status.PENDING, version);
        expect(id, Status.SAVED, version);
        assertEquals(version, stored(id).effectsConfirmedThrough());
    }

    @Test void initialAndLiveCheckpointAreAcknowledgedBeforeSavedNotification() throws Exception {
        var engine = realGame(factory(), Difficulty.HARD);
        UUID id = engine.snapshot().gameId();
        var session = new LiveSession(engine);
        coordinator.attach(session);
        coordinator.onAccepted(session, new Result(true, null, "", engine.snapshot(), List.of()));
        expectSaved(id, 0);
        systemCommand(engine, CommandType.PAUSE);
        expectSaved(id, 1);
        assertTrue(saves.listPendingEffects().isEmpty());
    }

    @Test void failedAchievementAfterRecordedAnswerRecoversExactlyOnceAfterRestart() throws Exception {
        var engine = realGame(factory(), Difficulty.HARD);
        var result = firstAnswer(engine);
        var frame = result.snapshot();
        UUID id = frame.gameId();
        var event = result.events().stream().filter(e -> e.kind() == EventKind.ANSWERED).findFirst().orElseThrow();
        UUID learner = event.actor() == PlayerColor.RED ? red : blue;
        var session = new LiveSession(engine);

        // Real SQLite failure between the learning sink and the achievement sink.
        executeSql("""
                CREATE TRIGGER fail_answer_achievement BEFORE INSERT ON achievement_events
                WHEN NEW.kind IN ('GAME_CORRECT', 'GAME_INCORRECT')
                BEGIN SELECT RAISE(ABORT, 'injected achievement failure'); END
                """);
        try {
            coordinator.attach(session);
            coordinator.onAccepted(session, result);
            expect(id, Status.PENDING, frame.version());
            expect(id, Status.FAILED, frame.version());
            assertEquals(frame.version(), stored(id).entries().size());
            assertEquals(frame.version() - 1, stored(id).effectsConfirmedThrough());
            assertEquals(1, learning.report(learner).attempts());
            assertEquals(0, countRows("SELECT count(*) FROM achievement_events WHERE event_id = ?", event.eventId()));
        } finally {
            executeSql("DROP TRIGGER fail_answer_achievement");
            coordinator.detach(session);
        }

        var recovered = restart((gameId, players) -> finishes.incrementAndGet());
        assertEquals(1, recovered.recoverPending());
        expectSaved(id, frame.version());
        assertEquals(1, learning.report(learner).attempts());
        assertEquals(event.answer().correct() ? 1 : 0, learning.report(learner).correct());
        assertEquals(1, countRows("SELECT count(*) FROM attempts WHERE attempt_id = ?", event.eventId()));
        assertEquals(1, countRows("SELECT count(*) FROM achievement_events WHERE event_id = ?", event.eventId()));
        assertEquals(0, recovered.recoverPending());
        assertTrue(history.loadAll().isEmpty());
        assertEquals(0, finishes.get());
        assertEquals(frame, engine.snapshot(), "Recovery must not advance the original game");
    }

    @Test void terminalJournalSurvivesHistoryFailureRestartAndTournamentRetry() throws Exception {
        var factory = factory();
        var tournamentStorage = directory.resolve("tournaments");
        var tournaments = new TournamentService(tournamentStorage, factory, achievements);
        var entrants = List.of(
                new Profile(red, "Red", "default", "default", List.of()),
                new Profile(UUID.randomUUID(), "Second", "default", "default", List.of()),
                new Profile(UUID.randomUUID(), "Third", "default", "default", List.of()),
                new Profile(blue, "Blue", "default", "default", List.of()));
        UUID tournamentId = tournaments.create(entrants, Difficulty.EASY).tournamentId();
        var match = tournaments.nextMatch(tournamentId).orElseThrow();
        var engine = factory.create(tournaments.matchSpec(tournamentId, match.matchId(), GameMode.LOCAL), 7);
        UUID id = engine.snapshot().gameId();
        tournaments.bindGame(tournamentId, match.matchId(), id);
        var last = playToFinish(engine);
        var frame = last.snapshot();
        var journal = engine.journal();
        var expectedResult = engine.finalResult().orElseThrow();
        var expectedRanking = frame.ranking().stream().map(color -> engine.spec().players().stream()
                .filter(seat -> seat.color() == color).findFirst().orElseThrow().profileId()).toList();

        // Persist and reconcile the prefix independently, as if the game had
        // already saved its preceding turns before accepting the final move.
        saves.save(journal.copyThrough(journal.entries().size() - 1));
        assertEquals(1, coordinator.recoverPending());
        expectSaved(id, frame.version() - 1);
        GameHistoryRepository failingHistory = new GameHistoryRepository() {
            @Override public List<GameResult> loadAll() { return history.loadAll(); }
            @Override public void append(GameResult result) { throw new StorageException("Injected history failure"); }
        };
        var failed = coordinator(failingHistory, (gameId, players) -> finishes.incrementAndGet());
        var session = new LiveSession(engine);
        failed.attach(session);
        failed.onAccepted(session, last);
        expect(id, Status.PENDING, frame.version());
        expect(id, Status.FAILED, frame.version());
        failed.detach(session);
        assertTrue(stored(id).isFinished());
        assertEquals(frame.version() - 1, stored(id).effectsConfirmedThrough());
        assertTrue(history.loadAll().isEmpty());
        assertEquals(0, finishes.get());

        var ranked = new AtomicReference<List<UUID>>();
        var committedBracket = new AtomicReference<TournamentSnapshot>();
        var recovered = restart((gameId, players) -> {
            // Throw AFTER the real tournament transaction commits. The next
            // retry must not advance the bracket a second time.
            var durableTournament = new TournamentService(tournamentStorage, factory, achievements);
            var current = durableTournament.recordResult(tournamentId, match.matchId(), gameId, players);
            if (finishes.incrementAndGet() == 1) {
                committedBracket.set(current);
                throw new StorageException("Injected failure after tournament commit");
            }
            ranked.set(List.copyOf(players));
        });
        assertEquals(1, recovered.recoverPending());
        expect(id, Status.PENDING, frame.version());
        expect(id, Status.FAILED, frame.version());
        assertEquals(frame.version() - 1, stored(id).effectsConfirmedThrough());
        assertEquals(List.of(expectedResult), history.loadAll());
        assertEquals(2, countRows("SELECT count(*) FROM achievement_game_finishes WHERE game_id = ?", id));
        assertNotNull(committedBracket.get());
        var finishedMatch = committedBracket.get().matches().stream()
                .filter(m -> m.matchId().equals(match.matchId())).findFirst().orElseThrow();
        assertTrue(finishedMatch.finished());
        assertEquals(expectedRanking, finishedMatch.ranking());

        recovered.retryPending(id);
        expectSaved(id, frame.version());
        assertEquals(List.of(expectedResult), history.loadAll());
        assertEquals(2, countRows("SELECT count(*) FROM achievement_game_finishes WHERE game_id = ?", id));
        assertEquals(expectedRanking, ranked.get());
        assertEquals(committedBracket.get(), new TournamentService(tournamentStorage, factory, achievements).get(tournamentId));
        assertEquals(2, finishes.get());
        assertEquals(0, recovered.recoverPending());
        assertTrue(saves.listPendingEffects().isEmpty());
    }

    private record ChampionFinal(UUID tournamentId, GameEngine engine, Result result,
                                 TournamentService tournaments, SessionEventCoordinator coordinator) {}

    /** Play two genuine semifinals and the final; persist all but the final command. */
    private ChampionFinal prepareChampionFinal() throws Exception {
        var factory = factory();
        var tournaments = new TournamentService(directory.resolve("tournaments"), factory, achievements);
        var entrants = List.of(
                new Profile(red, "Red", "default", "default", List.of()),
                new Profile(UUID.randomUUID(), "Second", "default", "default", List.of()),
                new Profile(UUID.randomUUID(), "Third", "default", "default", List.of()),
                new Profile(blue, "Blue", "default", "default", List.of()));
        UUID tournamentId = tournaments.create(entrants, Difficulty.EASY).tournamentId();
        var actual = coordinator(history, tournaments::confirmGameResult);
        for (int i = 0; i < 2; i++) {
            var match = tournaments.nextMatch(tournamentId).orElseThrow();
            var engine = factory.create(tournaments.matchSpec(tournamentId, match.matchId(), GameMode.LOCAL), 7 + i);
            var id = engine.snapshot().gameId();
            tournaments.bindGame(tournamentId, match.matchId(), id);
            var result = playToFinish(engine);
            saves.save(engine.journal());
            assertEquals(1, actual.recoverPending());
            expectSaved(id, result.snapshot().version());
        }
        var match = tournaments.nextMatch(tournamentId).orElseThrow();
        var engine = factory.create(tournaments.matchSpec(tournamentId, match.matchId(), GameMode.LOCAL), 7);
        tournaments.bindGame(tournamentId, match.matchId(), engine.snapshot().gameId());
        var result = playToFinish(engine);
        var journal = engine.journal();
        saves.save(journal.copyThrough(journal.entries().size() - 1));
        assertEquals(1, actual.recoverPending());
        expectSaved(journal.gameId(), result.snapshot().version() - 1);
        return new ChampionFinal(tournamentId, engine, result, tournaments, actual);
    }

    private void tournamentSql(String sql) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("tournaments/tournaments.sqlite"));
             var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private int championFlag(UUID tournamentId) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("tournaments/tournaments.sqlite"));
             var statement = connection.prepareStatement("SELECT champion_awarded FROM tournaments WHERE id=?")) {
            statement.setString(1, tournamentId.toString());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }

    private int championAwards(UUID champion) throws Exception {
        return countRows("SELECT count(*) FROM achievement_awards WHERE profile_id=? AND achievement_id='tournament_champion'", champion);
    }

    private TournamentSnapshot assertChampionPending(ChampionFinal fixture, TournamentService tournaments, int awards)
            throws Exception {
        var frame = fixture.result().snapshot();
        var bracket = tournaments.get(fixture.tournamentId());
        assertEquals(Model.ExtraContracts.TournamentStatus.FINISHED, bracket.status(),
                "The real bracket must remain finished even while the award is pending.");
        assertEquals(frame.version() - 1, stored(frame.gameId()).effectsConfirmedThrough());
        assertEquals(frame.version(), stored(frame.gameId()).entries().size());
        assertEquals(List.of(frame.gameId()), saves.listPendingEffects().stream()
                .map(SavedGameRepository.SaveInfo::gameId).toList());
        assertEquals(0, championFlag(fixture.tournamentId()));
        assertEquals(awards, championAwards(bracket.finalRanking().getFirst()));
        assertEquals(3, history.loadAll().size(), "All three match results must already be durable.");
        assertEquals(1, history.loadAll().stream().filter(row -> row.getGameId().equals(frame.gameId())).count());
        assertEquals(2, countRows("SELECT count(*) FROM achievement_game_finishes WHERE game_id=?", frame.gameId()));
        return bracket;
    }

    private void assertChampionConfirmed(ChampionFinal fixture, TournamentService tournaments,
                                         TournamentSnapshot bracket, SessionEventCoordinator actual) throws Exception {
        var frame = fixture.result().snapshot();
        expectSaved(frame.gameId(), frame.version());
        assertEquals(bracket, tournaments.get(fixture.tournamentId()));
        assertEquals(1, championFlag(fixture.tournamentId()));
        UUID champion = bracket.finalRanking().getFirst();
        assertEquals(1, championAwards(champion));
        assertEquals(1, countRows("SELECT count(*) FROM achievement_awards WHERE source_id=? AND achievement_id='tournament_champion'", fixture.tournamentId()));
        assertEquals(3, history.loadAll().size());
        assertEquals(2, countRows("SELECT count(*) FROM achievement_game_finishes WHERE game_id=?", frame.gameId()));
        assertTrue(saves.listPendingEffects().isEmpty());
        actual.retryPending(frame.gameId());
        assertEquals(0, actual.recoverPending());
        io.submit(() -> {}).get(5, TimeUnit.SECONDS);
        assertTrue(updates.isEmpty(), "No new write should be queued for a confirmed version.");
        assertEquals(1, championAwards(champion));
        assertEquals(3, history.loadAll().size());
    }

    @Test void championInsertFailureKeepsFinalPendingUntilLiveRetrySucceeds() throws Exception {
        var fixture = prepareChampionFinal();
        var frame = fixture.result().snapshot();
        var session = new LiveSession(fixture.engine());
        var actual = fixture.coordinator();
        executeSql("""
                CREATE TRIGGER fail_champion BEFORE INSERT ON achievement_awards
                WHEN NEW.achievement_id='tournament_champion'
                BEGIN SELECT RAISE(ABORT, 'injected champion failure'); END
                """);
        try {
            actual.attach(session);
            actual.onAccepted(session, fixture.result());
            expect(frame.gameId(), Status.PENDING, frame.version());
            expect(frame.gameId(), Status.FAILED, frame.version());
            var bracket = assertChampionPending(fixture, fixture.tournaments(), 0);
            // A late semifinal retry must not be blocked by the missing
            // champion award of the final, nor advance the bracket again.
            var semifinal = bracket.matches().getFirst();
            fixture.tournaments().confirmGameResult(semifinal.gameId(), semifinal.ranking());
            assertEquals(bracket, fixture.tournaments().get(fixture.tournamentId()));
            actual.retryPending(frame.gameId());
            expect(frame.gameId(), Status.PENDING, frame.version());
            expect(frame.gameId(), Status.FAILED, frame.version());
            assertChampionPending(fixture, fixture.tournaments(), 0);
            executeSql("DROP TRIGGER fail_champion");
            actual.retryPending(frame.gameId());
            assertChampionConfirmed(fixture, fixture.tournaments(), bracket, actual);
            var finalMatch = bracket.matches().getLast();
            assertThrows(IllegalArgumentException.class, () -> fixture.tournaments().confirmGameResult(
                    finalMatch.gameId(), finalMatch.ranking().reversed()));
            fixture.tournaments().confirmGameResult(finalMatch.gameId(), finalMatch.ranking());
            assertEquals(bracket, fixture.tournaments().get(fixture.tournamentId()));
            assertEquals(1, championAwards(bracket.finalRanking().getFirst()));
        } finally {
            executeSql("DROP TRIGGER IF EXISTS fail_champion");
            actual.detach(session);
        }
    }

    @Test void championInsertFailureRemainsPendingAfterRestartUntilRecoveryRetry() throws Exception {
        verifyChampionRestart(false);
    }

    @Test void championFlagFailureAfterAwardCommitRecoversWithoutDuplicateAfterRestart() throws Exception {
        verifyChampionRestart(true);
    }

    private void verifyChampionRestart(boolean failFlag) throws Exception {
        var fixture = prepareChampionFinal();
        var frame = fixture.result().snapshot();
        var actual = fixture.coordinator();
        var session = new LiveSession(fixture.engine());
        if (failFlag) tournamentSql("""
                CREATE TRIGGER fail_champion_flag BEFORE UPDATE OF champion_awarded ON tournaments
                WHEN NEW.champion_awarded=1 AND OLD.champion_awarded=0
                BEGIN SELECT RAISE(ABORT, 'injected confirmation failure'); END
                """);
        else executeSql("""
                CREATE TRIGGER fail_champion BEFORE INSERT ON achievement_awards
                WHEN NEW.achievement_id='tournament_champion'
                BEGIN SELECT RAISE(ABORT, 'injected champion failure'); END
                """);
        TournamentSnapshot bracket;
        try {
            actual.attach(session);
            actual.onAccepted(session, fixture.result());
            expect(frame.gameId(), Status.PENDING, frame.version());
            expect(frame.gameId(), Status.FAILED, frame.version());
            bracket = assertChampionPending(fixture, fixture.tournaments(), failFlag ? 1 : 0);
            actual.detach(session);
            // Reopen while the failure persists: startup maintenance may try
            // the award, but it cannot certify the coordinator's checkpoint.
            var reopened = new TournamentService(directory.resolve("tournaments"), factory(),
                    new AchievementService(directory.resolve("learning.db"), Clock.systemUTC()));
            var recovered = restart(reopened::confirmGameResult);
            assertEquals(1, recovered.recoverPending());
            expect(frame.gameId(), Status.PENDING, frame.version());
            expect(frame.gameId(), Status.FAILED, frame.version());
            assertChampionPending(fixture, reopened, failFlag ? 1 : 0);
            if (failFlag) tournamentSql("DROP TRIGGER fail_champion_flag");
            else executeSql("DROP TRIGGER fail_champion");
            recovered.retryPending(frame.gameId());
            assertChampionConfirmed(fixture, reopened, bracket, recovered);
            // A later independent service and coordinator restart finds no
            // outstanding effects and preserves the unique champion award.
            var finalReopen = new TournamentService(directory.resolve("tournaments"), factory(), achievements);
            assertEquals(0, restart(finalReopen::confirmGameResult).recoverPending());
            assertEquals(bracket, finalReopen.get(fixture.tournamentId()));
            assertEquals(1, championFlag(fixture.tournamentId()));
            assertEquals(1, championAwards(bracket.finalRanking().getFirst()));
        } finally {
            actual.detach(session);
            if (failFlag) tournamentSql("DROP TRIGGER IF EXISTS fail_champion_flag");
            else executeSql("DROP TRIGGER IF EXISTS fail_champion");
        }
    }

    @Test void restoredPauseCheckpointReconcilesMissingPrefixBeforeNewActions() throws Exception {
        var factory = factory();
        var initial = realGame(factory, Difficulty.HARD);
        advance(initial, new Random(7));
        saves.save(initial.journal());
        var resumed = new ReplayService(factory, saves).resume(initial.snapshot().gameId());
        var frame = resumed.snapshot();
        UUID id = frame.gameId();
        assertTrue(frame.paused());
        assertEquals(2, frame.version());
        var session = new LiveSession(resumed);
        coordinator.attach(session);
        coordinator.onAccepted(session, new Result(true, null, "", frame, List.of()));
        expectSaved(id, frame.version());
        systemCommand(resumed, CommandType.RESUME);
        expectSaved(id, frame.version() + 1);
        assertTrue(saves.listPendingEffects().isEmpty());
    }

    @Test void startupRecoveryIsQueuedOnceAndPrecedesNewLiveVersion() throws Exception {
        var engine = realGame(factory(), Difficulty.HARD);
        UUID id = engine.snapshot().gameId();
        systemCommand(engine, CommandType.PAUSE);
        saves.save(engine.journal());
        var gate = new CountDownLatch(1);
        io.execute(() -> {
            try { gate.await(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        try {
            assertEquals(1, coordinator.recoverPending());
            assertEquals(0, coordinator.recoverPending());
            coordinator.attach(new LiveSession(engine));
            systemCommand(engine, CommandType.RESUME);
            assertEquals(0, stored(id).effectsConfirmedThrough());
        } finally {
            gate.countDown();
        }
        expect(id, Status.PENDING, 1);
        expect(id, Status.SAVED, 1);
        expectSaved(id, 2);
        assertEquals(0, coordinator.recoverPending());
    }

    @Test void attachDuringRecoveryCompletionReceivesFreshSavedNotification() throws Exception {
        var engine = realGame(factory(), Difficulty.HARD);
        UUID id = engine.snapshot().gameId();
        systemCommand(engine, CommandType.PAUSE);
        saves.save(engine.journal());
        var attached = new AtomicBoolean();
        coordinator.setStatusAction(update -> {
            if (update.status() == Status.SAVED && attached.compareAndSet(false, true)) {
                var session = new LiveSession(engine);
                coordinator.attach(session);
                coordinator.onAccepted(session, new Result(true, null, "", engine.snapshot(), List.of()));
            }
            updates.add(update);
        });
        assertEquals(1, coordinator.recoverPending());
        expectSaved(id, 1);
        expectSaved(id, 1);
        assertTrue(attached.get());
        assertEquals(1, stored(id).entries().size());
    }

    @Test void abandonedSavedGameRecoversWithoutHistoryOrTournament() throws Exception {
        var engine = realGame(factory(), Difficulty.HARD);
        UUID id = engine.snapshot().gameId();
        systemCommand(engine, CommandType.ABANDON);
        saves.save(engine.journal());
        assertEquals(1, coordinator.recoverPending());
        expectSaved(id, 1);
        assertTrue(stored(id).isFinished());
        assertTrue(history.loadAll().isEmpty());
        assertEquals(0, finishes.get());
        assertEquals(0, learning.report(red).attempts());
        assertEquals(0, coordinator.recoverPending());
    }

    @Test void corruptedJournalFailsClosedWithoutBlockingOtherGames() throws Exception {
        var factory = factory();
        var damaged = realGame(factory, Difficulty.HARD);
        systemCommand(damaged, CommandType.PAUSE);
        var original = damaged.journal();
        var bad = original.copyThrough(0);
        var entry = original.entries().getFirst();
        bad.append(new GameJournal.Entry(entry.command(), entry.activeMillis(), "0".repeat(64)));
        saves.save(bad);
        var healthy = realGame(factory, Difficulty.HARD);
        UUID healthyId = healthy.snapshot().gameId();
        systemCommand(healthy, CommandType.PAUSE);
        saves.save(healthy.journal());

        assertEquals(2, coordinator.recoverPending());
        // Both games use one storage executor. Their scheduling order is not
        // asserted: whichever game runs first, the other must still progress.
        var byGame = new HashMap<UUID, List<Update>>();
        for (int i = 0; i < 4; i++) {
            var update = updates.poll(10, TimeUnit.SECONDS);
            assertNotNull(update);
            byGame.computeIfAbsent(update.gameId(), key -> new ArrayList<>()).add(update);
        }
        assertEquals(List.of(Status.PENDING, Status.FAILED),
                byGame.get(bad.gameId()).stream().map(Update::status).toList());
        assertEquals(List.of(Status.PENDING, Status.SAVED),
                byGame.get(healthyId).stream().map(Update::status).toList());
        assertEquals(0, stored(bad.gameId()).effectsConfirmedThrough());
        assertEquals(1, stored(healthyId).effectsConfirmedThrough());
        assertTrue(history.loadAll().isEmpty());
        assertEquals(0, finishes.get());
        assertEquals(List.of(bad.gameId()), saves.listPendingEffects().stream()
                .map(SavedGameRepository.SaveInfo::gameId).toList());
    }

    @Test void replayOfUnconfirmedAnswerIsReadOnlyUntilExplicitRecovery() throws Exception {
        var factory = factory();
        var engine = realGame(factory, Difficulty.HARD);
        var answer = firstAnswer(engine);
        UUID id = answer.snapshot().gameId();
        saves.save(engine.journal());
        var replay = factory.replay(stored(id), Math.toIntExact(answer.snapshot().version()));
        var session = new LiveSession(replay);
        coordinator.attach(session);
        coordinator.onAccepted(session, answer);
        assertFalse(replay.live());
        assertEquals(0, stored(id).effectsConfirmedThrough());
        assertEquals(0, learning.report(red).attempts() + learning.report(blue).attempts());
        assertTrue(updates.isEmpty());
        assertEquals(1, coordinator.recoverPending());
        expectSaved(id, answer.snapshot().version());
        assertEquals(1, learning.report(red).attempts() + learning.report(blue).attempts());
        assertTrue(history.loadAll().isEmpty());
    }
}
