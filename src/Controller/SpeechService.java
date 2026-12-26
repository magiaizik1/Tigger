package Controller;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Optional, offline English narration. All speech I/O runs off the Swing EDT. */
public final class SpeechService implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(SpeechService.class.getName());
    private static final String UNAVAILABLE = "English narration is unavailable. "
            + "Install an English system voice or eSpeak on Linux. On-screen text remains available.";
    // The script is constant. The spoken text is data on stdin, never PowerShell source.
    private static final String WINDOWS_SCRIPT = """
            $ErrorActionPreference = 'Stop'
            Add-Type -AssemblyName System.Speech
            $synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
            try {
                $voice = $synth.GetInstalledVoices() | Where-Object {
                    $_.Enabled -and $_.VoiceInfo.Culture.TwoLetterISOLanguageName -eq 'en'
                } | Select-Object -First 1
                if ($null -eq $voice) { throw 'No English voice installed' }
                $synth.SelectVoice($voice.VoiceInfo.Name)
                $data = [Console]::In.ReadToEnd()
                $text = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($data))
                $synth.Speak($text)
            } finally { $synth.Dispose() }
            """;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "tigger-narration");
        thread.setDaemon(true);
        return thread;
    });
    // A cancellable worker isolates native I/O from the EDT. The serial drain
    // may start another playback only after the previous process has stopped.
    private final long timeoutMillis;
    private final Queue<String> queue = new ArrayDeque<>();
    private final Command command;
    private final ProcessStarter starter;
    private boolean enabled;
    private boolean closed;
    private boolean draining;
    private boolean terminationUnconfirmed;
    private long generation;
    private Playback activePlayback;
    private volatile boolean available;
    private volatile String statusMessage;

    public SpeechService() {
        this(detectCommand(), SpeechService::startProcess);
    }

    // Injectable process boundary for deterministic tests without a sound device.
    SpeechService(Command command, ProcessStarter starter) {
        this(command, starter, TimeUnit.SECONDS.toMillis(120));
    }

    SpeechService(Command command, ProcessStarter starter, long timeoutMillis) {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("Playback timeout must be positive.");
        this.command = command;
        this.starter = starter;
        this.timeoutMillis = timeoutMillis;
        available = command != null;
        statusMessage = available ? "English narration engine detected." : UNAVAILABLE;
    }

    /** Engine detected and no playback failure reported; actual voice/device is checked on playback. */
    public boolean isAvailable() { return available; }

    /** Suitable for an accessible status label when an engine or voice is missing. */
    public String getStatusMessage() { return statusMessage; }

    public synchronized void setEnabled(boolean enabled) {
        if (closed) return;
        boolean retry = enabled && !this.enabled && command != null && !available && !terminationUnconfirmed;
        this.enabled = enabled;
        if (!enabled) cancelPending();
        else if (retry) {
            available = true;
            statusMessage = "English narration engine detected. Retrying playback.";
        }
    }

    public synchronized void speak(String text) {
        if (!canSpeak(text)) return;
        queue.add(text);
        scheduleDrain();
    }

    /** Discards queued and currently spoken text, e.g. when navigating to another screen. */
    public synchronized void replaceWith(String text) {
        cancelPending();
        if (!canSpeak(text)) return;
        queue.add(text);
        scheduleDrain();
    }

    public synchronized void stop() {
        cancelPending();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        enabled = false;
        statusMessage = "Narration service closed.";
        available = false;
        cancelPending();
        executor.shutdownNow();
    }

    private boolean canSpeak(String text) {
        return !closed && enabled && available && text != null && !text.isBlank();
    }

    // Caller holds this monitor. No process I/O or waitFor is done under the monitor.
    private void cancelPending() {
        generation++;
        queue.clear();
        if (activePlayback != null) activePlayback.cancel();
    }

    private void scheduleDrain() {
        if (!draining) {
            draining = true;
            executor.execute(this::drain);
        }
    }

    private void drain() {
        while (true) {
            String text;
            long ticket;
            synchronized (this) {
                if (closed || !enabled || !available || queue.isEmpty()) {
                    draining = false;
                    return;
                }
                text = queue.remove();
                ticket = generation;
            }
            play(text, ticket);
        }
    }

    private void play(String text, long ticket) {
        Playback playback = new Playback(text);
        synchronized (this) {
            if (closed || ticket != generation) return;
            activePlayback = playback;
        }
        try {
            Thread.startVirtualThread(playback::run);
            if (!playback.task.get(timeoutMillis, TimeUnit.MILLISECONDS)) reportFailure(ticket);
        } catch (CancellationException ignored) {
            // Navigation, disable or close cancelled this operation.
        } catch (ExecutionException | TimeoutException failure) {
            playback.cancel();
            reportFailure(ticket);
        } catch (InterruptedException failure) {
            playback.cancel();
            Thread.currentThread().interrupt();
        } finally {
            // FutureTask cancellation is immediate; it does not confirm process exit.
            // Wait only on the serial background drain, never on the EDT or under a monitor.
            try { playback.stopped.await(); }
            catch (InterruptedException failure) { Thread.currentThread().interrupt(); }
            synchronized (this) {
                if (activePlayback == playback) activePlayback = null;
            }
        }
    }

    private final class Playback {
        private final FutureTask<Boolean> task;
        private final CountDownLatch stopped = new CountDownLatch(1);
        private Process process;
        private boolean cancelled;
        private boolean cleanupScheduled;

        Playback(String text) {
            task = new FutureTask<>(() -> {
                Process started = starter.start(command.arguments());
                synchronized (this) {
                    process = started;
                    if (cancelled) {
                        scheduleCleanup();
                        return false;
                    }
                }
                boolean success = false;
                try {
                    try (OutputStream input = started.getOutputStream()) {
                        input.write(command.encode(text));
                    }
                    success = started.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
                            && started.exitValue() == 0;
                    return success;
                } finally {
                    if (success) stopped.countDown();
                    else {
                        synchronized (this) { scheduleCleanup(); }
                    }
                }
            });
        }

        void run() {
            try { task.run(); }
            finally {
                // Includes cancellation before launch, failed launch and an interrupted
                // starter that never returned a process. A delayed starter must resolve
                // before we can know whether it launched an obsolete process.
                synchronized (this) {
                    if (process == null) stopped.countDown();
                }
            }
        }

        synchronized void cancel() {
            cancelled = true;
            task.cancel(true);
            scheduleCleanup();
        }

        // Never destroy a process, close pipes or wait for it on the caller's thread.
        private void scheduleCleanup() {
            if (process == null || cleanupScheduled) return;
            cleanupScheduled = true;
            Process doomed = process;
            Thread.startVirtualThread(() -> {
                try {
                    try { doomed.descendants().forEach(ProcessHandle::destroyForcibly); }
                    catch (RuntimeException ignored) { /* descendant access may be unavailable */ }
                    doomed.destroyForcibly();
                } catch (RuntimeException failure) {
                    LOG.fine("Unable to terminate narration process.");
                }
                // destroyForcibly may return before the process has really exited.
                // Keep the gate closed even if termination failed and the process is alive.
                try {
                    for (;;) {
                        try { doomed.waitFor(); break; }
                        catch (InterruptedException ignored) { /* cleanup must confirm exit */ }
                    }
                    stopped.countDown();
                } catch (RuntimeException failure) {
                    // Some process adapters throw from waitFor despite having exited.
                    // Release the gate only after independently confirming exit;
                    // otherwise fail closed rather than start overlapping speech.
                    boolean exited = false;
                    try { exited = !doomed.isAlive(); }
                    catch (RuntimeException ignored) { }
                    if (!exited) markTerminationUnconfirmed();
                    stopped.countDown();
                } finally {
                    try { doomed.getOutputStream().close(); } catch (IOException | RuntimeException ignored) { }
                    try { doomed.getInputStream().close(); } catch (IOException | RuntimeException ignored) { }
                    try { doomed.getErrorStream().close(); } catch (IOException | RuntimeException ignored) { }
                }
            });
        }
    }

    private synchronized void markTerminationUnconfirmed() {
        terminationUnconfirmed = true;
        available = false;
        queue.clear();
        if (!closed) statusMessage = UNAVAILABLE;
        LOG.warning("Unable to confirm narration process termination.");
    }

    private synchronized void reportFailure(long ticket) {
        if (closed || ticket != generation) return; // Cancellation is not a playback failure.
        statusMessage = UNAVAILABLE;
        available = false;
        queue.clear();
        LOG.warning(UNAVAILABLE); // Never log the narrated content.
    }

    private static Process startProcess(List<String> arguments) throws IOException {
        return new ProcessBuilder(arguments)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    private static Command detectCommand() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.startsWith("windows")) {
                String root = System.getenv("SystemRoot");
                if (root == null) return null;
                Path powershell = Path.of(root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
                return executable(powershell) ? windowsCommand(powershell) : null;
            }
            if (os.startsWith("mac")) {
                Path say = Path.of("/usr/bin/say");
                return executable(say) ? macCommand(say) : null;
            }
            if (os.startsWith("linux")) {
                String path = System.getenv("PATH");
                if (path == null) return null;
                for (String engine : List.of("espeak-ng", "espeak")) {
                    for (String directory : path.split(java.io.File.pathSeparator)) {
                        if (directory.isBlank()) continue;
                        Path base = Path.of(directory);
                        if (!base.isAbsolute()) continue;
                        Path candidate = base.resolve(engine);
                        if (executable(candidate)) return linuxCommand(candidate);
                    }
                }
            }
        } catch (RuntimeException exception) {
            LOG.fine("Could not detect a local narration engine.");
        }
        return null;
    }

    private static boolean executable(Path path) {
        return Files.isRegularFile(path) && Files.isExecutable(path);
    }

    static Command windowsCommand(Path executable) {
        String encoded = Base64.getEncoder().encodeToString(WINDOWS_SCRIPT.getBytes(StandardCharsets.UTF_16LE));
        return new Command(List.of(executable.toString(), "-NoProfile", "-NonInteractive",
                "-EncodedCommand", encoded), true);
    }

    static Command macCommand(Path executable) {
        // Enumerate installed voices at playback time, not on the EDT. The fixed script
        // selects an English locale and forwards the original stdin to say as data.
        String script = """
                voice=$("$1" -v '?' | /usr/bin/awk '
                    match($0, /[[:space:]]+en[_-][A-Za-z]+[[:space:]]+#/) {
                        name=substr($0,1,RSTART-1); sub(/[[:space:]]+$/, "", name);
                        print name; exit
                    }')
                [ -n "$voice" ] || exit 1
                exec "$1" -v "$voice"
                """;
        return new Command(List.of("/bin/sh", "-c", script, "tigger-say", executable.toString()), false);
    }

    static Command linuxCommand(Path executable) {
        return new Command(List.of(executable.toString(), "-v", "en", "-b", "1", "--stdin"), false);
    }

    record Command(List<String> arguments, boolean base64Input) {
        Command { arguments = List.copyOf(arguments); }

        byte[] encode(String text) {
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            return base64Input ? Base64.getEncoder().encode(utf8) : utf8;
        }
    }

    @FunctionalInterface
    interface ProcessStarter {
        Process start(List<String> arguments) throws IOException;
    }
}
