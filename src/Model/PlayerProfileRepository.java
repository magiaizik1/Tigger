package Model;

import Model.ExtraContracts.Profile;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Stores profiles by UUID; names are display values, not identity. */
public final class PlayerProfileRepository {
    private static final List<String> AVATARS =
            List.of("default", "tiger", "fox", "owl", "panda", "rabbit", "koala", "cat");
    private static final List<String> TOKEN_STYLES =
            List.of("default", "star", "diamond", "ring", "stripe", "shield");
    private static final String EXTENSION = ".properties";
    private static final ConcurrentHashMap<Path, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private final Path directory;
    private final Clock clock;
    private final TopicCatalog catalog;
    private final ReentrantLock localLock;

    public PlayerProfileRepository(Path directory, Clock clock) {
    	this.directory = canonicalDirectory(directory);
        this.clock = Objects.requireNonNull(clock);
        this.catalog = CourseCorpus.loadBundled().catalog();
        this.localLock = LOCKS.computeIfAbsent(this.directory, ignored -> new ReentrantLock());
    }
    private static Path canonicalDirectory(Path directory) {
        Path absolute = Objects.requireNonNull(directory).toAbsolutePath();

        try {
            if (!Files.isDirectory(absolute)) {
                Files.createDirectories(absolute);
            }

            return absolute.toRealPath();

        } catch (IOException e) {
            throw new StorageException(
                    "Could not resolve player profile directory.", e);
        }
    }

    public Profile create(String name, String avatarId, String tokenStyle) {
        return locked(() -> {
            UUID id;
            do {
                id = UUID.randomUUID();
            } while (Files.exists(file(id)));
            Profile profile = new Profile(id, name, avatarId, tokenStyle, List.of());
            validate(profile);
            write(profile);
            return profile;
        });
    }

    public Optional<Profile> find(UUID profileId) {
        Objects.requireNonNull(profileId);
        return locked(() -> Files.exists(file(profileId))
                ? Optional.of(read(file(profileId))) : Optional.empty());
    }

    public List<Profile> listLocal() {
        return locked(() -> {
            try (var paths = Files.list(directory)) {
                var profiles = new ArrayList<Profile>();
                for (Path path : paths.filter(PlayerProfileRepository::isProfileFile).toList()) {
                    profiles.add(read(path));
                }
                return profiles.stream()
                        .sorted(Comparator.comparing(Profile::name, String.CASE_INSENSITIVE_ORDER)
                                .thenComparing(Profile::profileId))
                        .toList();
            }
        });
    }

    public void update(Profile profile) {
        Objects.requireNonNull(profile);
        validate(profile);
        locked(() -> {
        	Path existing = file(profile.profileId());

        	if (!Files.exists(existing)) {
        	    throw new IllegalArgumentException("Profile not found.");
        	}

        	read(existing);
        	write(profile);
            return null;
        });
    }

    public void delete(UUID profileId) {
        Objects.requireNonNull(profileId);
        locked(() -> {
            Files.deleteIfExists(file(profileId));
            return null;
        });
    }

    public List<String> allowedAvatars() { return AVATARS; }

    public List<String> allowedTokenStyles() { return TOKEN_STYLES; }

    private Path file(UUID id) {
        return directory.resolve(id + EXTENSION);
    }

    /** Only UUID-named profile files belong to this repository. */
    private static boolean isProfileFile(Path path) {
        String name = path.getFileName().toString();
        if (!name.endsWith(EXTENSION)) return false;
        String id = name.substring(0, name.length() - EXTENSION.length());
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void validate(Profile profile) {
        if (!TextValidation.hasVisibleContent(profile.name())) {
            throw new IllegalArgumentException("Player name cannot be empty.");
        }
        if (!AVATARS.contains(profile.avatarId()) || !TOKEN_STYLES.contains(profile.tokenStyle())) {
            throw new IllegalArgumentException("Unknown avatar or token style.");
        }
        catalog.validatePreferences(profile.preferredTopics());
    }

    private Profile read(Path path) throws IOException {
        Properties values = new Properties();
        try {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                values.load(reader);
            }
            if (!"1".equals(values.getProperty("version"))) {
                throw new IllegalArgumentException("Unsupported profile version.");
            }
            UUID id = UUID.fromString(values.getProperty("id"));
            if (!path.equals(file(id))) throw new IllegalArgumentException("Profile ID mismatch.");
            String topics = Objects.requireNonNull(values.getProperty("topics"));
            List<TopicId> preferences = topics.isEmpty() ? List.of()
                    : Arrays.stream(topics.split(",", -1)).map(TopicId::valueOf).toList();
            Profile profile = new Profile(id, values.getProperty("name"), values.getProperty("avatar"),
                    values.getProperty("tokenStyle"), preferences);
            validate(profile);
            return profile;
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new StorageException("Invalid stored profile: " + path.getFileName(), e);
        }
    }

    private void write(Profile profile) throws IOException {
        Properties values = new Properties();
        values.setProperty("version", "1");
        values.setProperty("id", profile.profileId().toString());
        values.setProperty("name", profile.name());
        values.setProperty("avatar", profile.avatarId());
        values.setProperty("tokenStyle", profile.tokenStyle());
        values.setProperty("topics", String.join(",", profile.preferredTopics().stream().map(Enum::name).toList()));
        values.setProperty("updatedAt", clock.instant().toString());
        Path temp = Files.createTempFile(directory, ".profile-", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                values.store(writer, null);
            }
            // Flush the complete new version before replacing the previous one.
            try (FileChannel data = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                data.force(true);
            }
            Files.move(temp, file(profile.profileId()),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @FunctionalInterface
    private interface Operation<T> { T run() throws IOException; }

    /** Serializes threads and cooperating processes using the same directory. */
    private <T> T locked(Operation<T> operation) {
        localLock.lock();
        try {
            Files.createDirectories(directory);
            try (FileChannel channel = FileChannel.open(directory.resolve(".profiles.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = channel.lock()) {
                return operation.run();
            }
        } catch (IOException e) {
            throw new StorageException("Could not access player profiles.", e);
        } finally {
            localLock.unlock();
        }
    }
}
