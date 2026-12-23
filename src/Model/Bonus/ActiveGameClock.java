package Model.Bonus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Measures active gameplay independently of the system's wall clock.
 *
 * A paused or finished session does not accumulate time. The Clock adapter
 * allows the existing Game model to keep using Instant and Duration without
 * learning about pause, persistence or replay.
 */
public final class ActiveGameClock {
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final Clock wall;
    private final LongSupplier monotonicNanos;
    private final Instant startedAt;
    private final Clock gameClock;

    private long activeMillis;
    private long remainingNanos;
    private long lastNanos;
    private boolean paused;
    private boolean finished;

    /**
     * @param wall the wall clock whose zone the adapter exposes
     * @param monotonicNanos a monotonic source, normally System::nanoTime
     * @param startedAt actual session start timestamp, preserved on restore
     */
    public ActiveGameClock(Clock wall, LongSupplier monotonicNanos, Instant startedAt) {
        this.wall = Objects.requireNonNull(wall, "wall is required");
        this.monotonicNanos = Objects.requireNonNull(monotonicNanos, "monotonicNanos is required");
        this.startedAt = Objects.requireNonNull(startedAt, "startedAt is required");
        this.lastNanos = monotonicNanos.getAsLong();
        this.gameClock = new GameTimeView(this.wall.getZone());
    }

    /** Stops counting active time until resume, unless the session is finished. */
    public synchronized void pause() {
        if (!paused && !finished) {
            accumulateActiveTime();
            paused = true;
        }
    }

    /** Resumes from the current monotonic sample, excluding time spent paused. */
    public synchronized void resume() {
        if (paused && !finished) {
            lastNanos = monotonicNanos.getAsLong();
            paused = false;
        }
    }

    /** Permanently freezes the elapsed duration for this session. */
    public synchronized void finish() {
        if (!finished) {
            if (!paused) {
                accumulateActiveTime();
            }
            finished = true;
            paused = false;
        }
    }

    /** Reports the explicit pause state without sampling or updating elapsed time. */
    public synchronized boolean isPaused() {
        return paused;
    }

    /** Returns the number of complete milliseconds spent playing. */
    public synchronized long elapsedMillis() {
        if (!paused && !finished) {
            accumulateActiveTime();
        }
        return activeMillis;
    }

    /**
     * A live view of startedAt plus active elapsed time. Zone changes produce
     * another view of the same session, not a separate running clock.
     */
    public Clock gameClock() {
        return gameClock;
    }

    /**
     * Restores the recorded elapsed time and state, discarding time spent
     * outside the saved session. The persisted duration is millisecond based.
     */
    public synchronized void restore(long activeMillis, boolean paused, boolean finished) {
        if (activeMillis < 0) {
            throw new IllegalArgumentException("Active time cannot be negative");
        }
        // Reject timestamps outside Instant's representable range before mutating state.
        startedAt.plusMillis(activeMillis);
        long now = monotonicNanos.getAsLong();
        this.activeMillis = activeMillis;
        this.remainingNanos = 0;
        this.lastNanos = now;
        this.paused = paused && !finished;
        this.finished = finished;
    }

    /**
     * Called under the session clock monitor while the clock is active.
     * nanoTime subtraction also handles wraparound for intervals shorter
     * than Long.MAX_VALUE nanoseconds. A regressing test source cannot make
     * elapsed time negative or count a previously accumulated interval again.
     */
    private void accumulateActiveTime() {
        long now = monotonicNanos.getAsLong();
        long delta = now - lastNanos;
        if (delta <= 0) {
            return;
        }

        long remainder = remainingNanos + delta % NANOS_PER_MILLI;
        long nextMillis = Math.addExact(activeMillis,
                delta / NANOS_PER_MILLI + remainder / NANOS_PER_MILLI);
        // Validate before updating so an invalid duration cannot corrupt the clock.
        startedAt.plusMillis(nextMillis);

        activeMillis = nextMillis;
        remainingNanos = remainder % NANOS_PER_MILLI;
        lastNanos = now;
    }

    private final class GameTimeView extends Clock {
        private final ZoneId zone;

        private GameTimeView(ZoneId zone) {
            this.zone = Objects.requireNonNull(zone, "zone is required");
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId newZone) {
            Objects.requireNonNull(newZone, "zone is required");
            return zone.equals(newZone) ? this : new GameTimeView(newZone);
        }

        @Override
        public Instant instant() {
            return startedAt.plusMillis(elapsedMillis());
        }
    }
}
