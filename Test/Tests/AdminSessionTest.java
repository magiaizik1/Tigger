package Tests;

import Model.AdminAuthService;
import Model.AdminSession;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the AdminSession model.
 * Developer: Adi Yedid
 */
class AdminSessionTest {

    private static final int ITERATIONS = 1000;
    private AdminSession session;

    @BeforeEach
    void setUp() throws GeneralSecurityException {
        byte[] salt = {
            1, 2, 3, 4, 5, 6, 7, 8,
            9, 10, 11, 12, 13, 14, 15, 16
        };
        char[] password = "TestPassword123".toCharArray();
        byte[] hash = null;
        PBEKeySpec specification = new PBEKeySpec(
            password, salt, ITERATIONS, 256
        );

        try {
            hash = SecretKeyFactory
                .getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(specification)
                .getEncoded();

            AdminAuthService authService =
                new AdminAuthService(hash, salt, ITERATIONS);

            session = authService.authenticate(password).orElseThrow();
        } finally {
            specification.clearPassword();
            Arrays.fill(password, '\0');
            Arrays.fill(salt, (byte) 0);
            if (hash != null) {
                Arrays.fill(hash, (byte) 0);
            }
        }
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.invalidate();
        }
    }

    // UT-A-14
    @Test
    void newSessionIsAuthenticated() {
        assertTrue(session.isAuthenticated());

        assertDoesNotThrow(
            () -> session.requireAuthorized()
        );
    }

    // UT-A-15
    @Test
    void invalidateIsPermanent() {
        assertTrue(session.isAuthenticated());

        session.invalidate();

        assertFalse(session.isAuthenticated());
    }

    // UT-A-16
    @Test
    void invalidSessionRejectsAuthorization() {
        session.invalidate();

        assertThrows(
            SecurityException.class,
            () -> session.requireAuthorized()
        );

        assertFalse(session.isAuthenticated());
    }

    // UT-A-17
    @Test
    void repeatedInvalidateSafe() {
        session.invalidate();

        assertDoesNotThrow(
            () -> session.invalidate()
        );

        assertFalse(session.isAuthenticated());
    }

    // UT-A-28
    @Test
    void constructorHasPackagePrivateAccess()
            throws NoSuchMethodException {

        Constructor<AdminSession> constructor =
            AdminSession.class.getDeclaredConstructor();

        int modifiers = constructor.getModifiers();

        assertFalse(Modifier.isPublic(modifiers));
        assertFalse(Modifier.isPrivate(modifiers));
        assertFalse(Modifier.isProtected(modifiers));

        assertEquals(0, AdminSession.class.getConstructors().length);
    }
}
