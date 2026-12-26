package Model;

import Model.BonusContracts.*;
import Model.ExtraContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class TournamentServiceTest {
    @TempDir Path directory;
    private static final Clock CLOCK = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

    private record Fixture(TournamentService service, EngineFactory factory, AchievementService achievements, Path storage) {}

    private Fixture fixture() {
        Path learning = directory.resolve("learning.sqlite");
        var analytics = new LearningAnalyticsService(learning);
        var achievements = new AchievementService(learning, CLOCK);
        List<Question> bank = new ArrayList<>();
        int id = 1;
        for (Difficulty level : Difficulty.values()) {
            for (int i = 0; i < 15; i++) {
                bank.add(new Question(id, "Question " + id, List.of("A", "B", "C", "D"), 0, level));
                id++;
            }
        }
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.copyOf(bank); }
            @Override public void saveAll(List<Question> values) { throw new AssertionError("Tournament must not change bank"); }
        };
        var factory = new EngineFactory(questions, CLOCK, () -> 0L, analytics);
        Path storage = directory.resolve("tournaments");
        return new Fixture(new TournamentService(storage, factory, achievements), factory, achievements, storage);
    }

    private static List<Profile> entrants(int count) {
        List<Profile> profiles = new ArrayList<>();
        for (int i = 0; i < count; i++)
            profiles.add(new Profile(UUID.randomUUID(), "Player " + (i + 1), "avatar-1", "classic",
                    List.of(TopicId.REVIEWS)));
        return List.copyOf(profiles);
    }

    private static List<UUID> ids(List<Profile> profiles) {
        return profiles.stream().map(Profile::profileId).toList();
    }

    private static TournamentSnapshot finishNext(TournamentService service, UUID id) {
        TournamentMatch m = service.nextMatch(id).orElseThrow();
        UUID game = UUID.randomUUID();
        service.bindGame(id, m.matchId(), game);
        // The fixture stands in for the trusted coordinator's final engine result.
        return service.recordResult(id, m.matchId(), game, m.profileIds());
    }

    @Test void fivePlayerBracketSurvivesRestartAndDuplicateDeliveryAfterEveryRound() {
        Fixture f = fixture();
        var players = entrants(5);
        var state = f.service.create(players, Difficulty.MEDIUM);
        UUID id = state.tournamentId();
        var service = f.service;
        var seeds = ids(players);
        // Five entrants: seeds 1, 2 and 3 receive byes. Reverse every
        // two-player result: 5 defeats 4 and 1; 3 defeats 2 and then 5.
        var expectedMatches = List.of(
                List.of(seeds.get(3), seeds.get(4)),
                List.of(seeds.get(0), seeds.get(4)),
                List.of(seeds.get(1), seeds.get(2)),
                List.of(seeds.get(4), seeds.get(2)));
        for (int played = 0; played < 4; played++) {
            var match = service.nextMatch(id).orElseThrow();
            assertEquals(expectedMatches.get(played), match.profileIds());
            UUID game = UUID.randomUUID();
            service.bindGame(id, match.matchId(), game);
            var ranking = match.profileIds().reversed();
            state = service.recordResult(id, match.matchId(), game, ranking);
            service = new TournamentService(f.storage, f.factory, f.achievements);
            assertEquals(state, service.get(id));
            assertEquals(state, service.recordResult(id, match.matchId(), game, ranking));
            assertEquals(played + 1, service.get(id).matches().stream()
                    .filter(m -> m.finished() && m.gameId() != null).count());
            if (played < 3) {
                assertEquals(TournamentStatus.IN_PROGRESS, state.status());
                for (UUID profileId : seeds) {
                    assertTrue(f.achievements.list(profileId).stream()
                            .noneMatch(a -> a.id().equals("tournament_champion")),
                            "No champion award before the final");
                }
            }
        }
        assertTrue(service.nextMatch(id).isEmpty());
        assertEquals(TournamentStatus.FINISHED, state.status());
        // Champion (3), finalist (5), semifinal losers in seed order (1, 2),
        // and the first-round loser (4).
        UUID champion = seeds.get(2);
        assertEquals(List.of(champion, seeds.get(4), seeds.get(0), seeds.get(1), seeds.get(3)),
                state.finalRanking());
        assertEquals(3, state.matches().stream().filter(m -> m.gameId() == null).count());
        for (UUID profileId : seeds) {
            assertEquals(profileId.equals(champion) ? 1L : 0L,
                    f.achievements.list(profileId).stream()
                            .filter(a -> a.id().equals("tournament_champion")).count(),
                    "Champion award must belong only to the expected winner: " + profileId);
        }
    }

    @Test void allEntrantCountsProduceExactlyNMinusOneGamesAndFullRanking() {
        Fixture f = fixture();
        for (int count = 4; count <= 8; count++) {
            List<Profile> profiles = entrants(count);
            TournamentSnapshot state = f.service.create(profiles, Difficulty.EASY);
            UUID id = state.tournamentId();
            assertEquals(TournamentStatus.IN_PROGRESS, state.status());
            int expectedByes = count == 4 ? 0 : 8 - count;
            List<TournamentMatch> byes = state.matches().stream()
                    .filter(m -> m.profileIds().size() == 1).toList();
            assertEquals(expectedByes, byes.size());
            Set<UUID> byeIds = new HashSet<>();
            for (TournamentMatch bye : byes) {
                assertTrue(bye.finished());
                assertNull(bye.gameId());
                assertEquals(bye.profileIds(), bye.ranking());
                byeIds.add(bye.profileIds().getFirst());
            }
            assertEquals(new HashSet<>(ids(profiles).subList(0, expectedByes)), byeIds);
            int played = 0;
            while (f.service.nextMatch(id).isPresent()) {
                state = finishNext(f.service, id);
                assertTrue(++played <= count - 1);
            }
            assertEquals(count - 1, played);
            assertEquals(TournamentStatus.FINISHED, state.status());
            assertEquals(ids(profiles), state.finalRanking());
            assertTrue(state.matches().stream().allMatch(TournamentMatch::finished));
            assertTrue(f.service.nextMatch(id).isEmpty());
            assertTrue(f.achievements.list(profiles.getFirst().profileId()).stream()
                    .anyMatch(a -> a.id().equals("tournament_champion")));
            for (Profile loser : profiles.subList(1, count))
                assertTrue(f.achievements.list(loser.profileId()).stream()
                        .noneMatch(a -> a.id().equals("tournament_champion")));
        }
    }

    @Test void invalidEntrantCountsAndDuplicateProfileIdsAreRejected() {
        var service = fixture().service;
        assertThrows(IllegalArgumentException.class, () -> service.create(entrants(3), Difficulty.EASY));
        assertThrows(IllegalArgumentException.class, () -> service.create(entrants(9), Difficulty.EASY));
        List<Profile> profiles = new ArrayList<>(entrants(4));
        Profile original = profiles.getFirst();
        profiles.set(3, new Profile(original.profileId(), "Other name", "avatar-1", "classic", List.of()));
        assertThrows(IllegalArgumentException.class, () -> service.create(profiles, Difficulty.EASY));
        assertTrue(service.list().isEmpty());
    }

    @Test void resultValidationAndIdempotentRetriesCannotAdvanceTwice() {
        var service = fixture().service;
        TournamentSnapshot state = service.create(entrants(4), Difficulty.MEDIUM);
        UUID id = state.tournamentId();
        TournamentMatch m = service.nextMatch(id).orElseThrow();
        UUID game = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                () -> service.recordResult(id, m.matchId(), game, m.profileIds()));
        service.bindGame(id, m.matchId(), game);
        assertThrows(IllegalArgumentException.class,
                () -> service.recordResult(id, m.matchId(), UUID.randomUUID(), m.profileIds()));
        assertThrows(IllegalArgumentException.class, () -> service.recordResult(id, m.matchId(), game,
                List.of(m.profileIds().getFirst(), UUID.randomUUID())));
        assertThrows(IllegalArgumentException.class, () -> service.recordResult(id, m.matchId(), game,
                List.of(m.profileIds().getFirst(), m.profileIds().getFirst())));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordResult(id, m.matchId(), game, List.of(m.profileIds().getFirst())));
        var after = service.recordResult(id, m.matchId(), game, m.profileIds().reversed());
        assertEquals(after, service.recordResult(id, m.matchId(), game, m.profileIds().reversed()));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordResult(id, m.matchId(), game, m.profileIds()));
        assertNotEquals(m.matchId(), service.nextMatch(id).orElseThrow().matchId());
    }

    @Test void onlyNextMatchCanBeBoundAndOneGameCannotBeReused() {
        var service = fixture().service;
        TournamentSnapshot state = service.create(entrants(8), Difficulty.EASY);
        UUID id = state.tournamentId();
        TournamentMatch current = service.nextMatch(id).orElseThrow();
        TournamentMatch later = state.matches().get(1);
        UUID game = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> service.bindGame(id, later.matchId(), game));
        service.bindGame(id, current.matchId(), game);
        service.bindGame(id, current.matchId(), game); // exact retry
        assertThrows(IllegalStateException.class, () -> service.bindGame(id, current.matchId(), UUID.randomUUID()));
        service.recordResult(id, current.matchId(), game, current.profileIds());
        assertThrows(IllegalArgumentException.class, () -> service.bindGame(id, later.matchId(), game));
    }

    @Test void laterEliminationRoundsRankHigherAndSeedBreaksTies() {
        var service = fixture().service;
        var profiles = entrants(4);
        UUID id = service.create(profiles, Difficulty.EASY).tournamentId();
        var m1 = service.nextMatch(id).orElseThrow();
        UUID g1 = UUID.randomUUID();
        service.bindGame(id, m1.matchId(), g1);
        service.recordResult(id, m1.matchId(), g1, m1.profileIds().reversed()); // seed 4 beats seed 1
        finishNext(service, id); // seed 2 beats seed 3
        var finalState = finishNext(service, id); // seed 4 beats seed 2
        assertEquals(List.of(profiles.get(3).profileId(), profiles.get(1).profileId(),
                profiles.get(0).profileId(), profiles.get(2).profileId()), finalState.finalRanking());
    }

    @Test void savedTournamentRetainsBracketMatchIdsAndGameBindingAcrossInstances() {
        Fixture f = fixture();
        UUID id = f.service.create(entrants(5), Difficulty.HARD).tournamentId();
        finishNext(f.service, id);
        var next = f.service.nextMatch(id).orElseThrow();
        UUID game = UUID.randomUUID();
        f.service.bindGame(id, next.matchId(), game);
        f.service.save(id);
        TournamentSnapshot expected = f.service.get(id);
        var restored = new TournamentService(f.storage, f.factory, f.achievements);
        assertEquals(expected, restored.get(id));
        assertEquals(game, restored.nextMatch(id).orElseThrow().gameId());
        restored.recordResult(id, next.matchId(), game, next.profileIds());
        assertEquals(restored.get(id), f.service.get(id));
        assertTrue(restored.list().contains(restored.get(id)));
    }

    @Test void onlineRegistrationRequiresInvitationHostAndFourEntrants() {
        var service = fixture().service;
        var profiles = entrants(9);
        Profile host = profiles.getFirst();
        UUID id = service.createOnline(host.profileId(), Difficulty.MEDIUM).tournamentId();
        String code = service.inviteCode(id, host.profileId());
        assertFalse(code.isBlank());
        assertThrows(SecurityException.class, () -> service.inviteCode(id, profiles.get(1).profileId()));
        assertThrows(SecurityException.class, () -> service.join(id, "wrong", host));
        assertThrows(IllegalStateException.class, () -> service.start(id, host.profileId()));
        assertEquals(service.join(id, code, host), service.join(id, code, host));
        for (int i = 1; i < 8; i++) service.join(id, code, profiles.get(i));
        assertThrows(IllegalStateException.class, () -> service.join(id, code, profiles.get(8)));
        assertThrows(SecurityException.class, () -> service.start(id, profiles.get(1).profileId()));
        assertEquals(TournamentStatus.IN_PROGRESS, service.start(id, host.profileId()).status());
        assertThrows(IllegalStateException.class, () -> service.join(id, code, host));
        assertThrows(IllegalStateException.class, () -> service.start(id, host.profileId()));
        assertEquals(code, service.inviteCode(id, host.profileId()));
    }

    @Test void onlineHostMustRegisterAndOnlyCurrentParticipantsCanJoinMatchRoom() {
        Fixture f = fixture();
        var service = f.service;
        var profiles = entrants(5);
        UUID host = profiles.getFirst().profileId();
        UUID id = service.createOnline(host, Difficulty.EASY).tournamentId();
        String code = service.inviteCode(id, host);
        for (Profile p : profiles.subList(1, 5)) service.join(id, code, p);
        assertThrows(IllegalStateException.class, () -> service.start(id, host));
        service.join(id, code, profiles.getFirst());
        service.start(id, host);
        TournamentMatch m = service.nextMatch(id).orElseThrow();
        for (UUID member : m.profileIds()) assertTrue(service.authorizeMatch(id, m.matchId(), member));
        assertFalse(service.authorizeMatch(id, m.matchId(), UUID.randomUUID()));
        assertFalse(service.authorizeMatch(id, UUID.randomUUID(), host));
        assertThrows(IllegalArgumentException.class, () -> service.matchSpec(id, m.matchId(), GameMode.LOCAL));
        var spec = service.matchSpec(id, m.matchId(), GameMode.ONLINE);
        assertEquals(m.profileIds(), spec.players().stream().map(PlayerSpec::profileId).toList());
        assertTrue(spec.players().stream().allMatch(p -> p.kind() == PlayerKind.HUMAN));
        assertThrows(IllegalStateException.class, () -> service.bindGame(id, m.matchId(), UUID.randomUUID()));
        service.bindOnlineRoom(id, m.matchId(), "ROOM01");
        service.bindOnlineRoom(id, m.matchId(), "ROOM01");
        assertThrows(IllegalStateException.class, () -> service.bindOnlineRoom(id, m.matchId(), "ROOM02"));
        UUID game = UUID.randomUUID();
        service.bindGame(id, m.matchId(), game);
        var reopened = new TournamentService(f.storage, f.factory, f.achievements);
        assertEquals("ROOM01", reopened.nextMatch(id).orElseThrow().roomCode());
        reopened.recordResult(id, m.matchId(), game, m.profileIds());
        assertFalse(service.authorizeMatch(id, m.matchId(), m.profileIds().getFirst()));
    }

    @Test void abandonedGameCanBeReleasedButNeverReusedOrRecorded() {
        var service = fixture().service;
        UUID id = service.create(entrants(4), Difficulty.EASY).tournamentId();
        var m = service.nextMatch(id).orElseThrow();
        UUID abandoned = UUID.randomUUID();
        service.bindGame(id, m.matchId(), abandoned);
        assertThrows(IllegalArgumentException.class, () -> service.unbindGame(id, m.matchId(), UUID.randomUUID()));
        service.unbindGame(id, m.matchId(), abandoned);
        assertNull(service.nextMatch(id).orElseThrow().gameId());
        assertThrows(IllegalArgumentException.class, () -> service.bindGame(id, m.matchId(), abandoned));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordResult(id, m.matchId(), abandoned, m.profileIds()));
        finishNext(service, id);
        assertNotEquals(m.matchId(), service.nextMatch(id).orElseThrow().matchId());
    }

    @Test void concurrentBindingAcrossTwoServiceInstancesHasExactlyOneWinner() throws Exception {
        Fixture f = fixture();
        UUID id = f.service.create(entrants(4), Difficulty.EASY).tournamentId();
        UUID match = f.service.nextMatch(id).orElseThrow().matchId();
        var second = new TournamentService(f.storage, f.factory, f.achievements);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = executor.submit(() -> tryBind(f.service, id, match, a, start));
            Future<Boolean> other = executor.submit(() -> tryBind(second, id, match, b, start));
            start.countDown();
            boolean left = first.get(15, TimeUnit.SECONDS), right = other.get(15, TimeUnit.SECONDS);
            assertNotEquals(left, right);
            assertEquals(left ? a : b, second.nextMatch(id).orElseThrow().gameId());
        }
    }

    private static boolean tryBind(TournamentService s, UUID tournament, UUID match, UUID game, CountDownLatch start)
            throws InterruptedException {
        start.await();
        try { s.bindGame(tournament, match, game); return true; }
        catch (IllegalStateException expected) { return false; }
    }

    @Test void realFactoryCreatesAnIsolatedTwoHumanMatchAndUnfinishedEngineCannotAdvance() {
        Fixture f = fixture();
        UUID id = f.service.create(entrants(4), Difficulty.EASY).tournamentId();
        TournamentMatch m = f.service.nextMatch(id).orElseThrow();
        GameEngine engine = f.service.createMatchEngine(id, m.matchId());
        assertEquals(engine.snapshot().gameId(), f.service.nextMatch(id).orElseThrow().gameId());
        assertEquals(m.profileIds(), engine.spec().players().stream().map(PlayerSpec::profileId).toList());
        assertEquals(GameMode.LOCAL, engine.spec().mode());
        assertEquals(2, engine.snapshot().players().size());
        assertTrue(engine.spec().players().stream().allMatch(p -> p.kind() == PlayerKind.HUMAN));
        assertThrows(IllegalStateException.class, () -> f.service.createMatchEngine(id, m.matchId()));
        assertThrows(IllegalArgumentException.class, () -> f.service.recordResult(id, m.matchId(), engine));
        assertEquals(m.matchId(), f.service.nextMatch(id).orElseThrow().matchId());
    }

    @Test void finalRetryAwardsChampionOnceAndReopeningDoesNotChangeRanking() {
        Fixture f = fixture();
        UUID id = f.service.create(entrants(4), Difficulty.EASY).tournamentId();
        finishNext(f.service, id);
        finishNext(f.service, id);
        var match = f.service.nextMatch(id).orElseThrow();
        UUID game = UUID.randomUUID();
        f.service.bindGame(id, match.matchId(), game);
        var completed = f.service.recordResult(id, match.matchId(), game, match.profileIds());
        assertEquals(completed, f.service.recordResult(id, match.matchId(), game, match.profileIds()));
        f.service.save(id);
        var reopened = new TournamentService(f.storage, f.factory, f.achievements);
        assertEquals(completed, reopened.get(id));
        assertEquals(1, f.achievements.list(completed.finalRanking().getFirst()).stream()
                .filter(a -> a.id().equals("tournament_champion")).count());
    }
    @Test void reopenKeepsFinishedBracketWhenChampionPublicationStillFails() throws Exception {
        Fixture f = fixture();
        UUID id = f.service.create(entrants(4), Difficulty.EASY).tournamentId();
        finishNext(f.service, id);
        finishNext(f.service, id);
        String url = "jdbc:sqlite:" + directory.resolve("learning.sqlite");
        // Real SQLite failure in only the achievement publication transaction.
        try (var c = DriverManager.getConnection(url); var statement = c.createStatement()) {
            statement.execute("""
                    CREATE TRIGGER reject_champion BEFORE INSERT ON achievement_awards
                    WHEN NEW.achievement_id = 'tournament_champion'
                    BEGIN SELECT RAISE(ABORT, 'temporary award failure'); END
                    """);
        }
        TournamentSnapshot completed = finishNext(f.service, id);
        assertEquals(TournamentStatus.FINISHED, completed.status());
        assertEquals(0, championAwardFlag(f.storage, id));

        TournamentService reopened = assertDoesNotThrow(
                () -> new TournamentService(f.storage, f.factory, f.achievements));
        assertEquals(completed, reopened.get(id));
        assertEquals(0, championAwardFlag(f.storage, id));
        assertDoesNotThrow(() -> reopened.create(entrants(4), Difficulty.EASY));

        try (var c = DriverManager.getConnection(url); var statement = c.createStatement()) {
            statement.execute("DROP TRIGGER reject_champion");
        }
        reopened.retryPendingChampionAwards();
        reopened.retryPendingChampionAwards();
        assertEquals(1, championAwardFlag(f.storage, id));
        assertEquals(completed, reopened.get(id));
        assertEquals(1, f.achievements.list(completed.finalRanking().getFirst()).stream()
                .filter(a -> a.id().equals("tournament_champion")).count());
    }

    private static int championAwardFlag(Path storage, UUID id) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + storage.resolve("tournaments.sqlite"));
             var statement = c.prepareStatement("SELECT champion_awarded FROM tournaments WHERE id=?")) {
            statement.setString(1, id.toString());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }
}
