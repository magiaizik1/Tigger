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
        Result pause=engine.dispatch(new Command(UUID.randomUUID(),snapshot.version(),null,CommandType.PAUSE,null,null));
        assertTrue(pause.accepted());
        persistence.save(room);
        long oldVersion=engine.snapshot().version();
        Result resume=engine.dispatch(new Command(UUID.randomUUID(),oldVersion,null,CommandType.RESUME,null,null));
        assertTrue(resume.accepted());
        RoomPersistence failing=new RoomPersistence(manifests,journals,factory,()->{throw new StorageException("Publication failed.");});
        assertThrows(StorageException.class,()->failing.save(room));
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

    private static PlayerSpec player(PlayerColor color){
        return new PlayerSpec(UUID.randomUUID(),"Player",color,PlayerKind.HUMAN,null,List.of(),"default","default");
    }
}
