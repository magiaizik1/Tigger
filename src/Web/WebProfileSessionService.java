package Web;

import Model.ExtraContracts.Profile;
import Model.PlayerProfileRepository;
import Model.StorageException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Server-owned profile credentials, separate from a room's seat credentials. */
public final class WebProfileSessionService {
    private static final int MAX_PROFILES = 10_000;
    private static final long MAX_STORE_BYTES = 2_000_000;
    private static final String VERSION = "TIGGER_PROFILE_SESSIONS_1";
    private static final ConcurrentHashMap<Path, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private final PlayerProfileRepository repo;
    private final RoomAuthenticator auth;
    private final Path sessionStore;
    private final ReentrantLock localLock;
    private final Runnable beforePublish;
    private Map<String, UUID> hashedTokens = Map.of();

    public record ProfileReceipt(Profile profile, String token) {
        public ProfileReceipt {
            Objects.requireNonNull(profile);
            Objects.requireNonNull(token);
        }
        /** Never include the bearer credential in logs. */
        @Override public String toString() { return "ProfileReceipt[profileId=" + profile.profileId() + ", token=REDACTED]"; }
    }

    public WebProfileSessionService(PlayerProfileRepository repo, RoomAuthenticator auth, Path sessionStore) {
        this(repo, auth, sessionStore, () -> {});
    }

    WebProfileSessionService(PlayerProfileRepository repo, RoomAuthenticator auth, Path sessionStore, Runnable beforePublish) {
        this.beforePublish = Objects.requireNonNull(beforePublish);
        this.repo = Objects.requireNonNull(repo);
        this.auth = Objects.requireNonNull(auth);
        this.sessionStore = canonicalStore(sessionStore);
        this.localLock = LOCKS.computeIfAbsent(this.sessionStore, ignored -> new ReentrantLock());
        // Fail closed at startup if the real store is unreadable or corrupt.
        locked(() -> null);
    }

    /** Returns the raw credential once, after its hash is durably stored. */
    public ProfileReceipt register(String name, String avatarId, String tokenStyle) {
        return locked(() -> {
            if (hashedTokens.size() >= MAX_PROFILES) throw new IllegalStateException("Profile capacity reached.");
            String token;
            String hash;
            do {
                token = auth.newToken();
                hash = auth.hash(token);
            } while (hashedTokens.containsKey(hash));
            Profile profile = repo.create(name, avatarId, tokenStyle);
            Map<String, UUID> candidate = new LinkedHashMap<>(hashedTokens);
            candidate.put(hash, profile.profileId());
            try {
                write(candidate);
            } catch (IOException | RuntimeException failure) {
                // No usable credential was published. Remove the newly created
                // profile when possible, without affecting existing profiles.
                try {
                    repo.delete(profile.profileId());
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
            hashedTokens = Map.copyOf(candidate);
            return new ProfileReceipt(profile, token);
        });
    }

    public Profile requireProfile(String token) {
        return locked(() -> authenticatedProfile(token));
    }

    public Profile update(String token, Profile profile) {
        return locked(() -> {
            Profile current = authenticatedProfile(token);
            Objects.requireNonNull(profile);
            if (!current.profileId().equals(profile.profileId()))
                throw new SecurityException("Profile ownership required.");
            repo.update(profile);
            return repo.find(current.profileId()).orElseThrow(
                    () -> new StorageException("Updated profile could not be read."));
        });
    }

    /** Revoke only an authenticated bearer. Profile and learning history are preserved.
     * Lost credentials cannot be recovered by a name or profile ID; no recovery
     * identity provider is part of the current standalone protocol. */
    public void revoke(String token) {
        locked(() -> {
            authenticatedProfile(token);
            Map<String, UUID> candidate = new LinkedHashMap<>(hashedTokens);
            candidate.remove(auth.hash(token));
            write(candidate);
            hashedTokens = Map.copyOf(candidate);
            return null;
        });
    }

    private Profile authenticatedProfile(String token) {
        String hash;
        try {
            hash = auth.hash(token);
        } catch (IllegalArgumentException malformed) {
            throw new SecurityException("Invalid profile credential.");
        }
        UUID id = hashedTokens.get(hash);
        if (id == null) throw new SecurityException("Invalid profile credential.");
        return repo.find(id).orElseThrow(() -> new SecurityException("Invalid profile credential."));
    }

    private static Path canonicalStore(Path path) {
        Path absolute = Objects.requireNonNull(path).toAbsolutePath().normalize();
        if (absolute.getFileName() == null)
            throw new IllegalArgumentException("A session store file is required.");
        try {
            Files.createDirectories(absolute.getParent());
            return absolute.getParent().toRealPath().resolve(absolute.getFileName());
        } catch (IOException e) {
            throw new StorageException("Could not access profile session storage.", e);
        }
    }

    private Map<String, UUID> read() throws IOException {
        BufferedReader opened;
        try {
            if (Files.size(sessionStore) > MAX_STORE_BYTES) throw new IOException("Profile session store exceeds limit.");
            opened = Files.newBufferedReader(sessionStore, StandardCharsets.UTF_8);
        } catch (NoSuchFileException missing) {
            return Map.of();
        }
        try (BufferedReader reader = opened) {
            if (!VERSION.equals(reader.readLine())) throw new IOException("Invalid profile session version.");
            Map<String, UUID> entries = new LinkedHashMap<>();
            Set<UUID> profiles = new HashSet<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (entries.size() >= MAX_PROFILES) throw new IOException("Profile session capacity exceeded.");
                String[] fields = line.split("\t", -1);
                if (fields.length != 2 || !fields[0].matches("[0-9a-f]{64}"))
                    throw new IOException("Invalid stored profile credential.");
                UUID id;
                try {
                    id = UUID.fromString(fields[1]);
                    if (!id.toString().equals(fields[1])) throw new IllegalArgumentException();
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("Invalid stored profile identity.", invalid);
                }
                if (entries.putIfAbsent(fields[0], id) != null || !profiles.add(id))
                    throw new IOException("Duplicate stored profile credential.");
            }
            return Map.copyOf(entries);
        }
    }

    private void write(Map<String, UUID> entries) throws IOException {
        Path temp = Files.createTempFile(sessionStore.getParent(), ".web-sessions-", ".tmp");
        try {
            try (BufferedWriter writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                writer.write(VERSION);
                writer.newLine();
                for (var entry : entries.entrySet()) {
                    writer.write(entry.getKey() + "\t" + entry.getValue());
                    writer.newLine();
                }
            }
            try (FileChannel data = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                data.force(true);
            }
            beforePublish.run();
            Files.move(temp, sessionStore, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            try { Files.deleteIfExists(temp); }
            catch (IOException cleanup) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Could not remove profile session temporary file."); }
        }
    }

    @FunctionalInterface
    private interface Operation<T> { T run() throws IOException; }

    /** Read the current on-disk version before every operation to prevent lost registrations. */
    private <T> T locked(Operation<T> operation) {
        localLock.lock();
        try (FileChannel lock = FileChannel.open(sessionStore.resolveSibling(sessionStore.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var ignored = lock.lock()) {
            hashedTokens = read();
            return operation.run();
        } catch (IOException failure) {
            throw new StorageException("Could not access profile sessions.", failure);
        } finally {
            localLock.unlock();
        }
    }
}
