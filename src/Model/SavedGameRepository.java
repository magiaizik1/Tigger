package Model;

import Model.BonusContracts.BotLevel;
import Model.BonusContracts.Command;
import Model.BonusContracts.CommandType;
import Model.BonusContracts.GameMode;
import Model.BonusContracts.PlayerKind;
import Model.BonusContracts.PlayerSpec;
import Model.BonusContracts.SessionSpec;
import Model.GameJournal.Entry;
import Model.LearningContracts.SourceRef;
import Model.LearningContracts.TopicStats;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable, versioned storage for one journal per game ID. It stores the
 * original session inputs, accepted commands and a durable effect checkpoint,
 * not mutable Game objects. It does not execute analytics, history, or other
 * external effects and never uses native Java object deserialization.
 *
 * The caller chooses the directory (desktop saves and online room storage
 * must use separate directories). File names are canonical UUIDs. Writes
 * use a temporary file in that directory and an atomic replacement; a failed
 * write never replaces an existing valid save with an incomplete one. All
 * repository instances in the same JVM serialize modifications of the same
 * canonical save path. A terminal command history is immutable, while its
 * effect checkpoint can advance independently as external writes complete.
 *
 * A checksum detects accidental file corruption, not malicious tampering.
 * The replay engine must independently reconstruct and verify every state
 * digest before allowing a loaded journal to be resumed.
 */
public final class SavedGameRepository {

    private static final System.Logger LOG = System.getLogger(SavedGameRepository.class.getName());
    private static final int MAGIC = 0x54475356; // TGSV
    private static final String EXTENSION = ".tgrsave";
    private static final int SHA256_BYTES = 32;
    private static final long MAX_FILE_BYTES = 64L * 1024 * 1024;
    private static final int MAX_TEXT_CHARS = 1_000_000;
    private static final int MAX_QUESTIONS = 10_000;
    private static final int MAX_SOURCES_PER_QUESTION = 1_000;
    private static final int MAX_COMMANDS = 500_000;
    // Shared, bounded locks avoid a permanent map entry for every saved game.
    // Resolve the real directory before selecting a lock, so path aliases use
    // the same stripe. Reads remain lock-free across instances and atomic.
    private static final Object[] WRITE_LOCKS = new Object[64];
    static {
        for (int i = 0; i < WRITE_LOCKS.length; i++) WRITE_LOCKS[i] = new Object();
    }

    private static Object writeLock(Path canonicalPath) {
        return WRITE_LOCKS[Math.floorMod(canonicalPath.hashCode(), WRITE_LOCKS.length)];
    }

    private final Path directory;
    private static final int LEGACY_FORMAT_VERSION = 1;
    private static final int FORMAT_VERSION = 2;

    /** finished means terminal (won or abandoned), so resume is unavailable. */
    public record SaveInfo(UUID gameId, Instant startedAt, Difficulty difficulty,
                           boolean finished, int commandCount) {
        public SaveInfo {
            Objects.requireNonNull(gameId, "Game ID is required");
            Objects.requireNonNull(startedAt, "Start time is required");
            Objects.requireNonNull(difficulty, "Difficulty is required");
            if (commandCount < 0 || (finished && commandCount == 0)) {
                throw new IllegalArgumentException("Invalid saved command count");
            }
        }
    }

    public SavedGameRepository(Path directory) {
        this.directory = Objects.requireNonNull(directory, "Save directory is required")
                .toAbsolutePath().normalize();
    }

    /**
     * Saves a consistent prefix even if another thread is appending to the
     * journal. The lock is released before doing disk I/O.
     */
    public synchronized void save(GameJournal journal) {
        Objects.requireNonNull(journal, "Journal is required");
        GameJournal snapshot;
        synchronized (journal) {
            snapshot = journal.copyThrough(journal.entries().size());
        }
        try {
            Files.createDirectories(directory);
            Path destination = directory.toRealPath().resolve(snapshot.gameId() + EXTENSION);
            synchronized (writeLock(destination)) {
                saveLocked(destination, snapshot);
            }
        } catch (IOException | RuntimeException failure) {
            throw new StorageException("Unable to save game " + snapshot.gameId(), failure);
        }
    }

    /** Compare and replace under one shared lock; no check-then-write race. */
    private void saveLocked(Path destination, GameJournal snapshot) throws IOException {
        GameJournal previous = null;
        try {
            // Fail closed on corruption: never overwrite an unverified history.
            previous = readFile(destination, snapshot.gameId());
        } catch (NoSuchFileException absent) {
            // A new game begins with no durable effect confirmations.
        }

        int checkpoint = 0;
        if (previous != null) {
            List<Entry> oldEntries = previous.entries();
            List<Entry> newEntries = snapshot.entries();
            int oldCount = oldEntries.size(), newCount = newEntries.size();
            int common = Math.min(oldCount, newCount);
            if (!sameSessionInputs(previous, snapshot)
                    || !oldEntries.subList(0, common).equals(newEntries.subList(0, common))) {
                throw new IOException("Save does not extend the same accepted game history");
            }
            if (previous.isFinished() && (!snapshot.isFinished() || oldCount != newCount)) {
                throw new IOException("A terminal game cannot be replaced by another history");
            }
            if (oldCount == newCount && previous.isFinished() != snapshot.isFinished()) {
                throw new IOException("Conflicting terminal state for the same command version");
            }
            if (newCount < oldCount) {
                if (snapshot.isFinished()) {
                    throw new IOException("A stale prefix cannot declare a different terminal state");
                }
                return; // A late matching active prefix must not roll the save backwards.
            }
            if (oldCount == newCount) {
                // Exact retry (including legacy format): preserve existing bytes,
                // checkpoint and timestamp. Only confirmEffects can advance it.
                return;
            }
            checkpoint = previous.effectsConfirmedThrough();
        }
        replaceFile(destination, withCheckpoint(snapshot, checkpoint));
    }

    /**
     * An ordinary game save never asserts that external effects succeeded.
     * Carry forward only the previously persisted checkpoint for this exact
     * history. A journal copied from another repository or a stale in-memory
     * checkpoint is not authoritative.
     */
    private static GameJournal withCheckpoint(GameJournal source, int checkpoint) {
        if (source.effectsConfirmedThrough() == checkpoint) return source;
        var copy = new GameJournal(source.rulesVersion(), source.gameId(), source.startedAt(),
                source.seed(), source.spec(), source.frozenBank(), source.statsAtStart());
        List<Entry> entries = source.entries();
        for (int i = 0; i < entries.size(); i++) {
            copy.append(entries.get(i), source.isFinished() && i == entries.size() - 1);
        }
        copy.restoreEffectsCheckpoint(checkpoint);
        return copy;
    }

    /** Compare every frozen input, with the original question order and contents. */
    private static boolean sameSessionInputs(GameJournal left, GameJournal right) {
        if (left.rulesVersion() != right.rulesVersion() || !left.gameId().equals(right.gameId())
                || !left.startedAt().equals(right.startedAt()) || left.seed() != right.seed()
                || !left.spec().equals(right.spec()) || !left.statsAtStart().equals(right.statsAtStart())) {
            return false;
        }
        List<Question> a = left.frozenBank(), b = right.frozenBank();
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Question x = a.get(i), y = b.get(i);
            if (x.getId() != y.getId() || !x.getText().equals(y.getText())
                    || !x.getOptions().equals(y.getOptions())
                    || x.getCorrectOptionIndex() != y.getCorrectOptionIndex()
                    || x.getDifficulty() != y.getDifficulty() || x.getTopic() != y.getTopic()
                    || !x.getSources().equals(y.getSources())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Atomically confirm one already-saved accepted command after all its
     * external effects succeed. Compare the entire expected entry (command
     * ID, version, active time and state digest), not just the version.
     *
     * A stale identical acknowledgement is idempotent, even after a newer
     * command has been saved. A gap, unknown version, or conflicting entry
     * is rejected. Terminal journals can be confirmed without changing their
     * immutable command history. Returns the durable contiguous checkpoint.
     */
    public synchronized int confirmEffects(UUID gameId, Entry expectedEntry) {
        Objects.requireNonNull(gameId, "Game ID is required");
        Objects.requireNonNull(expectedEntry, "Expected accepted entry is required");
        try {
            Path destination = directory.toRealPath().resolve(gameId + EXTENSION);
            synchronized (writeLock(destination)) {
                GameJournal journal = readFile(destination, gameId);
                long expectedVersion = expectedEntry.command().expectedVersion();
                List<Entry> entries = journal.entries();
                if (expectedVersion < 0 || expectedVersion >= entries.size()
                        || !entries.get((int) expectedVersion).equals(expectedEntry)) {
                    throw new IOException("Effect acknowledgement does not match an accepted command");
                }
                int version = Math.toIntExact(expectedVersion + 1);
                int before = journal.effectsConfirmedThrough();
                journal.confirmEffects(version);
                if (journal.effectsConfirmedThrough() != before) {
                    replaceFile(destination, journal);
                }
                return journal.effectsConfirmedThrough();
            }
        } catch (IOException | RuntimeException failure) {
            throw new StorageException("Unable to confirm saved game effects " + gameId, failure);
        }
    }

    private void replaceFile(Path destination, GameJournal snapshot) throws IOException {
        Path temporary = Files.createTempFile(destination.getParent(), snapshot.gameId() + ".", ".tmp");
        try {
            writeFile(temporary, snapshot);
            // No non-atomic fallback: a failed move retains the previous save.
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupFailure) {
                LOG.log(System.Logger.Level.WARNING, "Unable to remove incomplete save", cleanupFailure);
            }
        }
    }

    /**
     * An absent ID is empty; a corrupt, unsupported or unreadable save is an
     * error, never an empty journal or a request to start a different game.
     * Terminal journals are returned intact for replay.
     */
    public synchronized Optional<GameJournal> load(UUID gameId) {
        Path path = pathFor(gameId);
        try {
            return Optional.of(readFile(path, gameId));
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        } catch (IOException | RuntimeException failure) {
            throw new StorageException("Unable to load saved game " + gameId, failure);
        }
    }

    /**
     * Returns valid saves in newest-started order, breaking ties by UUID.
     * Unrelated files and orphan temporary files are ignored. Corrupt saves
     * are retained on disk and logged, so one broken file does not prevent
     * the user from accessing other valid games. Explicit load of that ID
     * reports a StorageException.
     */
    public synchronized List<SaveInfo> list() {
        return list(false);
    }

    /** Includes unfinished effects on active AND terminal journals, for restart recovery. */
    public synchronized List<SaveInfo> listPendingEffects() {
        return list(true);
    }

    private List<SaveInfo> list(boolean pendingOnly) {
        List<SaveInfo> result = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*" + EXTENSION)) {
            for (Path path : files) {
                Optional<UUID> id = fileId(path);
                if (id.isEmpty()) continue;
                try {
                    GameJournal journal = readFile(path, id.get());
                    if (pendingOnly && !journal.hasPendingEffects()) continue;
                    result.add(new SaveInfo(journal.gameId(), journal.startedAt(),
                            journal.spec().difficulty(), journal.isFinished(), journal.entries().size()));
                } catch (NoSuchFileException missing) {
                    // A different repository instance may have deleted it.
                } catch (IOException | RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING,
                            "Skipping invalid saved game " + id.get(), failure);
                }
            }
        } catch (NoSuchFileException missingDirectory) {
            return List.of();
        } catch (IOException | RuntimeException failure) {
            throw new StorageException("Unable to list saved games", failure);
        }
        result.sort(Comparator.comparing(SaveInfo::startedAt).reversed()
                .thenComparing(info -> info.gameId().toString()));
        return List.copyOf(result);
    }

    /** Deletes only this game's regular save file, not any history or DB. */
    public synchronized void delete(UUID gameId) {
        Objects.requireNonNull(gameId, "Game ID is required");
        try {
            Path path = directory.toRealPath().resolve(gameId + EXTENSION);
            synchronized (writeLock(path)) {
                requireRegularIfPresent(path);
                Files.deleteIfExists(path);
            }
        } catch (NoSuchFileException absent) {
            // Deleting an absent save or directory is idempotent.
        } catch (IOException failure) {
            throw new StorageException("Unable to delete saved game " + gameId, failure);
        }
    }

    private Path pathFor(UUID gameId) {
        return directory.resolve(Objects.requireNonNull(gameId, "Game ID is required") + EXTENSION);
    }

    private static Optional<UUID> fileId(Path path) {
        String name = path.getFileName().toString();
        if (!name.endsWith(EXTENSION)) return Optional.empty();
        String stem = name.substring(0, name.length() - EXTENSION.length());
        try {
            UUID id = UUID.fromString(stem);
            return id.toString().equals(stem) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static BasicFileAttributes regularAttributes(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) {
            throw new IOException("Save path is not a regular file");
        }
        return attributes;
    }

    private static void requireRegularIfPresent(Path path) throws IOException {
        try {
            regularAttributes(path);
        } catch (NoSuchFileException absent) {
            // The destination may not exist yet.
        }
    }

    private void writeFile(Path path, GameJournal journal) throws IOException {
        MessageDigest digest = sha256();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
             DigestOutputStream checked = new DigestOutputStream(new BufferedOutputStream(
                     new BoundedOutputStream(Channels.newOutputStream(channel))), digest);
             DataOutputStream out = new DataOutputStream(checked)) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            new Encoder(out).journal(journal);
            // V2 adds the checkpoint before the checksum; V1 layout remains readable.
            out.writeInt(journal.effectsConfirmedThrough());
            out.flush();
            checked.on(false);
            out.write(digest.digest());
            out.flush();
            channel.force(true);
        }
    }

    private GameJournal readFile(Path path, UUID expectedId) throws IOException {
        regularAttributes(path);
        MessageDigest digest = sha256();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             DigestInputStream checked = new DigestInputStream(
                     new BufferedInputStream(Channels.newInputStream(channel)), digest);
             DataInputStream in = new DataInputStream(checked)) {
            long bytes = channel.size();
            if (bytes < 8 + SHA256_BYTES || bytes > MAX_FILE_BYTES) {
                throw new IOException("Invalid saved game size");
            }
            if (in.readInt() != MAGIC) throw new IOException("Unrecognized save file");
            int formatVersion = in.readInt();
            if (formatVersion != LEGACY_FORMAT_VERSION && formatVersion != FORMAT_VERSION)
                throw new IOException("Unsupported save format version");
            GameJournal journal = new Decoder(in).journal(expectedId);
            int checkpoint = formatVersion == FORMAT_VERSION ? in.readInt() : 0;
            checked.on(false);
            byte[] checksum = new byte[SHA256_BYTES];
            in.readFully(checksum);
            if (!MessageDigest.isEqual(digest.digest(), checksum) || in.read() != -1) {
                throw new IOException("Saved game integrity check failed");
            }
            // An older save has unknown completion status; reconcile safely
            // from zero using idempotent external effect identities.
            if (checkpoint < 0 || checkpoint > journal.entries().size()) {
                throw new IOException("Invalid saved effect checkpoint");
            }
            journal.restoreEffectsCheckpoint(checkpoint);
            return journal;
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static int bounded(int value, int maximum, String name) throws IOException {
        if (value < 0 || value > maximum) throw new IOException("Invalid " + name + " length");
        return value;
    }

    /** Enforces the total file bound during encoding, including the checksum. */
    private static final class BoundedOutputStream extends FilterOutputStream {
        private long remaining = MAX_FILE_BYTES;

        private BoundedOutputStream(OutputStream out) { super(out); }

        private void reserve(int bytes) throws IOException {
            if (bytes > remaining) throw new IOException("Saved game exceeds the maximum file size");
            remaining -= bytes;
        }

        @Override public void write(int value) throws IOException {
            reserve(1);
            out.write(value);
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            reserve(length);
            out.write(bytes, offset, length);
        }
    }

    /** Explicit format; stable enum names, exact string code units, no object serialization. */
    private static final class Encoder {
        private final DataOutputStream out;

        private Encoder(DataOutputStream out) { this.out = out; }

        private void journal(GameJournal journal) throws IOException {
            out.writeInt(journal.rulesVersion());
            uuid(journal.gameId());
            out.writeLong(journal.startedAt().getEpochSecond());
            out.writeInt(journal.startedAt().getNano());
            out.writeLong(journal.seed());
            flag(journal.isFinished());
            session(journal.spec());
            count(journal.frozenBank().size(), MAX_QUESTIONS, "question bank");
            for (Question question : journal.frozenBank()) question(question);
            statistics(journal.statsAtStart());
            List<Entry> entries = journal.entries();
            count(entries.size(), MAX_COMMANDS, "journal");
            for (Entry entry : entries) entry(entry);
        }

        private void session(SessionSpec spec) throws IOException {
            enumeration(spec.mode());
            enumeration(spec.difficulty());
            count(spec.players().size(), 4, "seats");
            for (PlayerSpec seat : spec.players()) {
                uuid(seat.profileId());
                text(seat.name());
                enumeration(seat.color());
                enumeration(seat.kind());
                nullableEnum(seat.botLevel());
                count(seat.preferredTopics().size(), 3, "preferred topics");
                for (TopicId topic : seat.preferredTopics()) enumeration(topic);
                text(seat.avatarId());
                text(seat.tokenStyle());
            }
        }

        private void question(Question question) throws IOException {
            out.writeInt(question.getId());
            text(question.getText());
            for (String option : question.getOptions()) text(option);
            out.writeInt(question.getCorrectOptionIndex());
            enumeration(question.getDifficulty());
            enumeration(question.getTopic());
            count(question.getSources().size(), MAX_SOURCES_PER_QUESTION, "sources");
            for (SourceRef source : question.getSources()) {
                text(source.fileName());
                out.writeInt(source.page());
                text(source.heading());
            }
        }

        private void statistics(Map<UUID, List<TopicStats>> statistics) throws IOException {
            count(statistics.size(), 4, "profiles");
            for (Map.Entry<UUID, List<TopicStats>> profile : statistics.entrySet()) {
                uuid(profile.getKey());
                count(profile.getValue().size(), TopicId.values().length, "topic statistics");
                for (TopicStats row : profile.getValue()) {
                    enumeration(row.topic());
                    out.writeInt(row.attempts());
                    out.writeInt(row.correct());
                }
            }
        }

        private void entry(Entry entry) throws IOException {
            Command command = entry.command();
            uuid(command.commandId());
            out.writeLong(command.expectedVersion());
            nullableEnum(command.actor());
            enumeration(command.type());
            flag(command.value() != null);
            if (command.value() != null) out.writeInt(command.value());
            nullableEnum(command.targetColor());
            out.writeLong(entry.activeMillis());
            out.write(HexFormat.of().parseHex(entry.stateDigest()));
        }

        private void count(int value, int max, String name) throws IOException {
            out.writeInt(bounded(value, max, name));
        }

        private void text(String value) throws IOException {
            count(value.length(), MAX_TEXT_CHARS, "text");
            out.writeChars(value);
        }

        private void enumeration(Enum<?> value) throws IOException { text(value.name()); }

        private void nullableEnum(Enum<?> value) throws IOException {
            flag(value != null);
            if (value != null) enumeration(value);
        }

        private void flag(boolean value) throws IOException { out.writeByte(value ? 1 : 0); }

        private void uuid(UUID id) throws IOException {
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
        }
    }

    /**
     * Decodes bounded fields into validated domain constructors. Each command
     * is appended through GameJournal to recheck versions, IDs, active time,
     * seat membership and terminal ordering.
     */
    private static final class Decoder {
        private final DataInputStream in;

        private Decoder(DataInputStream in) { this.in = in; }

        private GameJournal journal(UUID expectedId) throws IOException {
            int rulesVersion = in.readInt();
            UUID id = uuid();
            if (!expectedId.equals(id)) throw new IOException("Save ID does not match its filename");
            long second = in.readLong();
            int nano = in.readInt();
            if (nano < 0 || nano >= 1_000_000_000) throw new IOException("Invalid start timestamp");
            Instant startedAt = Instant.ofEpochSecond(second, nano);
            long seed = in.readLong();
            boolean finished = flag();
            SessionSpec spec = session();
            int bankSize = count(MAX_QUESTIONS, "question bank");
            List<Question> bank = new ArrayList<>();
            for (int i = 0; i < bankSize; i++) bank.add(question());
            GameJournal journal = new GameJournal(rulesVersion, id, startedAt, seed, spec, bank, statistics());
            int commandCount = count(MAX_COMMANDS, "journal");
            for (int i = 0; i < commandCount; i++) {
                journal.append(entry(), finished && i == commandCount - 1);
            }
            if (journal.isFinished() != finished) {
                throw new IOException("Inconsistent saved terminal state");
            }
            return journal;
        }

        private SessionSpec session() throws IOException {
            GameMode mode = enumeration(GameMode.class);
            Difficulty difficulty = enumeration(Difficulty.class);
            int seatCount = count(4, "seats");
            List<PlayerSpec> seats = new ArrayList<>();
            for (int i = 0; i < seatCount; i++) {
                UUID profile = uuid();
                String name = text();
                PlayerColor color = enumeration(PlayerColor.class);
                PlayerKind kind = enumeration(PlayerKind.class);
                BotLevel botLevel = nullableEnum(BotLevel.class);
                int topicCount = count(3, "preferred topics");
                List<TopicId> topics = new ArrayList<>();
                for (int t = 0; t < topicCount; t++) topics.add(enumeration(TopicId.class));
                seats.add(new PlayerSpec(profile, name, color, kind, botLevel, topics, text(), text()));
            }
            return new SessionSpec(mode, difficulty, seats);
        }

        private Question question() throws IOException {
            int id = in.readInt();
            String questionText = text();
            List<String> options = List.of(text(), text(), text(), text());
            int correct = in.readInt();
            Difficulty difficulty = enumeration(Difficulty.class);
            TopicId topic = enumeration(TopicId.class);
            int sourceCount = count(MAX_SOURCES_PER_QUESTION, "sources");
            List<SourceRef> sources = new ArrayList<>();
            for (int i = 0; i < sourceCount; i++) {
                sources.add(new SourceRef(text(), in.readInt(), text()));
            }
            return new Question(id, questionText, options, correct, difficulty, topic, sources);
        }

        private Map<UUID, List<TopicStats>> statistics() throws IOException {
            int profileCount = count(4, "profiles");
            Map<UUID, List<TopicStats>> result = new LinkedHashMap<>();
            for (int i = 0; i < profileCount; i++) {
                UUID profile = uuid();
                int topicCount = count(TopicId.values().length, "topic statistics");
                List<TopicStats> rows = new ArrayList<>();
                for (int t = 0; t < topicCount; t++) {
                    rows.add(new TopicStats(enumeration(TopicId.class), in.readInt(), in.readInt()));
                }
                if (result.putIfAbsent(profile, rows) != null) {
                    throw new IOException("Duplicate saved learning profile");
                }
            }
            return result;
        }

        private Entry entry() throws IOException {
            UUID commandId = uuid();
            long version = in.readLong();
            PlayerColor actor = nullableEnum(PlayerColor.class);
            CommandType type = enumeration(CommandType.class);
            Integer value = flag() ? in.readInt() : null;
            PlayerColor target = nullableEnum(PlayerColor.class);
            Command command = new Command(commandId, version, actor, type, value, target);
            long activeMillis = in.readLong();
            byte[] digest = new byte[SHA256_BYTES];
            in.readFully(digest);
            return new Entry(command, activeMillis, HexFormat.of().formatHex(digest));
        }

        private int count(int max, String name) throws IOException {
            return bounded(in.readInt(), max, name);
        }

        private String text() throws IOException {
            int size = count(MAX_TEXT_CHARS, "text");
            char[] chars = new char[size];
            for (int i = 0; i < size; i++) chars[i] = in.readChar();
            return new String(chars);
        }

        private <E extends Enum<E>> E enumeration(Class<E> type) throws IOException {
            return Enum.valueOf(type, text());
        }

        private <E extends Enum<E>> E nullableEnum(Class<E> type) throws IOException {
            return flag() ? enumeration(type) : null;
        }

        private boolean flag() throws IOException {
            int value = in.readUnsignedByte();
            if (value > 1) throw new IOException("Invalid boolean value");
            return value == 1;
        }

        private UUID uuid() throws IOException { return new UUID(in.readLong(), in.readLong()); }
    }
}
