package Web;
import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;
import Model.ExtraContracts.Profile;
import java.util.function.Consumer;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineRoomServiceTest {
    @TempDir Path directory;

    @Test void engineSessionDelegatesLiveEventsAndRemovesTheSameListener() {
        Clock clock = Clock.systemUTC();
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.of(); }
            @Override public void saveAll(List<Question> values) { throw new UnsupportedOperationException(); }
        };
        EngineFactory factory = new EngineFactory(questions, clock, System::nanoTime,
                new LearningAnalyticsService(directory.resolve("learning.sqlite")));
        PlayerSpec red = new PlayerSpec(UUID.randomUUID(), "Red", PlayerColor.RED,
                PlayerKind.HUMAN, null, List.of(), "default", "default");
        PlayerSpec blue = new PlayerSpec(UUID.randomUUID(), "Blue", PlayerColor.BLUE,
                PlayerKind.HUMAN, null, List.of(), "default", "default");
        GameEngine engine = factory.create(new SessionSpec(GameMode.ONLINE, Difficulty.EASY, List.of(red, blue)), 0L);
        var session = new OnlineRoomService.EngineSession(engine);
        assertTrue(session.live());
        assertEquals(engine.snapshot().gameId(), session.journal().gameId());
        assertTrue(session.answeredQuestion(UUID.randomUUID()).isEmpty());
        assertTrue(session.finalResult().isEmpty());

        AtomicInteger received = new AtomicInteger();
        Consumer<Result> listener = result -> received.incrementAndGet();
        session.addListener(listener);
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                engine.snapshot().activePlayer(), CommandType.ROLL, null, null)).accepted());
        assertEquals(1, received.get());
        session.removeListener(listener);
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                null, CommandType.PAUSE, null, null)).accepted());
        assertEquals(1, received.get());
        assertEquals(engine.snapshot().version(), session.journal().entries().size());
    }

    @Test void activeSaveCannotReportSuccessForConflictingDurableHistory() throws Exception {
        try (var fixture = new OnlineServerTest.Fixture(directory)) {
            var owner = human(UUID.randomUUID(), PlayerColor.RED);
            var guest = human(UUID.randomUUID(), PlayerColor.BLUE);
            var receipt = fixture.rooms.createRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()), owner);
            var joined = fixture.rooms.join(receipt.code(), guest);
            fixture.rooms.setReady(receipt.code(), receipt.token(), true);
            fixture.rooms.setReady(receipt.code(), joined.token(), true);
            var room = fixture.registry.find(receipt.code()).orElseThrow();
            var engine = fixture.factory.create(room.sessionSpecForStart(owner.profileId()), 71L);
            room.start(owner.profileId(), engine, java.time.Instant.now());
            var fork = fixture.factory.restore(engine.journal().copyThrough(0));
            assertTrue(engine.dispatch(new Command(UUID.randomUUID(), 0, null, CommandType.PAUSE, null, null)).accepted());
            assertEquals(SaveState.SUCCESS, fixture.rooms.save(receipt.code(), receipt.token()).game().saveStatus().state());
            assertTrue(fork.dispatch(new Command(UUID.randomUUID(), 0, fork.snapshot().activePlayer(),
                    CommandType.ROLL, null, null)).accepted());
            new SavedGameRepository(directory.resolve("checkpoints")).save(fork.journal());
            var failed = fixture.rooms.get(receipt.code(), receipt.token()).game();
            assertEquals(new SaveStatusDto(engine.snapshot().gameId(), 1, SaveState.ERROR), failed.saveStatus());
            assertThrows(StorageException.class, () -> fixture.rooms.save(receipt.code(), receipt.token()));
        }
    }

    @Test void lobbyRejectsImpossibleSeatCountAndNonBotEntries() {
        PlayerSpec human=new PlayerSpec(UUID.randomUUID(),"Player",PlayerColor.RED,PlayerKind.HUMAN,null,List.of(),"default","default");
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,1,List.of()));
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,5,List.of()));
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of(human)));
    }
    @Test void lobbyDefensivelyCopiesBotsAndRejectsDuplicateColors() {
        PlayerSpec bot=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.RED,PlayerKind.BOT,BotLevel.EASY,List.of(),"default","default");
        PlayerSpec other=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.RED,PlayerKind.BOT,BotLevel.HARD,List.of(),"default","default");
        var bots=new ArrayList<>(List.of(bot));
        var lobby=new OnlineRoomService.LobbySpec(Difficulty.HARD,3,bots);
        bots.clear();assertEquals(List.of(bot),lobby.bots());
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.HARD,3,List.of(bot,other)));
    }

    @Test void restartReleasesOnlyMissingUnstartedTournamentRooms() throws Exception {
        UUID host = UUID.randomUUID(), tournament, match;
        try (var first = new OnlineServerTest.Fixture(directory)) {
            tournament = first.tournaments.createOnline(host, Difficulty.EASY).tournamentId();
            String invite = first.tournaments.inviteCode(tournament, host);
            for (int i = 0; i < 4; i++)
                first.tournaments.join(tournament, invite, new Profile(i == 1 ? host : UUID.randomUUID(),
                        "Player " + i, "default", "default", List.of()));
            first.tournaments.start(tournament, host);
            match = first.tournaments.nextMatch(tournament).orElseThrow().matchId();
            var lobby = first.rooms.createMatchRoom(tournament, match, host);
            first.rooms.restoreSavedRooms();
            assertEquals(lobby.code(), first.tournaments.nextMatch(tournament).orElseThrow().roomCode());
        }
        try (var next = new OnlineServerTest.Fixture(directory)) {
            var before = next.tournaments.nextMatch(tournament).orElseThrow();
            next.rooms.restoreSavedRooms();
            next.rooms.restoreSavedRooms();
            var restored = next.tournaments.nextMatch(tournament).orElseThrow();
            assertEquals(before.profileIds(), restored.profileIds());
            assertEquals(match, restored.matchId());
            assertNull(restored.roomCode());
            assertThrows(SecurityException.class, () -> next.rooms.createMatchRoom(tournament, match, UUID.randomUUID()));
            var replacement = next.rooms.createMatchRoom(tournament, match, host);
            assertNull(replacement.token());
            assertThrows(IllegalStateException.class, () -> next.rooms.createMatchRoom(tournament, match, host));
            assertEquals(replacement.code(), next.tournaments.nextMatch(tournament).orElseThrow().roomCode());
        }
    }

    @Test void nonPlayingHostCannotExposeReservedSeatOrJoinAsSpectator() throws Exception {
        try (var fixture = new OnlineServerTest.Fixture(directory)) {
            List<Profile> entrants = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                entrants.add(new Profile(UUID.randomUUID(), "Player " + i, "default", "default", List.of()));
            UUID host = entrants.get(1).profileId();
            UUID tournament = fixture.tournaments.createOnline(host, Difficulty.EASY).tournamentId();
            String invitation = fixture.tournaments.inviteCode(tournament, host);
            for (Profile entrant : entrants) fixture.tournaments.join(tournament, invitation, entrant);
            fixture.tournaments.start(tournament, host);
            var match = fixture.tournaments.nextMatch(tournament).orElseThrow();
            assertFalse(match.profileIds().contains(host));
            var receipt = fixture.rooms.createMatchRoom(tournament, match.matchId(), host);
            assertNull(receipt.token());
            assertTrue(receipt.room().lobbyLocked());
            assertTrue(receipt.room().connected().isEmpty());
            var specs = fixture.tournaments.matchSpec(tournament, match.matchId(), GameMode.ONLINE).players();
            PlayerSpec outsider = human(host, PlayerColor.BLUE);
            assertThrows(SecurityException.class, () -> fixture.rooms.join(receipt.code(), outsider));
            var owner = fixture.rooms.join(receipt.code(), specs.getFirst());
            assertNotNull(owner.token());
            assertTrue(owner.room().lobbyLocked());
            assertEquals(specs.getFirst().profileId(), fixture.rooms.profileId(receipt.code(), owner.token()));
            var guest = fixture.rooms.join(receipt.code(), specs.getLast());
            assertEquals(2, guest.room().connected().size());
            assertTrue(guest.room().lobbyLocked());
            assertTrue(fixture.rooms.get(receipt.code(), owner.token()).lobbyLocked());
            assertTrue(fixture.rooms.reconnect(receipt.code(), guest.token()).lobbyLocked());
            assertThrows(IllegalStateException.class, () -> fixture.rooms.updateLobby(receipt.code(), owner.token(),
                    new OnlineRoomService.LobbySpec(Difficulty.HARD, 2, List.of())));
            fixture.rooms.setReady(receipt.code(),owner.token(),true);
            fixture.rooms.setReady(receipt.code(),guest.token(),true);
            UUID gameId = fixture.rooms.start(receipt.code(),owner.token()).game().gameId();
            fixture.rooms.leave(receipt.code(),owner.token());
            fixture.rooms.leave(receipt.code(),guest.token());
            fixture.rooms.save(receipt.code(),owner.token());
            fixture.registry.remove(receipt.code());
            var recovered = fixture.rooms.reconnect(receipt.code(),owner.token());
            assertEquals(gameId, recovered.game().gameId());
            assertTrue(recovered.lobbyLocked());
            assertThrows(SecurityException.class, () -> fixture.rooms.join(receipt.code(),outsider));
            assertTrue(fixture.tournaments.get(tournament).matches().stream().anyMatch(m ->
                    m.matchId().equals(match.matchId()) && gameId.equals(m.gameId()) && receipt.code().equals(m.roomCode())));
        }
    }

    @Test void participatingTournamentHostSeesLockedSettingsWhileOrdinaryHostCanEdit() throws Exception {
        try (var fixture = new OnlineServerTest.Fixture(directory, OnlineServerTest.completeQuestionBank())) {
            var entrants = new ArrayList<Profile>();
            for (int i = 0; i < 4; i++)
                entrants.add(new Profile(UUID.randomUUID(), "Player " + i, "default", "default", List.of()));
            UUID host = entrants.getFirst().profileId();
            UUID tournament = fixture.tournaments.createOnline(host, Difficulty.MEDIUM).tournamentId();
            String invitation = fixture.tournaments.inviteCode(tournament, host);
            for (Profile entrant : entrants) fixture.tournaments.join(tournament, invitation, entrant);
            fixture.tournaments.start(tournament, host);
            var match = fixture.tournaments.nextMatch(tournament).orElseThrow();
            assertTrue(match.profileIds().contains(host));
            var receipt = fixture.rooms.createMatchRoom(tournament, match.matchId(), host);
            assertNotNull(receipt.token());
            assertTrue(receipt.room().lobbyLocked());
            var other = fixture.tournaments.matchSpec(tournament, match.matchId(), GameMode.ONLINE)
                    .players().stream().filter(player -> !player.profileId().equals(host)).findFirst().orElseThrow();
            var joined = fixture.rooms.join(receipt.code(), other);
            assertTrue(joined.room().lobbyLocked());
            var initial = fixture.rooms.get(receipt.code(), receipt.token());
            assertTrue(initial.lobbyLocked());
            var bot = new PlayerSpec(UUID.randomUUID(), "Bot", PlayerColor.YELLOW,
                    PlayerKind.BOT, BotLevel.EASY, List.of(), "default", "default");
            for (var update : List.of(
                    new OnlineRoomService.LobbySpec(Difficulty.HARD, 2, List.of()),
                    new OnlineRoomService.LobbySpec(Difficulty.MEDIUM, 3, List.of()),
                    new OnlineRoomService.LobbySpec(Difficulty.MEDIUM, 3, List.of(bot)),
                    initial.lobby())) {
                assertThrows(IllegalStateException.class,
                        () -> fixture.rooms.updateLobby(receipt.code(), receipt.token(), update));
                assertThrows(IllegalStateException.class,
                        () -> fixture.rooms.updateLobby(receipt.code(), joined.token(), update));
            }
            assertEquals(initial, fixture.rooms.get(receipt.code(), receipt.token()));
            assertTrue(fixture.rooms.setReady(receipt.code(), receipt.token(), true).lobbyLocked());
            assertTrue(fixture.rooms.setReady(receipt.code(), joined.token(), true).lobbyLocked());
            assertTrue(fixture.rooms.start(receipt.code(), receipt.token()).lobbyLocked());

            var ordinary = fixture.rooms.createRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()),
                    human(host, PlayerColor.RED));
            assertFalse(ordinary.room().lobbyLocked());
            var update = new OnlineRoomService.LobbySpec(Difficulty.HARD, 3, List.of(bot));
            assertFalse(fixture.rooms.updateLobby(ordinary.code(), ordinary.token(), update).lobbyLocked());
            assertEquals(update, fixture.rooms.get(ordinary.code(), ordinary.token()).lobby());
            assertFalse(fixture.rooms.reconnect(ordinary.code(), ordinary.token()).lobbyLocked());
        }
    }

    @Test void recoveringAnArchivedRoomReplacesTheOriginalEngineListener() throws Exception {
        try (var fixture = new OnlineServerTest.Fixture(directory)) {
            PlayerSpec owner = human(UUID.randomUUID(), PlayerColor.RED);
            PlayerSpec bot = new PlayerSpec(UUID.randomUUID(), "Bot", PlayerColor.BLUE, PlayerKind.BOT,
                    BotLevel.EASY, List.of(), "default", "default");
            var receipt = fixture.rooms.createRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of(bot)), owner);
            fixture.rooms.setReady(receipt.code(), receipt.token(), true);
            fixture.rooms.start(receipt.code(), receipt.token());
            fixture.rooms.leave(receipt.code(), receipt.token());
            fixture.rooms.save(receipt.code(), receipt.token());
            OnlineRoom original = fixture.registry.find(receipt.code()).orElseThrow();
            fixture.registry.remove(receipt.code()); // Same removal as the archive sweep, before its listener cleanup.
            fixture.rooms.reconnect(receipt.code(), receipt.token());
            OnlineRoom recovered = fixture.registry.find(receipt.code()).orElseThrow();
            assertNotSame(original, recovered);
            assertEquals(original.engine().snapshot().gameId(), recovered.engine().snapshot().gameId());
            long version = recovered.roomVersion();
            GameEngine oldEngine = original.engine();
            long oldVersion = original.roomVersion();
            assertTrue(oldEngine.dispatch(new Command(UUID.randomUUID(), oldEngine.snapshot().version(),
                    null, CommandType.RESUME, null, null)).accepted());
            assertEquals(oldVersion, original.roomVersion());
            assertEquals(version, recovered.roomVersion());
            GameEngine newEngine = recovered.engine();
            CommandType action = newEngine.snapshot().paused() ? CommandType.RESUME : CommandType.PAUSE;
            assertTrue(newEngine.dispatch(new Command(UUID.randomUUID(), newEngine.snapshot().version(),
                    null, action, null, null)).accepted());
            assertTrue(recovered.roomVersion() > version);
        }
    }

    @Test void concurrentCreationAndShutdownCannotPublishAfterClose() throws Exception {
        CountDownLatch allocating = new CountDownLatch(1), release = new CountDownLatch(1);
        java.security.SecureRandom controlled = new java.security.SecureRandom() {
            private boolean first = true;
            @Override public int nextInt(int bound) {
                if (first) {
                    first = false;
                    allocating.countDown();
                    try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
                }
                return super.nextInt(bound);
            }
        };
        try (var fixture = new OnlineServerTest.Fixture(directory, List.of(), controlled);
             ExecutorService executor = Executors.newFixedThreadPool(2)) {
            var lobby = new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of());
            var creating = executor.submit(() -> fixture.rooms.createRoom(lobby, human(UUID.randomUUID(), PlayerColor.RED)));
            assertTrue(allocating.await(5, TimeUnit.SECONDS));
            CountDownLatch closingStarted = new CountDownLatch(1);
            var closing = executor.submit(() -> { closingStarted.countDown(); fixture.rooms.close(); });
            try {
                assertTrue(closingStarted.await(5, TimeUnit.SECONDS));
                assertFalse(closing.isDone(), "Close must wait for the ongoing atomic creation");
                assertTrue(fixture.registry.roomsSnapshot().isEmpty());
            } finally { release.countDown(); }
            var receipt = creating.get(5, TimeUnit.SECONDS);
            closing.get(5, TimeUnit.SECONDS);
            assertTrue(fixture.registry.find(receipt.code()).isPresent());
            assertThrows(IllegalStateException.class, () -> fixture.rooms.createRoom(lobby, human(UUID.randomUUID(), PlayerColor.RED)));
            assertEquals(1, fixture.registry.roomsSnapshot().size());
        } finally { release.countDown(); }
    }

    @Test void saveCannotConfirmNewerUncommittedEngineVersion() {
        var engine = new java.util.concurrent.atomic.AtomicReference<GameEngine>();
        var inject = new java.util.concurrent.atomic.AtomicBoolean(true);
        Runnable advanceDuringPublication = () -> {
            if (inject.compareAndSet(true,false)) {
                GameEngine live = engine.get();
                GameSnapshot state = live.snapshot();
                assertTrue(live.dispatch(new Command(UUID.randomUUID(),state.version(),state.activePlayer(),
                        CommandType.ROLL,null,null)).accepted());
            }
        };
        try (var fixture = new OnlineServerTest.Fixture(directory, List.of(), new java.security.SecureRandom(),
                advanceDuringPublication)) {
            PlayerSpec owner = human(UUID.randomUUID(),PlayerColor.RED);
            var receipt = fixture.rooms.createRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of()),owner);
            var guest = fixture.rooms.join(receipt.code(),human(UUID.randomUUID(),PlayerColor.BLUE));
            fixture.rooms.setReady(receipt.code(),receipt.token(),true);
            fixture.rooms.setReady(receipt.code(),guest.token(),true);
            OnlineRoom room = fixture.registry.find(receipt.code()).orElseThrow();
            engine.set(fixture.factory.create(room.sessionSpecForStart(owner.profileId()),5L));
            room.start(owner.profileId(),engine.get(),java.time.Instant.now());
            assertThrows(IllegalStateException.class,()->fixture.rooms.save(receipt.code(),receipt.token()));
            assertEquals(1,engine.get().snapshot().version());
            assertEquals(1,fixture.rooms.save(receipt.code(),receipt.token()).game().version());
        }
    }

    private static PlayerSpec human(UUID id, PlayerColor color) {
        return new PlayerSpec(id, "Human", color, PlayerKind.HUMAN, null, List.of(), "default", "default");
    }
}
