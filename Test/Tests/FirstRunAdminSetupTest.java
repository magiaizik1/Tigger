package Tests;

import Model.AdminAuthConfig;
import Model.AdminPasswordSetup;
import Model.AdminSession;
import Model.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class FirstRunAdminSetupTest {

    @TempDir Path directory;

    @Test
    void missingConfigurationDoesNotGrantAdministratorAccess() {
        assertTrue(AdminAuthConfig.load(directory.resolve("admin.properties")).isEmpty());
    }

    @Test
    void setupWithoutTerminalDoesNotCreateConfiguration() throws Exception {
        Path output = directory.resolve("setup-output.txt");
        Path java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        String classpath = Path.of(AdminPasswordSetup.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toString();
        Process process = new ProcessBuilder(java.toString(),
                "-Dtigger.dataDir=" + directory,
                "-cp", classpath, "Model.AdminPasswordSetup")
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            process.getOutputStream().close();
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertTrue(Files.readString(output).contains("system terminal"));
            assertFalse(Files.exists(directory.resolve("admin.properties")));
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Test
    void freshConfigurationSurvivesReloadAndCannotBeOverwritten() throws Exception {
        Path config = directory.resolve("admin.properties");
        char[] password = "isolated-test-only-password".toCharArray();
        char[] other = "different-test-only-password".toCharArray();
        try {
            assertTrue(AdminAuthConfig.load(config).isEmpty());
            AdminAuthConfig.initialize(config, password.clone());
            byte[] initial = Files.readAllBytes(config);
            assertFalse(Files.readString(config).contains(new String(password)));

            var first = AdminAuthConfig.load(config).orElseThrow();
            assertTrue(first.authenticate(other.clone()).isEmpty());
            AdminSession session = first.authenticate(password.clone()).orElseThrow();
            assertTrue(first.isAuthorized(session));
            first.logout(session);
            assertFalse(first.isAuthorized(session));

            assertThrows(StorageException.class,
                    () -> AdminAuthConfig.initialize(config, other.clone()));
            assertArrayEquals(initial, Files.readAllBytes(config));

            var restarted = AdminAuthConfig.load(config).orElseThrow();
            assertTrue(restarted.authenticate(other.clone()).isEmpty());
            AdminSession restartedSession = restarted.authenticate(password.clone()).orElseThrow();
            assertTrue(restarted.isAuthorized(restartedSession));
            restarted.logout(restartedSession);
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(other, '\0');
        }
    }
}
