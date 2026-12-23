package Model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class AccessibilityPreferencesAtomicTest {
    @TempDir Path directory;

    @Test
    void unsupportedReplacementPreservesExistingFileAndRemovesTemporaryFile() throws Exception {
        Path file = directory.resolve("accessibility.properties");
        AccessProfile original = AccessProfile.defaults().withTextPercent(175);
        new AccessibilityPreferences(file).save(original);
        byte[] before = Files.readAllBytes(file);
        AccessibilityPreferences prefs = new AccessibilityPreferences(file, (temp, target) -> {
            assertTrue(Files.exists(temp));
            assertEquals(file, target);
            throw new AtomicMoveNotSupportedException(temp.toString(), target.toString(), "simulated");
        });
        assertEquals(original, prefs.load());
        StorageException failure = assertThrows(StorageException.class,
                () -> prefs.save(AccessProfile.defaults()));
        assertTrue(failure.getMessage().contains("atomic"));
        assertEquals(original, prefs.current());
        assertArrayEquals(before, Files.readAllBytes(file));
        try (var files = Files.list(directory)) {
            assertEquals(java.util.List.of(file), files.toList());
        }
    }
}
