package Web;

import Model.ExtraContracts.Profile;
import Model.PlayerProfileRepository;
import Model.StorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class WebProfileSessionServiceTest {
    @TempDir Path directory;
    private PlayerProfileRepository profiles;
    private RoomAuthenticator auth;
    private Path store;
    private WebProfileSessionService service;

    @BeforeEach void setup() {
        Clock clock = Clock.systemUTC();
        profiles = new PlayerProfileRepository(directory.resolve("profiles"), clock);
        auth = new RoomAuthenticator(new SecureRandom(), clock);
        store = directory.resolve("private").resolve("sessions.tsv");
        service = new WebProfileSessionService(profiles, auth, store);
    }

    @Test void registrationPersistsOnlyHashAndReturnsTokenOnce() throws Exception {
        var receipt = service.register("מגי", "default", "star");
        assertEquals(receipt.profile(), service.requireProfile(receipt.token()));
        String stored = Files.readString(store);
        assertTrue(stored.contains(auth.hash(receipt.token())));
        assertTrue(stored.contains(receipt.profile().profileId().toString()));
        assertFalse(stored.contains(receipt.token()));
        assertFalse(receipt.toString().contains(receipt.token()));
        assertFalse(stored.contains(receipt.profile().name()));
    }

    @Test void restartAndRefreshUseSameProfileWithoutCreatingAnother() {
        var receipt = service.register("Magi", "default", "default");
        WebProfileSessionService restarted = new WebProfileSessionService(profiles,
                new RoomAuthenticator(new SecureRandom(), Clock.systemUTC()), store);
        assertEquals(receipt.profile(), restarted.requireProfile(receipt.token()));
        assertEquals(receipt.profile(), restarted.requireProfile(receipt.token()));
        assertEquals(1, profiles.listLocal().size());
        assertThrows(SecurityException.class, () -> restarted.requireProfile(auth.newToken()));
    }

    @Test void stolenProfileIdDoesNotAuthorizeUpdatesAndNamesCanRepeat() {
        var first = service.register("Same name", "default", "default");
        var second = service.register("Same name", "default", "default");
        assertNotEquals(first.profile().profileId(), second.profile().profileId());
        Profile spoof = new Profile(second.profile().profileId(), "Changed", "fox", "star", List.of());
        assertThrows(SecurityException.class, () -> service.update(first.token(), spoof));
        assertEquals(second.profile(), service.requireProfile(second.token()));
        Profile legitimate = new Profile(first.profile().profileId(), "Updated name", "fox", "star", List.of());
        assertEquals(legitimate, service.update(first.token(), legitimate));
        assertEquals(legitimate, service.requireProfile(first.token()));
    }

    @Test void malformedUnknownAndDesktopIdentityAreNotCredentials() {
        Profile local = profiles.create("Local", "default", "default");
        for (String input : List.of("", local.profileId().toString(), auth.newToken(), "a".repeat(10000)))
            assertThrows(SecurityException.class, () -> service.requireProfile(input));
        assertThrows(SecurityException.class, () -> service.requireProfile(null));
        assertThrows(SecurityException.class, () -> service.update(auth.newToken(), local));
    }

    @Test void deletedProfileCannotBeRecoveredThroughToken() {
        var receipt = service.register("Magi", "default", "default");
        profiles.delete(receipt.profile().profileId());
        assertThrows(SecurityException.class, () -> service.requireProfile(receipt.token()));
    }

    @Test void corruptStoreFailsClosedAndIsNotReplaced() throws Exception {
        var receipt = service.register("Magi", "default", "default");
        Files.writeString(store, "broken");
        assertThrows(StorageException.class, () -> service.requireProfile(receipt.token()));
        assertThrows(StorageException.class, () -> service.register("Other", "default", "default"));
        assertThrows(StorageException.class, () -> new WebProfileSessionService(profiles, auth, store));
        assertEquals("broken", Files.readString(store));
        assertEquals(1, profiles.listLocal().size());
    }

    @Test void concurrentInstancesDoNotLoseRegistrations() throws Exception {
        WebProfileSessionService other = new WebProfileSessionService(
                new PlayerProfileRepository(directory.resolve("profiles"), Clock.systemUTC()), auth, store);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            Future<WebProfileSessionService.ProfileReceipt> a = executor.submit(() -> {
                gate.await(); return service.register("A", "default", "default");
            });
            Future<WebProfileSessionService.ProfileReceipt> b = executor.submit(() -> {
                gate.await(); return other.register("B", "default", "default");
            });
            gate.countDown();
            var first = a.get(5, TimeUnit.SECONDS);
            var second = b.get(5, TimeUnit.SECONDS);
            WebProfileSessionService restarted = new WebProfileSessionService(profiles, auth, store);
            assertEquals(first.profile(), restarted.requireProfile(first.token()));
            assertEquals(second.profile(), restarted.requireProfile(second.token()));
            assertEquals(2, profiles.listLocal().size());
        } finally {
            gate.countDown();
            executor.shutdownNow();
        }
    }

    @Test void invalidRegistrationDoesNotCreateSession() {
        assertThrows(IllegalArgumentException.class, () -> service.register("Invalid", "no-such-avatar", "default"));
        assertTrue(profiles.listLocal().isEmpty());
        assertFalse(Files.exists(store));
    }
    @Test void failedPublicationRollsBackOnlyNewProfile() {
        var original = service.register("Original", "default", "default");
        var failing = new WebProfileSessionService(profiles, auth, store, () -> {
            throw new StorageException("Injected publication failure.");
        });
        assertThrows(StorageException.class, () -> failing.register("Second", "default", "default"));
        assertEquals(List.of(original.profile()), profiles.listLocal());
        assertEquals(original.profile(), service.requireProfile(original.token()));
    }

    @Test void revokedBearerCannotBeUsedByNewInstance() {
        var original = service.register("Original", "default", "default");
        service.revoke(original.token());
        var restarted = new WebProfileSessionService(
                new PlayerProfileRepository(directory.resolve("profiles"), Clock.systemUTC()), auth, store);
        assertThrows(SecurityException.class, () -> restarted.requireProfile(original.token()));
        assertEquals(List.of(original.profile()), profiles.listLocal());
    }

}
