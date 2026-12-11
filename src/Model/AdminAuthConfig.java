package Model;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.Properties;
import java.util.function.UnaryOperator;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Manages the local administrator authentication configuration.
 * Stores password hashes, salts and hashing parameters without
 * storing plaintext passwords.
 */
public final class AdminAuthConfig {

    private static final int ITERATIONS = 600_000;
    private static final int SALT_LENGTH = 16;
    private static final int HASH_LENGTH = 256;

    private AdminAuthConfig() {
    }

    public static Path getDefaultPath() {
        String override = System.getProperty("tigger.dataDir");
        Path directory = override == null
                ? Path.of(System.getProperty("user.home"), ".tigger")
                : Path.of(override);
        return directory.resolve("admin.properties");
    }

    public static Optional<AdminAuthService> load() {
        try {
            return load(getDefaultPath());
        } catch (IllegalArgumentException | SecurityException failure) {
            // Invalid path overrides must not prevent ordinary gameplay.
            return Optional.empty();
        }
    }

    public static Optional<AdminAuthService> load(Path path) {

        byte[] hash = null;
        byte[] salt = null;

        try {
            Properties properties = new Properties();

            try (InputStream input = Files.newInputStream(path)) {
                properties.load(input);
            }

            hash = Base64.getDecoder().decode(
                    properties.getProperty("hash", ""));

            salt = Base64.getDecoder().decode(
                    properties.getProperty("salt", ""));

            int iterations = Integer.parseInt(
                    properties.getProperty("iterations", ""));

            if (hash.length != HASH_LENGTH / 8
                    || salt.length != SALT_LENGTH
                    || iterations != ITERATIONS) {

                return Optional.empty();
            }

            return Optional.of(
                    new AdminAuthService(hash, salt, iterations));

        } catch (IOException | IllegalArgumentException
                | SecurityException failure) {

            return Optional.empty();

        } finally {

            if (hash != null) {
                Arrays.fill(hash, (byte) 0);
            }

            if (salt != null) {
                Arrays.fill(salt, (byte) 0);
            }
        }
    }

    public static void initialize(char[] password) {
        initialize(getDefaultPath(), password);
    }

    public static void initialize(Path path, char[] password) {
        initialize(path, password, UnaryOperator.identity());
    }

    static void initialize(
            Path path,
            char[] password,
            UnaryOperator<OutputStream> outputWrapper) {

    	byte[] salt = new byte[SALT_LENGTH];
    	byte[] hash = null;
    	PBEKeySpec specification = null;
    	boolean created = false;

        try {
            if (password == null || password.length == 0) {
                throw new IllegalArgumentException(
                        "Administrator password cannot be empty.");
            }

            new SecureRandom().nextBytes(salt);

            specification = new PBEKeySpec(
                    password, salt, ITERATIONS, HASH_LENGTH);

            hash = SecretKeyFactory
                    .getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(specification)
                    .getEncoded();

            Properties properties = new Properties();

            properties.setProperty("hash",
                    Base64.getEncoder().encodeToString(hash));

            properties.setProperty("salt",
                    Base64.getEncoder().encodeToString(salt));

            properties.setProperty("iterations",
                    Integer.toString(ITERATIONS));

            Path parent = path.toAbsolutePath().getParent();

            if (parent != null) {
                Files.createDirectories(parent);
            }

            try (OutputStream output = Files.newOutputStream(
                    path, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {

                created = true;

                properties.store(outputWrapper.apply(output), null);
            }

            } catch (IOException | GeneralSecurityException failure) {

                if (created) {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException | SecurityException cleanupFailure) {
                        failure.addSuppressed(cleanupFailure);
                    }
                }

                throw new StorageException(
                        "Unable to initialize administrator configuration.",
                        failure);

        } finally {

            if (specification != null) {
                specification.clearPassword();
            }

            if (password != null) {
                Arrays.fill(password, '\0');
            }

            if (hash != null) {
                Arrays.fill(hash, (byte) 0);
            }

            Arrays.fill(salt, (byte) 0);
        }
    }
}