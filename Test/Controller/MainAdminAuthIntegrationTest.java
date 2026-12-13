package Controller;

import Model.AdminAuthConfig;
import Model.AdminAuthService;
import Model.AdminSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies the actual startup configuration loader, not a duplicate parser. */
class MainAdminAuthIntegrationTest {
    @TempDir Path temp;

    @Test void defaultSetupAndStartupShareConfiguration() {
        String oldHome = System.getProperty("user.home");
        String oldOverride = System.getProperty("tigger.dataDir");
        try {
            System.setProperty("user.home", temp.toString());
            System.clearProperty("tigger.dataDir");
            assertEquals(temp.resolve(".tigger/admin.properties"), AdminAuthConfig.getDefaultPath());
            assertNull(Main.loadAdminAuth());
            AdminAuthConfig.initialize("test-only-password".toCharArray());
            assertTrue(Files.isRegularFile(AdminAuthConfig.getDefaultPath()));
            assertAuthenticationWorks();
        } finally {
            restore("user.home", oldHome);
            restore("tigger.dataDir", oldOverride);
        }
    }

    @Test void overrideSetupAndStartupShareConfiguration() throws Exception {
        String oldOverride = System.getProperty("tigger.dataDir");
        try {
            Path directory = temp.resolve("custom config with spaces");
            System.setProperty("tigger.dataDir", directory.toString());
            assertEquals(directory.resolve("admin.properties"), AdminAuthConfig.getDefaultPath());
            assertNull(Main.loadAdminAuth());
            AdminAuthConfig.initialize("test-only-password".toCharArray());
            assertTrue(Files.isRegularFile(directory.resolve("admin.properties")));
            assertAuthenticationWorks();
            Files.writeString(AdminAuthConfig.getDefaultPath(), "invalid configuration");
            assertNull(Main.loadAdminAuth());
        } finally {
            restore("tigger.dataDir", oldOverride);
        }
    }

    @Test void startupRejectsParametersThatOldParserAccepted() throws Exception {
        String oldOverride = System.getProperty("tigger.dataDir");
        try {
            System.setProperty("tigger.dataDir", temp.toString());
            Properties properties = new Properties();
            properties.setProperty("hash", Base64.getEncoder().encodeToString(new byte[32]));
            properties.setProperty("salt", Base64.getEncoder().encodeToString(new byte[16]));
            properties.setProperty("iterations", "1");
            try (var out = Files.newOutputStream(AdminAuthConfig.getDefaultPath())) {
                properties.store(out, null);
            }
            assertNull(Main.loadAdminAuth());
        } finally {
            restore("tigger.dataDir", oldOverride);
        }
    }

    @Test void invalidOverrideDoesNotPreventStartup() {
        String oldOverride = System.getProperty("tigger.dataDir");
        try {
            System.setProperty("tigger.dataDir", "invalid\0path");
            assertNull(Main.loadAdminAuth());
        } finally {
            restore("tigger.dataDir", oldOverride);
        }
    }

    private static void assertAuthenticationWorks() {
        AdminAuthService auth = Main.loadAdminAuth();
        assertNotNull(auth);
        assertTrue(auth.authenticate("wrong-password".toCharArray()).isEmpty());
        AdminSession session = auth.authenticate("test-only-password".toCharArray()).orElseThrow();
        assertTrue(auth.isAuthorized(session));
        auth.logout(session);
        assertFalse(auth.isAuthorized(session));
    }

    private static void restore(String property, String value) {
        if (value == null) System.clearProperty(property);
        else System.setProperty(property, value);
    }
}
