package Model;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Optional;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Authenticates administrators and manages the active session.
 */
public final class AdminAuthService {

    private final byte[] passwordHash;
    private final byte[] salt;
    private final int iterations;

    private volatile AdminSession activeSession;

    public AdminAuthService(byte[] hash, byte[] salt, int iterations) {

        if (hash == null || hash.length == 0
                || hash.length > Integer.MAX_VALUE / 8
                || salt == null || salt.length == 0
                || iterations <= 0) {

            throw new IllegalArgumentException(
                    "Invalid administrator authentication configuration.");
        }

        this.passwordHash = hash.clone();
        this.salt = salt.clone();
        this.iterations = iterations;
    }

    public synchronized Optional<AdminSession> authenticate(
            char[] password) {

        byte[] derivedHash = null;

        try {
            if (password == null || password.length == 0) {
                return Optional.empty();
            }

            derivedHash = deriveHash(password);

            if (!MessageDigest.isEqual(passwordHash, derivedHash)) {
                return Optional.empty();
            }

            if (activeSession != null) {
                activeSession.invalidate();
            }

            activeSession = new AdminSession();

            return Optional.of(activeSession);

        } finally {

            if (password != null) {
                Arrays.fill(password, '\0');
            }

            if (derivedHash != null) {
                Arrays.fill(derivedHash, (byte) 0);
            }
        }
    }

    public synchronized boolean isAuthorized(AdminSession session) {

        return session != null
                && session == activeSession
                && session.isAuthenticated();
    }

    public void requireAuthorized(AdminSession session) {

        if (!isAuthorized(session)) {
            throw new SecurityException(
                    "Administrator session is not authorized.");
        }
    }

    public synchronized void logout(AdminSession session) {

        if (session != null && session == activeSession) {
            session.invalidate();
            activeSession = null;
        }
    }

    private byte[] deriveHash(char[] password) {

        PBEKeySpec specification = new PBEKeySpec(
                password,
                salt,
                iterations,
                passwordHash.length * 8);

        try {

            SecretKeyFactory factory =
                    SecretKeyFactory.getInstance(
                            "PBKDF2WithHmacSHA256");

            return factory.generateSecret(specification)
                    .getEncoded();

        } catch (GeneralSecurityException failure) {

            throw new IllegalStateException(
                    "Administrator authentication is unavailable.",
                    failure);

        } finally {
            specification.clearPassword();
        }
    }
}