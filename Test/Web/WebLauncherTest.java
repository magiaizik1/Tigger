package Web;
import Model.*;
import Model.ExtraContracts.Profile;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.net.*;
import static org.junit.jupiter.api.Assertions.*;

class WebLauncherTest {
    @TempDir Path directory;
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
