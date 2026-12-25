package Web;
import Model.*;
import Web.OnlineRoomService.*;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class RoomEventStreamTest {
    private static RoomSnapshot frame(long version) {
        return new RoomSnapshot("ABC123",version,false,new LobbySpec(Difficulty.EASY,2,List.of()),
                List.of(), Set.of(), Set.of(), Set.of(), PlayerColor.RED,null,List.of(),null);
    }
    @Test void bothWaitersObserveChangeWithoutWaitingForTimeout() throws Exception {
        var state = new AtomicReference<>(frame(1));
        var reads = new CountDownLatch(2);
        try (RoomEventStream stream = new RoomEventStream((code, token) -> { RoomSnapshot old = state.get(); reads.countDown(); return old; })) {
            ExecutorService workers = Executors.newFixedThreadPool(2);
            try {
                Callable<RoomSnapshot> poll = () -> stream.awaitChange("ABC123","token",1,-1,Duration.ofSeconds(10));
                var a = workers.submit(poll);
                var b = workers.submit(poll);
                assertTrue(reads.await(2,TimeUnit.SECONDS));
                state.set(frame(2)); stream.notifyChange("ABC123");
                assertEquals(2,a.get(1,TimeUnit.SECONDS).roomVersion());
                assertEquals(2,b.get(1,TimeUnit.SECONDS).roomVersion());
            } finally { workers.shutdownNow(); }
        }
    }
    @Test void timeoutReturnsUnchangedAndBadCredentialsStillFail() {
        try (RoomEventStream stream = new RoomEventStream((code, token) -> {
            if (!"token".equals(token)) throw new SecurityException();
            return frame(4);
        })) {
            assertEquals(4,stream.awaitChange("ABC123","token",4,-1,Duration.ofMillis(20)).roomVersion());
            assertThrows(SecurityException.class, () -> stream.awaitChange("ABC123","wrong",4,-1,Duration.ZERO));
        }
    }
    @Test void closeWakesWaiterAndPreventsNewPolls() throws Exception {
        var read = new CountDownLatch(1);
        RoomEventStream stream = new RoomEventStream((code, token) -> { read.countDown(); return frame(1); });
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            var poll = worker.submit(() -> stream.awaitChange("ABC123","token",1,-1,Duration.ofSeconds(20)));
            assertTrue(read.await(1,TimeUnit.SECONDS)); stream.close();
            assertInstanceOf(IllegalStateException.class, assertThrows(ExecutionException.class,
                    () -> poll.get(1,TimeUnit.SECONDS)).getCause());
            assertThrows(IllegalStateException.class, () -> stream.awaitChange("ABC123","token",1,-1,Duration.ZERO));
        } finally { stream.close(); worker.shutdownNow(); }
    }
    @Test void notificationsDuringEveryReadCannotExtendDeadline() throws Exception {
        AtomicReference<RoomEventStream> reference = new AtomicReference<>();
        try (RoomEventStream stream = new RoomEventStream((code, token) -> {
            reference.get().notifyChange(code);
            return frame(1);
        })) {
            reference.set(stream);
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                var poll = worker.submit(() -> stream.awaitChange("ABC123", "token", 1, -1, Duration.ofMillis(30)));
                assertEquals(1, poll.get(1, TimeUnit.SECONDS).roomVersion());
            } finally { worker.shutdownNow(); }
        }
    }
    @Test void timeoutRevalidatesAuthorization() throws Exception {
        var authorized = new java.util.concurrent.atomic.AtomicBoolean(true);
        var read = new CountDownLatch(1);
        try (RoomEventStream stream = new RoomEventStream((code, token) -> {
            if (!authorized.get()) throw new SecurityException();
            read.countDown();
            return frame(1);
        })) {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                var result = executor.submit(() -> stream.awaitChange("ABC123","token",1,-1,Duration.ofMillis(150)));
                assertTrue(read.await(1,TimeUnit.SECONDS));
                authorized.set(false);
                assertInstanceOf(SecurityException.class, assertThrows(ExecutionException.class,
                        () -> result.get(2,TimeUnit.SECONDS)).getCause());
            } finally { executor.shutdownNow(); }
        }
    }
}
