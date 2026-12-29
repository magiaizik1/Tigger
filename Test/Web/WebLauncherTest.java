package Web;
import Model.*;
import Model.ExtraContracts.Profile;
import Model.BonusContracts.*;
import java.time.*;
import java.nio.file.Files;
import java.net.http.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.net.*;
import static org.junit.jupiter.api.Assertions.*;

class WebLauncherTest {
    @TempDir Path directory;
    @Test void resolvesPackagedSharedOnlineUrlWithoutOverrides() throws Exception {
        // Use a fresh JVM so neither an environment override nor a system
        // property supplied to the test runner can mask a missing default.
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        var classpath = new StringJoiner(java.io.File.pathSeparator);
        classpath.add(Path.of(WebLauncherTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        classpath.add(Path.of(WebLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        var resource = WebLauncher.class.getResource("/Web/online.properties");
        assertNotNull(resource, "The default online configuration must be packaged");
        if ("file".equals(resource.getProtocol())) {
            classpath.add(Path.of(resource.toURI()).getParent().getParent().toString());
        }
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "-cp", classpath.toString(), DefaultOnlineUrlProbe.class.getName());
        for (String name : List.of("TIGGER_ONLINE_URL", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")) {
            builder.environment().remove(name);
        }
        var child = builder.redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(15, TimeUnit.SECONDS), "Default URL resolution timed out");
            String output = new String(child.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
            assertEquals(0, child.exitValue(), output);
            assertEquals("https://tigger-production.up.railway.app/", output);
        } finally {
            child.destroyForcibly();
        }
    }

    public static final class DefaultOnlineUrlProbe {
        public static void main(String[] args) {
            System.out.println(WebLauncher.sharedOnlineUri());
        }
    }

    @Test void launcherStartsAndStopsInjectedServerOnEphemeralPort() throws Exception {
        try(OnlineServerTest.Fixture fixture=new OnlineServerTest.Fixture(directory);
            WebLauncher launcher=new WebLauncher(fixture.server)){
            URI uri=launcher.start(new InetSocketAddress("127.0.0.1",0));
            assertTrue(uri.getPort()>0);
            assertEquals(uri,fixture.server.baseUri());
            assertTrue(fixture.server.isRunning());
            launcher.stop();
            assertFalse(fixture.server.isRunning());
            launcher.stop();
            assertThrows(IllegalStateException.class, () -> launcher.start(new InetSocketAddress("127.0.0.1", 0)));
        }
    }
    @Test void tournamentCallbackResolvesDurableBindingAndIgnoresOrdinaryGames() {
        Clock clock = Clock.systemUTC();
        var learning = new LearningAnalyticsService(directory.resolve("learning.sqlite"));
        var achievements = new AchievementService(directory.resolve("learning.sqlite"), clock);
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.of(); }
            @Override public void saveAll(List<Question> values) { throw new UnsupportedOperationException(); }
        };
        EngineFactory factory = new EngineFactory(questions, clock, System::nanoTime, learning);
        Path storage = directory.resolve("tournaments");
        TournamentService tournaments = new TournamentService(storage, factory, achievements);
        List<Profile> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new Profile(UUID.randomUUID(), "Player " + i, "default", "default", List.of()));
        }
        var bracket = tournaments.create(players, Difficulty.EASY);
        UUID tournamentId = bracket.tournamentId();
        var match = tournaments.nextMatch(tournamentId).orElseThrow();
        UUID gameId = UUID.randomUUID();
        tournaments.bindGame(tournamentId, match.matchId(), gameId);

        // Reopen before the callback: the binding must not depend on an
        // in-memory room or the original TournamentService instance.
        TournamentService reopened = new TournamentService(storage, factory, achievements);
        var callback = WebLauncher.tournamentResults(reopened);
        var before = reopened.get(tournamentId);
        callback.finished(UUID.randomUUID(), match.profileIds());
        assertEquals(before, reopened.get(tournamentId));
        callback.finished(gameId, match.profileIds());
        var completed = reopened.get(tournamentId);
        assertTrue(completed.matches().stream()
                .anyMatch(m -> m.matchId().equals(match.matchId()) && m.finished()
                        && m.ranking().equals(match.profileIds())));
        callback.finished(gameId, match.profileIds());
        assertEquals(completed, reopened.get(tournamentId));
    }

    @Test void onlineTournamentCallbackRejectsIncompleteChampionAwardAndRetriesExactlyOnce() throws Exception {
        Clock clock = Clock.systemUTC();
        Path database = directory.resolve("learning.sqlite");
        var learning = new LearningAnalyticsService(database);
        var achievements = new AchievementService(database, clock);
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.of(); }
            @Override public void saveAll(List<Question> values) { throw new UnsupportedOperationException(); }
        };
        var factory = new EngineFactory(questions, clock, System::nanoTime, learning);
        var tournaments = new TournamentService(directory.resolve("tournaments"), factory, achievements);
        var players = new ArrayList<Profile>();
        for (int i = 0; i < 4; i++) {
            players.add(new Profile(UUID.randomUUID(), "Player " + i, "default", "default", List.of()));
        }
        UUID host = players.getFirst().profileId();
        UUID id = tournaments.createOnline(host, Difficulty.EASY).tournamentId();
        String invitation = tournaments.inviteCode(id, host);
        for (var player : players) tournaments.join(id, invitation, player);
        tournaments.start(id, host);
        var callback = WebLauncher.tournamentResults(tournaments);
        for (int i = 0; i < 2; i++) {
            var match = tournaments.nextMatch(id).orElseThrow();
            UUID game = UUID.randomUUID();
            tournaments.bindOnlineRoom(id, match.matchId(), "semifinal-" + i);
            tournaments.bindGame(id, match.matchId(), game);
            callback.finished(game, match.profileIds());
        }
        var last = tournaments.nextMatch(id).orElseThrow();
        UUID game = UUID.randomUUID();
        tournaments.bindOnlineRoom(id, last.matchId(), "final");
        tournaments.bindGame(id, last.matchId(), game);
        try (var conn = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = conn.createStatement()) {
            statement.executeUpdate("""
                    CREATE TRIGGER block_champion BEFORE INSERT ON achievement_awards
                    WHEN NEW.achievement_id='tournament_champion'
                    BEGIN SELECT RAISE(ABORT, 'injected online award failure'); END
                    """);
            assertThrows(StorageException.class, () -> callback.finished(game, last.profileIds()));
            var completed = tournaments.get(id);
            assertEquals(Model.ExtraContracts.TournamentStatus.FINISHED, completed.status());
            UUID champion = completed.finalRanking().getFirst();
            assertFalse(achievements.list(champion).stream().anyMatch(a -> a.id().equals("tournament_champion")));
            assertThrows(StorageException.class, () -> callback.finished(game, last.profileIds()));
            assertEquals(completed, tournaments.get(id));
            statement.executeUpdate("DROP TRIGGER block_champion");
            callback.finished(game, last.profileIds());
            callback.finished(game, last.profileIds());
            assertEquals(completed, tournaments.get(id));
            assertEquals(1, achievements.list(champion).stream().filter(a -> a.id().equals("tournament_champion")).count());
        }
    }

    @Test void restartImportsCommittedFinalManifestBeforeRecoveringAnOlderCheckpoint() throws Exception {
        UUID gameId;
        String code, bearer;
        long version;
        Path historyPath = directory.resolve("Game.csv");
        var checkpoints = new SavedGameRepository(directory.resolve("checkpoints"));
        // Commit a terminal manifest without attaching a live coordinator.
        // This simulates a process interruption at the publication boundary.
        try (var fixture = new OnlineServerTest.Fixture(directory)) {
            var owner = new PlayerSpec(UUID.randomUUID(), "Owner", PlayerColor.RED, PlayerKind.HUMAN,
                    null, List.of(), "default", "default");
            var guest = new PlayerSpec(UUID.randomUUID(), "Guest", PlayerColor.BLUE, PlayerKind.HUMAN,
                    null, List.of(), "default", "default");
            var host = fixture.rooms.createRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()), owner);
            var other = fixture.rooms.join(host.code(), guest);
            code = host.code();
            bearer = host.token();
            fixture.rooms.setReady(code, bearer, true);
            fixture.rooms.setReady(code, other.token(), true);
            var room = fixture.registry.find(code).orElseThrow();
            GameEngine engine = fixture.factory.create(room.sessionSpecForStart(owner.profileId()), 71L);
            room.start(owner.profileId(), engine, Instant.now());
            RoomPersistenceTest.finishGame(engine);
            gameId = engine.snapshot().gameId();
            version = engine.snapshot().version();
            checkpoints.save(engine.journal().copyThrough(Math.toIntExact(version - 1)));
            new RoomPersistence(directory.resolve("rooms"),
                    new SavedGameRepository(directory.resolve("room-journals")), fixture.factory).save(room);
            assertEquals(version - 1, checkpoints.load(gameId).orElseThrow().entries().size());
        }
        // Startup must recover the complete final journal, not its old prefix.
        Files.createDirectory(historyPath);
        try (var fixture = new OnlineServerTest.Fixture(directory);
             var launcher = new WebLauncher(fixture.server)) {
            var releaseRecovery = new CountDownLatch(1);
            fixture.io.submit(() -> {
                try { releaseRecovery.await(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            });
            URI uri;
            try {
                fixture.rooms.restoreSavedRooms();
                uri = launcher.start(new InetSocketAddress("127.0.0.1", 0));
                var pending = fixture.rooms.get(code, bearer);
                assertEquals(new SaveStatusDto(gameId, version, SaveState.PENDING), pending.game().saveStatus());
                assertEquals(409, roomRequest(uri, code, "replay", "GET", bearer).statusCode());
            } finally {
                releaseRecovery.countDown();
            }
            fixture.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            assertEquals(version, checkpoints.load(gameId).orElseThrow().entries().size());
            assertTrue(checkpoints.load(gameId).orElseThrow().hasPendingEffects());
            var failed = fixture.rooms.get(code, bearer);
            assertEquals(new SaveStatusDto(gameId, version, SaveState.ERROR), failed.game().saveStatus());
            assertEquals(409, roomRequest(uri, code, "replay", "GET", bearer).statusCode());
            Files.delete(historyPath);
            var retry = roomRequest(uri, code, "save", "POST", bearer);
            assertTrue(retry.statusCode() == 200 || retry.statusCode() == 409, retry.body());
            fixture.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            assertEquals(200, roomRequest(uri, code, "save", "POST", bearer).statusCode());
            assertEquals(version, checkpoints.load(gameId).orElseThrow().effectsConfirmedThrough());
            var event = roomRequest(uri, code, "events?rv=" + failed.roomVersion() + "&gv=" + version, "GET", bearer);
            assertEquals(200, event.statusCode(), event.body());
            var confirmed = new OnlineJsonCodec().decode(event.body(), OnlineRoomService.RoomSnapshot.class);
            assertEquals(version, confirmed.game().version());
            assertTrue(confirmed.roomVersion() > failed.roomVersion());
            assertTrue(confirmed.game().saveStatus().confirmedFor(gameId, version));
            assertEquals(200, roomRequest(uri, code, "replay", "GET", bearer).statusCode());
        }
        try (var fixture = new OnlineServerTest.Fixture(directory);
             var launcher = new WebLauncher(fixture.server)) {
            fixture.rooms.restoreSavedRooms();
            URI uri = launcher.start(new InetSocketAddress("127.0.0.1", 0));
            fixture.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            assertEquals(200, roomRequest(uri, code, "replay", "GET", bearer).statusCode());
            assertEquals(1, new CsvGameHistoryRepository(historyPath, ZoneOffset.UTC).loadAll().size());
            assertEquals(version, checkpoints.load(gameId).orElseThrow().effectsConfirmedThrough());
            assertEquals(version, fixture.registry.find(code).orElseThrow().engine().snapshot().version());
            assertTrue(fixture.rooms.get(code, bearer).game().saveStatus().confirmedFor(gameId, version));
        }
    }

    private static HttpResponse<String> roomRequest(URI uri, String code, String action,
                                                     String method, String token) throws Exception {
        var builder = HttpRequest.newBuilder(uri.resolve("/api/rooms/" + code + "/" + action))
                .header("Authorization", "Bearer " + token);
        if (method.equals("POST")) builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
        else builder.GET();
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void invalidPortIsRejected(){
        assertThrows(IllegalArgumentException.class,()->new WebLauncher(-1));
        assertThrows(IllegalArgumentException.class,()->new WebLauncher(65536));
    }
    @Test void rejectsPublicAndWildcardBindAddresses() {
        try(WebLauncher launcher=new WebLauncher(0)){
            assertThrows(IllegalArgumentException.class,()->launcher.start(new InetSocketAddress("0.0.0.0",0)));
            assertThrows(IllegalArgumentException.class,()->launcher.start(new InetSocketAddress("8.8.8.8",0)));
        }
    }
    @Test void occupiedPortDoesNotLeaveInjectedServerRunning() throws Exception {
        try(ServerSocket occupied=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            OnlineServerTest.Fixture fixture=new OnlineServerTest.Fixture(directory);
            WebLauncher launcher=new WebLauncher(fixture.server)){
            assertThrows(IllegalStateException.class,()->launcher.start(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(),occupied.getLocalPort())));
            assertFalse(fixture.server.isRunning());
            launcher.stop();
        }
    }
}
