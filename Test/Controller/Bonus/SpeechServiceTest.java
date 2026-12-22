package Controller.Bonus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.swing.SwingUtilities;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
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
            assertTrue(first.destroyed);
            speech.speak("After stop");
            FakeProcess second = engine.next();
            assertEquals("After stop", second.text());
            speech.speak("Dropped by disable");
            speech.setEnabled(false);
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
                try {
                    if (!release.await(4, TimeUnit.SECONDS)) throw new IOException("Test release timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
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
            } finally {
                release.countDown();
            }
            FakeProcess current = engine.next();
            assertEquals("Current", current.text());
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
        try (SpeechService speech = new SpeechService(null, args -> {
            fail("No process should start without an engine");
            return null;
        })) {
            assertFalse(speech.isAvailable());
            assertTrue(speech.getStatusMessage().contains("On-screen text"));
            speech.setEnabled(true);
            speech.speak("Question");
            speech.replaceWith("New question");
            assertFalse(speech.isAvailable());
        }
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
        assertTrue(mac.arguments().containsAll(List.of("-v", "Samantha")));
        assertTrue(linux.arguments().containsAll(List.of("-v", "en", "--stdin")));
    }

    private static void awaitUnavailable(SpeechService speech) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (speech.isAvailable() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertFalse(speech.isAvailable());
        assertTrue(speech.getStatusMessage().contains("On-screen text"));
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

    private static final class FakeProcess extends Process {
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
