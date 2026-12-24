package Web;
import Model.*;
import Model.BonusContracts.*;
import Web.OnlineRoomService.LobbySpec;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineRoomTest {
    private static final Instant NOW = Instant.EPOCH;
    private static final String HASH = "a".repeat(64);

    private PlayerSpec human(PlayerColor color) {
        return new PlayerSpec(UUID.randomUUID(), "Same name", color, PlayerKind.HUMAN,
                null, List.of(), "default", "default");
    }
    private PlayerSpec bot(PlayerColor color) {
        return new PlayerSpec(UUID.randomUUID(), "Bot", color, PlayerKind.BOT,
                BotLevel.EASY, List.of(), "default", "default");
    }
    private OnlineRoom room(PlayerSpec owner, int count, PlayerSpec... bots) {
        return new OnlineRoom("ABC123", owner, new LobbySpec(Difficulty.EASY, count, List.of(bots)), HASH, NOW);
    }
    @Test void roomsHaveIndependentSeatsAndVersionsAndKeepNames() {
        PlayerSpec owner = human(PlayerColor.RED), guest = human(PlayerColor.BLUE);
        OnlineRoom a = room(owner, 4), b = room(owner, 2);
        long before = b.roomVersion();
        a.addHuman(guest, "b".repeat(64), NOW);
        a.addHuman(human(PlayerColor.GREEN), "c".repeat(64), NOW);
        a.addHuman(human(PlayerColor.YELLOW), "d".repeat(64), NOW);
        assertEquals(4, a.snapshotFor(owner.profileId()).players().size());
        assertTrue(a.snapshotFor(owner.profileId()).players().stream().allMatch(p -> p.name().equals("Same name")));
        assertEquals(1, b.snapshotFor(owner.profileId()).players().size());
        assertEquals(before, b.roomVersion());
        assertThrows(IllegalStateException.class, () -> a.addHuman(human(PlayerColor.RED), HASH, NOW));
        assertThrows(SecurityException.class, () -> b.snapshotFor(guest.profileId()));
        assertFalse(a.snapshotFor(owner.profileId()).toString().contains(HASH));
    }
    @Test void onlyOwnerCanStartAfterAllHumanSeatsAreReady() {
        PlayerSpec owner = human(PlayerColor.RED), guest = human(PlayerColor.BLUE), bot = bot(PlayerColor.GREEN);
        OnlineRoom room = room(owner, 3, bot);
        room.addHuman(guest, "b".repeat(64), NOW);
        assertThrows(SecurityException.class, () -> room.sessionSpecForStart(guest.profileId()));
        room.setReady(owner.profileId(), true, NOW);
        assertThrows(IllegalStateException.class, () -> room.sessionSpecForStart(owner.profileId()));
        room.setReady(guest.profileId(), true, NOW);
        assertEquals(3, room.sessionSpecForStart(owner.profileId()).players().size());
        room.setConnected(guest.profileId(), false, NOW);
        assertThrows(IllegalStateException.class, () -> room.sessionSpecForStart(owner.profileId()));
        room.setConnected(guest.profileId(), true, NOW);
        room.setReady(guest.profileId(), true, NOW);
        assertEquals(GameMode.ONLINE, room.sessionSpecForStart(owner.profileId()).mode());
        assertThrows(SecurityException.class, () -> room.snapshotFor(bot.profileId()));
    }
    @Test void botSeatsAreNotHumanPresenceOrReadiness() {
        PlayerSpec owner = human(PlayerColor.RED);
        OnlineRoom room = room(owner, 2, bot(PlayerColor.BLUE));
        room.setReady(owner.profileId(), true, NOW);
        var snapshot = room.snapshotFor(owner.profileId());
        assertEquals(Set.of(PlayerColor.RED), snapshot.connected());
        assertEquals(Set.of(PlayerColor.RED), snapshot.ready());
        assertEquals(2, snapshot.players().size());
    }
    @Test void conflictingBotsAndDuplicateSeatsDoNotChangeState() {
        PlayerSpec owner = human(PlayerColor.RED), guest = human(PlayerColor.BLUE);
        OnlineRoom room = room(owner, 3);
        room.addHuman(guest, "b".repeat(64), NOW);
        long version = room.roomVersion();
        assertThrows(IllegalArgumentException.class, () -> room.addHuman(human(PlayerColor.BLUE), HASH, NOW));
        assertThrows(IllegalArgumentException.class, () -> room.updateLobby(owner.profileId(),
                new LobbySpec(Difficulty.HARD, 3, List.of(bot(PlayerColor.BLUE))), NOW));
        assertEquals(version, room.roomVersion());
        assertEquals(Difficulty.EASY, room.snapshotFor(owner.profileId()).lobby().difficulty());
        assertEquals(2, room.snapshotFor(owner.profileId()).players().size());
    }
    @Test void twoConcurrentJoinsCannotBothTakeLastSeat() throws Exception {
        PlayerSpec owner = human(PlayerColor.RED);
        OnlineRoom room = room(owner, 2);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            Callable<Boolean> joinBlue = () -> {
                gate.await();
                try { room.addHuman(human(PlayerColor.BLUE), "b".repeat(64), NOW); return true; }
                catch (IllegalStateException rejected) { return false; }
            };
            Callable<Boolean> joinGreen = () -> {
                gate.await();
                try { room.addHuman(human(PlayerColor.GREEN), "c".repeat(64), NOW); return true; }
                catch (IllegalStateException rejected) { return false; }
            };
            Future<Boolean> first = workers.submit(joinBlue), second = workers.submit(joinGreen);
            gate.countDown();
            assertNotEquals(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
            assertEquals(2, room.snapshotFor(owner.profileId()).players().size());
        } finally { gate.countDown(); workers.shutdownNow(); }
    }
}
