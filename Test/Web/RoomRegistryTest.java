package Web;

import Model.BonusContracts.*;
import Model.Difficulty;
import Model.PlayerColor;
import Web.OnlineRoomService.LobbySpec;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class RoomRegistryTest {
    private static final String HASH = "a".repeat(64);
    private static final LobbySpec LOBBY = new LobbySpec(Difficulty.EASY, 2, List.of());
    private final MutableClock clock = new MutableClock();

    @Test void generatedCodesAreUniqueAndOwnerListsArePrivate() {
        RoomRegistry registry = new RoomRegistry(new SecureRandom(), clock, List::of);
        PlayerSpec first = owner(), second = owner();
        OnlineRoom a = registry.create(first, LOBBY, HASH);
        OnlineRoom b = registry.create(second, LOBBY, HASH);
        assertTrue(a.code().matches("[A-Z0-9]{6,8}"));
        assertNotEquals(a.code(), b.code());
        assertSame(a, registry.find(a.code().toLowerCase(Locale.ROOT)).orElseThrow());
        assertEquals(List.of(a.code()), registry.listOwned(first.profileId()));
        assertEquals(List.of(b.code()), registry.listOwned(second.profileId()));
        assertTrue(registry.listOwned(UUID.randomUUID()).isEmpty());
        assertThrows(SecurityException.class, () -> a.snapshotFor(second.profileId()));
        assertFalse(a.snapshotFor(first.profileId()).toString().contains(HASH));
    }

    @Test void collisionIsRetriedWithoutReplacingOriginalRoom() {
        RoomRegistry registry = new RoomRegistry(new CollisionRandom(), clock, List::of);
        OnlineRoom a = registry.create(owner(), LOBBY, HASH);
        OnlineRoom b = registry.create(owner(), LOBBY, HASH);
        assertEquals("AAAAAAAA", a.code());
        assertEquals("BBBBBBBB", b.code());
        assertSame(a, registry.find(a.code()).orElseThrow());
    }

    @Test void repeatedCollisionsAreBounded() {
        RoomRegistry registry = new RoomRegistry(new SecureRandom() {
            @Override public int nextInt(int bound) { return 0; }
        }, clock, List::of);
        OnlineRoom first = registry.create(owner(), LOBBY, HASH);
        assertThrows(IllegalStateException.class, () -> registry.create(owner(), LOBBY, HASH));
        assertSame(first, registry.find(first.code()).orElseThrow());
    }

    @Test void invalidCodesAndExplicitRemovalAreHandled() {
        RoomRegistry registry = new RoomRegistry(new SecureRandom(), clock, List::of);
        for (String invalid : List.of("", "ABCDE", "ABCDEFGHI", "../ABC123", "ABC-123", "ABC 123", "ßABC12"))
            assertTrue(registry.find(invalid).isEmpty());
        assertTrue(registry.find(null).isEmpty());
        PlayerSpec owner = owner();
        OnlineRoom room = registry.create(owner, LOBBY, HASH);
        registry.remove(room.code());
        assertFalse(registry.contains(room));
        assertTrue(registry.find(room.code()).isEmpty());
        assertTrue(registry.listOwned(owner.profileId()).isEmpty());
    }

    @Test void callerCredentialAuthenticatesOwner() {
        SecureRandom random = new SecureRandom();
        RoomAuthenticator auth = new RoomAuthenticator(random, clock);
        RoomRegistry registry = new RoomRegistry(random, clock, List::of);
        PlayerSpec owner = owner();
        String token = auth.newToken();
        OnlineRoom room = registry.create(owner, LOBBY, auth.hash(token));
        assertEquals(owner.profileId(), auth.requireRoomMember(room, token));
        assertThrows(SecurityException.class, () -> auth.requireRoomMember(room, auth.newToken()));
    }

    @Test void expirationOnlyRemovesDisconnectedIdleLobbies() {
        RoomRegistry registry = new RoomRegistry(new SecureRandom(), clock, List::of);
        PlayerSpec a = owner(), b = owner(), c = owner();
        OnlineRoom idle = registry.create(a, LOBBY, HASH);
        OnlineRoom connected = registry.create(b, LOBBY, HASH);
        idle.setConnected(a.profileId(), false, clock.instant());
        clock.now = clock.now.plusSeconds(120);
        OnlineRoom recent = registry.create(c, LOBBY, HASH);
        recent.setConnected(c.profileId(), false, clock.instant());
        assertEquals(1, registry.expireEmptyRooms(Duration.ofMinutes(1)));
        assertFalse(registry.contains(idle));
        assertTrue(registry.contains(connected));
        assertTrue(registry.contains(recent));
    }

    @Test void profileCapacityCanBeRecoveredAfterRemovingRoom() {
        RoomRegistry registry = new RoomRegistry(new SecureRandom(), clock, List::of);
        PlayerSpec owner = owner();
        List<OnlineRoom> rooms = new ArrayList<>();
        for (int i = 0; i < 16; i++) rooms.add(registry.create(owner, LOBBY, HASH));
        assertThrows(IllegalStateException.class, () -> registry.create(owner, LOBBY, HASH));
        registry.remove(rooms.getFirst().code());
        assertNotNull(registry.create(owner, LOBBY, HASH));
    }

    @Test void invalidUnstartedRestoreDoesNotOverwriteLiveRoom() {
        PlayerSpec savedOwner = owner();
        OnlineRoom invalid = new OnlineRoom("AAAAAAAA", savedOwner, LOBBY, HASH, clock.instant());
        RoomRegistry registry = new RoomRegistry(new CollisionRandom(), clock, () -> List.of(invalid));
        OnlineRoom live = registry.create(owner(), LOBBY, HASH);
        registry.restoreSavedRooms();
        assertSame(live, registry.find(live.code()).orElseThrow());
        assertTrue(registry.listOwned(savedOwner.profileId()).isEmpty());
    }

    @Test void simultaneousCreationDoesNotShareRoomState() throws Exception {
        RoomRegistry registry = new RoomRegistry(new SecureRandom(), clock, List::of);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            Callable<OnlineRoom> create = () -> { gate.await(); return registry.create(owner(), LOBBY, HASH); };
            Future<OnlineRoom> first = executor.submit(create), second = executor.submit(create);
            gate.countDown();
            OnlineRoom a = first.get(5, TimeUnit.SECONDS), b = second.get(5, TimeUnit.SECONDS);
            assertNotEquals(a.code(), b.code());
            a.setReady(a.ownerProfile(), true, clock.instant());
            assertTrue(b.snapshotFor(b.ownerProfile()).ready().isEmpty());
        } finally {
            gate.countDown();
            executor.shutdownNow();
        }
    }

    @Test void initializationCompletesBeforeRoomIsPublishedAndFailureLeavesNoRoom() {
        RoomRegistry registry = new RoomRegistry(new SecureRandom(), clock, List::of);
        OnlineRoom room = registry.create(owner(), LOBBY, HASH, candidate -> {
            assertTrue(registry.find(candidate.code()).isEmpty());
            candidate.setConnected(candidate.ownerProfile(), false, clock.instant());
        });
        assertTrue(registry.find(room.code()).isPresent());
        assertTrue(room.snapshotFor(room.ownerProfile()).connected().isEmpty());
        assertThrows(IllegalStateException.class, () -> registry.create(owner(), LOBBY, HASH, candidate -> {
            assertTrue(registry.find(candidate.code()).isEmpty());
            throw new IllegalStateException("Initialization failed");
        }));
        assertEquals(List.of(room), registry.roomsSnapshot());
    }

    private static PlayerSpec owner() {
        return new PlayerSpec(UUID.randomUUID(), "Player", PlayerColor.RED, PlayerKind.HUMAN,
                null, List.of(), "default", "default");
    }

    private static final class CollisionRandom extends SecureRandom {
        private int calls;
        @Override public int nextInt(int bound) { return calls++ < 16 ? 0 : 1; }
    }
    private static final class MutableClock extends Clock {
        Instant now = Instant.EPOCH;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
