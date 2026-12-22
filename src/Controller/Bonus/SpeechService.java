package Controller.Bonus;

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
    private final Queue<String> queue = new ArrayDeque<>();
    private final Command command;
    private final ProcessStarter starter;
    private boolean enabled;
    private boolean closed;
    private boolean draining;
    private long generation;
    private volatile Process activeProcess;
    private volatile boolean available;
    private volatile String statusMessage;

    public SpeechService() {
        this(detectCommand(), SpeechService::startProcess);
    }

    // Injectable process boundary for deterministic tests without a sound device.
    SpeechService(Command command, ProcessStarter starter) {
        this.command = command;
        this.starter = starter;
        available = command != null;
        statusMessage = available ? "English narration engine detected." : UNAVAILABLE;
    }

    /** Engine detected and no playback failure reported; actual voice/device is checked on playback. */
    public boolean isAvailable() { return available; }

    /** Suitable for an accessible status label when an engine or voice is missing. */
    public String getStatusMessage() { return statusMessage; }

    public synchronized void setEnabled(boolean enabled) {
        if (closed) return;
        this.enabled = enabled;
        if (!enabled) cancelPending();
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
        if (activeProcess != null) activeProcess.destroyForcibly();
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
        Process process = null;
        try {
            process = starter.start(command.arguments());
            synchronized (this) {
                // A stop/replace/close could have occurred while the process was starting.
                if (closed || ticket != generation) {
                    process.destroyForcibly();
                    return;
                }
                activeProcess = process;
            }
            try (OutputStream input = process.getOutputStream()) {
                input.write(command.encode(text));
            }
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                reportFailure(ticket);
            } else if (process.exitValue() != 0) {
                reportFailure(ticket);
            }
        } catch (IOException | RuntimeException exception) {
            if (process != null) process.destroyForcibly();
            reportFailure(ticket);
        } catch (InterruptedException exception) {
            if (process != null) process.destroyForcibly();
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                if (activeProcess == process) activeProcess = null;
            }
        }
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
        // With no positional text or file, say reads the text from stdin.
        return new Command(List.of(executable.toString(), "-v", "Samantha"), false);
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
