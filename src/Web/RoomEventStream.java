package Web;

import Web.OnlineRoomService.RoomSnapshot;
import java.time.Duration;
import java.util.Objects;

/** Interruptible version-based long polling without holding a room lock while waiting. */
public final class RoomEventStream implements AutoCloseable {
    @FunctionalInterface
    interface SnapshotReader { RoomSnapshot get(String code, String token); }

    private final SnapshotReader reader;
    private final Object signal = new Object();
    private long generation;
    private boolean closed;

    public RoomEventStream(OnlineRoomService service) { this(Objects.requireNonNull(service)::get); }
    RoomEventStream(SnapshotReader reader) { this.reader = Objects.requireNonNull(reader); }

    public RoomSnapshot awaitChange(String code, String token, long afterRoomVersion,
                                    long afterGameVersion, Duration timeout) {
        Objects.requireNonNull(timeout);
        if (afterRoomVersion < -1 || afterGameVersion < -1 || timeout.isNegative())
            throw new IllegalArgumentException("Invalid polling parameters.");
        long duration = timeout.compareTo(Duration.ofSeconds(20)) > 0
                ? Duration.ofSeconds(20).toNanos() : timeout.toNanos();
        long deadline = System.nanoTime() + duration;
        for (;;) {
            long observed;
            synchronized (signal) {
                ensureOpen();
                observed = generation;
            }
            // Each read independently verifies the current bearer credential.
            RoomSnapshot snapshot = reader.get(code, token);
            if (snapshot.roomVersion() > afterRoomVersion
                    || snapshot.game() != null && snapshot.game().version() > afterGameVersion)
                return snapshot;
            synchronized (signal) {
                ensureOpen();
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) return snapshot;
                if (generation != observed) continue;
                try {
                    signal.wait(remaining / 1_000_000, (int) (remaining % 1_000_000));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Polling interrupted.", interrupted);
                }
            }
        }
    }

    public void notifyChange(String code) {
        Objects.requireNonNull(code);
        synchronized (signal) {
            if (!closed) {
                generation++;
                signal.notifyAll();
            }
        }
    }

    @Override public void close() {
        synchronized (signal) {
            closed = true;
            signal.notifyAll();
        }
    }

    private void ensureOpen() { if (closed) throw new IllegalStateException("Event stream closed."); }
}
