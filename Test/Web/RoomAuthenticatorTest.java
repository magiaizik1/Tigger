package Web;

import Model.BonusContracts.*;
import Model.Difficulty;
import Model.PlayerColor;
import Web.OnlineRoomService.LobbySpec;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoomAuthenticatorTest {
    private final MutableClock clock = new MutableClock();
    private final RoomAuthenticator auth = new RoomAuthenticator(new SecureRandom(), clock);

    @Test void tokensHave256BitsAndStoreOnlyHash() {
        var tokens = new HashSet<String>();
        for (int i = 0; i < 100; i++) {
            String token = auth.newToken();
            assertTrue(tokens.add(token));
            assertEquals(43, token.length());
            assertEquals(32, Base64.getUrlDecoder().decode(token).length);
            assertTrue(auth.hash(token).matches("[0-9a-f]{64}"));
            assertNotEquals(token, auth.hash(token));
            assertEquals(auth.hash(token), auth.hash(token));
        }
    }

    @Test void wrongAndForeignTokensCannotAccessRoom() {
        String one = auth.newToken(), two = auth.newToken();
        PlayerSpec owner1 = human(PlayerColor.RED), owner2 = human(PlayerColor.BLUE);
        OnlineRoom first = room("ABC123", owner1, one), second = room("XYZ456", owner2, two);
        assertEquals(owner1.profileId(), auth.requireRoomMember(first, one));
        assertEquals(owner2.profileId(), auth.requireRoomMember(second, two));
        assertThrows(SecurityException.class, () -> auth.requireRoomMember(first, two));
        assertThrows(SecurityException.class, () -> auth.requireRoomMember(first, auth.newToken()));
        assertFalse(first.snapshotFor(owner1.profileId()).toString().contains(one));
        assertFalse(first.snapshotFor(owner1.profileId()).toString().contains(auth.hash(one)));
    }

    @Test void originalCredentialResolvesSameDisconnectedSeat() {
        String ownerToken = auth.newToken(), guestToken = auth.newToken();
        PlayerSpec owner = human(PlayerColor.RED), guest = human(PlayerColor.GREEN);
        OnlineRoom room = room("ABC123", owner, ownerToken);
        room.addHuman(guest, auth.hash(guestToken), clock.instant());
        room.setConnected(guest.profileId(), false, clock.instant());
        assertEquals(guest.profileId(), auth.requireRoomMember(room, guestToken));
        room.setConnected(guest.profileId(), true, clock.instant());
        assertEquals(guest.profileId(), auth.requireRoomMember(room, guestToken));
        assertThrows(SecurityException.class, () -> auth.requireRoomMember(room, guest.profileId().toString()));
    }

    @Test void malformedCredentialsAreRejectedWithoutExposingContent() {
        String token = auth.newToken();
        OnlineRoom room = room("ABC123", human(PlayerColor.RED), token);
        for (String invalid : List.of("", "a".repeat(10000), "a".repeat(42), "!".repeat(43), token + "=")) {
            var failure = assertThrows(SecurityException.class, () -> auth.requireRoomMember(room, invalid));
            assertEquals("Invalid room credential.", failure.getMessage());
            assertThrows(IllegalArgumentException.class, () -> auth.hash(invalid));
        }
        assertThrows(SecurityException.class, () -> auth.requireRoomMember(room, null));
    }

    @Test void ambiguousCredentialNeverAuthorizesEitherSeat() throws Exception {
        String token = auth.newToken();
        OnlineRoom room = room("ABC123", human(PlayerColor.RED), token);
        PlayerSpec guest = human(PlayerColor.BLUE);
        assertThrows(IllegalArgumentException.class, () -> room.addHuman(guest, auth.hash(token), clock.instant()));
        // Simulate corrupt internal state independently of the new insertion guard.
        var field = OnlineRoom.class.getDeclaredField("seats");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var seats = (Map<UUID,OnlineRoom.Seat>)field.get(room);
        seats.put(guest.profileId(),new OnlineRoom.Seat(guest.profileId(),guest,auth.hash(token),true,clock.instant()));
        assertThrows(SecurityException.class, () -> auth.requireRoomMember(room, token));
    }

    @Test void failedAttemptsAreRateLimitedWithoutLockingOutMembers() {
        String token = auth.newToken();
        PlayerSpec owner = human(PlayerColor.RED);
        OnlineRoom room = room("ABC123", owner, token);
        for (int i = 0; i < 8; i++)
            assertThrowsExactly(SecurityException.class, () -> auth.requireRoomMember(room, "wrong"));
        assertThrows(RoomAuthenticator.RateLimitException.class, () -> auth.requireRoomMember(room, "wrong"));
        assertEquals(owner.profileId(), auth.requireRoomMember(room, token));
        clock.now = clock.now.plusSeconds(60);
        assertThrowsExactly(SecurityException.class, () -> auth.requireRoomMember(room, "wrong"));
    }

    @Test void failedCredentialAttemptsAreIndependentBetweenRooms() {
        OnlineRoom first = room("ABC123", human(PlayerColor.RED), auth.newToken());
        String secondToken = auth.newToken();
        PlayerSpec owner = human(PlayerColor.BLUE);
        OnlineRoom second = room("XYZ789", owner, secondToken);
        for (int i = 0; i < 8; i++)
            assertThrowsExactly(SecurityException.class, () -> auth.requireRoomMember(first, "wrong"));
        assertThrows(RoomAuthenticator.RateLimitException.class, () -> auth.requireRoomMember(first, "wrong"));
        assertThrowsExactly(SecurityException.class, () -> auth.requireRoomMember(second, "wrong"));
        assertEquals(owner.profileId(), auth.requireRoomMember(second, secondToken));
    }

    @Test void joinAttemptsAreBoundedIndependentlyByClient() {
        for (int i = 0; i < 8; i++) auth.checkJoinAttempt("client-one");
        assertThrows(RoomAuthenticator.RateLimitException.class, () -> auth.checkJoinAttempt("client-one"));
        assertDoesNotThrow(() -> auth.checkJoinAttempt("client-two"));
        clock.now = clock.now.plusSeconds(60);
        assertDoesNotThrow(() -> auth.checkJoinAttempt("client-one"));
    }

    private OnlineRoom room(String code, PlayerSpec owner, String token) {
        return new OnlineRoom(code, owner, new LobbySpec(Difficulty.EASY, 2, List.of()),
                auth.hash(token), clock.instant());
    }

    private static PlayerSpec human(PlayerColor color) {
        return new PlayerSpec(UUID.randomUUID(), "Player", color, PlayerKind.HUMAN,
                null, List.of(), "default", "default");
    }

    private static final class MutableClock extends Clock {
        Instant now = Instant.EPOCH;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
