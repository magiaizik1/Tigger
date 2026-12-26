package SystemTests;

import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.*;
import Web.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Full single-elimination tournaments using the actual game engine, local
 * composition, online room service, ordered persistence and SQLite. The
 * expected bracket derives winners from accepted gameplay; no fabricated win,
 * ranking, finished snapshot or achievement is supplied to the system.
 */
class BonusTournamentFlowTest {
    @TempDir Path root;
    private static final Instant START = Instant.parse("2026-12-26T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);
    private static final long SECOND = 1_000_000_000L;
    private static final int MAX_COMMANDS = 6_000;

    private record LiveSession(GameEngine engine) implements SessionEventCoordinator.Session {
        public boolean live() { return engine.live(); }
        public GameJournal journal() { return engine.journal(); }
        public Optional<Question> answeredQuestion(UUID eventId) { return engine.answeredQuestion(eventId); }
        public Optional<GameResult> finalResult() { return engine.finalResult(); }
        public void addListener(Consumer<Result> listener) { engine.addListener(listener); }
        public void removeListener(Consumer<Result> listener) { engine.removeListener(listener); }
    }

    /** All repositories and the coordinator are reopened on restart. */
    private static final class Runtime implements AutoCloseable {
        final Path root, learningDb, tournamentDir, tournamentDb, historyPath;
        final AtomicLong nanos;
        final PlayerProfileRepository profiles;
        final LearningAnalyticsService learning;
        final AchievementService awards;
        final EngineFactory factory;
        final TournamentService tournaments;
        final SavedGameRepository saves, roomSaves;
        final ReplayService replays, roomReplays;
        final CsvGameHistoryRepository history;
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final Queue<SessionEventCoordinator.Update> updates = new ConcurrentLinkedQueue<>();
        final SessionEventCoordinator coordinator;
        final RoomRegistry registry;
        final OnlineRoomService rooms;
        final List<LiveSession> attached = new ArrayList<>();
        final Map<Integer, Question> bank = new HashMap<>();

        Runtime(Path root, long initialNanos) {
            this.root = root;
            nanos = new AtomicLong(initialNanos);
            learningDb = root.resolve("learning.sqlite");
            tournamentDir = root.resolve("tournaments");
            tournamentDb = tournamentDir.resolve("tournaments.sqlite");
            historyPath = root.resolve("history.csv");
            profiles = new PlayerProfileRepository(root.resolve("profiles"), CLOCK);
            learning = new LearningAnalyticsService(learningDb);
            awards = new AchievementService(learningDb, CLOCK);
            var questions = new FileQuestionRepository();
            questions.loadAll().forEach(q -> bank.put(q.getId(), q));
            factory = new EngineFactory(questions, CLOCK, nanos::get, learning);
            tournaments = new TournamentService(tournamentDir, factory, awards);
            saves = new SavedGameRepository(root.resolve("checkpoints"));
            roomSaves = new SavedGameRepository(root.resolve("room-journals"));
            replays = new ReplayService(factory, saves);
            roomReplays = new ReplayService(factory, roomSaves);
            history = new CsvGameHistoryRepository(historyPath, ZoneOffset.UTC);
            coordinator = new SessionEventCoordinator(learning, awards, history, saves,
                    tournaments::confirmGameResult, io);
            coordinator.setStatusAction(updates::add);
            var random = new SecureRandom();
            var roomPersistence = new RoomPersistence(root.resolve("rooms"), roomSaves, factory);
            registry = new RoomRegistry(random, roomPersistence);
            rooms = new OnlineRoomService(registry, factory, new RoomAuthenticator(random, CLOCK),
                    coordinator, tournaments, roomPersistence, saves);
        }

        void attach(GameEngine engine) {
            var session = new LiveSession(engine);
            attached.add(session);
            coordinator.attach(session);
            coordinator.onAccepted(session, new Result(true, null, "", engine.snapshot(), List.of()));
        }

        void drain() throws Exception {
            io.submit(() -> {}).get(120, TimeUnit.SECONDS);
        }

        void checkpoint(GameSnapshot frame, boolean successful) throws Exception {
            drain();
            UUID id = frame.gameId();
            var journal = saves.load(id).orElseThrow();
            assertEquals(frame.version(), journal.entries().size());
            assertEquals(frame.abandoned() || frame.phase() == TurnPhase.GAME_FINISHED, journal.isFinished());
            if (successful) {
                assertEquals(frame.version(), journal.effectsConfirmedThrough());
                assertTrue(journal.pendingEffectEntries().isEmpty());
                assertTrue(updates.stream().anyMatch(u -> u.gameId().equals(id) && u.version() == frame.version()
                        && u.status() == SessionEventCoordinator.Status.SAVED),
                        "An exact durable save notification is required");
            } else {
                assertEquals(frame.version() - 1, journal.effectsConfirmedThrough());
                assertEquals(List.of(journal.entries().getLast()), journal.pendingEffectEntries());
                assertTrue(updates.stream().anyMatch(u -> u.gameId().equals(id) && u.version() == frame.version()
                        && u.status() == SessionEventCoordinator.Status.FAILED && u.failure() != null));
                assertTrue(updates.stream().noneMatch(u -> u.gameId().equals(id) && u.version() == frame.version()
                        && u.status() == SessionEventCoordinator.Status.SAVED));
            }
        }

        @Override public void close() throws Exception {
            rooms.close();
            attached.forEach(coordinator::detach);
            io.shutdown();
            if (!io.awaitTermination(120, TimeUnit.SECONDS)) {
                io.shutdownNow();
                fail("Tournament persistence queue did not stop");
            }
        }
    }

    private static List<Profile> entrants(Runtime runtime, int count) {
        List<Profile> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            // Duplicate names are legal: all advances and achievements must use
            // the UUID, not the display value or character color.
            var p = runtime.profiles.create(i < 2 ? "Alex; אלכס" : "Player " + (i + 1),
                    runtime.profiles.allowedAvatars().get(i % runtime.profiles.allowedAvatars().size()),
                    runtime.profiles.allowedTokenStyles().get(i % runtime.profiles.allowedTokenStyles().size()));
            var updated = new Profile(p.profileId(), p.name(), p.avatarId(), p.tokenStyle(),
                    List.of(i % 2 == 0 ? TopicId.REVIEWS : TopicId.LIFECYCLE_AGILE));
            runtime.profiles.update(updated);
            result.add(runtime.profiles.find(p.profileId()).orElseThrow());
        }
        return List.copyOf(result);
    }

    private record Position(int round, int slot) implements Comparable<Position> {
        public int compareTo(Position other) {
            int c = Integer.compare(round, other.round);
            return c == 0 ? Integer.compare(slot, other.slot) : c;
        }
    }

    /** Independent bracket oracle: seed slots have known participants, while
     * parent slots exist only after BOTH genuine child games (or byes) finish. */
    private static final class ExpectedBracket {
        final List<UUID> seeds;
        final int rounds;
        final SortedMap<Position, Node> nodes = new TreeMap<>();
        private static final class Node {
            final List<UUID> seats;
            UUID matchId, gameId, winner;
            String roomCode;
            Node(List<UUID> seats) {
                this.seats = List.copyOf(seats);
                if (seats.size() == 1) winner = seats.getFirst();
            }
            List<UUID> ranking() {
                if (winner == null) return List.of();
                return seats.size() == 1 ? seats : List.of(winner,
                        seats.stream().filter(id -> !id.equals(winner)).findFirst().orElseThrow());
            }
        }

        ExpectedBracket(List<Profile> entrants) {
            seeds = entrants.stream().map(Profile::profileId).toList();
            rounds = seeds.size() == 4 ? 2 : 3;
            int[][] pairs = rounds == 2 ? new int[][]{{1, 4}, {2, 3}}
                    : new int[][]{{1, 8}, {4, 5}, {2, 7}, {3, 6}};
            for (int i = 0; i < pairs.length; i++) {
                List<UUID> seats = new ArrayList<>();
                for (int seed : pairs[i]) if (seed <= seeds.size()) seats.add(seeds.get(seed - 1));
                nodes.put(new Position(1, i), new Node(seats));
            }
            advance();
        }

        Optional<Node> next() {
            return nodes.values().stream().filter(n -> n.winner == null).findFirst();
        }

        void reserveRoom(UUID match, String code) {
            var node = next().orElseThrow();
            assertEquals(node.matchId, match);
            assertNull(node.gameId);
            assertNull(node.roomCode);
            node.roomCode = code;
        }

        void bind(UUID match, UUID game, String room) {
            var node = next().orElseThrow();
            assertEquals(node.matchId, match);
            assertNull(node.gameId);
            assertEquals(node.roomCode, room);
            node.gameId = game;
        }

        void abandon(UUID match, UUID game) {
            var node = next().orElseThrow();
            assertEquals(node.matchId, match);
            assertEquals(node.gameId, game);
            node.gameId = null;
            node.roomCode = null;
        }

        void complete(Played played) {
            var node = next().orElseThrow();
            assertEquals(node.matchId, played.matchId());
            assertEquals(node.gameId, played.frame().gameId());
            assertEquals(new HashSet<>(node.seats), new HashSet<>(played.ranking()));
            assertEquals(2, played.ranking().size());
            node.winner = played.ranking().getFirst();
            assertEquals(played.ranking(), node.ranking());
            advance();
        }

        private void advance() {
            for (int round = 2; round <= rounds; round++) {
                for (int slot = 0; slot < (1 << (rounds - round)); slot++) {
                    var left = nodes.get(new Position(round - 1, slot * 2));
                    var right = nodes.get(new Position(round - 1, slot * 2 + 1));
                    if (left != null && right != null && left.winner != null && right.winner != null)
                        nodes.putIfAbsent(new Position(round, slot), new Node(List.of(left.winner, right.winner)));
                }
            }
        }

        List<UUID> ranking() {
            var last = nodes.get(new Position(rounds, 0));
            if (last == null || last.winner == null) return List.of();
            List<UUID> result = new ArrayList<>();
            result.add(last.winner);
            // A finalist outranks a semifinal loser, etc.; ties within an
            // elimination round retain original entrant seed order.
            for (int round = rounds; round > 0; round--) {
                final int eliminationRound = round;
                nodes.entrySet().stream().filter(e -> e.getKey().round() == eliminationRound)
                        .map(Map.Entry::getValue).filter(n -> n.seats.size() == 2)
                        .map(n -> n.ranking().getLast()).sorted(Comparator.comparingInt(seeds::indexOf))
                        .forEach(result::add);
            }
            return List.copyOf(result);
        }

        TournamentSnapshot verify(Runtime runtime, UUID tournamentId, List<Profile> entrants,
                                  Difficulty difficulty, GameMode mode, UUID host) throws Exception {
            var actual = runtime.tournaments.get(tournamentId);
            assertEquals(entrants, actual.entrants());
            assertEquals(difficulty, actual.difficulty());
            assertEquals(mode, actual.mode());
            assertEquals(host, actual.hostProfileId());
            assertEquals(nodes.size(), actual.matches().size(), "No premature/duplicate parent slots");
            int index = 0;
            var ids = new HashSet<UUID>();
            var gameIds = new HashSet<UUID>();
            for (Node expected : nodes.values()) {
                var match = actual.matches().get(index++);
                assertTrue(ids.add(match.matchId()));
                if (expected.matchId == null) expected.matchId = match.matchId();
                assertEquals(expected.matchId, match.matchId(), "Match IDs remain stable across restart/retries");
                assertEquals(expected.seats, match.profileIds());
                assertEquals(expected.gameId, match.gameId());
                assertEquals(expected.roomCode, match.roomCode());
                if (match.gameId() != null) assertTrue(gameIds.add(match.gameId()));
                assertEquals(expected.winner != null, match.finished());
                assertEquals(expected.ranking(), match.ranking());
                if (match.profileIds().size() == 1) {
                    assertNull(match.gameId(), "A bye must never create a game/history row");
                    assertNull(match.roomCode());
                }
            }
            assertEquals(ranking(), actual.finalRanking());
            assertEquals(ranking().isEmpty() ? TournamentStatus.IN_PROGRESS : TournamentStatus.FINISHED, actual.status());
            assertEquals(next().map(n -> n.matchId), runtime.tournaments.nextMatch(tournamentId).map(TournamentMatch::matchId));
            // Also independently verify durable slot identities and rounds,
            // not merely the service's presentation ordering.
            try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.tournamentDb);
                 var q = c.prepareStatement("SELECT round_no,slot_no,match_id FROM tournament_matches "
                         + "WHERE tournament_id=? ORDER BY round_no,slot_no")) {
                q.setString(1, tournamentId.toString());
                try (var rows = q.executeQuery()) {
                    var data = new TreeMap<Position, UUID>();
                    while (rows.next()) assertNull(data.put(new Position(rows.getInt(1), rows.getInt(2)),
                            UUID.fromString(rows.getString(3))));
                    var expected = nodes.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                            e -> e.getValue().matchId));
                    assertEquals(expected, data);
                }
            }
            return actual;
        }

        void verifyByes() {
            int expected = seeds.size() == 4 ? 0 : 8 - seeds.size();
            var byeIds = nodes.values().stream().filter(n -> n.seats.size() == 1)
                    .map(n -> n.seats.getFirst()).collect(Collectors.toSet());
            assertEquals(new HashSet<>(seeds.subList(0, expected)), byeIds);
        }
    }

    private record Played(UUID matchId, SessionSpec spec, GameSnapshot frame, GameResult history,
                          List<UUID> ranking, List<Result> results) {
        Played {
            results = List.copyOf(results);
            ranking = List.copyOf(ranking);
        }
    }

    private static PlayerColor actor(GameSnapshot state) {
        return state.pending() == null ? state.activePlayer() : state.pending().actor();
    }

    /** All decisions use the same legal input surface available to a player. */
    private static final class Choices {
        final Random random;
        final Map<Integer, Question> bank;
        int answers;
        Choices(long seed, Map<Integer, Question> bank) { random = new Random(seed); this.bank = bank; }

        Command choose(GameSnapshot state) {
            for (var type : List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                    CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                    CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
                if (!state.allowedCommands().contains(type)) continue;
                Integer value = switch (type) {
                    case ANSWER -> {
                        var q = bank.get(state.pending().question().id());
                        int correct = q.getCorrectOptionIndex();
                        yield answers++ % 3 == 0 ? (correct + 1) % 4 : correct;
                    }
                    case SELECT_TOKEN -> state.legalMoves().get(random.nextInt(state.legalMoves().size())).tokenId();
                    case SELECT_OPPONENT_TOKEN -> state.pending().eligibleTokenIds().getFirst();
                    default -> null;
                };
                return new Command(UUID.randomUUID(), state.version(), actor(state), type, value,
                        type == CommandType.SELECT_OPPONENT ? state.pending().opponents().getFirst() : null);
            }
            throw new AssertionError("No legal gameplay command at " + state.version());
        }
    }

    private static Result dispatch(GameEngine game, Command command) {
        var result = game.dispatch(command);
        assertTrue(result.accepted(), () -> command + " rejected: " + result.message());
        assertEquals(command.expectedVersion() + 1, result.snapshot().version());
        assertEquals(result.snapshot(), game.snapshot());
        assertSame(result, game.dispatch(command), "Identical retry must not replay a physical action");
        return result;
    }

    private static Result localStep(Runtime runtime, GameEngine game, Choices choices) {
        Command command = choices.choose(game.snapshot());
        runtime.nanos.addAndGet(SECOND);
        return dispatch(game, command);
    }

    private static Result control(GameEngine game, CommandType type) {
        return dispatch(game, new Command(UUID.randomUUID(), game.snapshot().version(), null, type, null, null));
    }

    private static List<UUID> rankedProfiles(GameSnapshot terminal, SessionSpec spec) {
        assertEquals(TurnPhase.GAME_FINISHED, terminal.phase());
        assertFalse(terminal.abandoned());
        assertEquals(2, terminal.ranking().size());
        assertEquals(4, terminal.players().stream().filter(p -> p.color() == terminal.ranking().getFirst())
                .findFirst().orElseThrow().finishedTokens(), "Winner must finish all four genuine tokens");
        assertTrue(terminal.allowedCommands().isEmpty());
        return terminal.ranking().stream().map(c -> spec.players().stream()
                .filter(p -> p.color() == c).findFirst().orElseThrow().profileId()).toList();
    }

    private static void verifySeats(SessionSpec spec, TournamentMatch match, Difficulty difficulty,
                                    GameMode mode, List<Profile> entrants) {
        assertEquals(difficulty, spec.difficulty());
        assertEquals(mode, spec.mode());
        assertEquals(new HashSet<>(match.profileIds()), spec.players().stream()
                .map(PlayerSpec::profileId).collect(Collectors.toSet()));
        assertEquals(2, spec.players().size());
        for (PlayerSpec player : spec.players()) {
            var p = entrants.stream().filter(e -> e.profileId().equals(player.profileId())).findFirst().orElseThrow();
            assertEquals(p.name(), player.name());
            assertEquals(p.avatarId(), player.avatarId());
            assertEquals(p.tokenStyle(), player.tokenStyle());
            assertEquals(p.preferredTopics(), player.preferredTopics());
            assertEquals(PlayerKind.HUMAN, player.kind());
            assertNull(player.botLevel());
        }
    }

    private enum Fault { NONE, CHAMPION_INSERT, CHAMPION_FLAG }

    private static void installFault(Runtime runtime, Fault fault) throws Exception {
        if (fault == Fault.CHAMPION_INSERT) execute(runtime.learningDb,
                "CREATE TRIGGER fail_champion BEFORE INSERT ON achievement_awards "
                        + "WHEN NEW.achievement_id='tournament_champion' "
                        + "BEGIN SELECT RAISE(ABORT,'champion award unavailable'); END");
        else if (fault == Fault.CHAMPION_FLAG) execute(runtime.tournamentDb,
                "CREATE TRIGGER fail_flag BEFORE UPDATE OF champion_awarded ON tournaments "
                        + "WHEN NEW.champion_awarded=1 "
                        + "BEGIN SELECT RAISE(ABORT,'champion acknowledgement unavailable'); END");
    }

    private static void dropFault(Runtime runtime, Fault fault) throws Exception {
        if (fault == Fault.CHAMPION_INSERT) execute(runtime.learningDb, "DROP TRIGGER fail_champion");
        else if (fault == Fault.CHAMPION_FLAG) execute(runtime.tournamentDb, "DROP TRIGGER fail_flag");
    }

    private static void execute(Path db, String command) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db); var s = c.createStatement()) { s.execute(command); }
    }

    private static int championFlag(Runtime runtime, UUID tournament) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.tournamentDb);
             var q = c.prepareStatement("SELECT champion_awarded FROM tournaments WHERE id=?")) {
            q.setString(1, tournament.toString());
            try (var rows = q.executeQuery()) {
                assertTrue(rows.next());
                int flag = rows.getInt(1);
                assertFalse(rows.next());
                return flag;
            }
        }
    }

    private static Set<UUID> championAwards(Runtime runtime, UUID tournament) throws Exception {
        var winners = new HashSet<UUID>();
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.learningDb);
             var q = c.prepareStatement("SELECT profile_id,source_id FROM achievement_awards WHERE achievement_id='tournament_champion'")) {
            try (var rows = q.executeQuery()) {
                while (rows.next()) {
                    assertEquals(tournament.toString(), rows.getString("source_id"));
                    assertTrue(winners.add(UUID.fromString(rows.getString("profile_id"))));
                }
            }
        }
        return winners;
    }

    private record Placement(UUID game, UUID player, int place) {}
    private record Attempt(UUID game, UUID profile, int question, TopicId topic, Difficulty difficulty,
                           boolean correct, Instant timestamp) {}
    private record AwardEvent(UUID game, UUID profile, String kind) {}

    private static void verifyEffects(Runtime runtime, List<Played> games, List<Profile> entrants) throws Exception {
        var expectedHistory = new HashMap<UUID, GameResult>();
        var expectedPlacements = new HashSet<Placement>();
        var expectedAttempts = new HashMap<UUID, Attempt>();
        var expectedAwardEvents = new HashMap<UUID, AwardEvent>();
        var actualWinners = new HashSet<UUID>();
        for (Played game : games) {
            UUID id = game.frame().gameId();
            assertNull(expectedHistory.put(id, game.history()));
            actualWinners.add(game.ranking().getFirst());
            for (int p = 0; p < 2; p++) expectedPlacements.add(new Placement(id, game.ranking().get(p), p + 1));
            for (Result result : game.results()) for (GameEvent event : result.events()) {
                if (event.kind() != EventKind.ANSWERED && event.kind() != EventKind.CAPTURE) continue;
                UUID profile = game.spec().players().stream().filter(p -> p.color() == event.actor())
                        .findFirst().orElseThrow().profileId();
                if (event.kind() == EventKind.ANSWERED) {
                    var q = runtime.bank.get(event.answer().questionId());
                    assertNull(expectedAttempts.put(event.eventId(), new Attempt(id, profile, q.getId(),
                            q.getTopic(), q.getDifficulty(), event.answer().correct(),
                            result.snapshot().startedAt().plusMillis(result.snapshot().elapsedMillis()))));
                }
                assertNull(expectedAwardEvents.put(event.eventId(), new AwardEvent(id, profile,
                        event.kind() == EventKind.CAPTURE ? "GAME_CAPTURE"
                                : event.answer().correct() ? "GAME_CORRECT" : "GAME_INCORRECT")));
            }
        }
        var storedHistory = runtime.history.loadAll();
        assertEquals(games.size(), storedHistory.size());
        assertEquals(expectedHistory, storedHistory.stream().collect(Collectors.toMap(GameResult::getGameId, r -> r)));
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + runtime.learningDb);
             var q = c.createStatement()) {
            var persistedPlacements = new HashSet<Placement>();
            try (var rows = q.executeQuery("SELECT game_id,profile_id,placement FROM achievement_game_finishes")) {
                while (rows.next()) assertTrue(persistedPlacements.add(new Placement(UUID.fromString(rows.getString(1)),
                        UUID.fromString(rows.getString(2)), rows.getInt(3))));
            }
            assertEquals(expectedPlacements, persistedPlacements, "Exactly two actual placements per completed game");
            var persistedAttempts = new HashMap<UUID, Attempt>();
            try (var rows = q.executeQuery("SELECT * FROM attempts")) {
                while (rows.next()) {
                    assertEquals(0, rows.getInt("practice"));
                    assertNull(persistedAttempts.put(UUID.fromString(rows.getString("attempt_id")),
                            new Attempt(UUID.fromString(rows.getString("game_id")), UUID.fromString(rows.getString("profile_id")),
                                    rows.getInt("question_id"), TopicId.valueOf(rows.getString("topic_id")),
                                    Difficulty.valueOf(rows.getString("difficulty")), rows.getInt("correct") == 1,
                                    Instant.parse(rows.getString("answered_at")))));
                }
            }
            assertEquals(expectedAttempts, persistedAttempts);
            var awardEvents = new HashMap<UUID, AwardEvent>();
            try (var rows = q.executeQuery("SELECT * FROM achievement_events")) {
                while (rows.next()) assertNull(awardEvents.put(UUID.fromString(rows.getString("event_id")),
                        new AwardEvent(UUID.fromString(rows.getString("session_id")),
                                UUID.fromString(rows.getString("profile_id")), rows.getString("kind"))));
            }
            assertEquals(expectedAwardEvents, awardEvents, "Retries cannot duplicate capture/answer effects");
        }
        for (Profile player : entrants) {
            var attempts = expectedAttempts.values().stream().filter(a -> a.profile().equals(player.profileId())).toList();
            var report = runtime.learning.report(player.profileId());
            assertEquals(attempts.size(), report.attempts());
            assertEquals(attempts.stream().filter(Attempt::correct).count(), report.correct());
            assertEquals(actualWinners.contains(player.profileId()), runtime.awards.list(player.profileId()).stream()
                    .anyMatch(a -> a.id().equals("first_win")));
        }
        assertEquals(games.size(), runtime.saves.list().stream().filter(SavedGameRepository.SaveInfo::finished).count());
    }

    /** Deliver the actual completed ranking repeatedly across service instances;
     * changed/reversed results are adversarial inputs and must be rejected. */
    private static void exactResultRetries(Runtime runtime, UUID tournamentId, Played game) throws Exception {
        var before = runtime.tournaments.get(tournamentId);
        var other = new TournamentService(runtime.tournamentDir, runtime.factory, runtime.awards);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var go = new CountDownLatch(1);
            var one = pool.submit(() -> { go.await(); runtime.tournaments.confirmGameResult(game.frame().gameId(), game.ranking()); return null; });
            var two = pool.submit(() -> { go.await(); other.confirmGameResult(game.frame().gameId(), game.ranking()); return null; });
            go.countDown();
            one.get(15, TimeUnit.SECONDS);
            two.get(15, TimeUnit.SECONDS);
        }
        assertEquals(before, other.get(tournamentId));
        assertThrows(IllegalArgumentException.class, () -> other.confirmGameResult(game.frame().gameId(), game.ranking().reversed()));
        assertThrows(IllegalArgumentException.class, () -> other.confirmGameResult(game.frame().gameId(),
                List.of(game.ranking().getFirst(), game.ranking().getFirst())));
        assertEquals(before, runtime.tournaments.get(tournamentId));
        runtime.coordinator.retryPending(game.frame().gameId());
        runtime.drain();
    }

    @ParameterizedTest(name = "real local tournament with {0} entrants")
    @ValueSource(ints = {4, 5, 6, 7})
    void completeLocalBracketsWithRestartAndChampionRecovery(int count) throws Exception {
        Difficulty difficulty = count == 5 ? Difficulty.HARD : count == 7 ? Difficulty.MEDIUM : Difficulty.EASY;
        Fault fault = count == 4 ? Fault.CHAMPION_INSERT : count == 5 ? Fault.CHAMPION_FLAG : Fault.NONE;
        Runtime runtime = new Runtime(root, 0);
        try {
            var entrants = entrants(runtime, count);
            var created = runtime.tournaments.create(entrants, difficulty);
            UUID tournament = created.tournamentId();
            var bracket = new ExpectedBracket(entrants);
            bracket.verifyByes();
            bracket.verify(runtime, tournament, entrants, difficulty, GameMode.LOCAL, null);
            assertTrue(championAwards(runtime, tournament).isEmpty());
            var played = new ArrayList<Played>();

            while (bracket.next().isPresent()) {
                var match = runtime.tournaments.nextMatch(tournament).orElseThrow();
                Runtime current = runtime;
                var matchSpec = current.tournaments.matchSpec(tournament, match.matchId(), GameMode.LOCAL);
                verifySeats(matchSpec, match, difficulty, GameMode.LOCAL, entrants);
                assertFalse(current.tournaments.authorizeMatch(tournament, match.matchId(), match.profileIds().getFirst()));
                assertThrows(IllegalArgumentException.class, () -> current.tournaments.matchSpec(tournament, match.matchId(), GameMode.ONLINE));
                var future = current.tournaments.get(tournament).matches().stream()
                        .filter(m -> !m.finished() && !m.matchId().equals(match.matchId())).findFirst();
                if (future.isPresent()) assertThrows(IllegalStateException.class,
                        () -> current.tournaments.matchSpec(tournament, future.get().matchId(), GameMode.LOCAL));
                if (!played.isEmpty()) assertThrows(IllegalArgumentException.class,
                        () -> current.tournaments.bindGame(tournament, match.matchId(), played.getLast().frame().gameId()));

                // First match uses the desktop convenience API. Other matches
                // use the trusted binding API with real seeded game engines.
                GameEngine game;
                if (played.isEmpty()) game = current.tournaments.createMatchEngine(tournament, match.matchId());
                else {
                    game = current.factory.create(matchSpec, 43L + played.size());
                    current.tournaments.bindGame(tournament, match.matchId(), game.snapshot().gameId());
                }
                assertEquals(matchSpec, game.spec());
                final GameEngine startedGame = game;
                UUID id = game.snapshot().gameId();
                bracket.bind(match.matchId(), id, null);
                current.tournaments.bindGame(tournament, match.matchId(), id);
                assertThrows(IllegalStateException.class, () -> current.tournaments.createMatchEngine(tournament, match.matchId()));
                assertThrows(IllegalStateException.class, () -> current.tournaments.bindGame(tournament, match.matchId(), UUID.randomUUID()));
                assertThrows(IllegalArgumentException.class, () -> current.tournaments.recordResult(tournament, match.matchId(), startedGame));
                for (var p : game.spec().players()) {
                    assertEquals(current.learning.stats(p.profileId()), game.journal().statsAtStart().get(p.profileId()));
                }
                bracket.verify(current, tournament, entrants, difficulty, GameMode.LOCAL, null);
                current.attach(game);
                var observed = new ArrayList<Result>();
                game.addListener(observed::add);
                var choices = new Choices(71L + played.size(), current.bank);

                if (played.isEmpty()) {
                    for (int i = 0; i < 16; i++) localStep(current, game, choices);
                    var paused = control(game, CommandType.PAUSE).snapshot();
                    current.checkpoint(paused, true);
                    var savedTournament = bracket.verify(current, tournament, entrants, difficulty, GameMode.LOCAL, null);
                    var savedJournal = current.saves.load(id).orElseThrow();
                    assertEquals(game.journal().entries(), savedJournal.entries());
                    current.tournaments.save(tournament);
                    runtime.close();
                    runtime = new Runtime(root, 7_200 * SECOND);
                    assertEquals(0, runtime.coordinator.recoverPending());
                    assertEquals(savedTournament, runtime.tournaments.get(tournament));
                    assertEquals(id, runtime.tournaments.nextMatch(tournament).orElseThrow().gameId());
                    game = runtime.replays.resume(id);
                    assertEquals(paused, game.snapshot());
                    assertEquals(savedJournal.entries(), game.journal().entries());
                    runtime.nanos.addAndGet(300 * SECOND);
                    assertEquals(paused.elapsedMillis(), game.snapshot().elapsedMillis());
                    runtime.attach(game);
                    runtime.checkpoint(game.snapshot(), true);
                    game.addListener(observed::add);
                    assertEquals(paused.elapsedMillis(), control(game, CommandType.RESUME).snapshot().elapsedMillis());
                    bracket.verify(runtime, tournament, entrants, difficulty, GameMode.LOCAL, null);
                }

                boolean finalMatch = played.size() == count - 2;
                if (finalMatch && fault != Fault.NONE) installFault(runtime, fault);
                for (int i = 0; i < MAX_COMMANDS && game.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
                    localStep(runtime, game, choices);
                    // Before actual finalization an intermediate token finish
                    // cannot create a ranked match or start its parent.
                    if (i % 100 == 0 && game.snapshot().phase() != TurnPhase.GAME_FINISHED) {
                        assertTrue(game.finalResult().isEmpty());
                        assertEquals(match.matchId(), runtime.tournaments.nextMatch(tournament).orElseThrow().matchId());
                    }
                }
                var terminal = game.snapshot();
                var ranking = rankedProfiles(terminal, game.spec());
                var result = game.finalResult().orElseThrow();
                assertEquals(id, result.getGameId());
                assertEquals(Duration.ofMillis(terminal.elapsedMillis()), result.getDuration());
                var completed = new Played(match.matchId(), game.spec(), terminal, result, ranking, observed);
                played.add(completed);
                boolean pendingChampion = finalMatch && fault != Fault.NONE;
                runtime.checkpoint(terminal, !pendingChampion);
                bracket.complete(completed);
                var state = bracket.verify(runtime, tournament, entrants, difficulty, GameMode.LOCAL, null);
                verifyEffects(runtime, played, entrants);

                if (!pendingChampion) {
                    exactResultRetries(runtime, tournament, completed);
                    assertEquals(state, runtime.tournaments.recordResult(tournament, match.matchId(), game));
                    verifyEffects(runtime, played, entrants);
                    if (!finalMatch) {
                        assertEquals(0, championFlag(runtime, tournament));
                        assertTrue(championAwards(runtime, tournament).isEmpty());
                    }
                } else {
                    UUID champion = state.finalRanking().getFirst();
                    assertEquals(TournamentStatus.FINISHED, state.status());
                    assertEquals(0, championFlag(runtime, tournament));
                    assertEquals(fault == Fault.CHAMPION_FLAG ? Set.of(champion) : Set.of(),
                            championAwards(runtime, tournament));
                    assertEquals(1, runtime.saves.listPendingEffects().size());
                    Runtime pendingRuntime = runtime;
                    assertThrows(IllegalStateException.class, () -> pendingRuntime.replays.resume(id));
                    var pendingJournal = runtime.saves.load(id).orElseThrow();
                    // Replaying the final is read-only, and cannot silently
                    // repair a pending champion award.
                    assertEquals(terminal, runtime.replays.frames(id).getLast());
                    assertEquals(0, championFlag(runtime, tournament));
                    runtime.close();
                    runtime = new Runtime(root, 9_000 * SECOND);
                    assertEquals(state, runtime.tournaments.get(tournament));
                    assertEquals(1, runtime.coordinator.recoverPending());
                    runtime.checkpoint(terminal, false);
                    assertEquals(fault == Fault.CHAMPION_FLAG ? Set.of(champion) : Set.of(), championAwards(runtime, tournament));
                    verifyEffects(runtime, played, entrants);
                    dropFault(runtime, fault);

                    // An independent reopener and the real recovery queue can
                    // both observe pending work. Award/flag publication and
                    // checkpoint acknowledgement must converge exactly once.
                    Runtime recovering = runtime;
                    var maintenance = new TournamentService(recovering.tournamentDir, recovering.factory, recovering.awards);
                    try (var pool = Executors.newSingleThreadExecutor()) {
                        var retry = pool.submit(maintenance::retryPendingChampionAwards);
                        recovering.coordinator.retryPending(id);
                        retry.get(15, TimeUnit.SECONDS);
                    }
                    recovering.checkpoint(terminal, true);
                    assertEquals(state, recovering.tournaments.get(tournament));
                    assertEquals(pendingJournal.entries(), recovering.saves.load(id).orElseThrow().entries());
                    assertEquals(1, championFlag(recovering, tournament));
                    assertEquals(Set.of(champion), championAwards(recovering, tournament));
                    exactResultRetries(recovering, tournament, completed);
                    verifyEffects(recovering, played, entrants);
                }
            }

            var finalState = bracket.verify(runtime, tournament, entrants, difficulty, GameMode.LOCAL, null);
            assertEquals(count - 1, played.size(), "Only real two-player games consume an elimination");
            assertEquals(count, finalState.finalRanking().size());
            assertEquals(new HashSet<>(entrants.stream().map(Profile::profileId).toList()), new HashSet<>(finalState.finalRanking()));
            assertEquals(1, championFlag(runtime, tournament));
            assertEquals(Set.of(finalState.finalRanking().getFirst()), championAwards(runtime, tournament));
            assertTrue(runtime.saves.listPendingEffects().isEmpty());
            assertEquals(0, runtime.coordinator.recoverPending());
            runtime.tournaments.save(tournament);
            runtime.close();
            runtime = new Runtime(root, 12_000 * SECOND);
            assertEquals(finalState, runtime.tournaments.get(tournament));
            assertTrue(runtime.tournaments.nextMatch(tournament).isEmpty());
            assertEquals(0, runtime.coordinator.recoverPending());
            bracket.verify(runtime, tournament, entrants, difficulty, GameMode.LOCAL, null);
            assertEquals(1, championFlag(runtime, tournament));
            assertEquals(Set.of(finalState.finalRanking().getFirst()), championAwards(runtime, tournament));
            verifyEffects(runtime, played, entrants);
        } finally {
            runtime.close();
        }
    }


    private record MatchRoom(String code, UUID owner, Map<PlayerColor, OnlineRoomService.JoinReceipt> seats, boolean reportsSaveStatus) {
        MatchRoom { seats = Map.copyOf(seats); }
        String token(PlayerColor color) { return seats.get(color).token(); }
        OnlineRoomService.JoinReceipt ownerSeat() {
            return seats.values().stream().filter(s -> s.profileId().equals(owner)).findFirst().orElseThrow();
        }
        OnlineRoomService.JoinReceipt otherSeat() {
            return seats.values().stream().filter(s -> !s.profileId().equals(owner)).findFirst().orElseThrow();
        }
    }

    private static MatchRoom openRoom(Runtime runtime, UUID tournament, UUID host, TournamentMatch match,
                                      SessionSpec spec, Profile outsider, ExpectedBracket bracket,
                                      List<Profile> entrants) throws Exception {
        assertThrows(SecurityException.class, () -> runtime.rooms.createMatchRoom(tournament, match.matchId(), outsider.profileId()));
        var creation = runtime.rooms.createMatchRoom(tournament, match.matchId(), host);
        bracket.reserveRoom(match.matchId(), creation.code());
        bracket.verify(runtime, tournament, entrants, spec.difficulty(), GameMode.ONLINE, host);
        boolean playingHost = match.profileIds().contains(host);
        Map<PlayerColor, OnlineRoomService.JoinReceipt> receipts = new EnumMap<>(PlayerColor.class);
        if (playingHost) {
            assertNotNull(creation.token());
            assertEquals(host, creation.profileId());
            receipts.put(creation.color(), creation);
        } else {
            assertNull(creation.token(), "Organizing another match does not confer a playing credential");
            assertNull(creation.color());
            assertTrue(creation.room().connected().isEmpty());
        }
        var foreign = new PlayerSpec(outsider.profileId(), outsider.name(), PlayerColor.RED,
                PlayerKind.HUMAN, null, outsider.preferredTopics(), outsider.avatarId(), outsider.tokenStyle());
        assertThrows(SecurityException.class, () -> runtime.rooms.join(creation.code(), foreign));
        if (!playingHost) {
            var nonPlayingHost = entrants.stream().filter(p -> p.profileId().equals(host)).findFirst().orElseThrow();
            assertThrows(SecurityException.class, () -> runtime.rooms.join(creation.code(),
                    new PlayerSpec(host, nonPlayingHost.name(), PlayerColor.BLUE, PlayerKind.HUMAN, null,
                            nonPlayingHost.preferredTopics(), nonPlayingHost.avatarId(), nonPlayingHost.tokenStyle())));
        }
        for (PlayerSpec p : spec.players()) {
            if (playingHost && p.profileId().equals(host)) continue;
            var joined = runtime.rooms.join(creation.code(), p);
            assertEquals(p.profileId(), joined.profileId());
            assertEquals(p.color(), joined.color());
            assertNull(receipts.put(joined.color(), joined));
        }
        assertEquals(2, receipts.size());
        UUID owner = playingHost ? host : spec.players().getFirst().profileId();
        var room = new MatchRoom(creation.code(), owner, receipts, false);
        assertEquals(owner, runtime.rooms.get(room.code(), room.ownerSeat().token()).players().stream()
                .filter(p -> p.color() == runtime.rooms.get(room.code(), room.ownerSeat().token()).owner())
                .findFirst().orElseThrow().profileId());
        assertThrows(IllegalStateException.class, () -> runtime.rooms.start(room.code(), room.ownerSeat().token()));
        assertThrows(IllegalStateException.class, () -> runtime.rooms.updateLobby(room.code(), room.ownerSeat().token(),
                new OnlineRoomService.LobbySpec(Difficulty.HARD, 3, List.of())));
        for (var receipt : receipts.values()) runtime.rooms.setReady(room.code(), receipt.token(), true);
        // The non-owner, even though fully authorized to play their own seat,
        // may not start a room or change tournament match configuration.
        assertThrows(SecurityException.class, () -> runtime.rooms.start(room.code(), room.otherSeat().token()));
        var started = runtime.rooms.start(room.code(), room.ownerSeat().token());
        assertTrue(started.started());
        assertEquals(0, started.game().version());
        assertEquals(2, started.connected().size());
        assertEquals(spec.difficulty(), started.game().difficulty());
        // Initial public DTO transport is exercised; the full post-roll
        // transport contract is covered by the separate web integration tests.
        var codec = new OnlineJsonCodec();
        assertEquals(started, codec.decode(codec.encode(started), OnlineRoomService.RoomSnapshot.class));
        bracket.bind(match.matchId(), started.game().gameId(), creation.code());
        bracket.verify(runtime, tournament, entrants, spec.difficulty(), GameMode.ONLINE, host);
        var startedRoom = new MatchRoom(room.code(), room.owner(), room.seats(), started.game().saveStatus() != null);
        assertSaveStatus(startedRoom, started.game(), SaveState.PENDING);
        return startedRoom;
    }

    private static void assertGameplay(GameSnapshot expected, GameSnapshot actual) {
        assertEquals(expected.withSaveStatus(null), actual.withSaveStatus(null));
    }

    private static void assertSaveStatus(MatchRoom room, GameSnapshot actual, SaveState state) {
        if (room.reportsSaveStatus())
            assertEquals(new SaveStatusDto(actual.gameId(), actual.version(), state), actual.saveStatus());
        else
            assertNull(actual.saveStatus());
    }

    private static void assertSaved(MatchRoom room, GameSnapshot expected, GameSnapshot actual) {
        assertGameplay(expected, actual);
        assertSaveStatus(room, actual, SaveState.SUCCESS);
    }

    private static OnlineRoomService.RoomSnapshot room(Runtime runtime, MatchRoom room) {
        return runtime.registry.find(room.code()).orElseThrow().snapshotFor(room.owner());
    }

    private static Result onlineStep(Runtime runtime, MatchRoom room, Choices choices) {
        var before = room(runtime, room).game();
        var command = choices.choose(before);
        var codec = new OnlineJsonCodec();
        var wireCommand = codec.decode(codec.encode(command), Command.class);
        assertEquals(command, wireCommand);
        runtime.nanos.addAndGet(SECOND);
        var response = runtime.rooms.dispatch(room.code(), room.token(command.actor()), wireCommand);
        assertTrue(response.accepted(), () -> command + ": " + response.message());
        assertEquals(before.version() + 1, response.snapshot().version());
        assertEquals(response.snapshot(), room(runtime, room).game());
        // Room service, like the local engine, must not publish a duplicate
        // accepted result into the room or coordinator.
        long roomVersion = room(runtime, room).roomVersion();
        assertEquals(response, runtime.rooms.dispatch(room.code(), room.token(command.actor()), wireCommand));
        assertEquals(roomVersion, room(runtime, room).roomVersion());
        assertEquals(response.snapshot(), room(runtime, room).game());
        return response;
    }

    @Test
    void eightPlayerOnlineTournamentRunsEveryRealRoomMatchWithAuthorizationAndRestart() throws Exception {
        Runtime runtime = new Runtime(root, 0);
        try {
            var profiles = entrants(runtime, 9);
            var outsider = profiles.getLast();
            UUID host = profiles.get(1).profileId();
            var registering = runtime.tournaments.createOnline(host, Difficulty.EASY);
            UUID tournament = registering.tournamentId();
            assertEquals(TournamentStatus.CREATED, registering.status());
            assertTrue(registering.entrants().isEmpty());
            assertTrue(registering.matches().isEmpty());
            Runtime initial = runtime;
            assertThrows(SecurityException.class, () -> initial.tournaments.inviteCode(tournament, outsider.profileId()));
            assertThrows(SecurityException.class, () -> initial.tournaments.start(tournament, outsider.profileId()));
            String invite = initial.tournaments.inviteCode(tournament, host);
            assertThrows(SecurityException.class, () -> initial.tournaments.join(tournament, "wrong-invitation", profiles.getFirst()));
            assertThrows(IllegalStateException.class, () -> initial.tournaments.start(tournament, host));
            // Register four others before the host: the host must personally
            // hold a registered profile even when the bracket has enough players.
            var registration = List.of(profiles.get(0), profiles.get(2), profiles.get(3), profiles.get(4),
                    profiles.get(1), profiles.get(5), profiles.get(6), profiles.get(7));
            for (int i = 0; i < 4; i++) initial.tournaments.join(tournament, invite, registration.get(i));
            assertThrows(IllegalStateException.class, () -> initial.tournaments.start(tournament, host));
            assertEquals(initial.tournaments.join(tournament, invite, registration.getFirst()),
                    initial.tournaments.join(tournament, invite, registration.getFirst()));
            var original = registration.getFirst();
            assertThrows(IllegalArgumentException.class, () -> initial.tournaments.join(tournament, invite,
                    new Profile(original.profileId(), "Changed identity details", original.avatarId(),
                            original.tokenStyle(), original.preferredTopics())));
            for (int i = 4; i < registration.size(); i++) initial.tournaments.join(tournament, invite, registration.get(i));
            assertThrows(IllegalStateException.class, () -> initial.tournaments.join(tournament, invite, outsider));
            var started = initial.tournaments.start(tournament, host);
            assertEquals(registration, started.entrants());
            assertThrows(IllegalStateException.class, () -> initial.tournaments.join(tournament, invite, original));
            assertThrows(IllegalStateException.class, () -> initial.tournaments.start(tournament, host));
            var bracket = new ExpectedBracket(registration);
            bracket.verifyByes();
            bracket.verify(runtime, tournament, registration, Difficulty.EASY, GameMode.ONLINE, host);
            var played = new ArrayList<Played>();
            var roomIds = new HashSet<String>();
            var matchRooms = new ArrayList<MatchRoom>();

            while (bracket.next().isPresent()) {
                var match = runtime.tournaments.nextMatch(tournament).orElseThrow();
                Runtime current = runtime;
                var matchSpec = current.tournaments.matchSpec(tournament, match.matchId(), GameMode.ONLINE);
                verifySeats(matchSpec, match, Difficulty.EASY, GameMode.ONLINE, registration);
                for (Profile p : profiles) assertEquals(match.profileIds().contains(p.profileId()),
                        current.tournaments.authorizeMatch(tournament, match.matchId(), p.profileId()));
                assertThrows(IllegalArgumentException.class, () -> current.tournaments.matchSpec(tournament, match.matchId(), GameMode.LOCAL));
                assertThrows(IllegalArgumentException.class, () -> current.tournaments.createMatchEngine(tournament, match.matchId()));
                if (!played.isEmpty()) {
                    UUID past = played.getLast().matchId();
                    assertFalse(current.tournaments.authorizeMatch(tournament, past, played.getLast().ranking().getFirst()));
                    assertThrows(IllegalStateException.class, () -> current.rooms.createMatchRoom(tournament, past, host));
                }
                MatchRoom matchRoom = openRoom(current, tournament, host, match, matchSpec, outsider, bracket, registration);
                assertTrue(roomIds.add(matchRoom.code()), "Every actual match has its own room");
                matchRooms.add(matchRoom);
                var gameStart = room(current, matchRoom).game();
                UUID gameId = gameStart.gameId();
                var session = new SessionSpec(GameMode.ONLINE, Difficulty.EASY, room(current, matchRoom).players());
                verifySeats(session, match, Difficulty.EASY, GameMode.ONLINE, registration);
                var observed = new ArrayList<Result>();
                var frames = new ArrayList<GameSnapshot>();
                frames.add(gameStart);
                var choices = new Choices(91L + played.size(), current.bank);

                // A valid member cannot submit the other member's roll, and
                // the host cannot use a system command to bypass gameplay.
                var action = choices.choose(gameStart);
                PlayerColor otherColor = session.players().stream().map(PlayerSpec::color)
                        .filter(c -> c != action.actor()).findFirst().orElseThrow();
                var denied = current.rooms.dispatch(matchRoom.code(), matchRoom.token(otherColor), action);
                assertFalse(denied.accepted());
                assertEquals("UNAUTHORIZED", denied.errorCode());
                var admin = current.rooms.dispatch(matchRoom.code(), matchRoom.ownerSeat().token(),
                        new Command(UUID.randomUUID(), gameStart.version(), matchRoom.ownerSeat().color(),
                                CommandType.ABANDON, null, null));
                assertFalse(admin.accepted());
                assertEquals("UNAUTHORIZED", admin.errorCode());
                assertEquals(gameStart, room(current, matchRoom).game());

                if (played.isEmpty()) {
                    // The first match explicitly has a non-playing host.
                    assertFalse(match.profileIds().contains(host));
                    for (int i = 0; i < 16; i++) {
                        var result = onlineStep(current, matchRoom, choices);
                        observed.add(result);
                        frames.add(result.snapshot());
                    }
                    var one = current.rooms.votePause(matchRoom.code(), matchRoom.ownerSeat().token(), true);
                    assertFalse(one.game().paused());
                    var both = current.rooms.votePause(matchRoom.code(), matchRoom.otherSeat().token(), true);
                    var paused = room(current, matchRoom).game();
                    assertGameplay(paused, both.game());
                    assertSaveStatus(matchRoom, both.game(), SaveState.PENDING);
                    assertTrue(paused.paused());
                    frames.add(paused);
                    current.checkpoint(paused, true);
                    assertSaved(matchRoom, paused, current.rooms.save(matchRoom.code(), matchRoom.ownerSeat().token()).game());
                    var savedBracket = bracket.verify(current, tournament, registration, Difficulty.EASY, GameMode.ONLINE, host);
                    var checkpoint = current.saves.load(gameId).orElseThrow();
                    assertEquals(checkpoint.entries(), current.roomSaves.load(gameId).orElseThrow().entries());
                    runtime.close();
                    runtime = new Runtime(root, 7_200 * SECOND);
                    runtime.rooms.restoreSavedRooms();
                    runtime.drain();
                    assertEquals(savedBracket, runtime.tournaments.get(tournament));
                    var archived = room(runtime, matchRoom);
                    assertEquals(paused, archived.game());
                    assertTrue(archived.connected().isEmpty());
                    assertEquals(2, archived.pauseVotes().size());
                    Runtime restarted = runtime;
                    assertThrows(SecurityException.class, () -> restarted.rooms.reconnect(matchRoom.code(), "invalid-token"));
                    assertTrue(restarted.rooms.reconnect(matchRoom.code(), matchRoom.ownerSeat().token()).game().paused());
                    assertTrue(restarted.rooms.reconnect(matchRoom.code(), matchRoom.otherSeat().token()).game().paused());
                    assertTrue(restarted.rooms.votePause(matchRoom.code(), matchRoom.ownerSeat().token(), false).game().paused());
                    runtime.nanos.addAndGet(300 * SECOND);
                    var resumedResponse = restarted.rooms.votePause(matchRoom.code(), matchRoom.otherSeat().token(), false).game();
                    var resumed = room(restarted, matchRoom).game();
                    assertGameplay(resumed, resumedResponse);
                    assertSaveStatus(matchRoom, resumedResponse, SaveState.PENDING);
                    assertFalse(resumed.paused());
                    assertEquals(paused.version() + 1, resumed.version());
                    assertEquals(paused.elapsedMillis(), resumed.elapsedMillis());
                    frames.add(resumed);
                    restarted.checkpoint(resumed, true);
                    var continued = restarted.saves.load(gameId).orElseThrow();
                    assertEquals(checkpoint.entries(), continued.entries().subList(0, checkpoint.entries().size()));
                    assertEquals(gameId, restarted.tournaments.nextMatch(tournament).orElseThrow().gameId());
                    bracket.verify(restarted, tournament, registration, Difficulty.EASY, GameMode.ONLINE, host);
                }

                for (int i = 0; i < MAX_COMMANDS && room(runtime, matchRoom).game().phase() != TurnPhase.GAME_FINISHED; i++) {
                    var result = onlineStep(runtime, matchRoom, choices);
                    observed.add(result);
                    frames.add(result.snapshot());
                }
                GameSnapshot terminal = room(runtime, matchRoom).game();
                var ranking = rankedProfiles(terminal, session);
                var result = new GameResult(terminal.gameId(), terminal.difficulty(), terminal.startedAt(),
                        terminal.ranking().stream().map(c -> terminal.players().stream()
                                .filter(p -> p.color() == c).findFirst().orElseThrow().name()).toList(),
                        Duration.ofMillis(terminal.elapsedMillis()));
                var completed = new Played(match.matchId(), session, terminal, result, ranking, observed);
                played.add(completed);
                runtime.checkpoint(terminal, true);
                bracket.complete(completed);
                var state = bracket.verify(runtime, tournament, registration, Difficulty.EASY, GameMode.ONLINE, host);
                assertSaved(matchRoom, terminal, runtime.rooms.save(matchRoom.code(), matchRoom.ownerSeat().token()).game());
                assertEquals(terminal.version(), runtime.roomSaves.load(gameId).orElseThrow().entries().size());
                assertEquals(runtime.saves.load(gameId).orElseThrow().entries(), runtime.roomSaves.load(gameId).orElseThrow().entries());
                assertEquals(terminal.version() + 1, frames.size());
                var finalPage = runtime.rooms.replay(matchRoom.code(), matchRoom.otherSeat().token(),
                        (int) terminal.version(), runtime.roomReplays);
                assertEquals(List.of(terminal), finalPage.frames());
                assertEquals(frames.size(), finalPage.frameCount());
                var middle = frames.size() / 2;
                assertEquals(List.of(frames.get(middle)), runtime.rooms.replay(matchRoom.code(), matchRoom.ownerSeat().token(),
                        middle, runtime.roomReplays).frames());
                Runtime confirmed = runtime;
                assertThrows(SecurityException.class, () -> confirmed.rooms.replay(matchRoom.code(),
                        "not-a-valid-credential", 0, confirmed.roomReplays));
                assertThrows(IllegalArgumentException.class, () -> confirmed.rooms.replay(matchRoom.code(),
                        matchRoom.ownerSeat().token(), (int) terminal.version() + 1, confirmed.roomReplays));
                exactResultRetries(runtime, tournament, completed);
                assertEquals(state, runtime.tournaments.get(tournament));
                verifyEffects(runtime, played, registration);
                if (played.size() < 7) assertTrue(championAwards(runtime, tournament).isEmpty());
            }
            assertEquals(7, played.size());
            assertEquals(7, roomIds.size());
            assertEquals(7, runtime.roomSaves.list().size());
            assertEquals(7, runtime.roomSaves.list().stream().filter(SavedGameRepository.SaveInfo::finished).count());
            var finalState = bracket.verify(runtime, tournament, registration, Difficulty.EASY, GameMode.ONLINE, host);
            assertEquals(8, finalState.finalRanking().size());
            assertEquals(1, championFlag(runtime, tournament));
            assertEquals(Set.of(finalState.finalRanking().getFirst()), championAwards(runtime, tournament));
            assertTrue(runtime.saves.listPendingEffects().isEmpty());
            runtime.close();
            runtime = new Runtime(root, 12_000 * SECOND);
            runtime.rooms.restoreSavedRooms();
            runtime.drain();
            assertEquals(0, runtime.coordinator.recoverPending());
            assertEquals(finalState, runtime.tournaments.get(tournament));
            assertTrue(runtime.tournaments.nextMatch(tournament).isEmpty());
            var finalRoom = matchRooms.getLast();
            var finalGame = played.getLast().frame();
            assertEquals(List.of(finalGame), runtime.rooms.replay(finalRoom.code(), finalRoom.ownerSeat().token(),
                    (int) finalGame.version(), runtime.roomReplays).frames());
            assertEquals(1, championFlag(runtime, tournament));
            assertEquals(Set.of(finalState.finalRanking().getFirst()), championAwards(runtime, tournament));
            verifyEffects(runtime, played, registration);
        } finally {
            runtime.close();
        }
    }

    @Test
    void abandonedRealMatchCanBeRetiredAndReplacedWithoutAdvancingOrAwarding() throws Exception {
        try (var runtime = new Runtime(root, 0)) {
            var entrants = entrants(runtime, 4);
            UUID tournament = runtime.tournaments.create(entrants, Difficulty.EASY).tournamentId();
            var bracket = new ExpectedBracket(entrants);
            bracket.verify(runtime, tournament, entrants, Difficulty.EASY, GameMode.LOCAL, null);
            var match = runtime.tournaments.nextMatch(tournament).orElseThrow();
            var game = runtime.tournaments.createMatchEngine(tournament, match.matchId());
            UUID retired = game.snapshot().gameId();
            bracket.bind(match.matchId(), retired, null);
            runtime.attach(game);
            localStep(runtime, game, new Choices(7, runtime.bank));
            var abandoned = control(game, CommandType.ABANDON).snapshot();
            assertTrue(abandoned.abandoned());
            assertTrue(game.finalResult().isEmpty());
            runtime.checkpoint(abandoned, true);
            assertThrows(IllegalArgumentException.class, () -> runtime.tournaments.recordResult(tournament, match.matchId(), game));
            assertThrows(IllegalStateException.class, () -> runtime.replays.resume(retired));
            assertEquals(abandoned, runtime.replays.frames(retired).getLast());
            bracket.verify(runtime, tournament, entrants, Difficulty.EASY, GameMode.LOCAL, null);
            assertTrue(runtime.history.loadAll().isEmpty());
            assertEquals(Set.of(), championAwards(runtime, tournament));
            runtime.tournaments.unbindGame(tournament, match.matchId(), retired);
            bracket.abandon(match.matchId(), retired);
            bracket.verify(runtime, tournament, entrants, Difficulty.EASY, GameMode.LOCAL, null);
            assertThrows(IllegalArgumentException.class, () -> runtime.tournaments.bindGame(tournament, match.matchId(), retired));
            // A delayed report for the retired game cannot modify the bracket.
            runtime.tournaments.confirmGameResult(retired, match.profileIds());
            bracket.verify(runtime, tournament, entrants, Difficulty.EASY, GameMode.LOCAL, null);
            var replacement = runtime.tournaments.createMatchEngine(tournament, match.matchId());
            assertNotEquals(retired, replacement.snapshot().gameId());
            bracket.bind(match.matchId(), replacement.snapshot().gameId(), null);
            bracket.verify(runtime, tournament, entrants, Difficulty.EASY, GameMode.LOCAL, null);
            assertEquals(0, championFlag(runtime, tournament));
            assertTrue(runtime.history.loadAll().isEmpty());
            for (var entrant : entrants) assertTrue(runtime.awards.list(entrant.profileId()).isEmpty());
        }
    }
}
