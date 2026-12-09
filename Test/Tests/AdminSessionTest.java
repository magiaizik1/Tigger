
package Tests;

import Model.AdminSession;

import java.lang.reflect.Constructor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the AdminSession model.
 * Developer: Adi Yedid
 */
class AdminSessionTest {

    private AdminSession session;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        Constructor<AdminSession> constructor =
            AdminSession.class.getDeclaredConstructor();

        constructor.setAccessible(true);

        session = constructor.newInstance();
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
}
