package SystemTests;

import Controller.BotTurnRunner;
import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Play real local sessions from a new board until the engine produces a ranking.
 * Only legal public commands are used. No scripted dice, forced token positions,
 * manually emitted answer events or injected results are used.
 */
class BonusLocalFlowTest {
    @TempDir Path root;
    private static final Instant START = Instant.parse("2026-12-25T10:00:00Z");
    private static final Clock WALL = Clock.fixed(START, ZoneOffset.UTC);
    private static final long SEED = 7;
    private static final int MAX_COMMANDS = 6_000;
    private static final Set<CommandType> CONTROLS =
            Set.of(CommandType.PAUSE, CommandType.RESUME, CommandType.ABANDON);
    private static final Map<BotLevel, BotPolicy> POLICIES = Map.of(
            BotLevel.EASY, new EasyBotPolicy(),
            BotLevel.MEDIUM, new TacticalBotPolicy(BotLevel.MEDIUM),
            BotLevel.HARD, new TacticalBotPolicy(BotLevel.HARD));

    private static final Set<CommandType> OPPONENT_CHAIN = Set.of(CommandType.SELECT_OPPONENT,
            CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN);

    record Scenario(Difficulty difficulty, int seats, String composition, long seed,
                    Set<CommandType> requiredActions) {
        Scenario(Difficulty difficulty, int seats, String composition) {
            this(difficulty, seats, composition, SEED, Set.of());
        }
        @Override public String toString() { return difficulty + " / " + seats + " / " + composition + " / seed " + seed; }
    }

    static Stream<Scenario> scenarios() {
        return Stream.concat(
                Arrays.stream(Difficulty.values()).flatMap(difficulty ->
                        java.util.stream.IntStream.rangeClosed(2, 4)
                                .mapToObj(n -> new Scenario(difficulty, n, "mixed"))),
                Stream.of(new Scenario(Difficulty.MEDIUM, 2, "humans"),
                        new Scenario(Difficulty.HARD, 3, "bots"),
                        // Stable, real all-human choices exercise rare event chains
                        // without relying on a tactical bot's time budget.
                        new Scenario(Difficulty.MEDIUM, 3, "humans", 7, OPPONENT_CHAIN),
                        new Scenario(Difficulty.MEDIUM, 3, "humans", 43, Set.of(CommandType.SPECIAL_ROLL)),
                        new Scenario(Difficulty.HARD, 3, "humans", 43,
                                Set.of(CommandType.SPECIAL_ROLL, CommandType.SELECT_OPPONENT,
                                        CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN))));
    }

    private static SessionSpec specification(Scenario scenario) {
        List<PlayerSpec> players = new ArrayList<>();
        for (int i = 0; i < scenario.seats(); i++) {
            BotLevel level = switch (scenario.composition()) {
                case "humans" -> null;
                case "bots" -> BotLevel.values()[i % 3];
                default -> i == 0 || scenario.seats() == 4 && i == 2 ? null
                        : BotLevel.values()[(i + scenario.seats()) % 3];
            };
            // Distinct profiles with identical visible names must keep distinct
            // board seats, learning reports and ranking positions.
            String name = i < 2 ? "Alex; אלכס" : "Player " + i;
            players.add(new PlayerSpec(UUID.randomUUID(), name, PlayerColor.values()[i],
                    level == null ? PlayerKind.HUMAN : PlayerKind.BOT, level,
                    List.of(), "avatar-" + i, "style-" + i));
        }
        return new SessionSpec(GameMode.LOCAL, scenario.difficulty(), players);
    }

    private record EngineSession(GameEngine engine) implements SessionEventCoordinator.Session {
        public boolean live() { return engine.live(); }
        public GameJournal journal() { return engine.journal(); }
        public Optional<Question> answeredQuestion(UUID id) { return engine.answeredQuestion(id); }
        public Optional<GameResult> finalResult() { return engine.finalResult(); }
        public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }

    private record Attempt(UUID profile, int question, TopicId topic, Difficulty difficulty,
                           boolean correct, Instant timestamp) {}
    private record AchievementEvent(UUID profile, String kind) {}

    /** Real files, SQLite, CSV and the production persistence queue. */
    private static final class LocalSession implements AutoCloseable {
        final Path db;
        final Path historyPath;
        final AtomicLong nanos = new AtomicLong();
        final LearningAnalyticsService learning;
        final AchievementService achievements;
        final SavedGameRepository saves;
        final CsvGameHistoryRepository history;
        final TournamentService tournaments;
        final EngineFactory factory;
        final GameEngine engine;
        final EngineSession session;
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final Queue<SessionEventCoordinator.Update> updates = new ConcurrentLinkedQueue<>();
        final List<Result> observed = new CopyOnWriteArrayList<>();
        final SessionEventCoordinator coordinator;
        final Map<Integer, Question> bank = new HashMap<>();

        LocalSession(Path path, SessionSpec spec, long seed) {
            db = path.resolve("learning.db");
            var questions = new FileQuestionRepository();
            questions.loadAll().forEach(q -> bank.put(q.getId(), q));
            learning = new LearningAnalyticsService(db);
            achievements = new AchievementService(db, WALL);
            saves = new SavedGameRepository(path.resolve("saves"));
            historyPath = path.resolve("history.csv");
            history = new CsvGameHistoryRepository(historyPath, ZoneOffset.UTC);
            factory = new EngineFactory(questions, WALL, nanos::get, learning);
            tournaments = new TournamentService(path.resolve("tournaments"), factory, achievements);
            engine = factory.create(spec, seed);
            session = new EngineSession(engine);
            coordinator = new SessionEventCoordinator(learning, achievements, history, saves,
                    tournaments::confirmGameResult, io);
            coordinator.setStatusAction(updates::add);
            coordinator.attach(session);
            engine.addListener(observed::add);
            // The same initial checkpoint as the local controller: no external
            // effect and no accepted command or synthetic outcome.
            coordinator.onAccepted(session, new Result(true, null, "", engine.snapshot(), List.of()));
        }

        void awaitSaved() throws Exception {
            io.submit(() -> {}).get(120, TimeUnit.SECONDS);
            long version = engine.snapshot().version();
            List<SessionEventCoordinator.Update> errors = updates.stream()
                    .filter(u -> u.status() == SessionEventCoordinator.Status.FAILED).toList();
            assertTrue(errors.isEmpty(), () -> "Persistence failed: " + errors);
            var stored = saves.load(engine.snapshot().gameId()).orElseThrow();
            assertEquals(version, stored.effectsConfirmedThrough());
            assertEquals(engine.journal().entries(), stored.entries());
            assertEquals(engine.journal().isFinished(), stored.isFinished());
            assertTrue(stored.pendingEffectEntries().isEmpty());
            assertTrue(saves.listPendingEffects().isEmpty());
            List<Long> confirmations = updates.stream()
                    .filter(u -> u.status() == SessionEventCoordinator.Status.SAVED)
                    .peek(u -> assertEquals(stored.gameId(), u.gameId()))
                    .map(SessionEventCoordinator.Update::version).toList();
            assertEquals(java.util.stream.LongStream.rangeClosed(0, version).boxed().toList(), confirmations,
                    "Every committed version must be durably confirmed exactly once and in order");
        }

        @Override public void close() throws Exception {
            coordinator.detach(session);
            io.shutdown();
            if (!io.awaitTermination(120, TimeUnit.SECONDS)) {
                io.shutdownNow();
                fail("Local persistence executor did not stop");
            }
        }
    }

    private static PlayerColor actor(GameSnapshot frame) {
        return frame.pending() == null ? frame.activePlayer() : frame.pending().actor();
    }

    private static PlayerSpec seat(SessionSpec spec, PlayerColor color) {
        return spec.players().stream().filter(p -> p.color() == color).findFirst().orElseThrow();
    }

    /** Test human plays the visible legal choices and alternates known right/wrong
     * answers from the bundled course bank. Computer policies never see that bank. */
    private static Command humanCommand(GameSnapshot state, Random random, Map<Integer, Question> bank,
                                        int answerNumber) {
        for (CommandType type : List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
            if (!state.allowedCommands().contains(type)) continue;
            Integer value = switch (type) {
                case ANSWER -> {
                    int correct = bank.get(state.pending().question().id()).getCorrectOptionIndex();
                    yield answerNumber % 3 == 0 ? (correct + 1) % 4 : correct;
                }
                case SELECT_TOKEN -> state.legalMoves().get(random.nextInt(state.legalMoves().size())).tokenId();
                case SELECT_OPPONENT_TOKEN -> state.pending().eligibleTokenIds().getFirst();
                default -> null;
            };
            PlayerColor target = type == CommandType.SELECT_OPPONENT ? state.pending().opponents().getFirst() : null;
            return new Command(UUID.randomUUID(), state.version(), actor(state), type, value, target);
        }
        throw new AssertionError("No legal human action at version " + state.version() + ": " + state.allowedCommands());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void fullLocalGameProducesRealRankingHistoryAndPrivateLearning(Scenario scenario) throws Exception {
        var spec = specification(scenario);
        try (var local = new LocalSession(root, spec, scenario.seed())) {
            var engine = local.engine;
            var initial = engine.snapshot();
            assertEquals(0, initial.version());
            assertTrue(initial.tokens().stream().allMatch(t -> t.state() == TokenState.CASTLE));
            assertTrue(initial.ranking().isEmpty());
            assertTrue(engine.finalResult().isEmpty());
            validateFrame(spec, initial);
            var random = new Random(scenario.seed());
            var seenCommands = EnumSet.noneOf(CommandType.class);
            var seenEvents = EnumSet.noneOf(EventKind.class);
            var seenActors = EnumSet.noneOf(PlayerColor.class);
            var finishOrder = new ArrayList<PlayerColor>();
            var eventIds = new HashSet<UUID>();
            int humanAnswers = 0;

            for (int step = 0; step < MAX_COMMANDS && engine.snapshot().phase() != TurnPhase.GAME_FINISHED; step++) {
                GameSnapshot before = engine.snapshot();
                PlayerSpec current = seat(spec, actor(before));
                Command command;
                if (current.kind() == PlayerKind.BOT) {
                    command = POLICIES.get(current.botLevel()).choose(before, current.color(), random);
                    assertTrue(BotPolicy.legalCommands(before, current.color()).stream().anyMatch(candidate ->
                            candidate.type() == command.type() && Objects.equals(candidate.value(), command.value())
                                    && candidate.targetColor() == command.targetColor()));
                } else {
                    command = humanCommand(before, random, local.bank, humanAnswers);
                    if (command.type() == CommandType.ANSWER) humanAnswers++;
                }
                assertEquals(actor(before), command.actor());
                assertEquals(before.version(), command.expectedVersion());
                assertTrue(before.allowedCommands().contains(command.type()));
                assertFalse(CONTROLS.contains(command.type()));
                // Reject adversarial commands at the real occurrence of each
                // phase, including opponent selection and the feedback ACK gate.
                if (seenCommands.add(command.type())) verifyRejectedChoices(local, before, command);
                seenActors.add(command.actor());
                local.nanos.addAndGet(1_000_000_000L);
                Result accepted = engine.dispatch(command);
                assertTrue(accepted.accepted(), () -> command + ": " + accepted.message());
                assertNull(accepted.errorCode());
                GameSnapshot after = accepted.snapshot();
                assertEquals(before.version() + 1, after.version());
                assertEquals(before.elapsedMillis() + 1000, after.elapsedMillis());
                assertEquals(initial.gameId(), after.gameId());
                assertEquals(START, after.startedAt());
                assertEquals(after, engine.snapshot());
                validateFrame(spec, after);
                for (PlayerDto player : before.players()) {
                    var now = after.players().stream().filter(p -> p.color() == player.color()).findFirst().orElseThrow();
                    assertTrue(now.finishedTokens() >= player.finishedTokens(), "A finished token cannot return to play");
                }
                for (GameEvent event : accepted.events()) {
                    assertTrue(eventIds.add(event.eventId()), "Event identity must not repeat: " + event);
                    seenEvents.add(event.kind());
                    assertEquals(event, engine.event(event.eventId()).orElseThrow());
                    if (event.kind() == EventKind.FINISH_TOKEN) {
                        assertNotNull(event.tokenId());
                        var token = after.tokens().stream().filter(t -> t.tokenId() == event.tokenId()).findFirst().orElseThrow();
                        assertEquals(TokenState.FINISHED, token.state());
                        assertEquals(event.actor(), token.owner());
                        if (after.players().stream().anyMatch(p -> p.color() == token.owner() && p.finishedTokens() == 4)
                                && !finishOrder.contains(token.owner())) finishOrder.add(token.owner());
                    }
                }
                verifyCommandOutcome(local, before, command, accepted);
                if (after.phase() != TurnPhase.GAME_FINISHED) {
                    assertEquals(finishOrder, after.ranking());
                    assertTrue(engine.finalResult().isEmpty(), "Intermediate finish cannot publish final history");
                }
                assertSame(accepted, engine.dispatch(command), "Exact retry must not reroll or answer twice");
                assertEquals(after, engine.snapshot());
                assertEquals(after.version(), local.observed.size(), "Only accepted new commands notify observers");
            }

            GameSnapshot terminal = engine.snapshot();
            assertEquals(TurnPhase.GAME_FINISHED, terminal.phase(), () -> "Game failed to finish: " + scenario);
            assertFalse(terminal.abandoned());
            assertEquals(scenario.seats(), seenActors.size());
            assertEquals(spec.players().size() - 1, finishOrder.size());
            List<PlayerColor> ranking = new ArrayList<>(finishOrder);
            spec.players().stream().map(PlayerSpec::color).filter(c -> !finishOrder.contains(c)).forEach(ranking::add);
            assertEquals(ranking, terminal.ranking(), "Real token finish order determines rank, remaining player comes last");
            assertTrue(seenCommands.containsAll(Set.of(CommandType.ROLL, CommandType.SELECT_TOKEN)));
            assertTrue(seenEvents.containsAll(Set.of(EventKind.DICE, EventKind.MOVE, EventKind.FINISH_TOKEN, EventKind.GAME_FINISHED)));
            if (scenario.difficulty() == Difficulty.EASY) {
                assertTrue(Collections.disjoint(seenEvents, Set.of(EventKind.QUESTION_SHOWN, EventKind.ANSWERED, EventKind.SURPRISE)));
                assertFalse(seenCommands.contains(CommandType.SPECIAL_ROLL));
            } else {
                assertTrue(seenEvents.containsAll(Set.of(EventKind.QUESTION_SHOWN, EventKind.ANSWERED)));
            }
            // Dedicated seeded human games assert concrete rare-event coverage
            // in both question difficulties as well as actual completion.
            if (!scenario.requiredActions().isEmpty()) {
                assertTrue(seenCommands.containsAll(scenario.requiredActions()),
                        () -> "Missing seeded event actions " + scenario.requiredActions() + "; observed " + seenCommands);
                assertTrue(seenCommands.containsAll(Set.of(CommandType.ACK, CommandType.ANSWER)));
                assertTrue(seenEvents.containsAll(Set.of(EventKind.CAPTURE, EventKind.SURPRISE)));
                assertTrue(local.observed.stream().flatMap(r -> r.events().stream())
                        .anyMatch(e -> e.kind() == EventKind.ANSWERED && e.answer().correct()));
                assertTrue(local.observed.stream().flatMap(r -> r.events().stream())
                        .anyMatch(e -> e.kind() == EventKind.ANSWERED && !e.answer().correct()));
            }
            assertEquals(1, local.observed.stream().flatMap(r -> r.events().stream())
                    .filter(e -> e.kind() == EventKind.GAME_FINISHED).count());
            rejected(local, terminal, new Command(UUID.randomUUID(), terminal.version(), null,
                    CommandType.ABANDON, null, null), "GAME_FINISHED");
            assertTrue(engine.journal().isFinished());
            assertEquals(terminal.version(), engine.journal().entries().size());
            local.awaitSaved();
            verifyPersistence(local, true);
            // Terminal retry after durable completion is also a no-op.
            var last = engine.journal().entries().getLast().command();
            assertSame(local.observed.getLast(), engine.dispatch(last));
            local.awaitSaved();
            verifyPersistence(local, true);
        }
    }

    @ParameterizedTest(name = "real scheduled {0} bot")
    @EnumSource(BotLevel.class)
    void scheduledBotWaitsDuringPauseHandsOffToHumanAndStopsOnAbandon(BotLevel level) throws Exception {
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.MEDIUM, List.of(
                new PlayerSpec(UUID.randomUUID(), "Computer", PlayerColor.RED, PlayerKind.BOT, level,
                        List.of(), "bot", "ring"),
                new PlayerSpec(UUID.randomUUID(), "Human", PlayerColor.GREEN, PlayerKind.HUMAN, null,
                        List.of(), "human", "star")));
        try (var local = new LocalSession(root, spec, SEED);
             var schedule = Executors.newSingleThreadScheduledExecutor()) {
            var engine = local.engine;
            var runner = new BotTurnRunner(schedule, POLICIES, new Random(SEED));
            var mailbox = new LinkedBlockingQueue<Result>();
            engine.addListener(mailbox::add);
            try {
                var paused = control(local, CommandType.PAUSE);
                assertTrue(paused.snapshot().paused());
                runner.start(engine);
                assertTrue(runner.isRunning());
                assertNoScheduledMove(schedule, engine, paused.snapshot());
                local.nanos.addAndGet(30_000_000_000L);
                assertEquals(paused.snapshot().elapsedMillis(), engine.snapshot().elapsedMillis());

                var resumed = control(local, CommandType.RESUME);
                assertFalse(resumed.snapshot().paused());
                assertEquals(paused.snapshot().elapsedMillis(), resumed.snapshot().elapsedMillis());
                // Use the production runner and its actual delayed scheduler.
                // No direct bot command is issued by this test.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (actor(engine.snapshot()) == PlayerColor.RED) {
                    long left = deadline - System.nanoTime();
                    assertTrue(left > 0, "Bot never relinquished its turn");
                    assertNotNull(mailbox.poll(left, TimeUnit.NANOSECONDS), "Bot did not publish a real action");
                }
                GameSnapshot humanTurn = engine.snapshot();
                assertEquals(PlayerColor.GREEN, actor(humanTurn));
                var botCommands = engine.journal().entries().stream()
                        .map(GameJournal.Entry::command).filter(c -> !CONTROLS.contains(c.type())).toList();
                assertFalse(botCommands.isEmpty());
                assertTrue(botCommands.stream().allMatch(c -> c.actor() == PlayerColor.RED));
                assertTrue(botCommands.stream().anyMatch(c -> c.type() == CommandType.ROLL));
                assertNoScheduledMove(schedule, engine, humanTurn);
                assertTrue(runner.isRunning(), "Runner remains attached for the next computer turn");

                var random = new Random(SEED);
                int humanActions = 0;
                while (actor(engine.snapshot()) == PlayerColor.GREEN && humanActions++ < 60) {
                    GameSnapshot state = engine.snapshot();
                    local.nanos.addAndGet(1_000_000_000L);
                    var result = engine.dispatch(humanCommand(state, random, local.bank, humanActions));
                    assertTrue(result.accepted(), result::message);
                }
                assertTrue(humanActions > 0 && humanActions < 60);
                // A human turn must leave the bot runner ready again.
                assertTrue(engine.journal().entries().stream().map(GameJournal.Entry::command)
                        .anyMatch(c -> c.actor() == PlayerColor.GREEN && !CONTROLS.contains(c.type())));
                var pausedAgain = control(local, CommandType.PAUSE);
                assertNoScheduledMove(schedule, engine, pausedAgain.snapshot());
                var abandoned = control(local, CommandType.ABANDON);
                assertTrue(abandoned.snapshot().abandoned());
                assertFalse(runner.isRunning());
                assertNoScheduledMove(schedule, engine, abandoned.snapshot());
                validateFrame(spec, abandoned.snapshot());
                local.awaitSaved();
                verifyPersistence(local, false);
            } finally {
                runner.stop();
            }
        }
    }

    /** Queue a real scheduler barrier beyond the normal 250ms bot delay.
     * No arbitrary sleep is needed and unexpected scheduled actions cannot hide. */
    private static void assertNoScheduledMove(ScheduledExecutorService scheduler, GameEngine engine,
                                               GameSnapshot expected) throws Exception {
        scheduler.schedule(() -> {}, 400, TimeUnit.MILLISECONDS).get(5, TimeUnit.SECONDS);
        assertEquals(expected, engine.snapshot());
        assertEquals(expected.version(), engine.journal().entries().size());
    }

    private static Result control(LocalSession local, CommandType type) {
        // A real bot task can complete between snapshot and dispatch. On that
        // legitimate stale-version rejection, retry against the new version.
        for (int i = 0; i < 10; i++) {
            var frame = local.engine.snapshot();
            var result = local.engine.dispatch(new Command(UUID.randomUUID(), frame.version(), null, type, null, null));
            if (result.accepted()) return result;
            assertEquals("STALE_VERSION", result.errorCode());
        }
        throw new AssertionError("Could not commit control " + type);
    }

    @Test
    void abandonAfterRealAnswerKeepsLearningButNeverAwardsCompletionOrHistory() throws Exception {
        var spec = specification(new Scenario(Difficulty.HARD, 2, "humans"));
        try (var local = new LocalSession(root, spec, SEED)) {
            var engine = local.engine;
            var random = new Random(SEED);
            Result answered = null;
            for (int i = 0; i < 1000; i++) {
                var state = engine.snapshot();
                var command = humanCommand(state, random, local.bank, 1);
                local.nanos.addAndGet(1_000_000_000L);
                var result = engine.dispatch(command);
                assertTrue(result.accepted(), result::message);
                if (command.type() == CommandType.ANSWER) { answered = result; break; }
            }
            assertNotNull(answered, "Seeded session must encounter a real question");
            assertTrue(answered.snapshot().pending().requiresAck());
            assertTrue(answered.snapshot().lastAnswer().correct());
            local.awaitSaved();
            assertTrue(local.history.loadAll().isEmpty());
            var player = seat(spec, actor(answered.snapshot()));
            assertEquals(1, local.learning.report(player.profileId()).correct());
            assertTrue(local.achievements.list(player.profileId()).isEmpty());

            var paused = control(local, CommandType.PAUSE).snapshot();
            assertTrue(paused.paused());
            assertEquals(answered.snapshot().pending().eventId(), paused.pending().eventId());
            assertFalse(paused.allowedCommands().contains(CommandType.ACK));
            local.nanos.addAndGet(90_000_000_000L);
            assertEquals(paused.elapsedMillis(), engine.snapshot().elapsedMillis());
            rejected(local, engine.snapshot(), new Command(UUID.randomUUID(), paused.version(),
                    actor(paused), CommandType.ACK, null, null), "ILLEGAL_COMMAND");
            var resumed = control(local, CommandType.RESUME).snapshot();
            assertEquals(paused.elapsedMillis(), resumed.elapsedMillis());
            assertTrue(resumed.allowedCommands().contains(CommandType.ACK));
            assertEquals(paused.pending().eventId(), resumed.pending().eventId());
            var abandoned = control(local, CommandType.ABANDON).snapshot();
            assertTrue(abandoned.abandoned());
            assertFalse(abandoned.paused());
            assertTrue(engine.journal().isFinished());
            validateFrame(spec, abandoned);
            local.awaitSaved();
            verifyPersistence(local, false);
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + local.db);
                 var sql = connection.prepareStatement("SELECT state FROM achievement_games WHERE game_id=?")) {
                sql.setString(1, abandoned.gameId().toString());
                try (var rows = sql.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals("ABANDONED", rows.getString(1));
                    assertFalse(rows.next());
                }
            }
        }
    }

    @Test
    void abandonBeforeFirstRollCreatesNoHistoryOrLearningAndCannotReopenGame() throws Exception {
        var spec = specification(new Scenario(Difficulty.EASY, 2, "mixed"));
        try (var local = new LocalSession(root, spec, SEED)) {
            var abandoned = control(local, CommandType.ABANDON).snapshot();
            assertTrue(abandoned.abandoned());
            assertEquals(1, abandoned.version());
            assertTrue(abandoned.tokens().stream().allMatch(t -> t.state() == TokenState.CASTLE));
            assertNull(abandoned.lastRoll());
            validateFrame(spec, abandoned);
            rejected(local, abandoned, new Command(UUID.randomUUID(), abandoned.version(), null,
                    CommandType.RESUME, null, null), "GAME_FINISHED");
            local.awaitSaved();
            verifyPersistence(local, false);
        }
    }

    private static void validateFrame(SessionSpec spec, GameSnapshot frame) {
        assertEquals(spec.difficulty(), frame.difficulty());
        assertEquals(spec.players().size(), frame.players().size());
        assertEquals(spec.players().size() * Player.TOKEN_COUNT, frame.tokens().size());
        assertEquals(frame.tokens().size(), frame.tokens().stream().map(TokenDto::tokenId).distinct().count());
        assertEquals(frame.ranking().size(), new HashSet<>(frame.ranking()).size());
        for (PlayerSpec p : spec.players()) {
            var dto = frame.players().stream().filter(player -> player.color() == p.color()).findFirst().orElseThrow();
            assertEquals(p.profileId(), dto.profileId());
            assertEquals(p.name(), dto.name());
            assertEquals(p.kind(), dto.kind());
            assertEquals(p.avatarId(), dto.avatarId());
            assertEquals(p.tokenStyle(), dto.tokenStyle());
            var owned = frame.tokens().stream().filter(token -> token.owner() == p.color()).toList();
            assertEquals(Player.TOKEN_COUNT, owned.size());
            assertEquals(dto.finishedTokens(), owned.stream().filter(token -> token.state() == TokenState.FINISHED).count());
        }
        if (frame.abandoned() || frame.phase() == TurnPhase.GAME_FINISHED) {
            assertNull(frame.activePlayer());
            assertNull(frame.pending());
            assertTrue(frame.allowedCommands().isEmpty());
            assertTrue(frame.legalMoves().isEmpty());
        } else {
            var current = seat(spec, actor(frame));
            assertTrue(frame.allowedCommands().contains(CommandType.ABANDON));
            for (MoveDto move : frame.legalMoves()) {
                var token = frame.tokens().stream().filter(t -> t.tokenId() == move.tokenId()).findFirst().orElseThrow();
                assertEquals(current.color(), token.owner());
                assertNotEquals(TokenState.FINISHED, token.state());
            }
            for (PlayerSpec p : spec.players()) {
                if (p.kind() == PlayerKind.HUMAN || p.color() != current.color() || frame.paused()) {
                    assertTrue(BotPolicy.legalCommands(frame, p.color()).isEmpty());
                }
            }
        }
    }

    private static void verifyRejectedChoices(LocalSession local, GameSnapshot state, Command legal) {
        var other = local.engine.spec().players().stream().map(PlayerSpec::color)
                .filter(c -> c != legal.actor()).findFirst().orElseThrow();
        rejected(local, state, new Command(UUID.randomUUID(), state.version() + 1, legal.actor(),
                legal.type(), legal.value(), legal.targetColor()), "STALE_VERSION");
        rejected(local, state, new Command(UUID.randomUUID(), state.version(), other,
                legal.type(), legal.value(), legal.targetColor()), "WRONG_ACTOR");
        if (legal.type() == CommandType.SELECT_TOKEN || legal.type() == CommandType.SELECT_OPPONENT_TOKEN) {
            rejected(local, state, new Command(UUID.randomUUID(), state.version(), legal.actor(),
                    legal.type(), Integer.MAX_VALUE, null), "ILLEGAL_CHOICE");
        }
        if (legal.type() == CommandType.SELECT_OPPONENT) {
            rejected(local, state, new Command(UUID.randomUUID(), state.version(), legal.actor(),
                    legal.type(), null, legal.actor()), "ILLEGAL_CHOICE");
        }
        if (state.pending() != null && state.pending().requiresAck()) {
            rejected(local, state, new Command(UUID.randomUUID(), state.version(), legal.actor(),
                    CommandType.ANSWER, 0, null), "ILLEGAL_COMMAND");
        }
    }

    private static void rejected(LocalSession local, GameSnapshot state, Command command, String error) {
        long count = local.observed.size();
        var result = local.engine.dispatch(command);
        assertFalse(result.accepted());
        assertEquals(error, result.errorCode());
        assertTrue(result.events().isEmpty());
        assertEquals(state, local.engine.snapshot());
        assertEquals(count, local.observed.size());
        assertEquals(state.version(), local.engine.journal().entries().size());
    }

    private static void verifyCommandOutcome(LocalSession local, GameSnapshot before, Command command, Result result) {
        var after = result.snapshot();
        boolean roll = Set.of(CommandType.ROLL, CommandType.SPECIAL_ROLL, CommandType.OPPONENT_ROLL).contains(command.type());
        if (roll) {
            var dice = result.events().stream().filter(e -> e.kind() == EventKind.DICE).toList();
            assertEquals(1, dice.size());
            var display = after.lastRoll();
            assertEquals(dice.getFirst().eventId(), display.eventId());
            assertEquals(after.version(), display.version());
            assertEquals(command.actor(), display.actor());
            assertEquals(command.type(), display.commandType());
            var difficulty = command.type() == CommandType.OPPONENT_ROLL ? Difficulty.EASY : before.difficulty();
            assertEquals(difficulty, display.diceDifficulty());
            var value = display.roll();
            assertTrue(value.regular() >= 1 && value.regular() <= 6);
            assertEquals(value.regular(), value.homeSteps());
            if (difficulty == Difficulty.EASY) {
                assertNull(value.multiplier());
                assertEquals(value.regular(), value.commonSteps());
            } else {
                assertNotNull(value.multiplier());
                assertTrue(value.multiplier() >= 1 && value.multiplier() <=
                        (command.type() == CommandType.SPECIAL_ROLL || difficulty == Difficulty.HARD ? 6 : 3));
                assertEquals(value.regular() * (value.multiplier() - 1), value.commonSteps());
            }
            assertEquals(command.type() == CommandType.SPECIAL_ROLL ? RollKind.SPECIAL : RollKind.NORMAL, value.kind());
        } else {
            assertEquals(before.lastRoll(), after.lastRoll());
            assertTrue(result.events().stream().noneMatch(e -> e.kind() == EventKind.DICE));
        }
        if (command.type() == CommandType.ANSWER) {
            var answers = result.events().stream().filter(e -> e.kind() == EventKind.ANSWERED).toList();
            assertEquals(1, answers.size());
            var answer = answers.getFirst();
            var question = local.bank.get(before.pending().question().id());
            assertNotEquals(before.pending().eventId(), answer.eventId());
            assertEquals(command.actor(), answer.actor());
            assertEquals(question.getId(), answer.answer().questionId());
            assertEquals(command.value(), answer.answer().selectedIndex());
            assertEquals(question.getCorrectOptionIndex(), answer.answer().correctIndex());
            assertEquals(question.getCorrectOptionIndex() == command.value(), answer.answer().correct());
            assertEquals(question.getId(), local.engine.answeredQuestion(answer.eventId()).orElseThrow().getId());
            assertEquals(answer.eventId(), after.lastAnswerEventId());
            assertEquals(answer.answer(), after.lastAnswer());
            if (after.phase() != TurnPhase.GAME_FINISHED) {
                assertTrue(after.pending().requiresAck());
                assertFalse(after.allowedCommands().contains(CommandType.ANSWER));
            }
        }
    }

    private static void verifyPersistence(LocalSession local, boolean completed) throws Exception {
        var finalFrame = local.engine.snapshot();
        var spec = local.engine.spec();
        UUID gameId = finalFrame.gameId();
        var attempts = new HashMap<UUID, Attempt>();
        var achievementEvents = new HashMap<UUID, AchievementEvent>();
        for (Result result : local.observed) {
            for (GameEvent event : result.events()) {
                if (event.kind() != EventKind.ANSWERED && event.kind() != EventKind.CAPTURE) continue;
                var owner = seat(spec, event.actor());
                if (owner.kind() == PlayerKind.BOT) continue;
                if (event.kind() == EventKind.ANSWERED) {
                    Question q = local.bank.get(event.answer().questionId());
                    attempts.put(event.eventId(), new Attempt(owner.profileId(), q.getId(), q.getTopic(), q.getDifficulty(),
                            event.answer().correct(), START.plusMillis(result.snapshot().elapsedMillis())));
                }
                achievementEvents.put(event.eventId(), new AchievementEvent(owner.profileId(),
                        event.kind() == EventKind.CAPTURE ? "GAME_CAPTURE"
                                : event.answer().correct() ? "GAME_CORRECT" : "GAME_INCORRECT"));
            }
        }
        var reopenedLearning = new LearningAnalyticsService(local.db);
        var reopenedAwards = new AchievementService(local.db, WALL);
        for (PlayerSpec p : spec.players()) {
            var expected = attempts.values().stream().filter(a -> a.profile().equals(p.profileId())).toList();
            var report = reopenedLearning.report(p.profileId());
            assertEquals(expected.size(), report.attempts());
            assertEquals(expected.stream().filter(Attempt::correct).count(), report.correct());
            boolean winner = completed && p.kind() == PlayerKind.HUMAN && finalFrame.ranking().getFirst() == p.color();
            assertEquals(winner, reopenedAwards.list(p.profileId()).stream().anyMatch(a -> a.id().equals("first_win")));
            if (!completed || p.kind() == PlayerKind.BOT) assertTrue(reopenedAwards.list(p.profileId()).isEmpty());
        }

        Map<UUID, Integer> placements = new HashMap<>();
        if (completed) {
            for (int i = 0; i < finalFrame.ranking().size(); i++) {
                var player = seat(spec, finalFrame.ranking().get(i));
                if (player.kind() == PlayerKind.HUMAN) placements.put(player.profileId(), i + 1);
            }
        }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + local.db);
             var statement = connection.createStatement()) {
            var storedAttempts = new HashMap<UUID, Attempt>();
            try (var rows = statement.executeQuery("SELECT * FROM attempts")) {
                while (rows.next()) {
                    assertEquals(gameId.toString(), rows.getString("game_id"));
                    assertEquals(0, rows.getInt("practice"));
                    assertNull(storedAttempts.put(UUID.fromString(rows.getString("attempt_id")),
                            new Attempt(UUID.fromString(rows.getString("profile_id")), rows.getInt("question_id"),
                                    TopicId.valueOf(rows.getString("topic_id")), Difficulty.valueOf(rows.getString("difficulty")),
                                    rows.getInt("correct") == 1, Instant.parse(rows.getString("answered_at")))));
                }
            }
            assertEquals(attempts, storedAttempts, "Persist exactly the actual human answers, never bot answers");
            var storedEvents = new HashMap<UUID, AchievementEvent>();
            try (var rows = statement.executeQuery("SELECT * FROM achievement_events")) {
                while (rows.next()) {
                    assertEquals(gameId.toString(), rows.getString("session_id"));
                    assertNull(storedEvents.put(UUID.fromString(rows.getString("event_id")),
                            new AchievementEvent(UUID.fromString(rows.getString("profile_id")), rows.getString("kind"))));
                }
            }
            assertEquals(achievementEvents, storedEvents);
            var storedPlacements = new HashMap<UUID, Integer>();
            try (var rows = statement.executeQuery("SELECT * FROM achievement_game_finishes")) {
                while (rows.next()) {
                    assertEquals(gameId.toString(), rows.getString("game_id"));
                    assertNull(storedPlacements.put(UUID.fromString(rows.getString("profile_id")), rows.getInt("placement")));
                }
            }
            assertEquals(placements, storedPlacements, "Only actual human placements feed achievements");
        }
        var reopenedHistory = new CsvGameHistoryRepository(local.historyPath, ZoneOffset.UTC);
        if (completed) {
            var result = local.engine.finalResult().orElseThrow();
            assertEquals(gameId, result.getGameId());
            assertEquals(spec.difficulty(), result.getDifficulty());
            assertEquals(START, result.getStartedAt());
            assertEquals(finalFrame.ranking().stream().map(c -> seat(spec, c).name()).toList(), result.getRankedPlayerNames());
            assertEquals(Duration.ofMillis(finalFrame.elapsedMillis()), result.getDuration());
            assertEquals(List.of(result), reopenedHistory.loadAll());
        } else {
            assertTrue(local.engine.finalResult().isEmpty());
            assertTrue(reopenedHistory.loadAll().isEmpty());
        }
        assertTrue(local.tournaments.list().isEmpty(), "Ordinary local games must not create an implicit tournament");
        var saved = local.saves.list();
        assertEquals(1, saved.size());
        assertEquals(gameId, saved.getFirst().gameId());
        assertEquals(finalFrame.version(), saved.getFirst().commandCount());
        assertEquals(completed || finalFrame.abandoned(), saved.getFirst().finished());
    }
}
