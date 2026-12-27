package Controller;

import Model.BonusContracts.EventKind;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineUnavailableException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Optional short, synthesized game sounds. Native audio work never runs on the Swing EDT. */
public final class SoundService implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(SoundService.class.getName());
    private static final String UNAVAILABLE = "Sound could not play. On-screen feedback remains available.";
    private static final int SAMPLE_RATE = 22050;
    private static final int NOTE_MILLIS = 130;
    private static final double AMPLITUDE = 0.08;
    private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    // Original sine-wave cues, matching the web client's short tone sequences.
    enum Cue {
        TURN(440), CAPTURE(520, 330), FINISH_TOKEN(440, 660), FINISH_GAME(440, 550, 660),
        ANSWER(520), CORRECT(520, 660), INCORRECT(440, 260);

        private final int[] frequencies;
        Cue(int... frequencies) { this.frequencies = frequencies; }
        int durationMillis() { return frequencies.length * NOTE_MILLIS; }
    }

    interface Playback extends AutoCloseable {
        void start();
        @Override void close();
    }

    @FunctionalInterface
    interface PlaybackFactory {
        Playback open(Cue cue, byte[] pcm) throws LineUnavailableException;
    }

    private final PlaybackFactory factory;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "tigger-sound");
        thread.setDaemon(true);
        return thread;
    });
    private boolean enabled;
    private boolean closed;
    private boolean narrationActive;
    private boolean draining;
    private CompletableFuture<Void> idle = CompletableFuture.completedFuture(null);
    private static final long DEVICE_TIMEOUT_SECONDS = 2;
    private boolean releaseFailed;
    private boolean retryAfterDrain;
    private long generation;
    private Cue pending;
    private Cue playing;
    private long playingTicket;
    private volatile boolean available = true;
    private volatile String statusMessage = "Sound availability is checked on first playback.";

    public SoundService() {
        this(SoundService::openClip);
    }

    SoundService(PlaybackFactory factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    public boolean isAvailable() { return available; }

    public String getStatusMessage() { return statusMessage; }

    public synchronized void setEnabled(boolean enabled) {
        if (closed) return;

        boolean retry = enabled && !this.enabled && !available;
        this.enabled = enabled;

        if (!enabled) {
            retryAfterDrain = false;
            cancelPending();
        } else if (retry) {
            retryAfterDrain = draining;

            // A timed-out worker must return before another device attempt.
            if (!draining || !releaseFailed) {
                enableRetry();
            }
        }
    }

    private void enableRetry() {
        statusMessage = "Retrying sound on next playback.";
        available = true;
    }

    /** The accessibility coordinator gives narration priority over sound effects. */
    public synchronized void setNarrationActive(boolean active) {
        if (closed) return;
        narrationActive = active;
        if (active) cancelPending();
    }

    /** Only dispatch confirmed game events. An answer without a result has a neutral cue. */
    public void play(EventKind kind) {
        play(kind, null);
    }

    /** A confirmed answer outcome selects the success or failure cue. */
    public void play(EventKind kind, boolean correct) {
        play(kind, Boolean.valueOf(correct));
    }

    private synchronized void play(EventKind kind, Boolean correct) {
        if (closed || !enabled || !available || narrationActive || kind == null) return;
        Cue cue = switch (kind) {
            case TURN_CHANGED -> Cue.TURN;
            case CAPTURE -> Cue.CAPTURE;
            case FINISH_TOKEN -> Cue.FINISH_TOKEN;
            case GAME_FINISHED -> Cue.FINISH_GAME;
            case ANSWERED -> correct == null ? Cue.ANSWER : correct ? Cue.CORRECT : Cue.INCORRECT;
            default -> null;
        };
        if (cue == null) return;
        // A routine turn cue must not interrupt a more meaningful game event.
        if (cue == Cue.TURN && (pending != null && pending != Cue.TURN
                || playing != null && playing != Cue.TURN && playingTicket == generation)) return;
        generation++;
        pending = cue;
        notifyAll();
        if (!draining) {
            draining = true;
            idle = new CompletableFuture<>();
            releaseFailed = false;
            executor.execute(this::drain);
        }
    }

    /** Normal completion means the worker has released its device. Exceptional completion
     * indicates an unconfirmed release or timeout; the native worker is not reused until it returns. */
    public synchronized java.util.concurrent.CompletionStage<Void> whenIdle() { return idle.minimalCompletionStage(); }

    public synchronized void stop() {
        cancelPending();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        enabled = false;
        retryAfterDrain = false;
        statusMessage = "Sound service closed.";
        available = false;
        cancelPending();
        executor.shutdown();
    }

    private void cancelPending() {
        generation++;
        pending = null;
        notifyAll();
    }

    private void watchIdle(CompletableFuture<Void> operation, long ticket) {
        CompletableFuture.delayedExecutor(DEVICE_TIMEOUT_SECONDS, TimeUnit.SECONDS).execute(() -> {
            synchronized (this) {
                if (operation != idle || operation.isDone()
                        || playing == null || playingTicket != ticket) return;
                available = false;
                pending = null;
                releaseFailed = true;
                if (!closed) statusMessage = UNAVAILABLE;
                operation.completeExceptionally(new java.util.concurrent.TimeoutException("Audio device did not release."));
                notifyAll();
            }
        });
    }

    private void drain() {
        for (;;) {
            Cue cue;
            long ticket;
            synchronized (this) {
                if (closed || !enabled || !available || narrationActive || pending == null) {
                    draining = false;
                    if (retryAfterDrain) {
                        retryAfterDrain = false;
                        if (!closed && enabled && !available) {
                            enableRetry();
                        }
                    }
                    if (releaseFailed) idle.completeExceptionally(new IllegalStateException("Audio device release was not confirmed."));
                    else idle.complete(null);
                    return;
                }
                // A new cue consumes the pending retry; its failures are independent.
                retryAfterDrain = false;
                cue = pending;
                pending = null;
                ticket = generation;
                playing = cue;
                playingTicket = ticket;
                watchIdle(idle, ticket);
            }
            try { playCue(cue, ticket); }
            finally { synchronized (this) { playing = null; } }
        }
    }

    private void playCue(Cue cue, long ticket) {
        Playback playback = null;
        try {
            playback = factory.open(cue, samples(cue));
            synchronized (this) {
                if (!current(ticket)) return;
            }
            playback.start();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(cue.durationMillis() + 30);
            synchronized (this) {
                while (current(ticket)) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) break;
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                }
            }
        } catch (LineUnavailableException | RuntimeException failure) {
            reportFailure(ticket);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            reportFailure(ticket);
        } finally {
            if (playback != null) {
                try { playback.close(); }
                catch (RuntimeException failure) {
                    synchronized (this) {
                        releaseFailed = true;
                        available = false;
                        pending = null;
                        if (!closed) statusMessage = UNAVAILABLE;
                    }
                }
            }
        }
    }

    private boolean current(long ticket) {
        return !closed && enabled && available && !narrationActive && ticket == generation;
    }

    private synchronized void reportFailure(long ticket) {
        if (!current(ticket)) return;
        pending = null;
        statusMessage = UNAVAILABLE;
        available = false;
        LOG.warning(UNAVAILABLE);
    }

    /** Generate bounded, quiet PCM with a short attack/release to avoid clicks. */
    static byte[] samples(Cue cue) {
        int noteSamples = SAMPLE_RATE * NOTE_MILLIS / 1000;
        byte[] pcm = new byte[noteSamples * cue.frequencies.length * 2];
        for (int note = 0; note < cue.frequencies.length; note++) {
            for (int i = 0; i < noteSamples; i++) {
                double time = (double) i / SAMPLE_RATE;
                double remaining = (double) (noteSamples - 1 - i) / SAMPLE_RATE;
                double envelope = Math.max(0, Math.min(1, Math.min(time / 0.02, remaining / 0.03)));
                short sample = (short) Math.round(Short.MAX_VALUE * AMPLITUDE * envelope
                        * Math.sin(2 * Math.PI * cue.frequencies[note] * time));
                int offset = (note * noteSamples + i) * 2;
                pcm[offset] = (byte) sample;
                pcm[offset + 1] = (byte) (sample >> 8);
            }
        }
        return pcm;
    }

    private static Playback openClip(Cue cue, byte[] pcm) throws LineUnavailableException {
        Clip clip = AudioSystem.getClip();
        try {
            clip.open(FORMAT, pcm, 0, pcm.length);
        } catch (LineUnavailableException | RuntimeException failure) {
            clip.close();
            throw failure;
        }
        return new Playback() {
            @Override public void start() { clip.start(); }
            @Override public void close() {
                try { clip.stop(); }
                finally { clip.close(); }
            }
        };
    }
}
