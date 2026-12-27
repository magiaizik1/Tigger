package Controller;

import Model.BonusContracts.EventKind;
import org.junit.jupiter.api.Test;

import javax.sound.sampled.LineUnavailableException;
import javax.swing.SwingUtilities;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SoundServiceTest {
    private static final long TIMEOUT = 3;

    private static final class FakePlayback implements SoundService.Playback {
        final SoundService.Cue cue;
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);

        FakePlayback(SoundService.Cue cue) { this.cue = cue; }
        @Override public void start() {
            assertFalse(SwingUtilities.isEventDispatchThread());
            started.countDown();
        }
        @Override public void close() {
            assertFalse(SwingUtilities.isEventDispatchThread());
            closed.countDown();
        }
    }

    @Test void defaultMuteAndUnsupportedEventsDoNotOpenDevice() throws Exception {
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();
        try (SoundService service = service(opened)) {
            service.play(EventKind.CAPTURE);
            assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
            service.setEnabled(true);
            service.play(EventKind.QUESTION_SHOWN);
            service.play(EventKind.MOVE);
            service.play(null);
            assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
            service.play(EventKind.TURN_CHANGED);
            FakePlayback played = next(opened);
            assertEquals(SoundService.Cue.TURN, played.cue);
            assertTrue(played.started.await(TIMEOUT, TimeUnit.SECONDS));
        }
    }

    @Test void confirmedAnswerUsesDistinctCorrectIncorrectAndNeutralCues() throws Exception {
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();
        try (SoundService service = service(opened)) {
            service.setEnabled(true);
            service.play(EventKind.ANSWERED, true);
            FakePlayback right = next(opened);
            assertEquals(SoundService.Cue.CORRECT, right.cue);
            assertTrue(right.closed.await(TIMEOUT, TimeUnit.SECONDS));
            service.play(EventKind.ANSWERED, false);
            FakePlayback wrong = next(opened);
            assertEquals(SoundService.Cue.INCORRECT, wrong.cue);
            assertTrue(wrong.closed.await(TIMEOUT, TimeUnit.SECONDS));
            service.play(EventKind.ANSWERED);
            assertEquals(SoundService.Cue.ANSWER, next(opened).cue);
        }
    }

    @Test void muteStopAndCloseReleasePlaybackAndDiscardFutureEvents() throws Exception {
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();
        try (SoundService service = service(opened)) {
            service.setEnabled(true);
            service.play(EventKind.GAME_FINISHED);
            FakePlayback first = next(opened);
            assertTrue(first.started.await(TIMEOUT, TimeUnit.SECONDS));
            service.stop();
            assertTrue(first.closed.await(TIMEOUT, TimeUnit.SECONDS));
            service.play(EventKind.CAPTURE);
            FakePlayback second = next(opened);
            assertTrue(second.started.await(TIMEOUT, TimeUnit.SECONDS));
            service.setEnabled(false);
            assertTrue(second.closed.await(TIMEOUT, TimeUnit.SECONDS));
            service.play(EventKind.FINISH_TOKEN);
            assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
            service.setEnabled(true);
            service.play(EventKind.FINISH_TOKEN);
            FakePlayback third = next(opened);
            assertTrue(third.started.await(TIMEOUT, TimeUnit.SECONDS));
            service.close();
            assertTrue(third.closed.await(TIMEOUT, TimeUnit.SECONDS));
            assertFalse(service.isAvailable());
            service.setEnabled(true);
            service.play(EventKind.TURN_CHANGED);
            assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
        }
    }

    @Test void narrationCancelsSoundAndDoesNotReplaySuppressedEvents() throws Exception {
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();
        try (SoundService service = service(opened)) {
            service.setEnabled(true);
            service.play(EventKind.GAME_FINISHED);
            FakePlayback first = next(opened);
            assertTrue(first.started.await(TIMEOUT, TimeUnit.SECONDS));
            service.setNarrationActive(true);
            assertTrue(first.closed.await(TIMEOUT, TimeUnit.SECONDS));
            service.play(EventKind.CAPTURE);
            assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
            service.setNarrationActive(false);
            assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
            service.play(EventKind.TURN_CHANGED);
            assertEquals(SoundService.Cue.TURN, next(opened).cue);
        }
    }

    @Test void slowDeviceOpenDoesNotBlockEdtAndObsoleteCueNeverStarts() throws Exception {
        CountDownLatch entering = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();
        AtomicInteger calls = new AtomicInteger();
        try (SoundService service = new SoundService((cue, pcm) -> {
            FakePlayback playback = new FakePlayback(cue);
            opened.add(playback);
            if (calls.getAndIncrement() == 0) {
                entering.countDown();
                try {
                    if (!release.await(TIMEOUT, TimeUnit.SECONDS)) throw new IllegalStateException("Test timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return playback;
        })) {
            try {
                SwingUtilities.invokeAndWait(() -> {
                    service.setEnabled(true);
                    service.play(EventKind.CAPTURE);
                });
                assertTrue(entering.await(TIMEOUT, TimeUnit.SECONDS));
                FakePlayback old = next(opened);
                SwingUtilities.invokeAndWait(() -> {
                    service.play(EventKind.TURN_CHANGED);
                    service.play(EventKind.GAME_FINISHED);
                });
                release.countDown();
                assertTrue(old.closed.await(TIMEOUT, TimeUnit.SECONDS));
                assertEquals(1, old.started.getCount(), "Obsolete cue must not start");
                FakePlayback latest = next(opened);
                assertEquals(SoundService.Cue.FINISH_GAME, latest.cue);
                assertTrue(latest.started.await(TIMEOUT, TimeUnit.SECONDS));
                assertEquals(2, calls.get());
                assertNull(opened.poll(150, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
        }
    }

    @Test void unavailableDeviceFallsBackAndCanBeRetriedAfterToggle() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();
        try (SoundService service = new SoundService((cue, samples) -> {
            if (calls.incrementAndGet() == 1) throw new LineUnavailableException("No device");
            FakePlayback playback = new FakePlayback(cue);
            opened.add(playback);
            return playback;
        })) {
            service.setEnabled(true);
            service.play(EventKind.CAPTURE);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT);
            while (service.isAvailable() && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertFalse(service.isAvailable());
            assertTrue(service.getStatusMessage().contains("On-screen feedback"));
            service.play(EventKind.TURN_CHANGED);
            assertEquals(1, calls.get());
            service.setEnabled(false);
            service.setEnabled(true);
            service.play(EventKind.TURN_CHANGED);
            assertTrue(next(opened).started.await(TIMEOUT, TimeUnit.SECONDS));
        }
    }

    @Test void soundCanBeRetriedWhileFailedPlaybackIsStillDraining()
            throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch releasing = new CountDownLatch(1);
        CountDownLatch finishRelease = new CountDownLatch(1);
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();

        try (SoundService service = new SoundService((cue, samples) -> {
            if (calls.incrementAndGet() == 1) {
                return new SoundService.Playback() {
                    @Override public void start() {
                        throw new IllegalStateException("No device");
                    }

                    @Override public void close() {
                        releasing.countDown();
                        try {
                            if (!finishRelease.await(10, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Test timeout");
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                    }
                };
            }

            FakePlayback playback = new FakePlayback(cue);
            opened.add(playback);
            return playback;
        })) {
            service.setEnabled(true);
            service.play(EventKind.CAPTURE);

            assertTrue(releasing.await(TIMEOUT, TimeUnit.SECONDS));
            assertFalse(service.isAvailable());

            service.setEnabled(false);
            service.setEnabled(true);
            assertTrue(service.isAvailable());

            service.play(EventKind.TURN_CHANGED);
            finishRelease.countDown();

            FakePlayback retried = next(opened);
            assertEquals(SoundService.Cue.TURN, retried.cue);
            assertTrue(retried.started.await(TIMEOUT, TimeUnit.SECONDS));
            assertEquals(2, calls.get());
            service.whenIdle().toCompletableFuture()
                    .get(TIMEOUT, TimeUnit.SECONDS);
        } finally {
            finishRelease.countDown();
        }
    }

    @Test void soundRetryIsPreservedUntilTimedOutWorkerReturns()
            throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch releasing = new CountDownLatch(1);
        CountDownLatch finishRelease = new CountDownLatch(1);
        BlockingQueue<FakePlayback> opened = new LinkedBlockingQueue<>();

        try (SoundService service = new SoundService((cue, samples) -> {
            if (calls.incrementAndGet() == 1) {
                return new SoundService.Playback() {
                    @Override public void start() {
                    }

                    @Override public void close() {
                        releasing.countDown();
                        try {
                            if (!finishRelease.await(10, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Test timeout");
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                    }
                };
            }

            FakePlayback playback = new FakePlayback(cue);
            opened.add(playback);
            return playback;
        })) {
            service.setEnabled(true);
            service.play(EventKind.CAPTURE);

            assertTrue(releasing.await(TIMEOUT, TimeUnit.SECONDS));
            var completion = service.whenIdle().toCompletableFuture();
            var failure = assertThrows(
                    java.util.concurrent.ExecutionException.class,
                    () -> completion.get(TIMEOUT, TimeUnit.SECONDS)
            );
            assertTrue(failure.getCause()
                    instanceof java.util.concurrent.TimeoutException);
            assertFalse(service.isAvailable());

            service.setEnabled(false);
            service.setEnabled(true);
            assertFalse(service.isAvailable());

            service.play(EventKind.TURN_CHANGED);
            assertEquals(1, calls.get());
            finishRelease.countDown();

            long deadline = System.nanoTime()
                    + TimeUnit.SECONDS.toNanos(TIMEOUT);
            while (!service.isAvailable() && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }

            assertTrue(service.isAvailable());
            service.play(EventKind.TURN_CHANGED);

            FakePlayback retried = next(opened);
            assertEquals(SoundService.Cue.TURN, retried.cue);
            assertTrue(retried.started.await(TIMEOUT, TimeUnit.SECONDS));
            assertEquals(2, calls.get());
            service.whenIdle().toCompletableFuture()
                    .get(TIMEOUT, TimeUnit.SECONDS);
        } finally {
            finishRelease.countDown();
        }
    }

    @Test void originalPcmIsBoundedQuietAndHasFadeAtEveryNoteBoundary() {
        for (SoundService.Cue cue : SoundService.Cue.values()) {
            byte[] pcm = SoundService.samples(cue);
            assertTrue(pcm.length > 0 && pcm.length < 20000);
            int peak = 0;
            for (int i = 0; i < pcm.length; i += 2) {
                short sample = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
                peak = Math.max(peak, Math.abs(sample));
            }
            assertTrue(peak > 0 && peak <= 2622);
            assertEquals(0, pcm[0]);
            assertEquals(0, pcm[1]);
            assertEquals(0, pcm[pcm.length - 2]);
            assertEquals(0, pcm[pcm.length - 1]);
            int bytesPerNote = (22050 * 130 / 1000) * 2;
            for (int offset = bytesPerNote; offset < pcm.length; offset += bytesPerNote) {
                assertEquals(0, pcm[offset - 2]);
                assertEquals(0, pcm[offset - 1]);
                assertEquals(0, pcm[offset]);
                assertEquals(0, pcm[offset + 1]);
            }
        }
    }

    private static SoundService service(BlockingQueue<FakePlayback> opened) {
        return new SoundService((cue, samples) -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            assertTrue(samples.length > 0);
            FakePlayback playback = new FakePlayback(cue);
            opened.add(playback);
            return playback;
        });
    }

    private static FakePlayback next(BlockingQueue<FakePlayback> opened) throws InterruptedException {
        FakePlayback playback = opened.poll(TIMEOUT, TimeUnit.SECONDS);
        assertNotNull(playback, "Expected a playback");
        return playback;
    }
    @Test void routineTurnCueDoesNotInterruptCapture() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger opens = new AtomicInteger();
        try (SoundService service = new SoundService((cue, samples) -> {
            opens.incrementAndGet();
            entered.countDown();
            try { if (!release.await(TIMEOUT, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            return new FakePlayback(cue);
        })) {
            service.setEnabled(true);
            service.play(EventKind.CAPTURE);
            assertTrue(entered.await(TIMEOUT, TimeUnit.SECONDS));
            service.play(EventKind.TURN_CHANGED);
            release.countDown();
            service.whenIdle().toCompletableFuture().get(TIMEOUT, TimeUnit.SECONDS);
            assertEquals(1, opens.get());
        } finally { release.countDown(); }
    }

    @Test void idleCompletionRequiresReleaseAndReleaseFailureIsExceptional() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch releasing = new CountDownLatch(1);
        CountDownLatch finishRelease = new CountDownLatch(1);
        try (SoundService service = new SoundService((cue, pcm) -> new SoundService.Playback() {
            public void start() { started.countDown(); }
            public void close() {
                releasing.countDown();
                try { if (!finishRelease.await(TIMEOUT, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                throw new IllegalStateException("device release failed");
            }
        })) {
            service.setEnabled(true);
            service.play(EventKind.CAPTURE);
            assertTrue(started.await(TIMEOUT, TimeUnit.SECONDS));
            var completion = service.whenIdle().toCompletableFuture();
            service.stop();
            assertTrue(releasing.await(TIMEOUT, TimeUnit.SECONDS));
            assertFalse(completion.isDone());
            finishRelease.countDown();
            assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> completion.get(TIMEOUT, TimeUnit.SECONDS));
            assertFalse(service.isAvailable());
        } finally { finishRelease.countDown(); }
    }
}
