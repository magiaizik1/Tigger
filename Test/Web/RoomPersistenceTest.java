package Web;
import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.*;
import java.security.SecureRandom;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RoomPersistenceTest {
    @TempDir Path directory;
    private Map<Path, String> persistedFiles() throws Exception {
        Map<Path, String> files = new HashMap<>();
        try (var paths = Files.walk(directory)) {
            for (var path : paths.filter(Files::isRegularFile).toList())
                files.put(path, Base64.getEncoder().encodeToString(Files.readAllBytes(path)));
        }
        return files;
    }
    private final QuestionRepository empty=new QuestionRepository(){
        public List<Question> loadAll(){return List.of();}
        public void saveAll(List<Question> questions){throw new UnsupportedOperationException();}
    };
    private EngineFactory factory(){
        return new EngineFactory(empty,Clock.systemUTC(),System::nanoTime,new LearningAnalyticsService(directory.resolve("learning.sqlite")));
    }
    @Test void corruptedAndPartialManifestsAreNotRestored()throws Exception{
        Path manifests=directory.resolve("rooms");Files.createDirectories(manifests);
        Files.writeString(manifests.resolve("ABC123.room"),"corrupt");
        Files.writeString(manifests.resolve("XYZ789.tmp"),"unfinished");
        RoomPersistence persistence=new RoomPersistence(manifests,new SavedGameRepository(directory.resolve("journals")),factory());
        assertTrue(persistence.loadRooms().isEmpty());
        assertTrue(Files.exists(manifests.resolve("ABC123.room")));
        assertThrows(IllegalArgumentException.class,()->persistence.delete("../bad"));
        persistence.delete("ABC123");assertFalse(Files.exists(manifests.resolve("ABC123.room")));
    }
    @Test void savedGameRestoresSameIdentityAndOriginalCredential() {
        EngineFactory factory=factory();
        SavedGameRepository journals=new SavedGameRepository(directory.resolve("journals"));
        RoomPersistence persistence=new RoomPersistence(directory.resolve("rooms"),journals,factory);
        RoomAuthenticator auth=new RoomAuthenticator(new SecureRandom(),Clock.systemUTC());
        PlayerSpec owner=player(PlayerColor.RED),guest=player(PlayerColor.BLUE);
        String ownerToken=auth.newToken(),guestToken=auth.newToken();
        OnlineRoom room=new OnlineRoom("ABC123",owner,new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of()),auth.hash(ownerToken),Instant.EPOCH);
        room.addHuman(guest,auth.hash(guestToken),Instant.EPOCH);
        room.setReady(owner.profileId(),true,Instant.EPOCH);room.setReady(guest.profileId(),true,Instant.EPOCH);
        GameEngine engine=factory.create(room.sessionSpecForStart(owner.profileId()),123L);
        room.start(owner.profileId(),engine,Instant.EPOCH);persistence.save(room);
        OnlineRoom restored = new RoomPersistence(directory.resolve("rooms"),
                new SavedGameRepository(directory.resolve("journals")), factory()).loadRooms().getFirst();
        assertEquals(engine.snapshot().gameId(),restored.snapshotFor(owner.profileId()).game().gameId());
        assertEquals(owner.profileId(),auth.requireRoomMember(restored,ownerToken));
        assertEquals(guest.profileId(),auth.requireRoomMember(restored,guestToken));
        assertTrue(restored.snapshotFor(owner.profileId()).connected().isEmpty());
        assertTrue(restored.snapshotFor(owner.profileId()).game().paused());
        assertThrows(SecurityException.class,()->auth.requireRoomMember(restored,auth.newToken()));
    }
    @Test void failedManifestPublicationPreservesPreviouslySavedVersion() {
        EngineFactory factory=factory();
        SavedGameRepository journals=new SavedGameRepository(directory.resolve("journals"));
        Path manifests=directory.resolve("rooms");
        RoomPersistence persistence=new RoomPersistence(manifests,journals,factory);
        PlayerSpec owner=player(PlayerColor.RED),guest=player(PlayerColor.BLUE);
        OnlineRoom room=new OnlineRoom("ABC123",owner,new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of()),"a".repeat(64),Instant.EPOCH);
        room.addHuman(guest,"b".repeat(64),Instant.EPOCH);
        room.setReady(owner.profileId(),true,Instant.EPOCH);
        room.setReady(guest.profileId(),true,Instant.EPOCH);
        GameEngine engine=factory.create(room.sessionSpecForStart(owner.profileId()),123L);
        room.start(owner.profileId(),engine,Instant.EPOCH);
        // Both snapshots are paused when restored; first save before a resume/roll.
        GameSnapshot snapshot=engine.snapshot();
        assertTrue(persistence.findCommittedJournal(room.code(), snapshot.gameId(), snapshot.version()).isEmpty());
        Result pause=engine.dispatch(new Command(UUID.randomUUID(),snapshot.version(),null,CommandType.PAUSE,null,null));
        assertTrue(pause.accepted());
        persistence.save(room);
        long oldVersion=engine.snapshot().version();
        Result resume=engine.dispatch(new Command(UUID.randomUUID(),oldVersion,null,CommandType.RESUME,null,null));
        assertTrue(resume.accepted());
        RoomPersistence failing=new RoomPersistence(manifests,journals,factory,()->{throw new StorageException("Publication failed.");});
        assertThrows(StorageException.class,()->failing.save(room));
        UUID gameId = engine.snapshot().gameId();
        assertTrue(persistence.findCommittedJournal(room.code(), gameId, oldVersion).isPresent());
        assertTrue(persistence.findCommittedJournal(room.code(), gameId, oldVersion + 1).isEmpty());
        assertTrue(persistence.findCommittedJournal(room.code(), UUID.randomUUID(), oldVersion).isEmpty());
        SavedGameRepository reopenedJournals = new SavedGameRepository(directory.resolve("journals"));
        assertEquals(oldVersion, reopenedJournals.load(engine.snapshot().gameId()).orElseThrow().entries().size());
        OnlineRoom restored = new RoomPersistence(manifests, reopenedJournals, factory()).loadRooms().getFirst();
        assertEquals(oldVersion,restored.engine().snapshot().version());
        assertTrue(restored.engine().snapshot().paused());
    }
    @Test void missingManifestReturnsEmptyButInvalidManifestRemainsStorageError() throws Exception {
        Path manifests = directory.resolve("rooms");
        RoomPersistence persistence = new RoomPersistence(manifests,
                new SavedGameRepository(directory.resolve("journals")), factory());
        // Both a missing directory and a missing entry in an existing directory.
        assertTrue(persistence.loadRoom("ABC123").isEmpty());
        Files.createDirectories(manifests);
        assertTrue(persistence.loadRoom("ABC123").isEmpty());
        Path manifest = manifests.resolve("ABC123.room");
        Files.writeString(manifest, "corrupt");
        assertThrows(StorageException.class, () -> persistence.loadRoom("ABC123"));
        Files.delete(manifest);
        Files.createDirectory(manifest);
        assertThrows(StorageException.class, () -> persistence.loadRoom("ABC123"));
    }

    @Test void replayFailureAfterPublicationDoesNotFailCommittedSaveAndRecoveryRepairsReplay() throws Exception {
        EngineFactory factory = factory();
        Path manifests = directory.resolve("rooms");
        Path replayDirectory = directory.resolve("journals");
        SavedGameRepository journals = new SavedGameRepository(replayDirectory);
        RoomPersistence persistence = new RoomPersistence(manifests, journals, factory);
        RoomAuthenticator auth = new RoomAuthenticator(new SecureRandom(), Clock.systemUTC());
        PlayerSpec owner = player(PlayerColor.RED), guest = player(PlayerColor.BLUE);
        String ownerToken = auth.newToken(), guestToken = auth.newToken();
        OnlineRoom room = new OnlineRoom("ABC123", owner,
                new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()), auth.hash(ownerToken), Instant.EPOCH);
        room.addHuman(guest, auth.hash(guestToken), Instant.EPOCH);
        room.setReady(owner.profileId(), true, Instant.EPOCH);
        room.setReady(guest.profileId(), true, Instant.EPOCH);
        GameEngine engine = factory.create(room.sessionSpecForStart(owner.profileId()), 123L);
        room.start(owner.profileId(), engine, Instant.EPOCH);
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                null, CommandType.PAUSE, null, null)).accepted());
        persistence.save(room);
        UUID gameId = engine.snapshot().gameId();
        long oldVersion = engine.snapshot().version();
        assertEquals(oldVersion, journals.load(gameId).orElseThrow().entries().size());

        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                null, CommandType.RESUME, null, null)).accepted());
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                null, CommandType.PAUSE, null, null)).accepted());
        long committedVersion = engine.snapshot().version();
        // A regular file at the replay directory path reliably breaks only
        // the secondary replay repository, not the authoritative room store.
        Path oldReplay = directory.resolve("old-journals");
        Files.move(replayDirectory, oldReplay);
        Files.writeString(replayDirectory, "Replay unavailable");
        assertThrows(StorageException.class, () -> journals.save(engine.journal()));
        assertDoesNotThrow(() -> persistence.save(room));
        assertTrue(Files.isRegularFile(manifests.resolve("ABC123.room")));

        RoomPersistence duringFailure = new RoomPersistence(manifests,
                new SavedGameRepository(replayDirectory), factory());
        OnlineRoom restored = duringFailure.loadRoom("ABC123").orElseThrow();
        assertEquals(gameId, restored.engine().snapshot().gameId());
        assertEquals(committedVersion, restored.engine().snapshot().version());
        assertEquals(owner.profileId(), auth.requireRoomMember(restored, ownerToken));
        assertEquals(guest.profileId(), auth.requireRoomMember(restored, guestToken));

        Files.delete(replayDirectory);
        Files.move(oldReplay, replayDirectory);
        SavedGameRepository repairedReplay = new SavedGameRepository(replayDirectory);
        assertEquals(oldVersion, repairedReplay.load(gameId).orElseThrow().entries().size());
        OnlineRoom repaired = new RoomPersistence(manifests, repairedReplay, factory())
                .loadRoom("ABC123").orElseThrow();
        assertEquals(committedVersion, repaired.engine().snapshot().version());
        assertEquals(committedVersion, repairedReplay.load(gameId).orElseThrow().entries().size());
    }

    @Test void committedTerminalManifestRecoversMissingAndOlderCheckpointsEvenWithoutReplayCopy() throws Exception {
        Path manifests = directory.resolve("rooms");
        Path replayDir = directory.resolve("journals");
        var factory = factory();
        var persistence = new RoomPersistence(manifests, new SavedGameRepository(replayDir), factory);
        PlayerSpec owner = player(PlayerColor.RED), guest = player(PlayerColor.BLUE);
        RoomAuthenticator auth = new RoomAuthenticator(new SecureRandom(), Clock.systemUTC());
        String token = auth.newToken();
        var room = new OnlineRoom("ABC123", owner,
                new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()), auth.hash(token), Instant.EPOCH);
        room.addHuman(guest, auth.hash(auth.newToken()), Instant.EPOCH);
        room.setReady(owner.profileId(), true, Instant.EPOCH);
        room.setReady(guest.profileId(), true, Instant.EPOCH);
        GameEngine engine = factory.create(room.sessionSpecForStart(owner.profileId()), 71L);
        room.start(owner.profileId(), engine, Instant.EPOCH);
        finishGame(engine);
        var journal = engine.journal();
        UUID id = journal.gameId();
        int version = journal.entries().size();
        // Failure after manifest publication, before the secondary replay save.
        Files.writeString(replayDir, "Unavailable");
        assertEquals(version, persistence.save(room));
        assertTrue(Files.isRegularFile(manifests.resolve("ABC123.room")));
        var stale = new SavedGameRepository(directory.resolve("older-checkpoint"));
        stale.save(journal.copyThrough(version - 1));
        stale.confirmEffects(id, journal.entries().getFirst());
        var fresh = new SavedGameRepository(directory.resolve("missing-checkpoint"));
        var reopened = new RoomPersistence(manifests, new SavedGameRepository(replayDir), factory());
        assertEquals(1, reopened.recoverTerminalCheckpoints(fresh));
        assertEquals(1, reopened.recoverTerminalCheckpoints(stale));
        assertEquals(journal.entries(), fresh.load(id).orElseThrow().entries());
        assertEquals(journal.entries(), stale.load(id).orElseThrow().entries());
        assertEquals(0, fresh.load(id).orElseThrow().effectsConfirmedThrough());
        assertEquals(1, stale.load(id).orElseThrow().effectsConfirmedThrough());
        assertEquals(1, reopened.recoverTerminalCheckpoints(stale));
        assertEquals(1, stale.load(id).orElseThrow().effectsConfirmedThrough(), "Never certify effects during import");
        var restored = reopened.loadRoom("ABC123").orElseThrow();
        assertEquals(engine.snapshot(), restored.engine().snapshot());
        assertEquals(owner.profileId(), auth.requireRoomMember(restored, token));
    }

    /** Real deterministic game, shared by the web recovery tests. */
    @Test void activeRoomRecoversNewerDurableHistoryWithoutLosingCredentialsOrWatermark() throws Exception {
        var factory = factory();
        var manifests = directory.resolve("rooms");
        var replay = new SavedGameRepository(directory.resolve("journals"));
        var durable = new SavedGameRepository(directory.resolve("checkpoints"));
        var persistence = new RoomPersistence(manifests, replay, factory);
        var auth = new RoomAuthenticator(new SecureRandom(), Clock.systemUTC());
        var owner = player(PlayerColor.RED);
        var guest = player(PlayerColor.BLUE);
        String token = auth.newToken(), guestToken = auth.newToken();
        var room = new OnlineRoom("ABC123", owner,
                new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()), auth.hash(token), Instant.EPOCH);
        room.addHuman(guest, auth.hash(guestToken), Instant.EPOCH);
        room.setReady(owner.profileId(), true, Instant.EPOCH);
        room.setReady(guest.profileId(), true, Instant.EPOCH);
        var engine = factory.create(room.sessionSpecForStart(owner.profileId()), 71L);
        room.start(owner.profileId(), engine, Instant.EPOCH);
        persistence.save(room);
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), 0, engine.snapshot().activePlayer(),
                CommandType.ROLL, null, null)).accepted());
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), 1, null, CommandType.PAUSE, null, null)).accepted());
        durable.save(engine.journal());
        durable.confirmEffects(engine.snapshot().gameId(), engine.journal().entries().getFirst());

        var reopened = new RoomPersistence(manifests, new SavedGameRepository(directory.resolve("journals")), factory());
        reopened.useCheckpoints(new SavedGameRepository(directory.resolve("checkpoints")));
        var registry = new RoomRegistry(new SecureRandom(), Clock.systemUTC(), reopened);
        var before = persistedFiles();
        for (String rejected : List.of(auth.newToken(), "malformed token")) {
            assertThrows(SecurityException.class, () -> registry.recover(room.code(), rejected, auth));
            assertTrue(registry.find(room.code()).isEmpty());
            assertTrue(before.equals(persistedFiles()), "Denied recovery must leave every saved file unchanged");
        }
        var restored = registry.recover(room.code(), token, auth);
        assertFalse(before.equals(persistedFiles()));
        assertEquals(engine.snapshot(), restored.engine().snapshot());
        assertEquals(owner.profileId(), auth.requireRoomMember(restored, token));
        assertEquals(guest.profileId(), auth.requireRoomMember(restored, guestToken));
        assertEquals(engine.journal().entries(), reopened.committedJournal(room.code(),
                engine.snapshot().gameId(), 2).entries());
        assertEquals(1, durable.load(engine.snapshot().gameId()).orElseThrow().effectsConfirmedThrough());
        assertEquals(engine.journal().entries(), replay.load(engine.snapshot().gameId()).orElseThrow().entries());
        assertEquals(2, reopened.loadRooms().getFirst().engine().snapshot().version());
    }

    @Test void divergentCheckpointCannotReplaceCommittedRoomOrPermitStaleSave() {
        var factory = factory();
        var persistence = new RoomPersistence(directory.resolve("rooms"),
                new SavedGameRepository(directory.resolve("journals")), factory);
        var checkpoints = new SavedGameRepository(directory.resolve("checkpoints"));
        var owner = player(PlayerColor.RED);
        var guest = player(PlayerColor.BLUE);
        var room = new OnlineRoom("ABC123", owner,
                new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()), "a".repeat(64), Instant.EPOCH);
        room.addHuman(guest, "b".repeat(64), Instant.EPOCH);
        room.setReady(owner.profileId(), true, Instant.EPOCH);
        room.setReady(guest.profileId(), true, Instant.EPOCH);
        var engine = factory.create(room.sessionSpecForStart(owner.profileId()), 71L);
        room.start(owner.profileId(), engine, Instant.EPOCH);
        var fork = factory.restore(engine.journal().copyThrough(0));
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), 0, null, CommandType.PAUSE, null, null)).accepted());
        persistence.save(room);
        assertTrue(fork.dispatch(new Command(UUID.randomUUID(), 0, fork.snapshot().activePlayer(),
                CommandType.ROLL, null, null)).accepted());
        checkpoints.save(fork.journal());
        persistence.useCheckpoints(checkpoints);
        assertThrows(StorageException.class, () -> persistence.loadRoom(room.code()));
        assertThrows(StorageException.class, () -> persistence.save(room));
        assertEquals(engine.journal().entries(), persistence.committedJournal(room.code(),
                engine.snapshot().gameId(), 1).entries());
        assertEquals(fork.journal().entries(), checkpoints.load(fork.snapshot().gameId()).orElseThrow().entries());
    }

    static void finishGame(GameEngine engine) {
        Random choices = new Random(71);
        for (int i = 0; i < 5000 && engine.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
            GameSnapshot state = engine.snapshot();
            PlayerColor actor = state.pending() == null ? state.activePlayer() : state.pending().actor();
            CommandType type = List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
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
            Result result = engine.dispatch(new Command(UUID.randomUUID(), state.version(), actor, type, value, target));
            assertTrue(result.accepted(), result.message());
        }
        assertEquals(TurnPhase.GAME_FINISHED, engine.snapshot().phase());
    }

    private static PlayerSpec player(PlayerColor color){
        return new PlayerSpec(UUID.randomUUID(),"Player",color,PlayerKind.HUMAN,null,List.of(),"default","default");
    }
}
