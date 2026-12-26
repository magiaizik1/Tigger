package Tests;

import Model.ExtraContracts.Profile;
import Model.PlayerProfileRepository;
import Model.CourseCorpus;
import Model.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import java.io.IOException;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import static org.junit.jupiter.api.Assertions.*;

class PlayerProfileRepositoryTest {
    @TempDir Path directory;
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

    private PlayerProfileRepository repository() {
        return new PlayerProfileRepository(directory, clock);
    }

    @Test void rejectedAppearanceEditsPreserveLastValidProfileAcrossRestart() {
        var repo = repository();
        var original = repo.create("Player", "tiger", "star");
        var id = original.profileId();
        assertThrows(IllegalArgumentException.class, () ->
                repo.update(new Profile(id, "Changed", "unknown", "ring", List.of())));
        assertEquals(original, repository().find(id).orElseThrow());
        assertThrows(IllegalArgumentException.class, () ->
                repo.update(new Profile(id, "Changed", "fox", "unknown", List.of())));
        assertEquals(original, repository().find(id).orElseThrow());

        var reset = new Profile(id, original.name(), "default", "default", List.of());
        repo.update(reset);
        assertEquals(List.of(reset), repository().listLocal());
    }

    @Test void sameNameCreatesDistinctPersistentIds() {
        var repo = repository();
        var first = repo.create("Adi", "default", "default");
        var second = repo.create("Adi", "tiger", "star");
        assertNotEquals(first.profileId(), second.profileId());
        assertEquals(first, repository().find(first.profileId()).orElseThrow());
        assertEquals(2, repository().listLocal().size());
    }

    @Test void rejectsInvisibleNamesAndUnknownAssets() {
        var repo = repository();
        assertThrows(IllegalArgumentException.class, () -> repo.create("\u200B\u00A0", "default", "default"));
        assertThrows(IllegalArgumentException.class, () -> repo.create("Adi", "https://example.com/icon", "default"));
        assertThrows(IllegalArgumentException.class, () -> repo.create("Adi", "default", "../token"));
        assertTrue(repo.listLocal().isEmpty());
    }

    @Test void updatesNameAssetsAndTopicOrderAndSurvivesRestart() {
        var repo = repository();
        var profile = repo.create("Adi", "default", "default");
        var ranked = CourseCorpus.loadBundled().catalog().selectableTopics().stream().limit(3).toList();
        assertFalse(ranked.isEmpty());
        var updated = new Profile(profile.profileId(), "עדי", "fox", "diamond", ranked);
        repo.update(updated);
        assertEquals(updated, repository().find(profile.profileId()).orElseThrow());
        assertThrows(IllegalArgumentException.class,
                () -> repo.update(new Profile(UUID.randomUUID(), "Other", "default", "default", List.of())));
    }

    @Test void deletingOneProfileDoesNotDeleteOtherData() throws Exception {
        var repo = repository();
        var first = repo.create("Adi", "default", "default");
        var second = repo.create("Adi", "default", "default");
        Files.writeString(directory.resolve("Game.csv"), "unrelated");
        Files.writeString(directory.resolve("other.properties"), "unrelated");
        assertEquals(2, repo.listLocal().size());
        repo.delete(first.profileId());
        assertTrue(repository().find(first.profileId()).isEmpty());
        assertEquals(second, repository().find(second.profileId()).orElseThrow());
        assertEquals("unrelated", Files.readString(directory.resolve("Game.csv")));
        assertEquals("unrelated", Files.readString(directory.resolve("other.properties")));
        assertEquals(List.of(second), repository().listLocal());
    }

    @Test void concurrentUpdatesFromTwoRepositoriesNeverExposePartialFiles() throws Exception {
        var a = repository();
        var b = repository();
        var p = a.create("Adi", "default", "default");
        var left = new Profile(p.profileId(), "Left", "fox", "ring", List.of());
        var right = new Profile(p.profileId(), "Right", "cat", "star", List.of());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<?> f1 = pool.submit(() -> {
                try { start.await(); } catch (InterruptedException e) { throw new RuntimeException(e); }
                for (int i = 0; i < 10; i++) a.update(left);
            });
            Future<?> f2 = pool.submit(() -> {
                try { start.await(); } catch (InterruptedException e) { throw new RuntimeException(e); }
                for (int i = 0; i < 10; i++) b.update(right);
            });
            start.countDown();
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        }
        assertTrue(List.of(left, right).contains(repository().find(p.profileId()).orElseThrow()));
    }

    @Test void unknownProfileCannotBeUpdatedAndDeletingItIsSafe() {
        var repo = repository();
        UUID missing = UUID.randomUUID();
        assertTrue(repo.find(missing).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> repo.update(new Profile(missing, "Other", "default", "default", List.of())));
        repo.delete(missing);
        assertTrue(repo.listLocal().isEmpty());
    }

    @Test void assetOptionsAreClosedAndImmutable() {
        var repo = repository();
        assertTrue(repo.allowedAvatars().contains("default"));
        assertTrue(repo.allowedTokenStyles().contains("default"));
        assertTrue(repo.allowedAvatars().size() >= 6);
        assertTrue(repo.allowedAvatars().size() <= 8);
        assertThrows(UnsupportedOperationException.class, () -> repo.allowedAvatars().add("invalid"));
        assertThrows(UnsupportedOperationException.class, () -> repo.allowedTokenStyles().clear());
    }

    @Test void corruptedProfileFailsExplicitlyRatherThanOverwriting() throws Exception {
        var repo = repository();
        var profile = repo.create("Adi", "default", "default");
        Files.writeString(directory.resolve(profile.profileId() + ".properties"), "version=99");
        assertThrows(StorageException.class, () -> repository().find(profile.profileId()));
    }
    @Test
    void concurrentUpdatesThroughDirectoryAliasesShareTheSameLock() throws Exception {
        Path real = Files.createDirectory(directory.resolve("real-profiles"));
        Path alias = directory.resolve("alias-profiles");

        try {
            Files.createSymbolicLink(alias, real);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            assumeTrue(false, "Symbolic links are unavailable: " + e.getMessage());
        }

        var first = new PlayerProfileRepository(real, clock);
        var second = new PlayerProfileRepository(alias, clock);

        var profile = first.create("Adi", "default", "default");

        var left = new Profile(profile.profileId(),
                "Left", "fox", "ring", List.of());

        var right = new Profile(profile.profileId(),
                "Right", "cat", "star", List.of());

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);

        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                ready.countDown();
                start.await();

                for (int i = 0; i < 30; i++) {
                    first.update(left);
                }

                return null;
            });

            var b = pool.submit(() -> {
                ready.countDown();
                start.await();

                for (int i = 0; i < 30; i++) {
                    second.update(right);
                }

                return null;
            });

            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }

            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }

        Profile persisted = first.find(profile.profileId()).orElseThrow();

        assertTrue(List.of(left, right).contains(persisted));
        assertEquals(persisted, second.find(profile.profileId()).orElseThrow());
    }
    @Test
    void updateRejectsUnsupportedStoredVersionWithoutOverwriting() throws Exception {
        var repo = repository();
        var profile = repo.create("Adi", "default", "default");

        Path file = directory.resolve(profile.profileId() + ".properties");

        String valid = Files.readString(file);
        String invalid = valid.replace("version=1", "version=99");

        assertNotEquals(valid, invalid);

        Files.writeString(file, invalid);

        var replacement = new Profile(profile.profileId(),
                "Changed", "fox", "star", List.of());

        assertThrows(StorageException.class, () -> repo.update(replacement));
        assertEquals(invalid, Files.readString(file));
    }
    @Test
    void updateRejectsMismatchedStoredIdWithoutOverwritingEitherProfile() throws Exception {
        var repo = repository();

        var first = repo.create("Adi", "default", "default");
        var second = repo.create("Other", "default", "default");

        Path file = directory.resolve(first.profileId() + ".properties");

        String valid = Files.readString(file);

        String invalid = valid.replace(
                "id=" + first.profileId(),
                "id=" + second.profileId());

        assertNotEquals(valid, invalid);

        Files.writeString(file, invalid);

        var replacement = new Profile(first.profileId(),
                "Changed", "fox", "star", List.of());

        assertThrows(StorageException.class, () -> repo.update(replacement));

        assertEquals(invalid, Files.readString(file));
        assertEquals(second, repo.find(second.profileId()).orElseThrow());
    }
}
