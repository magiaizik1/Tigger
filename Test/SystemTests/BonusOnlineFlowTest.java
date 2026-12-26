package SystemTests;

import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import Web.*;
import Web.OnlineRoomService.JoinReceipt;
import Web.OnlineRoomService.RoomSnapshot;
import Web.WebProfileSessionService.ProfileReceipt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Real loopback HTTP, independent clients and temporary durable storage. */
class BonusOnlineFlowTest {
    @TempDir Path directory;
    private final OnlineJsonCodec codec = new OnlineJsonCodec();
    private final HttpClient first = HttpClient.newHttpClient();
    private final HttpClient second = HttpClient.newHttpClient();
    private final AtomicLong nanos = new AtomicLong();

    private final class Server implements AutoCloseable {
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final OnlineRoomService rooms;
        final OnlineServer server;
        final URI uri;
        final List<SessionEventCoordinator.Update> existingUpdates = new CopyOnWriteArrayList<>();

        Server() {
            Clock clock = Clock.systemUTC();
            var database = directory.resolve("learning.sqlite");
            var analytics = new LearningAnalyticsService(database);
            var achievements = new AchievementService(database, clock);
            QuestionRepository bank = new QuestionRepository() {
                @Override public List<Question> loadAll() { return List.of(); }
                @Override public void saveAll(List<Question> questions) { throw new UnsupportedOperationException(); }
            };
            var factory = new EngineFactory(bank, clock, nanos::get, analytics);
            var tournaments = new TournamentService(directory.resolve("tournaments"), factory, achievements);
            var replay = new SavedGameRepository(directory.resolve("room-journals"));
            var checkpoints = new SavedGameRepository(directory.resolve("checkpoints"));
            var persistence = new RoomPersistence(directory.resolve("rooms"), replay, factory);
            var random = new SecureRandom();
            var auth = new RoomAuthenticator(random, clock);
            var registry = new RoomRegistry(random, persistence);
            var coordinator = new SessionEventCoordinator(analytics, achievements,
                    new CsvGameHistoryRepository(directory.resolve("Game.csv"), ZoneOffset.UTC),
                    checkpoints, tournaments::confirmGameResult, io);
            coordinator.setStatusAction(existingUpdates::add);
            rooms = new OnlineRoomService(registry, factory, auth, coordinator, tournaments, persistence, checkpoints);
            rooms.restoreSavedRooms();
            var stream = new RoomEventStream(rooms);
            rooms.setEventStream(stream);
            var sessions = new WebProfileSessionService(new PlayerProfileRepository(directory.resolve("profiles"), clock),
                    auth, directory.resolve("sessions.tsv"));
            var corpus = CourseCorpus.loadBundled();
            server = new OnlineServer(rooms, stream, codec, sessions, corpus.catalog(),
                    new TutorService(new OfflineTutorProvider(corpus)), analytics, achievements,
                    tournaments, bank, factory, new ReplayService(factory, replay));
            uri = server.start(new InetSocketAddress("127.0.0.1", 0));
        }

        @Override public void close() {
            try { server.stop(); }
            finally {
                io.shutdown();
                try {
                    if (!io.awaitTermination(30, TimeUnit.SECONDS)) io.shutdownNow();
                } catch (InterruptedException failure) {
                    io.shutdownNow();
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private record Pair(JoinReceipt red, JoinReceipt blue) {
        String path() { return "/api/rooms/" + red.code(); }
    }

    private HttpResponse<String> request(Server server, HttpClient client, String path, String token, Object body)
            throws Exception {
        var builder = HttpRequest.newBuilder(server.uri.resolve(path)).timeout(Duration.ofSeconds(10));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body == null) builder.GET();
        else builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(codec.encode(body)));
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private <T> T ok(Server server, HttpClient client, String path, String token, Object body, Class<T> type)
            throws Exception {
        var response = request(server, client, path, token, body);
        assertEquals(200, response.statusCode(), response.body());
        return codec.decode(response.body(), type);
    }

    private ProfileReceipt profile(Server server, HttpClient client, String name) throws Exception {
        return ok(server, client, "/api/profile/register", null,
                new OnlineServer.RegisterProfile(name, "default", "default"), ProfileReceipt.class);
    }

    private static PlayerSpec player(ProfileReceipt profile, PlayerColor color) {
        var p = profile.profile();
        return new PlayerSpec(p.profileId(), p.name(), color, PlayerKind.HUMAN,
                null, p.preferredTopics(), p.avatarId(), p.tokenStyle());
    }

    private Pair open(Server server, ProfileReceipt red, ProfileReceipt blue) throws Exception {
        var seat = ok(server, first, "/api/rooms", red.token(),
                new OnlineServer.CreateRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()),
                        player(red, PlayerColor.RED)), JoinReceipt.class);
        String path = "/api/rooms/" + seat.code();
        var other = ok(server, second, path + "/join", blue.token(),
                new OnlineServer.JoinRoom(player(blue, PlayerColor.BLUE)), JoinReceipt.class);
        ok(server, first, path + "/ready", seat.token(), new OnlineServer.Ready(true), RoomSnapshot.class);
        ok(server, second, path + "/ready", other.token(), new OnlineServer.Ready(true), RoomSnapshot.class);
        ok(server, first, path + "/start", seat.token(), new OnlineServer.Empty(), RoomSnapshot.class);
        return new Pair(seat, other);
    }

    @Test void twoRoomsStayIsolatedAcrossCommandsPauseSaveAndRestart() throws Exception {
        Pair a, b;
        GameSnapshot saved, completed;
        try (var server = new Server()) {
            var red = profile(server, first, "Red");
            var blue = profile(server, second, "Blue");
            a = open(server, red, blue);
            b = open(server, red, blue);
            assertNotEquals(a.red().code(), b.red().code());
            assertEquals(403, request(server, first, a.path(), b.red().token(), null).statusCode());
            assertEquals(403, request(server, first, a.path(), red.token(), null).statusCode());
            var originalB = ok(server, second, b.path(), b.blue().token(), null, RoomSnapshot.class).game();
            var before = ok(server, first, a.path(), a.red().token(), null, RoomSnapshot.class).game();
            String actorToken = before.activePlayer() == PlayerColor.RED ? a.red().token() : a.blue().token();
            String wrongToken = before.activePlayer() == PlayerColor.RED ? a.blue().token() : a.red().token();
            var roll = new Command(UUID.randomUUID(), before.version(), before.activePlayer(), CommandType.ROLL, null, null);
            assertEquals(403, request(server, second, a.path() + "/commands", wrongToken, roll).statusCode());
            nanos.set(TimeUnit.SECONDS.toNanos(3));
            var accepted = ok(server, first, a.path() + "/commands", actorToken, roll, Result.class);
            assertTrue(accepted.accepted());
            assertNotNull(accepted.snapshot().lastRoll());
            assertEquals(before.activePlayer(), accepted.snapshot().lastRoll().actor());
            assertEquals(accepted.snapshot().version(), accepted.snapshot().lastRoll().version());
            assertEquals(CommandType.ROLL, accepted.snapshot().lastRoll().commandType());
            assertEquals(before.version() + 1, accepted.snapshot().version());
            assertEquals(accepted, ok(server, first, a.path() + "/commands", actorToken, roll, Result.class));
            var stale = new Command(UUID.randomUUID(), before.version(), before.activePlayer(), CommandType.ROLL, null, null);
            assertEquals(409, request(server, first, a.path() + "/commands", actorToken, stale).statusCode());
            assertEquals(originalB.version(), ok(server, second, b.path(), b.blue().token(), null, RoomSnapshot.class).game().version());

            ok(server, first, a.path() + "/pause", a.red().token(), new OnlineServer.Pause(true), RoomSnapshot.class);
            var paused = ok(server, second, a.path() + "/pause", a.blue().token(), new OnlineServer.Pause(true), RoomSnapshot.class);
            assertTrue(paused.game().paused());
            assertEquals(accepted.snapshot().lastRoll(), paused.game().lastRoll());
            assertEquals(SaveState.PENDING, paused.game().saveStatus().state());
            nanos.addAndGet(TimeUnit.SECONDS.toNanos(15));
            assertEquals(paused.game().elapsedMillis(), ok(server, first, a.path(), a.red().token(), null, RoomSnapshot.class).game().elapsedMillis());
            ok(server, first, a.path() + "/pause", a.red().token(), new OnlineServer.Pause(false), RoomSnapshot.class);
            var resumed = ok(server, second, a.path() + "/pause", a.blue().token(), new OnlineServer.Pause(false), RoomSnapshot.class);
            assertFalse(resumed.game().paused());
            assertEquals(204, request(server, second, a.path() + "/leave", a.blue().token(), new OnlineServer.Empty()).statusCode());
            assertTrue(ok(server, first, a.path(), a.red().token(), null, RoomSnapshot.class).game().paused());
            var connected = ok(server, second, a.path() + "/reconnect", a.blue().token(), new OnlineServer.Empty(), RoomSnapshot.class);
            assertFalse(connected.game().paused());
            ok(server, first, a.path() + "/pause", a.red().token(), new OnlineServer.Pause(true), RoomSnapshot.class);
            ok(server, second, a.path() + "/pause", a.blue().token(), new OnlineServer.Pause(true), RoomSnapshot.class);
            saved = ok(server, first, a.path() + "/save", a.red().token(), new OnlineServer.Empty(), RoomSnapshot.class).game();
            assertTrue(saved.paused());
            assertTrue(saved.saveStatus().confirmedFor(saved.gameId(), saved.version()));
            server.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            assertTrue(server.existingUpdates.stream().anyMatch(update -> update.gameId().equals(saved.gameId())
                    && update.version() == saved.version() && update.status() == SessionEventCoordinator.Status.SAVED),
                    "The pre-existing save observer must remain registered.");
            assertEquals(409, request(server, first, a.path() + "/replay", a.red().token(), null).statusCode());
            ok(server, first, b.path() + "/save", b.red().token(), new OnlineServer.Empty(), RoomSnapshot.class);
        }
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        try (var server = new Server()) {
            var restored = ok(server, first, a.path() + "/reconnect", a.red().token(), new OnlineServer.Empty(), RoomSnapshot.class);
            assertEquals(saved, restored.game());
            assertEquals(Set.of(PlayerColor.RED), restored.connected());
            assertEquals(403, request(server, second, a.path() + "/reconnect", b.blue().token(), new OnlineServer.Empty()).statusCode());
            ok(server, second, a.path() + "/reconnect", a.blue().token(), new OnlineServer.Empty(), RoomSnapshot.class);
            ok(server, first, a.path() + "/pause", a.red().token(), new OnlineServer.Pause(false), RoomSnapshot.class);
            var resumed = ok(server, second, a.path() + "/pause", a.blue().token(), new OnlineServer.Pause(false), RoomSnapshot.class);
            assertFalse(resumed.game().paused());
            assertEquals(saved.elapsedMillis(), resumed.game().elapsedMillis());
            assertEquals(saved.version() + 1, resumed.game().version());
            assertEquals(SaveState.PENDING, resumed.game().saveStatus().state());
            assertEquals(resumed.game().version(), resumed.game().saveStatus().version());
            var otherBefore = ok(server, first, b.path(), b.red().token(), null, RoomSnapshot.class).game();
            assertNotEquals(saved.gameId(), otherBefore.gameId());
            assertEquals(409, request(server, first, a.path() + "/replay", a.red().token(), null).statusCode());

            // Drive the real authorized room service to the end (the HTTP paths
            // above already test serialization and command authorization).
            // Fail only the terminal history effect, rather than injecting a result.
            Path history = directory.resolve("Game.csv");
            Files.createDirectory(history);
            completed = finish(server, a, resumed.game());
            server.io.submit(() -> {}).get(60, TimeUnit.SECONDS);
            assertEquals(409, request(server, first, a.path() + "/save", a.red().token(), new OnlineServer.Empty()).statusCode());
            server.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            assertEquals(409, request(server, first, a.path() + "/replay", a.red().token(), null).statusCode());
            assertEquals(403, request(server, second, a.path() + "/replay", b.blue().token(), null).statusCode());
            var failed = ok(server, first, a.path(), a.red().token(), null, RoomSnapshot.class);
            assertEquals(new SaveStatusDto(completed.gameId(), completed.version(), SaveState.ERROR),
                    failed.game().saveStatus());
            Files.delete(history);
            var retry = request(server, first, a.path() + "/save", a.red().token(), new OnlineServer.Empty());
            assertTrue(retry.statusCode() == 200 || retry.statusCode() == 409, retry.body());
            server.io.submit(() -> {}).get(60, TimeUnit.SECONDS);
            assertEquals(200, request(server, first, a.path() + "/save", a.red().token(), new OnlineServer.Empty()).statusCode());
            var confirmed = ok(server, second, a.path(), a.blue().token(), null, RoomSnapshot.class);
            assertTrue(confirmed.game().saveStatus().confirmedFor(completed.gameId(), completed.version()));
            assertTrue(confirmed.roomVersion() > failed.roomVersion());
            var page = ok(server, second, a.path() + "/replay?index=" + completed.version(), a.blue().token(),
                    null, OnlineRoomService.ReplayPage.class);
            assertEquals(completed, page.frames().getFirst());
            assertEquals(otherBefore.version(), ok(server, first, b.path(), b.red().token(), null, RoomSnapshot.class).game().version());
            assertEquals(1, new CsvGameHistoryRepository(history, ZoneOffset.UTC).loadAll().size());
        }
        try (var server = new Server()) {
            server.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            var finalPage = ok(server, first, a.path() + "/replay?index=" + completed.version(), a.red().token(),
                    null, OnlineRoomService.ReplayPage.class);
            assertEquals(completed, finalPage.frames().getFirst());
            var restored = ok(server, first, a.path(), a.red().token(), null, RoomSnapshot.class);
            assertTrue(restored.game().saveStatus().confirmedFor(completed.gameId(), completed.version()));
            assertEquals(403, request(server, second, a.path() + "/replay", b.blue().token(), null).statusCode());
            assertEquals(1, new CsvGameHistoryRepository(directory.resolve("Game.csv"), ZoneOffset.UTC).loadAll().size());
            assertEquals(completed.version(), new SavedGameRepository(directory.resolve("checkpoints"))
                    .load(completed.gameId()).orElseThrow().effectsConfirmedThrough());
        }
    }

    private GameSnapshot finish(Server server, Pair pair, GameSnapshot state) {
        Random choices = new Random(71);
        // All moves are selected from the authoritative legal commands.
        for (int i = 0; i < 10000 && state.phase() != TurnPhase.GAME_FINISHED; i++) {
            var actor = state.pending() == null ? state.activePlayer() : state.pending().actor();
            var type = List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                    CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                    CommandType.SPECIAL_ROLL, CommandType.ROLL).stream()
                    .filter(state.allowedCommands()::contains).findFirst().orElseThrow();
            Integer value = switch (type) {
                case ANSWER -> 0;
                case SELECT_TOKEN -> state.legalMoves().get(choices.nextInt(state.legalMoves().size())).tokenId();
                case SELECT_OPPONENT_TOKEN -> state.pending().eligibleTokenIds().getFirst();
                default -> null;
            };
            PlayerColor target = type == CommandType.SELECT_OPPONENT ? state.pending().opponents().getFirst() : null;
            String token = actor == PlayerColor.RED ? pair.red().token() : pair.blue().token();
            var result = server.rooms.dispatch(pair.red().code(), token,
                    new Command(UUID.randomUUID(), state.version(), actor, type, value, target));
            assertTrue(result.accepted(), result.message());
            state = result.snapshot();
        }
        assertEquals(TurnPhase.GAME_FINISHED,state.phase(), "Real game must complete");
        return state;
    }
}
