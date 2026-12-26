package Model;

import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.CellDto;
import Model.BonusContracts.Command;
import Model.BonusContracts.GameSnapshot;
import Model.BonusContracts.MoveDto;
import Model.BonusContracts.PendingDto;
import Model.BonusContracts.PlayerDto;
import Model.BonusContracts.PlayerSpec;
import Model.BonusContracts.QuestionDto;
import Model.BonusContracts.RollDto;
import Model.BonusContracts.SessionSpec;
import Model.BonusContracts.TokenDto;
import Model.LearningContracts.TopicStats;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * An append-only record of accepted session commands and their resulting
 * state. The original seed, bank order, seat configuration and learning
 * baseline are captured once so replay does not depend on a changed bank or
 * on learning attempts recorded after the game began.
 *
 * The game engine owns command dispatch, randomness and rule enforcement.
 * This model stores no network credentials, performs no file I/O, executes
 * no game actions and notifies no listeners. A replay engine verifies every
 * reconstructed state before accepting it as part of the session.
 */
public final class GameJournal {

    private static final String DIGEST_SCHEMA = "TIGGER_SNAPSHOT_SHA256_V1";

    private final int rulesVersion;
    private final UUID gameId;
    private final Instant startedAt;
    private final long seed;
    private final SessionSpec spec;
    private final List<Question> frozenBank;
    private final Map<UUID, List<TopicStats>> statsAtStart;

    // All access to the mutable append-only portion is synchronized.
    private final List<Entry> entries = new ArrayList<>();
    private final Set<UUID> commandIds = new HashSet<>();
    // A completed or abandoned session accepts no more commands. Its effects can
    // still be pending independently of the terminal marker.
    private boolean finished;
    // Contiguous, one-based prefix whose external effects have been confirmed.
    // Zero is also the safe default when reading an older journal.
    private int effectsConfirmedThrough;

    /**
     * A command already accepted by the engine, active milliseconds after it,
     * and the canonical lowercase hexadecimal SHA-256 of its resulting state.
     */
    public record Entry(Command command, long activeMillis, String stateDigest) {

        public Entry {
            Objects.requireNonNull(command, "Command is required");
            if (activeMillis < 0) {
                throw new IllegalArgumentException("Active time cannot be negative");
            }
            if (stateDigest == null || !stateDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("State digest must be lowercase hexadecimal SHA-256");
            }
        }

        /** Creates an entry directly from the committed engine snapshot. */
        public static Entry fromSnapshot(Command command, GameSnapshot snapshot) {
            Objects.requireNonNull(command, "Command is required");
            Objects.requireNonNull(snapshot, "Snapshot is required");
            if (command.expectedVersion() != snapshot.version() - 1) {
                throw new IllegalArgumentException("Snapshot must be the version after the command");
            }
            return new Entry(command, snapshot.elapsedMillis(), GameJournal.digest(snapshot));
        }
    }

    public GameJournal(int rulesVersion, UUID gameId, Instant startedAt, long seed,
                       SessionSpec spec, List<Question> frozenBank,
                       Map<UUID, List<TopicStats>> statsAtStart) {
        if (rulesVersion <= 0) {
            throw new IllegalArgumentException("Rules version must be positive");
        }
        this.rulesVersion = rulesVersion;
        this.gameId = Objects.requireNonNull(gameId, "Game ID is required");
        this.startedAt = Objects.requireNonNull(startedAt, "Start time is required");
        this.seed = seed;
        this.spec = Objects.requireNonNull(spec, "Session specification is required");
        this.frozenBank = freezeBank(frozenBank);
        this.statsAtStart = freezeStats(this.spec, statsAtStart);
    }

    private static List<Question> freezeBank(List<Question> bank) {
        Objects.requireNonNull(bank, "Frozen question bank is required");
        List<Question> snapshot = List.copyOf(bank);
        Set<Integer> ids = new HashSet<>();
        for (Question question : snapshot) {
            if (!ids.add(question.getId())) {
                throw new IllegalArgumentException("Duplicate frozen question ID: " + question.getId());
            }
        }
        // Never sort questions: seeded selection depends on their original order.
        return snapshot;
    }

    private static Map<UUID, List<TopicStats>> freezeStats(SessionSpec spec,
                                                         Map<UUID, List<TopicStats>> stats) {
        Objects.requireNonNull(stats, "Initial learning statistics are required");
        Set<UUID> profiles = new HashSet<>();
        for (PlayerSpec player : spec.players()) {
            profiles.add(player.profileId());
        }
        for (UUID profile : stats.keySet()) {
            if (!profiles.contains(profile)) {
                throw new IllegalArgumentException("Statistics do not belong to a session profile");
            }
        }

        Map<UUID, List<TopicStats>> copy = new LinkedHashMap<>();
        // Use the session's seat order, not the source map's iteration order.
        for (PlayerSpec player : spec.players()) {
            UUID profile = player.profileId();
            if (!stats.containsKey(profile)) continue; // A new profile may have no previous attempts.
            List<TopicStats> rows = List.copyOf(Objects.requireNonNull(
                    stats.get(profile), "Profile statistics are required"));
            Set<TopicId> topics = new HashSet<>();
            for (TopicStats row : rows) {
                if (!topics.add(row.topic())) {
                    throw new IllegalArgumentException("Duplicate statistics for topic " + row.topic());
                }
            }
            copy.put(profile, rows);
        }

        return Collections.unmodifiableMap(copy);
    }

    public int rulesVersion() { return rulesVersion; }
    public UUID gameId() { return gameId; }
    public Instant startedAt() { return startedAt; }
    public long seed() { return seed; }
    public SessionSpec spec() { return spec; }
    public List<Question> frozenBank() { return frozenBank; }
    public Map<UUID, List<TopicStats>> statsAtStart() { return statsAtStart; }

    /**
     * Records exactly one committed command. A retry must be handled by the
     * engine's idempotency cache, not appended as another change. Each entry
     * advances the version once, starting at expectedVersion == 0.
     */
    public synchronized void append(Entry entry) {
        append(entry, false);
    }

    /**
     * Engine entry point: bind the terminal marker to the same accepted
     * snapshot as the digest. A normal win and abandonment are both terminal.
     */
    public synchronized void append(Command command, GameSnapshot snapshot) {
        Objects.requireNonNull(command, "Command is required");
        Objects.requireNonNull(snapshot, "Snapshot is required");
        if (!gameId.equals(snapshot.gameId())
                || !startedAt.equals(snapshot.startedAt())
                || spec.difficulty() != snapshot.difficulty()
                || snapshot.abandoned() != (command.type() == BonusContracts.CommandType.ABANDON)) {
            throw new IllegalArgumentException("Snapshot does not belong to this committed session command");
        }
        append(Entry.fromSnapshot(command, snapshot), terminal(snapshot));
    }

    /**
     * Restores an entry and its explicit terminal marker from durable storage.
     * Use the snapshot overload for live accepted commands. The digest itself
     * is not reversible; only the engine can establish whether a move won.
     */
    public synchronized void append(Entry entry, boolean terminal) {
        Objects.requireNonNull(entry, "Journal entry is required");
        Command command = entry.command();
        if (commandIds.contains(command.commandId())) {
            throw new IllegalArgumentException("Command ID is already journaled");
        }
        if (command.expectedVersion() != entries.size()) {
            throw new IllegalArgumentException("Command version is not the next journal version");
        }
        if (!entries.isEmpty() && entry.activeMillis() < entries.getLast().activeMillis()) {
            throw new IllegalArgumentException("Active game time cannot decrease");
        }
        if (finished) {
            throw new IllegalStateException("A finished or abandoned session cannot accept more commands");
        }
        if (command.actor() != null && !hasSeat(command.actor())) {
            throw new IllegalArgumentException("Command actor is not a session participant");
        }
        if (command.targetColor() != null && !hasSeat(command.targetColor())) {
            throw new IllegalArgumentException("Command target is not a session participant");
        }
        // Fail before mutation if the persisted timestamp is outside Instant's range.
        startedAt.plusMillis(entry.activeMillis());

        entries.add(entry);
        commandIds.add(command.commandId());
        finished = terminal || command.type() == BonusContracts.CommandType.ABANDON;
    }

    /** True when the journal is terminal and cannot accept or resume gameplay. */
    public synchronized boolean isFinished() { return finished; }

    /**
     * Last contiguous command version for which all external persistence
     * effects were confirmed. This is storage metadata, not game state:
     * it does not change the command sequence, terminal flag or state digest.
     */
    public synchronized int effectsConfirmedThrough() {
        return effectsConfirmedThrough;
    }

    /** Terminal journals can still have unfinished effects after a partial failure. */
    public synchronized boolean hasPendingEffects() {
        return effectsConfirmedThrough < entries.size();
    }

    /**
     * Immutable ordered suffix to reconcile. Each entry's expectedVersion plus
     * one is the stable command version; its command ID and digest identify
     * that exact accepted command. No replay or external effect is executed here.
     */
    public synchronized List<Entry> pendingEffectEntries() {
        return List.copyOf(entries.subList(effectsConfirmedThrough, entries.size()));
    }

    /**
     * Advance by exactly one accepted command after all its external effects
     * have completed. An identical or older acknowledgement is harmless; a
     * skipped version or a version not in this journal is rejected.
     *
     * The repository must persist this checkpoint atomically. Merely calling
     * this method in memory does not imply a durable confirmation.
     */
    public synchronized void confirmEffects(int version) {
        if (version < 1 || version > entries.size()) {
            throw new IllegalArgumentException("Effect version is outside the journal");
        }
        if (version <= effectsConfirmedThrough) return;
        if (version != effectsConfirmedThrough + 1) {
            throw new IllegalArgumentException("Effect confirmations must be contiguous");
        }
        effectsConfirmedThrough = version;
    }

    /**
     * Repository-only restoration of a checked, durable prefix. Use only after
     * the saved bytes and matching journal history have been validated. A
     * restored checkpoint cannot move backwards or exceed the command count.
     */
    synchronized void restoreEffectsCheckpoint(int version) {
        if (version < effectsConfirmedThrough || version > entries.size()) {
            throw new IllegalArgumentException("Invalid restored effect checkpoint");
        }
        effectsConfirmedThrough = version;
    }

    private static boolean terminal(GameSnapshot snapshot) {
        return snapshot.abandoned() || snapshot.phase() == TurnPhase.GAME_FINISHED;
    }

    private boolean hasSeat(PlayerColor color) {
        return spec.players().stream().anyMatch(player -> player.color() == color);
    }

    /** A stable, immutable copy; later appends cannot change earlier readers. */
    public synchronized List<Entry> entries() {
        return List.copyOf(entries);
    }

    /**
     * Returns an independent journal containing exactly the first count
     * accepted commands. Zero represents the original seeded session.
     */
    public synchronized GameJournal copyThrough(int count) {
        if (count < 0 || count > entries.size()) {
            throw new IllegalArgumentException("Command count is outside the journal");
        }

        GameJournal copy = new GameJournal(rulesVersion, gameId, startedAt, seed,
                spec, frozenBank, statsAtStart);
        for (int i = 0; i < count; i++) {
            copy.append(entries.get(i), finished && i == entries.size() - 1);
        }
        // A historical prefix cannot claim effects for commands it does not contain.
        copy.restoreEffectsCheckpoint(Math.min(effectsConfirmedThrough, count));
        return copy;
    }

    /**
     * Verifies a reconstructed snapshot after a one-based number of accepted
     * commands. A mismatch throws rather than silently resuming a different
     * state. The zero-command initial board is recreated from the frozen
     * inputs; it does not have an entry of its own.
     */
    public synchronized void verifyState(int commandCount, GameSnapshot reconstructed) {
        Objects.requireNonNull(reconstructed, "Reconstructed snapshot is required");
        if (commandCount < 1 || commandCount > entries.size()) {
            throw new IllegalArgumentException("No recorded state for command count " + commandCount);
        }
        Entry expected = entries.get(commandCount - 1);
        if (!gameId.equals(reconstructed.gameId())
                || !startedAt.equals(reconstructed.startedAt())
                || spec.difficulty() != reconstructed.difficulty()
                || reconstructed.version() != commandCount
                || reconstructed.elapsedMillis() != expected.activeMillis()
                || terminal(reconstructed) != (finished && commandCount == entries.size())
                || !expected.stateDigest().equals(digest(reconstructed))) {
            throw new IllegalStateException("Reconstructed game state differs at command " + commandCount);
        }
    }

    /**
     * Deterministic digest of the complete shared game-state projection.
     * Lists retain semantic order (players, paths, answers, ranking); sets
     * are sorted by stable enum name. Nulls and empty values are distinct.
     * Strings use length-prefixed UTF-16 code units, numbers fixed-width
     * big-endian values, enums their names. No locale, toString(), object
     * identity, Java serialization or collection hash order is involved.
     *
     * Future changes to this encoding require a new schema/rules version.
     * Replay still reconstructs private engine state from the frozen seed and
     * commands; this digest checks the resulting public snapshot after each.
     */
    public static String digest(GameSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "Game snapshot is required");
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            try (DataOutputStream out = new DataOutputStream(
                    new DigestOutputStream(OutputStream.nullOutputStream(), sha256))) {
                CanonicalWriter writer = new CanonicalWriter(out);
                writer.text(DIGEST_SCHEMA);
                writer.snapshot(snapshot);
            }
            return HexFormat.of().formatHex(sha256.digest());
        } catch (NoSuchAlgorithmException | IOException failure) {
            throw new IllegalStateException("Cannot calculate canonical game-state digest", failure);
        }
    }

    /** Single, versioned encoding shared by save-time and replay-time checks. */
    private static final class CanonicalWriter {

        private final DataOutputStream out;

        private CanonicalWriter(DataOutputStream out) { this.out = out; }

        private void snapshot(GameSnapshot s) throws IOException {
            uuid(s.gameId());
            out.writeLong(s.version());
            enumValue(s.difficulty());
            list(s.players(), this::player);
            list(s.cells(), this::cell);
            list(s.tokens(), this::token);
            enumValue(s.activePlayer());
            enumValue(s.phase());
            nullable(s.roll(), this::roll);
            list(s.legalMoves(), this::move);
            list(s.allowedCommands().stream().map(Enum::name).sorted().toList(), this::text);
            nullable(s.pending(), this::pending);
            nullable(s.lastAnswer(), this::answer);
            uuid(s.lastAnswerEventId());
            list(s.ranking(), this::enumValue);
            out.writeBoolean(s.paused());
            out.writeBoolean(s.abandoned());
            out.writeLong(s.elapsedMillis());
            text(s.notice());
            instant(s.startedAt());
        }

        private void player(PlayerDto p) throws IOException {
            uuid(p.profileId());
            text(p.name());
            enumValue(p.color());
            enumValue(p.kind());
            text(p.avatarId());
            text(p.tokenStyle());
            out.writeInt(p.finishedTokens());
        }

        private void cell(CellDto c) throws IOException {
            text(c.pathId());
            out.writeInt(c.index());
            enumValue(c.type());
            enumValue(c.owner());
            enumValue(c.questionDifficulty());
            out.writeDouble(c.x());
            out.writeDouble(c.y());
            out.writeDouble(c.w());
            out.writeDouble(c.h());
        }

        private void token(TokenDto t) throws IOException {
            out.writeInt(t.tokenId());
            enumValue(t.owner());
            enumValue(t.state());
            text(t.pathId());
            nullable(t.index(), out::writeInt);
            out.writeDouble(t.x());
            out.writeDouble(t.y());
        }

        private void roll(RollDto r) throws IOException {
            out.writeInt(r.regular());
            nullable(r.multiplier(), out::writeInt);
            enumValue(r.kind());
            out.writeInt(r.commonSteps());
            out.writeInt(r.homeSteps());
        }

        private void move(MoveDto m) throws IOException {
            out.writeInt(m.tokenId());
            list(m.path(), this::position);
            nullable(m.destination(), this::position);
            enumValue(m.destinationState());
        }

        private void position(BoardPosition p) throws IOException {
            text(p.pathId());
            out.writeInt(p.squareIndex());
        }

        private void pending(PendingDto p) throws IOException {
            uuid(p.eventId());
            enumValue(p.type());
            enumValue(p.actor());
            nullable(p.question(), this::question);
            list(p.opponents(), this::enumValue);
            list(p.eligibleTokenIds(), out::writeInt);
            out.writeBoolean(p.requiresAck());
        }

        private void question(QuestionDto q) throws IOException {
            out.writeInt(q.id());
            enumValue(q.topic());
            enumValue(q.difficulty());
            text(q.text());
            list(q.options(), this::text);
        }

        private void answer(AnswerDto a) throws IOException {
            out.writeInt(a.questionId());
            out.writeInt(a.selectedIndex());
            out.writeInt(a.correctIndex());
            out.writeBoolean(a.correct());
            out.writeInt(a.movementDelta());
        }

        private void text(String value) throws IOException {
            if (value == null) {
                out.writeInt(-1);
            } else {
                out.writeInt(value.length());
                out.writeChars(value);
            }
        }

        private void enumValue(Enum<?> value) throws IOException {
            text(value == null ? null : value.name());
        }

        private void uuid(UUID value) throws IOException {
            nullable(value, id -> {
                out.writeLong(id.getMostSignificantBits());
                out.writeLong(id.getLeastSignificantBits());
            });
        }

        private void instant(Instant value) throws IOException {
            out.writeLong(value.getEpochSecond());
            out.writeInt(value.getNano());
        }

        private <T> void list(List<T> values, Encoder<T> encoder) throws IOException {
            out.writeInt(values.size());
            for (T value : values) encoder.write(value);
        }

        private <T> void nullable(T value, Encoder<T> encoder) throws IOException {
            out.writeBoolean(value != null);
            if (value != null) encoder.write(value);
        }

        @FunctionalInterface
        private interface Encoder<T> {
            void write(T value) throws IOException;
        }
    }
}
