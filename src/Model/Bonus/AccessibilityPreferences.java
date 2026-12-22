package Model.Bonus;

import Model.StorageException;
import Model.Bonus.AccessProfile.ColorMode;
import Model.Bonus.AccessProfile.TimingMode;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Properties;
import java.util.logging.Logger;

/** Persists one local user's accessibility preferences, independently of gameplay. */
public final class AccessibilityPreferences {
    private static final Logger LOGGER = Logger.getLogger(AccessibilityPreferences.class.getName());
    private static final String VERSION = "1";

    private final Path file;
    private AccessProfile current = AccessProfile.defaults();

    public AccessibilityPreferences(Path file) {
        this.file = Objects.requireNonNull(file, "Preference file is required.")
                .toAbsolutePath().normalize();
        if (this.file.getFileName() == null) {
            throw new IllegalArgumentException("A preference file is required.");
        }
    }

    public synchronized AccessProfile load() {
        try (InputStream input = Files.newInputStream(file)) {
            Properties properties = new Properties();
            properties.load(input);
            if (!VERSION.equals(required(properties, "version"))) {
                throw new IllegalArgumentException("Unsupported preference version.");
            }
            current = new AccessProfile(
                    Integer.parseInt(required(properties, "textPercent")),
                    Integer.parseInt(required(properties, "boardPercent")),
                    ColorMode.valueOf(required(properties, "colorMode")),
                    readBoolean(properties, "highContrast"),
                    readBoolean(properties, "narration"),
                    readBoolean(properties, "sound"),
                    readBoolean(properties, "reducedMotion"),
                    readBoolean(properties, "keyboardHints"),
                    TimingMode.valueOf(required(properties, "timingMode")));
        } catch (NoSuchFileException missing) {
            current = AccessProfile.defaults();
        } catch (IOException | IllegalArgumentException | SecurityException failure) {
            current = AccessProfile.defaults();
            LOGGER.warning("Unable to load accessibility preferences. Using defaults.");
        }
        return current;
    }

    public synchronized void save(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile is required.");
        Properties properties = new Properties();
        properties.setProperty("version", VERSION);
        properties.setProperty("textPercent", Integer.toString(profile.textPercent()));
        properties.setProperty("boardPercent", Integer.toString(profile.boardPercent()));
        properties.setProperty("colorMode", profile.colorMode().name());
        properties.setProperty("highContrast", Boolean.toString(profile.highContrast()));
        properties.setProperty("narration", Boolean.toString(profile.narration()));
        properties.setProperty("sound", Boolean.toString(profile.sound()));
        properties.setProperty("reducedMotion", Boolean.toString(profile.reducedMotion()));
        properties.setProperty("keyboardHints", Boolean.toString(profile.keyboardHints()));
        properties.setProperty("timingMode", profile.timingMode().name());

        Path temporary = null;
        try {
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), ".accessibility-", ".tmp");
            try (OutputStream output = Files.newOutputStream(temporary)) {
                properties.store(output, "TIGGER accessibility preferences");
            }
            // Do not replace the previous file with a non-atomic write.
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            current = profile;
        } catch (IOException | SecurityException failure) {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | SecurityException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw new StorageException("Unable to save accessibility preferences.", failure);
        }
    }

    public synchronized AccessProfile current() {
        return current;
    }

    public synchronized void reset() {
        save(AccessProfile.defaults());
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null) {
            throw new IllegalArgumentException("Missing preference: " + key);
        }
        return value;
    }

    private static boolean readBoolean(Properties properties, String key) {
        String value = required(properties, key);
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Invalid boolean preference: " + key);
        };
    }
}
