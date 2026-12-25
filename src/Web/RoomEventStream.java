package Web;

import Web.OnlineRoomService.RoomSnapshot;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Interruptible version-based long polling without holding a room lock while waiting. */
public final class RoomEventStream implements AutoCloseable {
    @FunctionalInterface
    interface SnapshotReader { RoomSnapshot get(String code, String token); }

    private static final class Signal {
        long generation;
        int waiters;
    }
    private final SnapshotReader reader;
    private final Map<String,Signal> signals = new HashMap<>();
    private volatile boolean closed;

    public RoomEventStream(OnlineRoomService service) { this(Objects.requireNonNull(service)::get); }
    RoomEventStream(SnapshotReader reader) { this.reader = Objects.requireNonNull(reader); }

    public RoomSnapshot awaitChange(String code, String token, long afterRoomVersion,
                                    long afterGameVersion, Duration timeout) {
        Objects.requireNonNull(code);
        Objects.requireNonNull(timeout);
        if (afterRoomVersion < -1 || afterGameVersion < -1 || timeout.isNegative())
            throw new IllegalArgumentException("Invalid polling parameters.");
        long duration = timeout.compareTo(Duration.ofSeconds(20)) > 0
                ? Duration.ofSeconds(20).toNanos() : timeout.toNanos();
        long deadline = System.nanoTime() + duration;
        Signal signal;
        synchronized (signals) {
            ensureOpen();
            signal = signals.computeIfAbsent(code, ignored -> new Signal());
            signal.waiters++;
        }
        try {
            for (;;) {
                long observed;
                synchronized (signal) {
                    ensureOpen();
                    observed = signal.generation;
                }
                // Read and independently verify credentials after every wake, including timeout.
                RoomSnapshot snapshot = reader.get(code, token);
                ensureOpen();
                if (snapshot.roomVersion() > afterRoomVersion
                        || snapshot.game() != null && snapshot.game().version() > afterGameVersion)
                    return snapshot;
                synchronized (signal) {
                    ensureOpen();
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) break;
                    if (Thread.currentThread().isInterrupted())
                        throw new IllegalStateException("Polling interrupted.");
                    if (signal.generation != observed) continue;
                    try {
                        signal.wait(remaining / 1_000_000, (int) (remaining % 1_000_000));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Polling interrupted.", interrupted);
                    }
                }
            }
            ensureOpen();
            RoomSnapshot current = reader.get(code, token);
            ensureOpen();
            return current;
        } finally {
            synchronized (signals) {
                if (--signal.waiters == 0) signals.remove(code, signal);
            }
        }
    }

    public void notifyChange(String code) {
        Objects.requireNonNull(code);
        synchronized (signals) {
            Signal signal = signals.get(code);
            if (!closed && signal != null) synchronized (signal) {
                signal.generation++;
                signal.notifyAll();
            }
        }
    }

    @Override public void close() {
        synchronized (signals) {
            closed = true;
            for (Signal signal : signals.values()) synchronized (signal) { signal.notifyAll(); }
        }
    }

    private void ensureOpen() { if (closed) throw new IllegalStateException("Event stream closed."); }
}
