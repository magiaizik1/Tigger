package Tests;

import Model.StorageException;
import Model.AccessProfile;
import Model.AccessProfile.ColorMode;
import Model.AccessProfile.TimingMode;
import Model.AccessibilityPreferences;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AccessibilityPreferencesTest {
    @TempDir Path directory;

    private static final AccessProfile CUSTOM = new AccessProfile(175, 200,
            ColorMode.MONOCHROME, true, true, true, true, true, TimingMode.FLEXIBLE);

    @Test
    void missingFileUsesDefaultsWithoutWriting() {
        Path file = directory.resolve("new/accessibility.properties");
        AccessibilityPreferences preferences = new AccessibilityPreferences(file);
        assertEquals(AccessProfile.defaults(), preferences.current());
        assertEquals(AccessProfile.defaults(), preferences.load());
        assertFalse(Files.exists(file));
        assertEquals("", preferences.getLoadWarning());
    }

    @Test
    void savesAllFieldsAndReloadsAfterRestart() throws Exception {
        Path file = directory.resolve("nested/accessibility.properties");
        AccessibilityPreferences preferences = new AccessibilityPreferences(file);
        preferences.save(CUSTOM);
        assertEquals(CUSTOM, preferences.current());
        assertEquals(CUSTOM, new AccessibilityPreferences(file).load());

        Properties stored = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            stored.load(input);
        }
        assertEquals(Set.of("version", "textPercent", "boardPercent", "colorMode",
                "highContrast", "narration", "sound", "reducedMotion",
                "keyboardHints", "timingMode"), stored.stringPropertyNames());
        assertEquals("1", stored.getProperty("version"));
        assertEquals("175", stored.getProperty("textPercent"));
        assertEquals("true", stored.getProperty("sound"));
    }

    @Test
    void replacingAndResettingPreferencesPersistOnRestart() throws Exception {
        Path file = directory.resolve("accessibility.properties");
        AccessibilityPreferences preferences = new AccessibilityPreferences(file);
        preferences.save(CUSTOM);
        AccessProfile updated = CUSTOM.withTextPercent(125).withBoardPercent(100);
        preferences.save(updated);
        assertEquals(updated, new AccessibilityPreferences(file).load());
        preferences.reset();
        assertEquals(AccessProfile.defaults(), preferences.current());
        assertEquals(AccessProfile.defaults(), new AccessibilityPreferences(file).load());
        try (var files = Files.list(directory)) {
            assertEquals(java.util.List.of(file), files.toList());
        }
    }

    @ParameterizedTest
    @CsvSource({"version,2", "textPercent,110", "boardPercent,175",
            "colorMode,UNKNOWN", "timingMode,OTHER", "narration,yes",
            "highContrast,1", "sound,TRUE", "reducedMotion,no", "keyboardHints,invalid"})
    void invalidFieldRestoresAllDefaultsWithoutOverwritingFile(String key, String value)
            throws Exception {
        Path file = directory.resolve("accessibility.properties");
        AccessibilityPreferences preferences = new AccessibilityPreferences(file);
        preferences.save(CUSTOM);
        Properties stored = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            stored.load(input);
        }
        stored.setProperty(key, value);
        try (OutputStream output = Files.newOutputStream(file)) {
            stored.store(output, null);
        }
        byte[] corrupted = Files.readAllBytes(file);
        assertEquals(AccessProfile.defaults(), preferences.load());
        assertEquals(AccessProfile.defaults(), preferences.current());
        assertArrayEquals(corrupted, Files.readAllBytes(file));
        assertFalse(preferences.getLoadWarning().isBlank());
    }

    @Test
    void incompleteAndMalformedFilesFallBackToDefaults() throws Exception {
        Path file = directory.resolve("accessibility.properties");
        Files.writeString(file, "version=1\ntextPercent=125\n");
        AccessibilityPreferences preferences = new AccessibilityPreferences(file);
        assertEquals(AccessProfile.defaults(), preferences.load());
        Files.writeString(file, "version=\\uZZZZ\n");
        assertEquals(AccessProfile.defaults(), preferences.load());
    }

    @Test
    void aFailedSaveDoesNotChangeTheCurrentProfileOrDestroyTheTarget() throws Exception {
        Path file = directory.resolve("accessibility.properties");
        AccessibilityPreferences preferences = new AccessibilityPreferences(file);
        preferences.save(CUSTOM);
        Files.delete(file);
        Files.createDirectory(file);
        Path marker = Files.writeString(file.resolve("keep.txt"), "keep");

        assertThrows(StorageException.class, () -> preferences.save(AccessProfile.defaults()));
        assertEquals(CUSTOM, preferences.current());
        assertEquals("keep", Files.readString(marker));
        try (var files = Files.list(directory)) {
            assertEquals(java.util.List.of(file), files.toList());
        }
    }

    @Test
    void profilesForDifferentFilesRemainIndependent() {
        AccessibilityPreferences first = new AccessibilityPreferences(directory.resolve("first.properties"));
        AccessibilityPreferences second = new AccessibilityPreferences(directory.resolve("second.properties"));
        first.save(CUSTOM);
        second.save(AccessProfile.defaults());
        assertEquals(CUSTOM, first.load());
        assertEquals(AccessProfile.defaults(), second.load());
    }
}
