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
}
