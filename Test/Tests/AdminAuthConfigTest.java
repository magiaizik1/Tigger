package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.AdminAuthConfig;
import Model.AdminAuthService;
import Model.AdminSession;
import Model.StorageException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.UnaryOperator;

class AdminAuthConfigTest {

    @TempDir
    Path tempDirectory;

    private Path configPath;
    private char[] password;
    private AdminSession session;

    @BeforeEach
    void setUp() {
        configPath = tempDirectory.resolve("admin.properties");
        password = "TestPassword123".toCharArray();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.invalidate();
        }

        Arrays.fill(password, '\0');
    }

    private void initializeConfig() {
        AdminAuthConfig.initialize(configPath, password.clone());
    }

    private Properties readProperties() throws Exception {
        Properties properties = new Properties();

        try (var input = Files.newInputStream(configPath)) {
            properties.load(input);
        }

        return properties;
    }

    private void writeProperties(Properties properties)
            throws Exception {

        try (var output = Files.newOutputStream(configPath)) {
            properties.store(output, null);
        }
    }

    @Test
    void initializationCreatesConfigurationFile() {

        initializeConfig();

        assertTrue(Files.isRegularFile(configPath));
    }

    @Test
    void validConfigurationCanBeLoaded() {

        initializeConfig();

        assertTrue(AdminAuthConfig.load(configPath).isPresent());
    }

    @Test
    void loadedConfigurationAcceptsCorrectPassword() {

        initializeConfig();

        AdminAuthService service = AdminAuthConfig
                .load(configPath)
                .orElseThrow();

        session = service.authenticate(password.clone())
                .orElseThrow();

        assertTrue(service.isAuthorized(session));
    }

    @Test
    void loadedConfigurationRejectsIncorrectPassword() {

        initializeConfig();

        AdminAuthService service = AdminAuthConfig
                .load(configPath)
                .orElseThrow();

        assertTrue(service.authenticate(
                "WrongPassword".toCharArray()).isEmpty());
    }

    @Test
    void missingConfigurationReturnsEmpty() {

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void emptyConfigurationReturnsEmpty() throws Exception {

        Files.createFile(configPath);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void corruptedConfigurationReturnsEmpty() throws Exception {

        Files.writeString(configPath, "Invalid configuration");

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void missingHashIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.remove("hash");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void missingSaltIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.remove("salt");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void missingIterationsAreRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.remove("iterations");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void invalidHashEncodingIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("hash", "%%%");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void invalidSaltEncodingIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("salt", "%%%");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void invalidHashLengthIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("hash", "AQID");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void invalidSaltLengthIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("salt", "AQID");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void nonNumericIterationsAreRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("iterations", "invalid");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void zeroIterationsAreRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("iterations", "0");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void negativeIterationsAreRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("iterations", "-1");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void unsupportedIterationCountIsRejected() throws Exception {

        initializeConfig();

        Properties properties = readProperties();
        properties.setProperty("iterations", "1000");
        writeProperties(properties);

        assertTrue(AdminAuthConfig.load(configPath).isEmpty());
    }

    @Test
    void nullPasswordIsRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> AdminAuthConfig.initialize(configPath, null));

        assertFalse(Files.exists(configPath));
    }

    @Test
    void emptyPasswordIsRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> AdminAuthConfig.initialize(
                        configPath, new char[0]));

        assertFalse(Files.exists(configPath));
    }

    @Test
    void passwordArrayIsClearedAfterInitialization() {

        char[] input = password.clone();

        AdminAuthConfig.initialize(configPath, input);

        assertArrayEquals(new char[input.length], input);
    }

    @Test
    void existingConfigurationCannotBeOverwritten() {

        initializeConfig();

        assertThrows(StorageException.class,
                () -> AdminAuthConfig.initialize(
                        configPath,
                        "AnotherPassword".toCharArray()));
    }

    @Test
    void failedInitializationPreservesExistingConfiguration()
            throws Exception {

        initializeConfig();

        byte[] original = Files.readAllBytes(configPath);

        assertThrows(StorageException.class,
                () -> AdminAuthConfig.initialize(
                        configPath,
                        "AnotherPassword".toCharArray()));

        assertArrayEquals(original,
                Files.readAllBytes(configPath));
    }

    @Test
    void passwordArrayIsClearedAfterFailedInitialization() {

        initializeConfig();

        char[] input = "AnotherPassword".toCharArray();

        assertThrows(StorageException.class,
                () -> AdminAuthConfig.initialize(configPath, input));

        assertArrayEquals(new char[input.length], input);
    }

    @Test
    void configurationDoesNotContainPlainTextPassword()
            throws Exception {

        initializeConfig();

        String content = Files.readString(configPath);

        assertFalse(content.contains(new String(password)));
    }

    @Test
    void separateConfigurationsUseDifferentSalts()
            throws Exception {

        initializeConfig();

        Path secondPath = tempDirectory.resolve("second.properties");

        AdminAuthConfig.initialize(secondPath, password.clone());

        Properties first = readProperties();
        Properties second = new Properties();

        try (var input = Files.newInputStream(secondPath)) {
            second.load(input);
        }

        assertNotEquals(first.getProperty("salt"),
                second.getProperty("salt"));
    }

    @Test
    void initializationCreatesMissingParentDirectories() {

        Path nestedPath = tempDirectory
                .resolve("nested")
                .resolve("config")
                .resolve("admin.properties");

        AdminAuthConfig.initialize(nestedPath, password.clone());

        assertTrue(Files.isRegularFile(nestedPath));
    }
    @Test
    void failedWriteRemovesIncompleteConfigurationAndAllowsRetry()
            throws Exception {

        Method initialize = AdminAuthConfig.class.getDeclaredMethod(
                "initialize",
                Path.class,
                char[].class,
                UnaryOperator.class);

        initialize.setAccessible(true);

        UnaryOperator<OutputStream> failingWrapper =
                output -> new FilterOutputStream(output) {

                    @Override
                    public void write(int value) throws IOException {

                        out.write(value);

                        throw new IOException(
                                "Simulated configuration write failure.");
                    }

                    @Override
                    public void write(
                            byte[] data, int offset, int length)
                            throws IOException {

                        if (length > 0) {
                            write(data[offset]);
                        }
                    }
                };

        char[] input = password.clone();

        InvocationTargetException failure = assertThrows(
                InvocationTargetException.class,
                () -> initialize.invoke(
                        null, configPath, input, failingWrapper));

        StorageException storageFailure = assertInstanceOf(
                StorageException.class,
                failure.getCause());

        assertInstanceOf(
                IOException.class,
                storageFailure.getCause());

        assertFalse(Files.exists(configPath));

        assertArrayEquals(new char[input.length], input);

        assertDoesNotThrow(this::initializeConfig);

        assertTrue(Files.isRegularFile(configPath));

        AdminAuthService service = AdminAuthConfig
                .load(configPath)
                .orElseThrow();

        session = service.authenticate(password.clone())
                .orElseThrow();

        assertTrue(service.isAuthorized(session));
    }
    @Test
    void defaultConfigurationPathUsesUserHome() {

        String previous = System.getProperty("tigger.dataDir");

        try {

            System.clearProperty("tigger.dataDir");

            assertEquals(
                    Path.of(
                            System.getProperty("user.home"),
                            ".tigger",
                            "admin.properties"),
                    AdminAuthConfig.getDefaultPath());

        } finally {

            if (previous == null) {
                System.clearProperty("tigger.dataDir");
            } else {
                System.setProperty("tigger.dataDir", previous);
            }
        }
    }

    @Test
    void customDataDirectorySupportsInitializationAndLoading() {

        String previous = System.getProperty("tigger.dataDir");

        Path directory = configPath.getParent()
                .resolve("custom admin directory");

        try {

            System.setProperty(
                    "tigger.dataDir",
                    directory.toString());

            Path expectedPath =
                    directory.resolve("admin.properties");

            assertEquals(
                    expectedPath,
                    AdminAuthConfig.getDefaultPath());

            AdminAuthConfig.initialize(password.clone());

            assertTrue(Files.isRegularFile(expectedPath));

            AdminAuthService service =
                    AdminAuthConfig.load().orElseThrow();

            session = service.authenticate(password.clone())
                    .orElseThrow();

            assertTrue(service.isAuthorized(session));

        } finally {

            if (previous == null) {
                System.clearProperty("tigger.dataDir");
            } else {
                System.setProperty("tigger.dataDir", previous);
            }
        }
    }
}