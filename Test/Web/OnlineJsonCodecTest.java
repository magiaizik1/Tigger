package Web;
import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineJsonCodecTest {
    private final OnlineJsonCodec codec=new OnlineJsonCodec();
    @Test void questionRoundTripHasNoCorrectAnswerAndHandlesUnicode() {
        QuestionDto value=new QuestionDto(1,TopicId.REQUIREMENTS,Difficulty.EASY,"עברית <html> \" 🎲",
                List.of("One","Two","Three","Four"));
        String json=codec.encode(value);
        assertFalse(json.contains("correctIndex"));
        assertFalse(json.contains("<html>"));
        assertEquals(value,codec.decode(json,QuestionDto.class));
    }
    @Test void snapshotRoundTripPreservesVersionsAndNullableFields() {
        UUID id=UUID.randomUUID();
        GameSnapshot game=new GameSnapshot(id,11,Difficulty.EASY,List.of(),List.of(),List.of(),PlayerColor.RED,
                TurnPhase.WAITING_FOR_ROLL,null,List.of(),Set.of(CommandType.ROLL),null,null,null,List.of(),
                false,false,3000,"",Instant.EPOCH);
        var room=new OnlineRoomService.RoomSnapshot("ABC123",12,true,new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of()),
                List.of(),Set.of(),Set.of(),Set.of(),PlayerColor.RED,game,List.of(),null);
        assertEquals(room,codec.decode(codec.encode(room),OnlineRoomService.RoomSnapshot.class));
    }
    @Test void lobbyLockRoundTripsAndOnlyExactLegacyShapeMayOmitIt() {
        var lobby = new OnlineRoomService.LobbySpec(Difficulty.MEDIUM, 2, List.of());
        for (boolean locked : List.of(false, true)) {
            var room = new OnlineRoomService.RoomSnapshot("ABC123", 1, false, lobby,
                    List.of(), Set.of(), Set.of(), Set.of(), PlayerColor.RED, null,
                    List.of(), null, locked);
            String json = codec.encode(room);
            assertTrue(json.contains("\"lobbyLocked\":" + locked));
            assertEquals(room, codec.decode(json, OnlineRoomService.RoomSnapshot.class));
            String legacy = json.replace(",\"lobbyLocked\":" + locked, "");
            assertFalse(codec.decode(legacy, OnlineRoomService.RoomSnapshot.class).lobbyLocked());
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    json.replace("\"lobbyLocked\":" + locked, "\"lobbyLocked\":null"),
                    OnlineRoomService.RoomSnapshot.class));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    json.replace("\"lobbyLocked\":" + locked, "\"lobbyLocked\":\"true\""),
                    OnlineRoomService.RoomSnapshot.class));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    legacy.replace("\"notice\":", "\"unknown\":"), OnlineRoomService.RoomSnapshot.class));
        }
    }
    @Test void malformedUnknownAndDuplicateFieldsAreRejected() {
        String valid=codec.encode(new OnlineServer.Ready(true));
        assertEquals(new OnlineServer.Ready(true),codec.decode(valid,OnlineServer.Ready.class));
        for(String bad:List.of("{\"ready\":true,\"ready\":false}","{\"ready\":true,\"admin\":true}","{\"ready\":\"true\"}","{}",valid+" garbage","{\"ready\":true,}"))
            assertThrows(IllegalArgumentException.class,()->codec.decode(bad,OnlineServer.Ready.class));
    }
    @Test void secretModelEntitiesCannotBeSerialized() {
        Question protectedQuestion=new Question(1,"Question",List.of("A","B","C","D"),0,Difficulty.EASY);
        assertThrows(IllegalArgumentException.class,()->codec.encode(protectedQuestion));
        var player=new PlayerSpec(UUID.randomUUID(),"Name",PlayerColor.RED,PlayerKind.HUMAN,null,List.of(),"default","default");
        var secret=new OnlineRoom.Seat(player.profileId(),player,"a".repeat(64),true,Instant.EPOCH);
        assertThrows(IllegalArgumentException.class,()->codec.encode(secret));
        assertThrows(IllegalArgumentException.class,()->codec.decode("{}",OnlineRoom.Seat.class));
    }
    @Test void limitsAndIntegerRangesAreEnforced() {
        assertThrows(IllegalArgumentException.class,()->codec.decode(" ".repeat(1_048_577),OnlineServer.Empty.class));
        assertThrows(IllegalArgumentException.class,()->codec.decode("{\"answerIndex\":2147483648}",OnlineServer.PracticeAnswer.class));
        assertThrows(IllegalArgumentException.class,()->codec.decode("{\"answerIndex\":1.5}",OnlineServer.PracticeAnswer.class));
        assertThrows(IllegalArgumentException.class,()->codec.decode("[".repeat(100)+"]".repeat(100),OnlineServer.Empty.class));
    }
    @Test void invalidNullsAndOversizedOutputAreValidationErrors() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode("null", OnlineServer.Empty.class));
        assertThrows(IllegalArgumentException.class, () -> codec.decode("null", Object.class));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(
                "{\"topics\":[null],\"difficulty\":\"EASY\",\"count\":5}", OnlineServer.PracticeStart.class));
        assertThrows(IllegalArgumentException.class, () -> codec.encode("<".repeat(200_000)));
        assertThrows(IllegalArgumentException.class, () -> codec.encode(String.valueOf((char)0xd800)));
    }
    @Test void unsupportedTypeInvalidUnicodeAndExactSizeBoundaries() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode("{}", Object.class));
        assertThrows(IllegalArgumentException.class, () -> codec.decode("\"" + (char) 0xd800 + "\"", String.class));
        String maximum = "x".repeat(1_048_574);
        assertEquals(maximum, codec.decode(codec.encode(maximum), String.class));
        assertThrows(IllegalArgumentException.class, () -> codec.encode(maximum + "x"));
        var snapshot = new GameSnapshot(UUID.randomUUID(), 1, Difficulty.EASY, List.of(), List.of(), List.of(),
                PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL, null, List.of(), Set.of(CommandType.ROLL),
                null, null, null, List.of(), false, false, 0, "", Instant.EPOCH);
        String json = codec.encode(snapshot).replace("[\"ROLL\"]", "[\"ROLL\",\"ROLL\"]");
        assertThrows(IllegalArgumentException.class, () -> codec.decode(json, GameSnapshot.class));
    }

    @Test void replayPageRoundTripHasStableFrameIndexAndNoCredentials() {
        UUID gameId = UUID.randomUUID();
        var frame = new GameSnapshot(gameId, 0, Difficulty.EASY, List.of(), List.of(), List.of(),
                PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL, null, List.of(), Set.of(CommandType.ROLL),
                null, null, null, List.of(), false, false, 0, "", Instant.EPOCH);
        var page = new OnlineRoomService.ReplayPage(gameId, 5, 0, 6, List.of(frame));
        String json = codec.encode(page);
        assertEquals(page, codec.decode(json, OnlineRoomService.ReplayPage.class));
        assertFalse(json.contains("tokenHash"));
        assertFalse(json.contains("credential"));
        assertThrows(IllegalArgumentException.class,
                () -> new OnlineRoomService.ReplayPage(gameId, 5, 2, 6, List.of(frame)));
        assertThrows(IllegalArgumentException.class,
                () -> new OnlineRoomService.ReplayPage(gameId, 5, 0, 7, List.of(frame)));
    }

    @Test void presentationContractsRoundTripAndRejectContradictions() {
        UUID gameId = UUID.randomUUID(), eventId = UUID.randomUUID();
        var red = new PlayerDto(UUID.randomUUID(), "Red", PlayerColor.RED, PlayerKind.HUMAN,
                "default", "default", 0);
        var legal = new RollDto(3, 2, RollKind.NORMAL, 3, 3);
        var last = new LastRollDto(eventId, 4, PlayerColor.RED, CommandType.OPPONENT_ROLL,
                Difficulty.EASY, new RollDto(6, null, RollKind.NORMAL, 6, 6));
        for (SaveState state : SaveState.values()) {
            var status = new SaveStatusDto(gameId, 5, state);
            var frame = new GameSnapshot(gameId, 5, Difficulty.MEDIUM, List.of(red),
                    List.of(), List.of(), PlayerColor.RED, TurnPhase.WAITING_FOR_SELECTION, legal,
                    List.of(), Set.of(), null, null, null, List.of(), false, false, 0, "", Instant.EPOCH,
                    last, status);
            var page = new OnlineRoomService.ReplayPage(gameId, 6, 5, 7, List.of(frame));
            String json = codec.encode(page);
            assertEquals(page, codec.decode(json, OnlineRoomService.ReplayPage.class));
            assertEquals(last, codec.decode(codec.encode(last), LastRollDto.class));
            assertEquals(status, codec.decode(codec.encode(status), SaveStatusDto.class));
            assertFalse(json.contains("tokenHash"));
            assertFalse(json.contains("credential"));
            assertFalse(json.contains("correctIndex"));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    codec.encode(frame).replace("\"version\":4", "\"version\":6"), GameSnapshot.class));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    codec.encode(frame).replace(codec.encode(status),
                            codec.encode(new SaveStatusDto(UUID.randomUUID(), 5, state))), GameSnapshot.class));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    codec.encode(frame).replace(codec.encode(status),
                            codec.encode(new SaveStatusDto(gameId, 4, state))), GameSnapshot.class));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    codec.encode(last).replace("\"regular\":6", "\"regular\":7"), LastRollDto.class));
            assertThrows(IllegalArgumentException.class, () -> codec.decode(
                    codec.encode(last).replace("\"commonSteps\":6", "\"commonSteps\":5"), LastRollDto.class));
        }
        var special = new LastRollDto(eventId, 2, PlayerColor.RED, CommandType.SPECIAL_ROLL,
                Difficulty.EASY, new RollDto(4, 6, RollKind.SPECIAL, 20, 4));
        assertEquals(special, codec.decode(codec.encode(special), LastRollDto.class));
    }

    @Test void onlyCompleteLegacySnapshotShapeMayOmitPresentationFields() {
        var frame = new GameSnapshot(UUID.randomUUID(), 0, Difficulty.EASY, List.of(), List.of(), List.of(),
                PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL, null, List.of(), Set.of(CommandType.ROLL),
                null, null, null, List.of(), false, false, 0, "", Instant.EPOCH);
        String json = codec.encode(frame);
        String legacy = json.replace(",\"lastRoll\":null,\"saveStatus\":null", "");
        assertNotEquals(json, legacy);
        assertEquals(frame, codec.decode(legacy, GameSnapshot.class));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(
                json.replace(",\"lastRoll\":null", ""), GameSnapshot.class));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(
                legacy.replace("\"notice\":", "\"unknown\":"), GameSnapshot.class));
    }
}
