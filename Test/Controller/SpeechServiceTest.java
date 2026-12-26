package Controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.swing.SwingUtilities;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class SpeechServiceTest {
    private static final SpeechService.Command COMMAND =
            SpeechService.linuxCommand(Path.of("/fake/espeak"));

    @Test
    void narrationIsOptInAndPreservesOrderAndLiteralText() throws Exception {
        FakeEngine engine = new FakeEngine();
        try (SpeechService speech = new SpeechService(COMMAND, engine)) {
            assertTrue(speech.isAvailable());
            speech.speak("Not enabled");
            speech.setEnabled(true);
            speech.speak(null);
            speech.speak("  ");
            String text = "-v ; \"quotes\" $() & | עברית 😀\nsecond line";
            speech.speak(text);
            speech.speak("Next player");
            FakeProcess first = engine.next();
            assertEquals(text, first.text());
            assertNull(engine.started.poll(100, TimeUnit.MILLISECONDS));
            first.finish(0);
            FakeProcess second = engine.next();
            assertEquals("Next player", second.text());
            second.finish(0);
        }
    }

    @Test
    void replacingSpeechCancelsActiveAndAllQueuedMessages() throws Exception {
        FakeEngine engine = new FakeEngine();
        try (SpeechService speech = new SpeechService(COMMAND, engine)) {
            speech.setEnabled(true);
            speech.speak("Old screen");
            FakeProcess old = engine.next();
            assertEquals("Old screen", old.text());
            speech.speak("Obsolete question");
            speech.replaceWith("New screen");
            assertTrue(old.done.await(2, TimeUnit.SECONDS));
            assertTrue(old.destroyed);
            FakeProcess replacement = engine.next();
            assertEquals("New screen", replacement.text());
            replacement.finish(0);
            assertTrue(speech.isAvailable());
        }
    }

    @Test
    void stopAndDisableCancelSpeechWithoutPreventingLaterPlayback() throws Exception {
        FakeEngine engine = new FakeEngine();
        try (SpeechService speech = new SpeechService(COMMAND, engine)) {
            speech.setEnabled(true);
            speech.speak("First");
            FakeProcess first = engine.next();
            first.text();
            speech.speak("Dropped by stop");
            speech.stop();
            assertTrue(first.done.await(2, TimeUnit.SECONDS));
            assertTrue(first.destroyed);
            speech.speak("After stop");
            FakeProcess second = engine.next();
            assertEquals("After stop", second.text());
            speech.speak("Dropped by disable");
            speech.setEnabled(false);
            assertTrue(second.done.await(2, TimeUnit.SECONDS));
            assertTrue(second.destroyed);
            speech.speak("Muted");
            speech.setEnabled(true);
            speech.speak("After enabling");
            FakeProcess last = engine.next();
            assertEquals("After enabling", last.text());
            last.finish(0);
        }
    }

    @Test
    void delayedProcessStartDoesNotBlockEdtAndCannotSpeakAfterReplacement() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeProcess obsolete = new FakeProcess();
        FakeEngine engine = new FakeEngine();
        AtomicInteger calls = new AtomicInteger();
        try (SpeechService speech = new SpeechService(COMMAND, args -> {
            if (calls.getAndIncrement() == 0) {
                entered.countDown();
                // Model a process launcher that cannot be interrupted mid-start.
                while (release.getCount() != 0) {
                    try {
                        if (!release.await(4, TimeUnit.SECONDS)) throw new IOException("Test release timed out");
                    } catch (InterruptedException ignored) { }
                }
                return obsolete;
            }
            return engine.start(args);
        })) {
            try {
                SwingUtilities.invokeAndWait(() -> {
                    speech.setEnabled(true);
                    speech.speak("Obsolete");
                });
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                SwingUtilities.invokeAndWait(() -> speech.replaceWith("Current"));
                assertNull(engine.started.poll(200, TimeUnit.MILLISECONDS),
                        "A replacement must wait for a pending launcher");
            } finally {
                release.countDown();
            }
            FakeProcess current = engine.next();
            assertEquals("Current", current.text());
            assertTrue(obsolete.done.await(2, TimeUnit.SECONDS));
            assertTrue(obsolete.destroyed);
            assertEquals(0, obsolete.data.size());
            current.finish(0);
        }
    }

    @Test
    void closingIsIdempotentAndRejectsFurtherSpeech() throws Exception {
        FakeEngine engine = new FakeEngine();
        SpeechService speech = new SpeechService(COMMAND, engine);
        try {
            speech.setEnabled(true);
            speech.speak("Active");
            FakeProcess active = engine.next();
            active.text();
            speech.speak("Queued");
            speech.close();
            speech.close();
            assertTrue(active.done.await(2, TimeUnit.SECONDS));
            assertTrue(active.destroyed);
            assertFalse(speech.isAvailable());
            speech.setEnabled(true);
            speech.speak("After close");
            speech.replaceWith("After close");
            assertNull(engine.started.poll(150, TimeUnit.MILLISECONDS));
        } finally {
            speech.close();
        }
    }

    @Test
    void missingEngineReportsTextFallbackAndNeverStartsProcess() {
        AtomicInteger attempts = new AtomicInteger();
        try (SpeechService speech = new SpeechService(null, args -> {
            attempts.incrementAndGet();
            throw new IOException("Unexpected launch");
        })) {
            assertFalse(speech.isAvailable());
            assertTrue(speech.getStatusMessage().contains("On-screen text"));
            speech.setEnabled(true);
            speech.speak("Question");
            speech.replaceWith("New question");
            assertFalse(speech.isAvailable());
        }
        assertEquals(0, attempts.get());
    }

    @Test
    void playbackFailureReportsUnavailableRatherThanContinuingSilently() throws Exception {
        FakeEngine engine = new FakeEngine();
        try (SpeechService speech = new SpeechService(COMMAND, engine)) {
            speech.setEnabled(true);
            speech.speak("Question");
            FakeProcess failed = engine.next();
            failed.text();
            speech.speak("Queued");
            failed.finish(1);
            awaitUnavailable(speech);
            speech.speak("Later");
            assertNull(engine.started.poll(150, TimeUnit.MILLISECONDS));
        }
    }

    @Test
    void failedProcessLaunchReportsUnavailable() throws Exception {
        CountDownLatch attempted = new CountDownLatch(1);
        try (SpeechService speech = new SpeechService(COMMAND, args -> {
            attempted.countDown();
            throw new IOException("No voice");
        })) {
            speech.setEnabled(true);
            speech.speak("Question");
            assertTrue(attempted.await(2, TimeUnit.SECONDS));
            awaitUnavailable(speech);
        }
    }

    @Test
    void allAdaptersPassTextAsDataAndChooseEnglishVoice() {
        String text = "'; & \"quotes\" $(anything) | עברית 😀\nsecond line";
        var windows = SpeechService.windowsCommand(Path.of("C:/Windows/powershell.exe"));
        var mac = SpeechService.macCommand(Path.of("/usr/bin/say"));
        var linux = SpeechService.linuxCommand(Path.of("/usr/bin/espeak-ng"));
        for (var command : List.of(windows, mac, linux)) {
            assertFalse(command.arguments().stream().anyMatch(arg -> arg.contains(text)));
            byte[] encoded = command.encode(text);
            byte[] decoded = command.base64Input() ? Base64.getDecoder().decode(encoded) : encoded;
            assertEquals(text, new String(decoded, StandardCharsets.UTF_8));
        }
        String script = new String(Base64.getDecoder().decode(windows.arguments().getLast()),
                StandardCharsets.UTF_16LE);
        assertTrue(script.contains("TwoLetterISOLanguageName -eq 'en'"));
        assertTrue(script.contains("[Console]::In.ReadToEnd()"));
        assertFalse(script.contains(text));
        assertTrue(mac.arguments().get(2).contains("en[_-]"));
        assertFalse(mac.arguments().get(2).contains("Samantha"));
        assertTrue(mac.arguments().get(2).contains("exec"));
        assertTrue(linux.arguments().containsAll(List.of("-v", "en", "--stdin")));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void macAdapterChoosesInstalledEnglishVoiceWithoutSamantha(@TempDir Path dir) throws Exception {
        Path fake = dir.resolve("say");
        Files.writeString(fake, """
                #!/bin/sh
                if [ "$2" = '?' ]; then
                    printf '%s\n' 'Foreign Voice   fr_FR   # French' 'English Voice   en_GB   # English'
                else
                    [ "$2" = 'English Voice' ] || exit 2
                    /bin/cat
                fi
                """);
        assertTrue(fake.toFile().setExecutable(true));
        var command = SpeechService.macCommand(fake);
        Process process = new ProcessBuilder(command.arguments()).start();
        try {
            try (OutputStream input = process.getOutputStream()) {
                input.write(command.encode("Text passed through stdin."));
            }
            assertTrue(process.waitFor(2, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertEquals("Text passed through stdin.", new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } finally { process.destroyForcibly(); }
    }

    @Test
    void timeoutTerminatesProcessAndExplicitReenableRecovers() throws Exception {
        FakeEngine engine = new FakeEngine();
        try (SpeechService speech = new SpeechService(COMMAND, engine, 150)) {
            speech.setEnabled(true);
            speech.speak("Timeout");
            FakeProcess timed = engine.next();
            assertEquals("Timeout", timed.text());
            awaitUnavailable(speech);
            assertTrue(timed.done.await(2, TimeUnit.SECONDS));
            assertTrue(timed.destroyed);
            speech.setEnabled(true); // No implicit retry while already enabled.
            assertFalse(speech.isAvailable());
            speech.setEnabled(false);
            speech.setEnabled(true);
            speech.speak("Recovered");
            FakeProcess recovered = engine.next();
            assertEquals("Recovered", recovered.text());
            recovered.finish(0);
            assertTrue(speech.isAvailable());
        }
    }

    @Test
    void blockedAndFailedWritesTimeOutAndDoNotHoldTheQueue() throws Exception {
        for (boolean block : List.of(true, false)) {
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            FakeProcess bad = new FakeProcess() {
                @Override public OutputStream getOutputStream() {
                    return new OutputStream() {
                        @Override public void write(int value) throws IOException {
                            entered.countDown();
                            if (block) {
                                while (release.getCount() != 0) {
                                    try { release.await(); } catch (InterruptedException ignored) { }
                                }
                            }
                            throw new IOException("Failed pipe");
                        }
                    };
                }
                @Override public void destroy() { super.destroy(); release.countDown(); }
            };
            FakeEngine engine = new FakeEngine();
            AtomicInteger attempts = new AtomicInteger();
            try (SpeechService speech = new SpeechService(COMMAND,
                    args -> attempts.getAndIncrement() == 0 ? bad : engine.start(args), 200)) {
                speech.setEnabled(true);
                speech.speak("Blocked");
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                awaitUnavailable(speech);
                assertTrue(bad.done.await(2, TimeUnit.SECONDS));
                speech.setEnabled(false);
                speech.setEnabled(true);
                speech.speak("Next");
                FakeProcess next = engine.next();
                assertEquals("Next", next.text());
                next.finish(0);
            } finally { release.countDown(); }
        }
    }

    @Test
    void cancellingActiveProcessDoesNotBlockEdt() throws Exception {
        CountDownLatch destroying = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeProcess active = new FakeProcess() {
            @Override public void destroy() {
                destroying.countDown();
                try { release.await(3, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                super.destroy();
            }
        };
        try (SpeechService speech = new SpeechService(COMMAND, args -> active)) {
            speech.setEnabled(true);
            speech.speak("Active");
            active.text();
            CountDownLatch returned = new CountDownLatch(1);
            SwingUtilities.invokeLater(() -> { speech.stop(); returned.countDown(); });
            try {
                assertTrue(destroying.await(2, TimeUnit.SECONDS));
                assertTrue(returned.await(1, TimeUnit.SECONDS), "EDT must not wait for termination");
            } finally { release.countDown(); }
            assertTrue(active.done.await(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void replacementWaitsForActualProcessExitWithoutBlockingEdt() throws Exception {
        CountDownLatch terminationRequested = new CountDownLatch(1);
        FakeProcess old = new FakeProcess() {
            @Override public void destroy() {
                // A real destroyForcibly() may return while the OS is still terminating.
                destroyed = true;
                terminationRequested.countDown();
            }
        };
        FakeEngine engine = new FakeEngine();
        AtomicInteger starts = new AtomicInteger();
        try (SpeechService speech = new SpeechService(COMMAND,
                args -> starts.getAndIncrement() == 0 ? old : engine.start(args))) {
            speech.setEnabled(true);
            speech.speak("Old screen");
            assertEquals("Old screen", old.text());
            CountDownLatch returned = new CountDownLatch(1);
            SwingUtilities.invokeLater(() -> {
                speech.replaceWith("New screen");
                returned.countDown();
            });
            try {
                assertTrue(returned.await(1, TimeUnit.SECONDS), "EDT must remain responsive");
                assertTrue(terminationRequested.await(2, TimeUnit.SECONDS));
                assertTrue(old.isAlive(), "Termination request alone does not mean exit");
                assertNull(engine.started.poll(250, TimeUnit.MILLISECONDS),
                        "Replacement must not start while the old process is alive");
                assertEquals(1, starts.get());
            } finally { old.finish(143); }
            FakeProcess replacement = engine.next();
            assertEquals("New screen", replacement.text());
            assertFalse(old.isAlive());
            assertEquals(2, starts.get());
            replacement.finish(0);
        } finally { old.finish(143); }
    }

    @Test
    void cleanupRecoversIfWaitForThrowsAfterProcessExited() throws Exception {
        FakeProcess old = new FakeProcess() {
            @Override public int waitFor() { throw new UnsupportedOperationException(); }
        };
        FakeEngine engine = new FakeEngine();
        AtomicInteger starts = new AtomicInteger();
        try (SpeechService speech = new SpeechService(COMMAND,
                args -> starts.getAndIncrement() == 0 ? old : engine.start(args))) {
            speech.setEnabled(true);
            speech.speak("Old screen");
            assertEquals("Old screen", old.text());
            speech.replaceWith("New screen");
            FakeProcess replacement = engine.next();
            assertEquals("New screen", replacement.text());
            assertFalse(old.isAlive());
            replacement.finish(0);
        }
    }

    @Test
    void unconfirmedTerminationDisablesPlaybackEvenAfterToggle() throws Exception {
        FakeProcess old = new FakeProcess() {
            @Override public void destroy() { destroyed = true; }
            @Override public int waitFor() { throw new UnsupportedOperationException(); }
        };
        FakeEngine engine = new FakeEngine();
        AtomicInteger starts = new AtomicInteger();
        try (SpeechService speech = new SpeechService(COMMAND,
                args -> starts.getAndIncrement() == 0 ? old : engine.start(args))) {
            speech.setEnabled(true);
            speech.speak("Old screen");
            assertEquals("Old screen", old.text());
            speech.replaceWith("New screen");
            awaitUnavailable(speech);
            speech.setEnabled(false);
            speech.setEnabled(true);
            assertFalse(speech.isAvailable());
            speech.speak("Must not overlap");
            assertNull(engine.started.poll(250, TimeUnit.MILLISECONDS));
            assertEquals(1, starts.get());
        } finally { old.finish(143); }
    }

    private static void awaitUnavailable(SpeechService speech) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (speech.isAvailable() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertFalse(speech.isAvailable());
        assertTrue(speech.getStatusMessage().contains("On-screen text"));
    }

    @Test void coordinatorCancelsPendingNarrationWhileSoundReleaseIsDelayed(@TempDir Path dir) throws Exception {
        FakeEngine engine = new FakeEngine();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch releasing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (SpeechService speech = new SpeechService(COMMAND, engine);
             SoundService sound = new SoundService((cue, pcm) -> new SoundService.Playback() {
                 public void start() { started.countDown(); }
                 public void close() {
                     releasing.countDown();
                     try { release.await(5, TimeUnit.SECONDS); }
                     catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                 }
             })) {
            Model.AccessProfile audible = new Model.AccessProfile(100, 100,
                    Model.AccessProfile.ColorMode.STANDARD, false, false, true, true, false,
                    Model.AccessProfile.TimingMode.STANDARD);
            Model.AccessProfile narrated = new Model.AccessProfile(100, 100,
                    Model.AccessProfile.ColorMode.STANDARD, false, true, true, true, false,
                    Model.AccessProfile.TimingMode.STANDARD);
            AccessibilityCoordinator coordinator = new AccessibilityCoordinator(
                    new Model.AccessibilityPreferences(dir.resolve("access.properties")), speech, sound);
            javax.swing.JPanel panel = new javax.swing.JPanel();
            try {
                coordinator.applyTo(panel, audible);
                sound.play(Model.BonusContracts.EventKind.CAPTURE);
                assertTrue(started.await(5, TimeUnit.SECONDS));
                coordinator.applyTo(panel, narrated);
                assertTrue(releasing.await(5, TimeUnit.SECONDS));
                coordinator.narrateText("Obsolete first request");
                coordinator.narrateText("Obsolete replacement");
                coordinator.applyTo(panel, audible);
                coordinator.applyTo(panel, narrated);
                coordinator.narrateText("Current question");
                release.countDown();
                FakeProcess current = engine.next();
                assertEquals("Current question", current.text());
                current.finish(0);
                assertNull(engine.started.poll(150, TimeUnit.MILLISECONDS));
            } finally { release.countDown(); }
        }
    }

    private static final class FakeEngine implements SpeechService.ProcessStarter {
        final BlockingQueue<FakeProcess> started = new LinkedBlockingQueue<>();
        @Override public Process start(List<String> arguments) {
            assertEquals(COMMAND.arguments(), arguments);
            FakeProcess process = new FakeProcess();
            started.add(process);
            return process;
        }
        FakeProcess next() throws InterruptedException {
            FakeProcess process = started.poll(2, TimeUnit.SECONDS);
            assertNotNull(process, "Expected speech process");
            return process;
        }
    }

    private static class FakeProcess extends Process {
        final CountDownLatch inputClosed = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final ByteArrayOutputStream data = new ByteArrayOutputStream() {
            @Override public void close() { inputClosed.countDown(); }
        };
        volatile boolean destroyed;
        volatile int exitCode;

        String text() throws InterruptedException {
            assertTrue(inputClosed.await(2, TimeUnit.SECONDS));
            return data.toString(StandardCharsets.UTF_8);
        }
        synchronized void finish(int code) {
            if (done.getCount() == 0) return;
            exitCode = code;
            done.countDown();
        }
        @Override public OutputStream getOutputStream() { return data; }
        @Override public InputStream getInputStream() { return InputStream.nullInputStream(); }
        @Override public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        @Override public int waitFor() throws InterruptedException { done.await(); return exitCode; }
        @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            return done.await(timeout, unit);
        }
        @Override public int exitValue() {
            if (done.getCount() != 0) throw new IllegalThreadStateException();
            return exitCode;
        }
        @Override public boolean isAlive() { return done.getCount() != 0; }
        @Override public void destroy() { destroyed = true; finish(143); }
        @Override public Process destroyForcibly() { destroy(); return this; }
    }
}
