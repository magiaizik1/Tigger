package Web;

import Model.*;
import Model.BonusContracts.*;
import Web.OnlineRoomService.LobbySpec;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.time.Instant;
import java.util.*;

/** Stores a private room manifest paired with a verified game journal. */
public final class RoomPersistence {
    private static final int MAGIC = 0x5447524D;
    private static final int VERSION = 1;
    private static final System.Logger LOG = System.getLogger(RoomPersistence.class.getName());
    private final Path dir;
    private final SavedGameRepository journals;
    private final EngineFactory factory;
    private final Runnable beforePublish;
    private SavedGameRepository checkpoints;

    /** The room and coordinator repositories are separate; recovery must consult both. */
    synchronized void useCheckpoints(SavedGameRepository repository) {
        Objects.requireNonNull(repository);
        if (checkpoints != null && checkpoints != repository)
            throw new IllegalStateException("Checkpoint repository already configured.");
        checkpoints = repository;
    }

    /** Compare full frozen session inputs and the accepted history, not just an ID/version. */
    static boolean isHistoryPrefix(GameJournal prefix, GameJournal full) {
        if (!prefix.gameId().equals(full.gameId()) || prefix.rulesVersion() != full.rulesVersion()
                || !prefix.startedAt().equals(full.startedAt()) || prefix.seed() != full.seed()
                || !prefix.spec().equals(full.spec()) || !prefix.statsAtStart().equals(full.statsAtStart()))
            return false;
        List<Question> a = prefix.frozenBank(), b = full.frozenBank();
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Question x = a.get(i), y = b.get(i);
            if (x.getId() != y.getId() || !x.getText().equals(y.getText())
                    || !x.getOptions().equals(y.getOptions())
                    || x.getCorrectOptionIndex() != y.getCorrectOptionIndex()
                    || x.getDifficulty() != y.getDifficulty() || x.getTopic() != y.getTopic()
                    || !x.getSources().equals(y.getSources())) return false;
        }
        var older = prefix.entries();
        var newer = full.entries();
        return older.size() <= newer.size()
                && (!prefix.isFinished() || older.size() == newer.size())
                && (older.size() != newer.size() || prefix.isFinished() == full.isFinished())
                && older.equals(newer.subList(0, older.size()));
    }

    static boolean sameHistory(GameJournal left, GameJournal right) {
        return left.entries().size() == right.entries().size() && isHistoryPrefix(left, right);
    }

    public RoomPersistence(Path dir, SavedGameRepository journals, EngineFactory factory) {
        this(dir, journals, factory, () -> {});
    }

    RoomPersistence(Path dir, SavedGameRepository journals, EngineFactory factory, Runnable beforePublish) {
        this.beforePublish = Objects.requireNonNull(beforePublish);
        this.dir = Objects.requireNonNull(dir).toAbsolutePath().normalize();
        this.journals = Objects.requireNonNull(journals);
        this.factory = Objects.requireNonNull(factory);
    }

    public long save(OnlineRoom room) {
        Objects.requireNonNull(room);
        synchronized (room) {
            GameEngine engine = Objects.requireNonNull(room.engine(), "Game has not started.");
            GameJournal journal = null;
            GameSnapshot snapshot = null;
            for (int attempt = 0; attempt < 8; attempt++) {
                GameJournal source = engine.journal();
                synchronized (source) { journal = source.copyThrough(source.entries().size()); }
                snapshot = engine.snapshot();
                if (snapshot.gameId().equals(journal.gameId()) && snapshot.version() == journal.entries().size()) break;
                journal = null;
            }
            if (journal == null) throw new StorageException("Game is changing; try saving again.");
            Map<UUID, String> hashes = new LinkedHashMap<>();
            for (OnlineRoom.Seat seat : room.seats()) if (seat.player().kind() == PlayerKind.HUMAN)
                hashes.put(seat.profileId(), seat.tokenHash());
            Manifest data = new Manifest(room.code(), room.ownerProfile(), journal.gameId(),
                    snapshot.version(), room.roomVersion(), room.lastActivity(), hashes, room.readyProfiles(), room.pauseProfiles());
            synchronized (this) {
                // Preserve the journal referenced by the previous manifest before
                // updating the replay repository. Each manifest selects an immutable
                // version, so a publication failure cannot invalidate an earlier save.
                // An older or divergent live engine cannot overwrite a newer
                // durable history, even if its manifest has not caught up yet.
                if (checkpoints != null) {
                    var durable = checkpoints.load(journal.gameId());
                    if (durable.isPresent() && !isHistoryPrefix(durable.get(), journal))
                        throw new StorageException("Room history conflicts with its durable checkpoint.");
                }
                preservePrevious(data.code(), journal);
                versioned(data.gameId(), data.gameVersion()).save(journal);
                write(data);
                // The manifest is the commit point. A failed publication cannot
                // advance replay. A replay-copy failure leaves the authoritative
                // versioned save intact and is retried when restoring.
                try {
                    journals.save(journal);
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING,
                            "Could not synchronize replay copy of saved room; authoritative save committed.", failure);
                }
                cleanObsoleteVersions(data);
                return data.gameVersion();
            }
        }
    }

    public synchronized List<OnlineRoom> loadRooms() { return loadRooms(512); }

    public synchronized List<OnlineRoom> loadRooms(int limit) {
        return loadRooms(limit, code -> true, owner -> limit);
    }

    /** Reserve even unreadable manifests: never allocate a code over existing saved data. */
    synchronized boolean hasSavedCode(String code) {
        try {
            Files.readAttributes(file(code), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        } catch (IOException failure) {
            throw new StorageException("Could not check saved room code.", failure);
        }
    }

    synchronized List<OnlineRoom> loadRooms(int limit, Predicate<String> includeCode,
                                            ToIntFunction<UUID> remainingForOwner) {
        if (limit < 0) throw new IllegalArgumentException("Invalid room limit.");
        List<OnlineRoom> result = new ArrayList<>();
        try {
            Files.createDirectories(dir);
            List<Manifest> manifests = new ArrayList<>();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.room")) {
                for (Path file : files) {
                    try { manifests.add(read(file)); }
                    catch (IOException | RuntimeException invalid) {
                        LOG.log(System.Logger.Level.WARNING, "Skipped invalid saved room manifest.");
                    }
                }
            }
            manifests.sort(Comparator.comparing(Manifest::activity).reversed().thenComparing(Manifest::code));
            Map<UUID, Integer> selected = new HashMap<>();
            for (Manifest data : manifests) {
                if (result.size() >= limit) break;
                if (!includeCode.test(data.code()) ||
                        selected.getOrDefault(data.owner(), 0) >= remainingForOwner.applyAsInt(data.owner())) continue;
                try {
                    result.add(restore(data));
                    selected.merge(data.owner(), 1, Integer::sum);
                }
                catch (IOException | RuntimeException invalid) {
                    LOG.log(System.Logger.Level.WARNING, "Skipped invalid saved room manifest.");
                }
            }
            return List.copyOf(result);
        } catch (IOException e) {
            throw new StorageException("Could not read saved rooms.", e);
        }
    }

    /** Load one archived room, without opening other games. */
    public synchronized Optional<OnlineRoom> loadRoom(String code) {
        return loadChecked(code, ignored -> {});
    }

    /** Authorize and reserve capacity against the same manifest used for recovery. */
    synchronized Optional<OnlineRoom> loadForReconnect(String code, String token, RoomAuthenticator auth,
                                                       java.util.function.Consumer<UUID> checkCapacity) {
        return loadChecked(code, data -> {
            auth.requireRoomMember(data.code(), data.hashes(), token);
            checkCapacity.accept(data.owner());
        });
    }

    private Optional<OnlineRoom> loadChecked(String code, java.util.function.Consumer<Manifest> beforeRestore) {
        Manifest data;
        try { data = read(file(code)); }
        catch (NoSuchFileException missing) { return Optional.empty(); }
        catch (IOException | RuntimeException failure) {
            throw new StorageException("Could not read saved room manifest.", failure);
        }
        beforeRestore.accept(data);
        // Only a missing manifest means the room does not exist. Failures
        // restoring an existing manifest must remain storage errors.
        try { return Optional.of(restore(data)); }
        catch (IOException | RuntimeException failure) {
            throw new StorageException("Could not restore saved room.", failure);
        }
    }

    /** Read exactly the manifest-selected version, without repairing files. */
    synchronized Optional<GameJournal> findCommittedJournal(String code, UUID gameId, long version) {
        try {
            Manifest data = read(file(code));
            if (!data.gameId().equals(gameId) || data.gameVersion() != version) return Optional.empty();
            GameJournal journal = loadJournal(data);
            if (!journal.gameId().equals(gameId)) throw new IOException("Unmatched journal game ID.");
            return Optional.of(journal);
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        } catch (IOException failure) {
            throw new StorageException("Could not read the committed room journal.", failure);
        }
    }

    synchronized GameJournal committedJournal(String code, UUID gameId, long version) {
        return findCommittedJournal(code, gameId, version)
                .orElseThrow(() -> new IllegalStateException("The requested game version has not been saved."));
    }

    /**
     * Discover committed terminal histories independently of active-room capacity.
     * A crash after publishing a manifest may leave the coordinator repository
     * missing the last command (or the entire journal). Verify the committed
     * history without opening a live session, then import only the journal.
     * SavedGameRepository preserves any existing confirmed prefix and never
     * trusts a watermark copied from a different repository.
     */
    synchronized int recoverTerminalCheckpoints(SavedGameRepository checkpoints) {
        Objects.requireNonNull(checkpoints);
        int imported = 0;
        try (DirectoryStream<Path> manifests = Files.newDirectoryStream(dir, "*.room")) {
            for (Path path : manifests) {
                try {
                    Manifest data = read(path);
                    GameJournal journal = loadJournal(data);
                    if (!journal.isFinished()) continue;
                    if (!journal.gameId().equals(data.gameId()))
                        throw new IOException("Unmatched journal game ID.");
                    // An already confirmed identical terminal checkpoint needs
                    // no reconstruction. save() still compares all frozen inputs
                    // and entries under the repository's write lock.
                    var existing = checkpoints.load(data.gameId());
                    if (existing.isPresent() && existing.get().isFinished()
                            && existing.get().effectsConfirmedThrough() == data.gameVersion()
                            && existing.get().entries().size() == data.gameVersion()) {
                        checkpoints.save(journal);
                        continue;
                    }
                    GameSnapshot verified = factory.replay(journal, journal.entries().size()).snapshot();
                    if (!verified.gameId().equals(data.gameId()) || verified.version() != data.gameVersion()
                            || (!verified.abandoned() && verified.phase() != TurnPhase.GAME_FINISHED))
                        throw new IOException("Unmatched terminal room state.");
                    checkpoints.save(journal);
                    imported++;
                } catch (IOException | RuntimeException failure) {
                    // Keep the manifest and any existing checkpoint untouched.
                    // A later startup or explicit save can retry independently.
                    LOG.log(System.Logger.Level.WARNING, "Could not recover terminal room checkpoint.", failure);
                }
            }
        } catch (NoSuchFileException missing) {
            // No rooms have been published yet.
        } catch (IOException failure) {
            throw new StorageException("Could not enumerate committed room journals.", failure);
        }
        return imported;
    }

    private OnlineRoom restore(Manifest data) throws IOException {
        GameJournal journal = loadJournal(data);
        if (journal.entries().size() != data.gameVersion() || !journal.gameId().equals(data.gameId()))
            throw new IOException("Unmatched journal version.");
        // A committed manifest authenticates the room, but the coordinator
        // may already have persisted a longer accepted history for that game.
        // Only a verified extension may advance the manifest; divergence fails closed.
        Manifest selected = data;
        if (checkpoints != null) {
            var durable = checkpoints.load(data.gameId());
            if (durable.isPresent()) {
                GameJournal candidate = durable.get();
                if (candidate.entries().size() > journal.entries().size()) {
                    if (!isHistoryPrefix(journal, candidate))
                        throw new IOException("Checkpoint does not extend the committed room history.");
                    journal = candidate;
                    long version = journal.entries().size();
                    selected = new Manifest(data.code(), data.owner(), data.gameId(), version,
                            Math.addExact(data.roomVersion(), version - data.gameVersion()),
                            data.activity(), data.hashes(), data.ready(), data.votes());
                } else if (!isHistoryPrefix(candidate, journal)) {
                    throw new IOException("Committed room history conflicts with checkpoint.");
                }
            }
        }
        GameEngine engine = factory.restore(journal);
        GameSnapshot snapshot = engine.snapshot();
        if (!snapshot.gameId().equals(selected.gameId()) || snapshot.version() != selected.gameVersion())
            throw new IOException("Unmatched restored state.");
        SessionSpec spec = journal.spec();
        LobbySpec lobby = new LobbySpec(spec.difficulty(), spec.players().size(),
                spec.players().stream().filter(p -> p.kind() == PlayerKind.BOT).toList());
        OnlineRoom room = OnlineRoom.restore(selected.code(), selected.owner(), lobby, engine, selected.hashes(),
                selected.ready(), selected.votes(), selected.roomVersion(), selected.activity());
        // Publish the selected history before adding any new recovery command.
        // A failed write leaves the previous manifest intact and refuses recovery.
        if (checkpoints != null) {
            checkpoints.save(journal);
            var current = checkpoints.load(selected.gameId()).orElseThrow(
                    () -> new IOException("Missing recovered checkpoint."));
            if (!sameHistory(journal, current))
                throw new IOException("Checkpoint advanced during room recovery; retry.");
        }
        if (selected.gameVersion() != data.gameVersion()) {
            versioned(selected.gameId(), selected.gameVersion()).save(journal);
            write(selected);
        }
        if (!snapshot.paused() && !snapshot.abandoned() && snapshot.phase() != TurnPhase.GAME_FINISHED) {
            Result paused = engine.dispatch(new Command(UUID.randomUUID(), snapshot.version(), null,
                    CommandType.PAUSE, null, null));
            if (!paused.accepted()) throw new IOException("Could not pause restored room.");
            room.acceptEngineResult(paused, data.activity());
        }
        // Rebuild the replay copy from the selected durable history, not the
        // superseded manifest or the new, still-unconfirmed recovery pause.
        try {
            // The live engine may have appended a recovery pause. Save only the
            // history referenced by the published manifest.
            journals.save(journal.copyThrough(Math.toIntExact(selected.gameVersion())));
            cleanObsoleteVersions(selected);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "Could not synchronize replay copy of saved room.");
        }
        return room;
    }

    /** Explicit deletion is distinct from removing a live room or expiring a lobby. */
    public synchronized void delete(String code) {
        Path file = file(code);
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) { throw new StorageException("Could not delete room manifest.", e); }
        // The journal remains available for replay/history and is managed separately.
    }

    private SavedGameRepository versioned(UUID gameId, long version) {
        return new SavedGameRepository(dir.resolve("journal-versions")
                .resolve(gameId.toString()).resolve(Long.toString(version)));
    }

    private GameJournal loadJournal(Manifest data) throws IOException {
        var saved = versioned(data.gameId(), data.gameVersion()).load(data.gameId());
        if (saved.isEmpty()) saved = journals.load(data.gameId());
        GameJournal journal = saved.orElseThrow(() -> new IOException("Missing journal."));
        if (journal.entries().size() != data.gameVersion())
            throw new IOException("Unmatched journal version.");
        return journal;
    }

    private void cleanObsoleteVersions(Manifest current) {
        Path base = dir.resolve("journal-versions").resolve(current.gameId().toString());
        Set<Long> referenced = new HashSet<>();
        try (DirectoryStream<Path> manifests = Files.newDirectoryStream(dir, "*.room")) {
            for (Path path : manifests) {
                Manifest data = read(path);
                if (data.gameId().equals(current.gameId())) referenced.add(data.gameVersion());
            }
            if (!Files.isDirectory(base)) return;
            try (DirectoryStream<Path> versions = Files.newDirectoryStream(base)) {
                for (Path path : versions) {
                    if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                    long version;
                    try { version = Long.parseLong(path.getFileName().toString()); }
                    catch (NumberFormatException invalid) { continue; }
                    if (referenced.contains(version)) continue;
                    versioned(current.gameId(), version).delete(current.gameId());
                    try { Files.deleteIfExists(path); }
                    catch (DirectoryNotEmptyException ignored) { /* Preserve unexpected contents. */ }
                }
            }
        } catch (IOException | RuntimeException failure) {
            // Corrupt metadata is preserved and cleanup fails closed.
            LOG.log(System.Logger.Level.WARNING, "Could not clean obsolete room journal versions.");
        }
    }

    private void preservePrevious(String code, GameJournal journal) {
        Path previous = file(code);
        if (!hasSavedCode(code)) return;
        try {
            Manifest old = read(previous);
            if (!old.gameId().equals(journal.gameId())) throw new IOException("Room code belongs to another saved game.");
            GameJournal previousJournal = loadJournal(old);
            if (!isHistoryPrefix(previousJournal, journal))
                throw new IOException("New room save does not extend its committed history.");
            SavedGameRepository backup = versioned(old.gameId(), old.gameVersion());
            if (backup.load(old.gameId()).isEmpty()) backup.save(previousJournal);
        } catch (IOException e) {
            throw new StorageException("Could not preserve previous room save.", e);
        }
    }

    private void write(Manifest value) {
        Path temp = null;
        try {
            Files.createDirectories(dir);
            temp = Files.createTempFile(dir, ".room-", ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(MAGIC); out.writeInt(VERSION); out.writeUTF(value.code());
                out.writeUTF(value.owner().toString()); out.writeUTF(value.gameId().toString());
                out.writeLong(value.gameVersion()); out.writeLong(value.roomVersion()); out.writeUTF(value.activity().toString());
                out.writeInt(value.hashes().size());
                for (var seat : value.hashes().entrySet()) { out.writeUTF(seat.getKey().toString()); out.writeUTF(seat.getValue()); }
                writeIds(out, value.ready()); writeIds(out, value.votes());
            }
            try (FileChannel data = FileChannel.open(temp, StandardOpenOption.WRITE)) { data.force(true); }
            beforePublish.run();
            Files.move(temp, file(value.code()), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new StorageException("Could not save room manifest.", e);
        } finally {
            if (temp != null) try { Files.deleteIfExists(temp); }
            catch (IOException cleanup) { LOG.log(System.Logger.Level.WARNING, "Could not clean room temporary file."); }
        }
    }

    private Manifest read(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || attributes.size() > 16384)
            throw new IOException("Invalid room file.");
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("Invalid room version.");
            String code = in.readUTF();
            if (!path.equals(file(code))) throw new IOException("Room code mismatch.");
            UUID owner = UUID.fromString(in.readUTF()), gameId = UUID.fromString(in.readUTF());
            long gameVersion = in.readLong(), roomVersion = in.readLong();
            Instant activity = Instant.parse(in.readUTF());
            Map<UUID,String> hashes = new LinkedHashMap<>();
            for (int i = 0, count = count(in); i < count; i++) {
                UUID id = UUID.fromString(in.readUTF()); String hash = in.readUTF();
                if (!hash.matches("[0-9a-f]{64}") || hashes.putIfAbsent(id, hash) != null)
                    throw new IOException("Invalid seat credential.");
            }
            Set<UUID> ready = readIds(in), votes = readIds(in);
            if (in.read() != -1 || gameVersion < 0 || roomVersion < 0 || !hashes.containsKey(owner))
                throw new IOException("Invalid room manifest.");
            return new Manifest(code, owner, gameId, gameVersion, roomVersion, activity, Map.copyOf(hashes), ready, votes);
        }
    }

    private static int count(DataInputStream in) throws IOException {
        int count = in.readInt(); if (count < 0 || count > 4) throw new IOException("Invalid seat count."); return count;
    }
    private static void writeIds(DataOutputStream out, Set<UUID> ids) throws IOException {
        out.writeInt(ids.size()); for (UUID id : ids) out.writeUTF(id.toString());
    }
    private static Set<UUID> readIds(DataInputStream in) throws IOException {
        Set<UUID> ids = new HashSet<>();
        for (int i = 0, count = count(in); i < count; i++) if (!ids.add(UUID.fromString(in.readUTF())))
            throw new IOException("Duplicate seat.");
        return Set.copyOf(ids);
    }
    private Path file(String code) {
        if (code == null || !code.matches("[A-Z0-9]{6,8}")) throw new IllegalArgumentException("Invalid room code.");
        return dir.resolve(code + ".room");
    }
    private record Manifest(String code, UUID owner, UUID gameId, long gameVersion, long roomVersion,
                            Instant activity, Map<UUID,String> hashes, Set<UUID> ready, Set<UUID> votes) {}
}
