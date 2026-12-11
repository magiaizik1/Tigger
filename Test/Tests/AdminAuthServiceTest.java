package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import Model.AdminAuthService;
import Model.AdminSession;
import org.junit.jupiter.api.AfterEach;
import java.util.ArrayList;
import java.util.List;

/**
 * Unit tests for administrator authentication and session management.
 * Developer: Magi Aizik
 */
class AdminAuthServiceTest {

    private static final int ITERATIONS = 1000;

    private byte[] salt;
    private byte[] hash;
    private AdminAuthService service;
    private final List<AdminSession> sessions = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {

        salt = new byte[]{
                1, 2, 3, 4, 5, 6, 7, 8,
                9, 10, 11, 12, 13, 14, 15, 16
        };

        PBEKeySpec specification = new PBEKeySpec(
                validPassword(),
                salt,
                ITERATIONS,
                256);

        try {
            hash = SecretKeyFactory
                    .getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(specification)
                    .getEncoded();
        } finally {
            specification.clearPassword();
        }

        service = new AdminAuthService(hash, salt, ITERATIONS);
    }
    @AfterEach
    void tearDown() {

        for (AdminSession session : sessions) {
            session.invalidate();
        }

        sessions.clear();

        if (hash != null) {
            Arrays.fill(hash, (byte) 0);
        }

        if (salt != null) {
            Arrays.fill(salt, (byte) 0);
        }
    }

    private char[] validPassword() {
        return "TestPassword123".toCharArray();
    }

    private AdminSession login() {
        return login(service);
    }

    private AdminSession login(AdminAuthService authService) {
        AdminSession session = authService
                .authenticate(validPassword())
                .orElseThrow();

        sessions.add(session);
        return session;
    }
   
    @Test
    void correctPasswordCreatesAuthenticatedSession() {

        AdminSession session = login();

        assertTrue(session.isAuthenticated());
    }

   
    @Test
    void authenticatedSessionIsAuthorized() {

        AdminSession session = login();

        assertTrue(service.isAuthorized(session));
    }

   
    @Test
    void authorizedSessionPassesAuthorizationCheck() {

        AdminSession session = login();

        assertDoesNotThrow(
                () -> service.requireAuthorized(session));
    }

   
    @Test
    void incorrectPasswordIsRejected() {

        assertTrue(service.authenticate(
                "WrongPassword".toCharArray()).isEmpty());
    }

   
    @Test
    void nullPasswordIsRejected() {

        assertTrue(service.authenticate(null).isEmpty());
    }

   
    @Test
    void emptyPasswordIsRejected() {

        assertTrue(service.authenticate(
                new char[0]).isEmpty());
    }

   
    @Test
    void passwordIsClearedAfterSuccessfulAuthentication() {

        char[] password = validPassword();

        sessions.add(service.authenticate(password).orElseThrow());

        assertArrayEquals(
                new char[password.length], password);
    }

   
    @Test
    void passwordIsClearedAfterFailedAuthentication() {

        char[] password = "WrongPassword".toCharArray();

        service.authenticate(password);

        assertArrayEquals(
                new char[password.length], password);
    }

   
    @Test
    void newLoginCreatesDifferentSession() {

        AdminSession first = login();
        AdminSession second = login();

        assertNotSame(first, second);
    }

    
    @Test
    void newLoginInvalidatesPreviousSession() {

        AdminSession first = login();

        login();

        assertFalse(first.isAuthenticated());
    }

    
    @Test
    void previousSessionIsNotAuthorizedAfterNewLogin() {

        AdminSession first = login();

        login();

        assertFalse(service.isAuthorized(first));
    }

    
    @Test
    void latestSessionIsAuthorized() {

        login();

        AdminSession second = login();

        assertTrue(service.isAuthorized(second));
    }

    
    @Test
    void failedLoginPreservesActiveSession() {

        AdminSession session = login();

        service.authenticate("WrongPassword".toCharArray());

        assertTrue(service.isAuthorized(session));
    }

   
    @Test
    void logoutInvalidatesSession() {

        AdminSession session = login();

        service.logout(session);

        assertFalse(session.isAuthenticated());
    }

    
    @Test
    void loggedOutSessionIsNotAuthorized() {

        AdminSession session = login();

        service.logout(session);

        assertFalse(service.isAuthorized(session));
    }

   
    @Test
    void loggedOutSessionThrowsSecurityException() {

        AdminSession session = login();

        service.logout(session);

        assertThrows(SecurityException.class,
                () -> service.requireAuthorized(session));
    }

    
    @Test
    void repeatedLogoutIsSafe() {

        AdminSession session = login();

        service.logout(session);

        assertDoesNotThrow(
                () -> service.logout(session));
    }

    
    @Test
    void foreignSessionIsNotAuthorized() {

        AdminAuthService otherService =
                new AdminAuthService(hash, salt, ITERATIONS);

        AdminSession foreignSession = login(otherService);

        assertFalse(service.isAuthorized(foreignSession));
    }

   
    @Test
    void foreignSessionThrowsSecurityException() {

        AdminAuthService otherService =
                new AdminAuthService(hash, salt, ITERATIONS);

        AdminSession foreignSession = login(otherService);

        assertThrows(SecurityException.class,
                () -> service.requireAuthorized(foreignSession));
    }

    
    @Test
    void foreignLogoutPreservesOwnSession() {

        AdminSession ownSession = login();

        AdminAuthService otherService =
                new AdminAuthService(hash, salt, ITERATIONS);

        AdminSession foreignSession = login(otherService);

        service.logout(foreignSession);

        assertTrue(service.isAuthorized(ownSession));
    }

    
    @Test
    void foreignLogoutDoesNotInvalidateForeignSession() {

        AdminAuthService otherService =
                new AdminAuthService(hash, salt, ITERATIONS);

        AdminSession foreignSession = login(otherService);

        service.logout(foreignSession);

        assertTrue(otherService.isAuthorized(foreignSession));
    }

    
    @Test
    void nullSessionIsNotAuthorized() {

        assertFalse(service.isAuthorized(null));
    }

    
    @Test
    void nullSessionThrowsSecurityException() {

        assertThrows(SecurityException.class,
                () -> service.requireAuthorized(null));
    }

    
    @Test
    void nullLogoutIsSafe() {

        assertDoesNotThrow(
                () -> service.logout(null));
    }

   
    @Test
    void invalidatedSessionIsNotAuthorized() {

        AdminSession session = login();

        session.invalidate();

        assertFalse(service.isAuthorized(session));
    }

   
    @Test
    void invalidatedSessionThrowsSecurityException() {

        AdminSession session = login();

        session.invalidate();

        assertThrows(SecurityException.class,
                () -> service.requireAuthorized(session));
    }

   
    @Test
    void passwordHashIsDefensivelyCopied() {

        Arrays.fill(hash, (byte) 0);

        assertNotNull(login());
    }

    
    @Test
    void saltIsDefensivelyCopied() {

        Arrays.fill(salt, (byte) 0);

        assertNotNull(login());
    }

    
    @Test
    void nullHashIsRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> new AdminAuthService(
                        null, salt, ITERATIONS));
    }

   
    @Test
    void emptyHashIsRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> new AdminAuthService(
                        new byte[0], salt, ITERATIONS));
    }

   
    @Test
    void nullSaltIsRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> new AdminAuthService(
                        hash, null, ITERATIONS));
    }

   
    @Test
    void emptySaltIsRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> new AdminAuthService(
                        hash, new byte[0], ITERATIONS));
    }

   
    @Test
    void zeroIterationsAreRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> new AdminAuthService(hash, salt, 0));
    }

   
    @Test
    void negativeIterationsAreRejected() {

        assertThrows(IllegalArgumentException.class,
                () -> new AdminAuthService(hash, salt, -1));
    }

   
    @Test
    void previousSessionLogoutPreservesLatestSession() {

        AdminSession first = login();
        AdminSession second = login();

        service.logout(first);

        assertTrue(service.isAuthorized(second));
    }

   
    @Test
    void nullLogoutPreservesActiveSession() {

        AdminSession session = login();

        service.logout(null);

        assertTrue(service.isAuthorized(session));
    }
}