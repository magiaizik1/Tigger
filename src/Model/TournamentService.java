package Model;

import Model.BonusContracts.GameMode;
import Model.BonusContracts.PlayerKind;
import Model.BonusContracts.PlayerSpec;
import Model.BonusContracts.SessionSpec;
import Model.ExtraContracts.Profile;
import Model.ExtraContracts.TournamentMatch;
import Model.ExtraContracts.TournamentSnapshot;
import Model.ExtraContracts.TournamentStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Single-elimination tournaments for four to eight human profiles.
 * SQLite is the authoritative store: every mutation is committed atomically,
 * including match binding and advancement. Clients never choose a winner.
 */
public final class TournamentService {
    private static final Logger LOG = Logger.getLogger(TournamentService.class.getName());
    private final Path storage;
    private final Path database;
    private final EngineFactory factory;
    private final AchievementService achievements;
    private final SecureRandom random = new SecureRandom();

    private record Slot(int round, int position, TournamentMatch match) {}

    private static final class Bracket {
        final UUID id;
        final Difficulty difficulty;
        final GameMode mode;
        final UUID host;
        final String invite;
        final List<Profile> entrants = new ArrayList<>();
        final List<Slot> slots = new ArrayList<>();
        TournamentStatus status;
        boolean championAwarded;

        Bracket(UUID id, Difficulty difficulty, GameMode mode, UUID host,
                String invite, TournamentStatus status, boolean championAwarded) {
            this.id = id;
            this.difficulty = difficulty;
            this.mode = mode;
            this.host = host;
            this.invite = invite;
            this.status = status;
            this.championAwarded = championAwarded;
        }

        List<Slot> ordered() {
            return slots.stream().sorted(Comparator.comparingInt(Slot::round)
                    .thenComparingInt(Slot::position)).toList();
        }

        Optional<Slot> next() {
            if (status != TournamentStatus.IN_PROGRESS) return Optional.empty();
            return ordered().stream().filter(slot -> !slot.match().finished()).findFirst();
        }

        Optional<Slot> at(int round, int position) {
            return slots.stream().filter(s -> s.round() == round && s.position() == position).findFirst();
        }

        Slot find(UUID matchId) {
            Objects.requireNonNull(matchId, "Match ID is required.");
            return slots.stream().filter(s -> s.match().matchId().equals(matchId)).findFirst()
                    .orElseThrow(() -> new NoSuchElementException("Tournament match not found."));
        }

        Slot current(UUID matchId) {
            Slot slot = find(matchId);
            if (next().filter(s -> s.match().matchId().equals(matchId)).isEmpty()
                    || slot.match().profileIds().size() != 2)
                throw new IllegalStateException("Only the next unfinished two-player match is playable.");
            return slot;
        }

        void replace(Slot slot, TournamentMatch value) {
            slots.set(slots.indexOf(slot), new Slot(slot.round(), slot.position(), value));
        }

        Profile profile(UUID profileId) {
            return entrants.stream().filter(p -> p.profileId().equals(profileId)).findFirst()
                    .orElseThrow(() -> new StorageException("Missing tournament entrant."));
        }

        TournamentSnapshot snapshot() {
            List<UUID> ranking = List.of();
            if (status == TournamentStatus.FINISHED) {
                int round = rounds(entrants.size());
                Slot finalMatch = at(round, 0).orElseThrow(() ->
                        new StorageException("Finished tournament has no final match."));
                Map<UUID, Integer> seed = new HashMap<>();
                for (int i = 0; i < entrants.size(); i++) seed.put(entrants.get(i).profileId(), i);
                List<UUID> result = new ArrayList<>();
                result.add(finalMatch.match().ranking().getFirst());
                ordered().stream()
                        .filter(s -> s.match().profileIds().size() == 2 && s.match().finished())
                        .sorted(Comparator.comparingInt(Slot::round).reversed()
                                .thenComparingInt(s -> seed.get(s.match().ranking().get(1))))
                        .forEach(s -> result.add(s.match().ranking().get(1)));
                ranking = List.copyOf(result);
            }
            return new TournamentSnapshot(id, status, difficulty, mode, host, entrants,
                    ordered().stream().map(Slot::match).toList(), ranking);
        }
    }

    public TournamentService(Path storage, EngineFactory factory, AchievementService achievements) {
        this.factory = Objects.requireNonNull(factory, "Engine factory is required.");
        this.achievements = Objects.requireNonNull(achievements, "Achievement service is required.");
        try {
            this.storage = Files.createDirectories(Objects.requireNonNull(storage)).toRealPath();
        } catch (IOException e) {
            throw new StorageException("Cannot open tournament directory.", e);
        }
        database = this.storage.resolve("tournaments.sqlite");
        initialize();
        // The bracket is already durable; a separate achievement outage must
        // not prevent the service from opening or serving other tournaments.
        retryPendingChampionAwards();
    }

    /** Retry every durable pending award independently (also callable by maintenance). */
    public void retryPendingChampionAwards() {
        for (UUID id : transaction(c -> {
            List<UUID> pending = new ArrayList<>();
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                    "SELECT id FROM tournaments WHERE status='FINISHED' AND champion_awarded=0")) {
                while (rs.next()) pending.add(UUID.fromString(rs.getString(1)));
            }
            return pending;
        })) tryAwardChampion(id);
    }

    public TournamentSnapshot create(List<Profile> entrants, Difficulty difficulty) {
        List<Profile> profiles = validateEntrants(entrants, true);
        Objects.requireNonNull(difficulty);
        return transaction(c -> {
            Bracket b = new Bracket(UUID.randomUUID(), difficulty, GameMode.LOCAL,
                    null, null, TournamentStatus.CREATED, false);
            b.entrants.addAll(profiles);
            seedBracket(b);
            insert(c, b);
            return b.snapshot();
        });
    }

    /** The host joins through the same invite flow before starting the tournament. */
    public TournamentSnapshot createOnline(UUID hostProfileId, Difficulty difficulty) {
        Objects.requireNonNull(hostProfileId);
        Objects.requireNonNull(difficulty);
        byte[] secret = new byte[18];
        random.nextBytes(secret);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        return transaction(c -> {
            Bracket b = new Bracket(UUID.randomUUID(), difficulty, GameMode.ONLINE,
                    hostProfileId, code, TournamentStatus.CREATED, false);
            insert(c, b);
            return b.snapshot();
        });
    }

    public String inviteCode(UUID tournamentId, UUID hostProfileId) {
        return transaction(c -> {
            Bracket b = load(c, tournamentId);
            requireHost(b, hostProfileId);
            return b.invite;
        });
    }

    public TournamentSnapshot join(UUID tournamentId, String code, Profile entrant) {
        Objects.requireNonNull(entrant);
        return transaction(c -> {
            Bracket b = load(c, tournamentId);
            if (b.mode != GameMode.ONLINE || code == null || code.length() != b.invite.length()
                    || !MessageDigest.isEqual(b.invite.getBytes(StandardCharsets.UTF_8),
                        code.getBytes(StandardCharsets.UTF_8)))
                throw new SecurityException("Invalid tournament invitation.");
            if (b.status != TournamentStatus.CREATED)
                throw new IllegalStateException("Tournament registration has closed.");
            Optional<Profile> existing = b.entrants.stream()
                    .filter(p -> p.profileId().equals(entrant.profileId())).findFirst();
            if (existing.isPresent()) {
                if (!existing.get().equals(entrant))
                    throw new IllegalArgumentException("Entrant is already registered with different details.");
                return b.snapshot();
            }
            if (b.entrants.size() >= 8) throw new IllegalStateException("Tournament is full.");
            b.entrants.add(entrant);
            write(c, b);
            return b.snapshot();
        });
    }

    public TournamentSnapshot start(UUID tournamentId, UUID hostProfileId) {
        return transaction(c -> {
            Bracket b = load(c, tournamentId);
            requireHost(b, hostProfileId);
            if (b.status != TournamentStatus.CREATED)
                throw new IllegalStateException("Tournament has already started.");
            if (b.entrants.size() < 4)
                throw new IllegalStateException("Register at least four entrants before start.");
            validateEntrants(b.entrants, true);
            if (b.entrants.stream().noneMatch(p -> p.profileId().equals(b.host)))
                throw new IllegalStateException("The host must join as an entrant before start.");
            seedBracket(b);
            write(c, b);
            return b.snapshot();
        });
    }

    public Optional<TournamentMatch> nextMatch(UUID tournamentId) {
        return transaction(c -> load(c, tournamentId).next().map(Slot::match));
    }

    public SessionSpec matchSpec(UUID tournamentId, UUID matchId, GameMode mode) {
        Objects.requireNonNull(mode);
        return transaction(c -> spec(load(c, tournamentId), matchId, mode));
    }

    private static SessionSpec spec(Bracket b, UUID matchId, GameMode mode) {
        if (b.mode != mode) throw new IllegalArgumentException("Match mode must match tournament mode.");
        List<UUID> participants = b.current(matchId).match().profileIds();
        List<PlayerSpec> players = new ArrayList<>();
        for (int i = 0; i < participants.size(); i++) {
            Profile p = b.profile(participants.get(i));
            players.add(new PlayerSpec(p.profileId(), p.name(), i == 0 ? PlayerColor.RED : PlayerColor.BLUE,
                    PlayerKind.HUMAN, null, p.preferredTopics(), p.avatarId(), p.tokenStyle()));
        }
        return new SessionSpec(mode, b.difficulty, players);
    }

    /** Convenience for desktop composition: create and bind a real isolated match engine. */
    public GameEngine createMatchEngine(UUID tournamentId, UUID matchId) {
        return transaction(c -> {
            Bracket b = load(c, tournamentId);
            SessionSpec spec = spec(b, matchId, GameMode.LOCAL);
            if (b.current(matchId).match().gameId() != null)
                throw new IllegalStateException("Match is already bound; resume the saved game.");
            GameEngine engine = factory.create(spec);
            bindGame(c, b, matchId, engine.snapshot().gameId());
            return engine;
        });
    }

    /** The trusted composition root binds the ID of the actual created engine. */
    public void bindGame(UUID tournamentId, UUID matchId, UUID gameId) {
        Objects.requireNonNull(gameId, "Game ID is required.");
        transaction(c -> {
            bindGame(c, load(c, tournamentId), matchId, gameId);
            return null;
        });
    }

    private static void bindGame(Connection c, Bracket b, UUID matchId, UUID gameId) throws SQLException {
        Slot slot = b.find(matchId);
        TournamentMatch m = slot.match();
        if (gameId.equals(m.gameId())) return; // exact retry
        b.current(matchId);
        if (m.gameId() != null) throw new IllegalStateException("Match is already bound to another game.");
        if (b.mode == GameMode.ONLINE && m.roomCode() == null)
            throw new IllegalStateException("Online match requires a bound room.");
        if (exists(c, "SELECT 1 FROM tournament_matches WHERE game_id=?", gameId.toString())
                || exists(c, "SELECT 1 FROM retired_tournament_games WHERE game_id=?", gameId.toString()))
            throw new IllegalArgumentException("Game ID is already used by a tournament match.");
        b.replace(slot, new TournamentMatch(matchId, m.profileIds(), gameId, m.roomCode(), List.of(), false));
        write(c, b);
    }

    public void bindOnlineRoom(UUID tournamentId, UUID matchId, String roomCode) {
        if (!TextValidation.hasVisibleContent(roomCode) || !roomCode.equals(roomCode.strip()))
            throw new IllegalArgumentException("Room code is required.");
        transaction(c -> {
            Bracket b = load(c, tournamentId);
            if (b.mode != GameMode.ONLINE) throw new IllegalStateException("Local matches do not have rooms.");
            Slot slot = b.current(matchId);
            TournamentMatch m = slot.match();
            if (roomCode.equals(m.roomCode())) return null;
            if (m.roomCode() != null || m.gameId() != null)
                throw new IllegalStateException("Match already has a room or game.");
            if (exists(c, "SELECT 1 FROM tournament_matches WHERE room_code=?", roomCode))
                throw new IllegalArgumentException("Room is already bound to a tournament match.");
            b.replace(slot, new TournamentMatch(matchId, m.profileIds(), null, roomCode, List.of(), false));
            write(c, b);
            return null;
        });
    }

    /** Room adapters must also authenticate the calling profile. No spectator seats. */
    public boolean authorizeMatch(UUID tournamentId, UUID matchId, UUID profileId) {
        if (profileId == null || tournamentId == null || matchId == null) return false;
        return transaction(c -> {
            Bracket b;
            try { b = load(c, tournamentId); }
            catch (NoSuchElementException e) { return false; }
            return b.mode == GameMode.ONLINE && b.next()
                    .filter(slot -> slot.match().matchId().equals(matchId)
                            && slot.match().profileIds().size() == 2
                            && slot.match().profileIds().contains(profileId)).isPresent();
        });
    }

    /**
     * Trusted coordinator calls this only when the corresponding engine was
     * abandoned or its binding could not be established. A retired game cannot
     * later be reused or advance the bracket. The next match becomes playable again.
     */
    public void unbindGame(UUID tournamentId, UUID matchId, UUID gameId) {
        Objects.requireNonNull(gameId);
        transaction(c -> {
            Bracket b = load(c, tournamentId);
            Slot slot = b.current(matchId);
            TournamentMatch m = slot.match();
            if (!gameId.equals(m.gameId())) throw new IllegalArgumentException("Game binding does not match.");
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO retired_tournament_games(game_id) VALUES(?)")) {
                ps.setString(1, gameId.toString());
                ps.executeUpdate();
            }
            b.replace(slot, new TournamentMatch(matchId, m.profileIds(), null, null, List.of(), false));
            write(c, b);
            return null;
        });
    }

    /** Release an unstarted online room; no game binding may be discarded by this operation. */
    public void unbindOnlineRoom(UUID tournamentId, UUID matchId, String roomCode) {
        Objects.requireNonNull(roomCode);
        transaction(c -> {
            Bracket b = load(c, tournamentId);
            Slot slot = b.current(matchId);
            TournamentMatch m = slot.match();
            if (b.mode != GameMode.ONLINE || m.gameId() != null || !roomCode.equals(m.roomCode()))
                throw new IllegalArgumentException("Unstarted room binding does not match.");
            b.replace(slot, new TournamentMatch(matchId, m.profileIds(), null, null, List.of(), false));
            write(c, b);
            return null;
        });
    }

    /**
     * Records a trusted match result and attempts the champion award. The
     * bracket remains durable even if the separate achievement store is
     * temporarily unavailable. For checkpoint confirmation use
     * {@link #confirmGameResult(UUID, List)} instead.
     */
    public TournamentSnapshot recordResult(UUID tournamentId, UUID matchId,
                                            UUID gameId, List<UUID> ranking) {
        Objects.requireNonNull(gameId, "Completed game ID is required.");
        List<UUID> result = List.copyOf(ranking);
        TournamentSnapshot snapshot = transaction(c -> recordMatchResult(c, tournamentId, matchId, gameId, result));
        if (snapshot.status() == TournamentStatus.FINISHED) tryAwardChampion(tournamentId);
        return snapshot;
    }

    /**
     * Checkpoint completion boundary, shared by desktop and web coordinators.
     * Ordinary games have no tournament binding. For a bound game, commit and
     * validate its exact ranking; for the final, also durably publish the
     * champion award and its confirmation flag before returning. A failure
     * must reach the coordinator, even when the bracket already committed.
     * Retrying the same game/ranking never advances the bracket twice.
     */
    public void confirmGameResult(UUID gameId, List<UUID> rankedProfiles) {
        Objects.requireNonNull(gameId, "Completed game ID is required.");
        List<UUID> ranking = List.copyOf(rankedProfiles);
        UUID finalTournament = transaction(c -> {
            UUID tournamentId, matchId;
            try (PreparedStatement query = c.prepareStatement(
                    "SELECT tournament_id, match_id FROM tournament_matches WHERE game_id=?")) {
                query.setString(1, gameId.toString());
                try (ResultSet rows = query.executeQuery()) {
                    if (!rows.next()) return null;
                    tournamentId = UUID.fromString(rows.getString(1));
                    matchId = UUID.fromString(rows.getString(2));
                }
            }
            TournamentSnapshot snapshot = recordMatchResult(c, tournamentId, matchId, gameId, ranking);
            // Only the actual final owns this effect, even if a semifinal is
            // reconciled after the bracket has already reached FINISHED.
            return snapshot.status() == TournamentStatus.FINISHED
                    && snapshot.matches().getLast().matchId().equals(matchId) ? tournamentId : null;
        });
        // Unlike best-effort maintenance, this call deliberately propagates
        // failures. The coordinator keeps this checkpoint unconfirmed until
        // the idempotent award and its durable flag both succeed.
        if (finalTournament != null) awardChampion(finalTournament);
    }

    private static TournamentSnapshot recordMatchResult(Connection c, UUID tournamentId, UUID matchId,
                                                        UUID gameId, List<UUID> result) throws SQLException {
        Bracket b = load(c, tournamentId);
        Slot slot = b.find(matchId);
        TournamentMatch m = slot.match();
        if (m.profileIds().size() != 2 || !gameId.equals(m.gameId())
                || result.size() != 2 || new HashSet<>(result).size() != 2
                || !m.profileIds().containsAll(result))
            throw new IllegalArgumentException("Game ID or result does not match the bound two-player match.");
        if (m.finished()) {
            if (!m.ranking().equals(result))
                throw new IllegalArgumentException("Finished match has a different result.");
            return b.snapshot();
        }
        b.current(matchId);
        b.replace(slot, new TournamentMatch(matchId, m.profileIds(), gameId, m.roomCode(), result, true));
        advance(b);
        write(c, b);
        return b.snapshot();
    }

    /** Alternative trusted adapter that verifies completion directly against the engine. */
    public TournamentSnapshot recordResult(UUID tournamentId, UUID matchId, GameEngine engine) {
        Objects.requireNonNull(engine);
        var frame = engine.snapshot();
        if (!engine.live() || engine.finalResult().isEmpty() || frame.abandoned()
                || frame.phase() != TurnPhase.GAME_FINISHED)
            throw new IllegalArgumentException("A real completed game is required.");
        TournamentSnapshot tournament = get(tournamentId);
        TournamentMatch match = tournament.matches().stream()
                .filter(m -> m.matchId().equals(matchId)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("Tournament match not found."));
        SessionSpec actual = engine.spec();
        List<UUID> ids = actual.players().stream().map(PlayerSpec::profileId).toList();
        if (actual.difficulty() != tournament.difficulty() || actual.mode() != tournament.mode()
                || !ids.equals(match.profileIds()) || actual.players().stream().anyMatch(p -> p.kind() != PlayerKind.HUMAN))
            throw new IllegalArgumentException("Engine does not belong to this tournament match.");
        Map<PlayerColor, UUID> profiles = new EnumMap<>(PlayerColor.class);
        actual.players().forEach(p -> profiles.put(p.color(), p.profileId()));
        List<UUID> ranking = frame.ranking().stream().map(profiles::get).toList();
        return recordResult(tournamentId, matchId, frame.gameId(), ranking);
    }

    public TournamentSnapshot get(UUID tournamentId) {
        return transaction(c -> load(c, tournamentId).snapshot());
    }

    /** Desktop resume picker. Web authorization remains the responsibility of the adapter. */
    public List<TournamentSnapshot> list() {
        return transaction(c -> {
            List<UUID> ids = new ArrayList<>();
            try (Statement statement = c.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT id FROM tournaments ORDER BY rowid DESC")) {
                while (rs.next()) ids.add(UUID.fromString(rs.getString(1)));
            }
            List<TournamentSnapshot> result = new ArrayList<>();
            for (UUID id : ids) result.add(load(c, id).snapshot());
            return List.copyOf(result);
        });
    }

    /** Every state change is already durable; save also retries any pending champion award. */
    public void save(UUID tournamentId) {
        TournamentSnapshot snapshot = get(tournamentId);
        if (snapshot.status() == TournamentStatus.FINISHED) tryAwardChampion(tournamentId);
    }

    private void tryAwardChampion(UUID tournamentId) {
        try {
            awardChampion(tournamentId);
        } catch (StorageException failure) {
            // Do not set champion_awarded on failure. Exact-result retries,
            // save(), explicit maintenance or the next reopen can retry it.
            LOG.log(Level.WARNING, "Champion award remains pending for tournament " + tournamentId, failure);
        }
    }

    private void awardChampion(UUID tournamentId) {
        UUID champion = transaction(c -> {
            Bracket b = load(c, tournamentId);
            return b.status == TournamentStatus.FINISHED && !b.championAwarded
                    ? b.snapshot().finalRanking().getFirst() : null;
        });
        if (champion == null) return;
        // Do not hold the tournament database lock during the independent
        // achievement transaction. Awarding the same tournament is idempotent.
        achievements.onTournamentFinished(champion, tournamentId);
        transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE tournaments SET champion_awarded=1 WHERE id=? AND status='FINISHED'")) {
                ps.setString(1, tournamentId.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static List<Profile> validateEntrants(List<Profile> entrants, boolean requireMinimum) {
        List<Profile> copy = List.copyOf(entrants);
        if (copy.size() > 8 || (requireMinimum && copy.size() < 4)
                || copy.stream().map(Profile::profileId).distinct().count() != copy.size())
            throw new IllegalArgumentException("Choose four to eight distinct player profiles.");
        return copy;
    }

    private static void requireHost(Bracket b, UUID host) {
        if (b.mode != GameMode.ONLINE || host == null || !host.equals(b.host))
            throw new SecurityException("Tournament host required.");
    }

    private static int rounds(int count) { return count <= 4 ? 2 : 3; }

    private static TournamentMatch match(List<UUID> ids) {
        boolean bye = ids.size() == 1;
        return new TournamentMatch(UUID.randomUUID(), ids, null, null, bye ? ids : List.of(), bye);
    }

    private static void seedBracket(Bracket b) {
        int[] seeds = b.entrants.size() <= 4 ? new int[]{1, 4, 2, 3}
                : new int[]{1, 8, 4, 5, 2, 7, 3, 6};
        for (int i = 0; i < seeds.length; i += 2) {
            List<UUID> profiles = new ArrayList<>();
            for (int j = i; j < i + 2; j++) {
                if (seeds[j] <= b.entrants.size()) profiles.add(b.entrants.get(seeds[j] - 1).profileId());
            }
            b.slots.add(new Slot(1, i / 2, match(profiles)));
        }
        b.status = TournamentStatus.IN_PROGRESS;
        advance(b);
    }

    /** A parent match is created exactly once when both child winners exist. */
    private static void advance(Bracket b) {
        int total = rounds(b.entrants.size());
        for (int round = 1; round < total; round++) {
            int childCount = 1 << (total - round);
            for (int position = 0; position < childCount / 2; position++) {
                if (b.at(round + 1, position).isPresent()) continue;
                var left = b.at(round, position * 2);
                var right = b.at(round, position * 2 + 1);
                if (left.isPresent() && right.isPresent() && left.get().match().finished()
                        && right.get().match().finished()) {
                    b.slots.add(new Slot(round + 1, position, match(List.of(
                            left.get().match().ranking().getFirst(), right.get().match().ranking().getFirst()))));
                }
            }
        }
        if (b.at(total, 0).filter(s -> s.match().finished()).isPresent())
            b.status = TournamentStatus.FINISHED;
    }

    // Persistence -----------------------------------------------------------

    @FunctionalInterface private interface SqlWork<T> { T run(Connection connection) throws SQLException; }

    private <T> T transaction(SqlWork<T> work) {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + database)) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA busy_timeout=10000");
                s.execute("PRAGMA foreign_keys=ON");
                s.execute("BEGIN IMMEDIATE");
            }
            try {
                T result = work.run(c);
                try (Statement s = c.createStatement()) { s.execute("COMMIT"); }
                return result;
            } catch (SQLException | RuntimeException | Error failure) {
                try (Statement s = c.createStatement()) { s.execute("ROLLBACK"); }
                catch (SQLException rollback) { failure.addSuppressed(rollback); }
                throw failure;
            }
        } catch (SQLException e) {
            throw new StorageException("Tournament storage operation failed.", e);
        }
    }

    private void initialize() {
        transaction(c -> {
            try (Statement s = c.createStatement()) {
                s.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS tournaments (
                        id TEXT PRIMARY KEY NOT NULL,
                        difficulty TEXT NOT NULL,
                        mode TEXT NOT NULL CHECK(mode IN ('LOCAL','ONLINE')),
                        host_id TEXT,
                        invitation TEXT,
                        status TEXT NOT NULL CHECK(status IN ('CREATED','IN_PROGRESS','FINISHED')),
                        champion_awarded INTEGER NOT NULL CHECK(champion_awarded IN (0,1)),
                        CHECK((mode='ONLINE' AND host_id IS NOT NULL AND invitation IS NOT NULL)
                              OR (mode='LOCAL' AND host_id IS NULL AND invitation IS NULL))
                    )
                    """);
                s.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS tournament_entrants (
                        tournament_id TEXT NOT NULL REFERENCES tournaments(id) ON DELETE CASCADE,
                        seed INTEGER NOT NULL CHECK(seed BETWEEN 1 AND 8),
                        profile_id TEXT NOT NULL, name TEXT NOT NULL,
                        avatar TEXT NOT NULL, token_style TEXT NOT NULL, topics TEXT NOT NULL,
                        PRIMARY KEY(tournament_id, seed), UNIQUE(tournament_id, profile_id)
                    )
                    """);
                s.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS tournament_matches (
                        tournament_id TEXT NOT NULL REFERENCES tournaments(id) ON DELETE CASCADE,
                        round_no INTEGER NOT NULL CHECK(round_no BETWEEN 1 AND 3),
                        slot_no INTEGER NOT NULL CHECK(slot_no BETWEEN 0 AND 3),
                        match_id TEXT PRIMARY KEY NOT NULL,
                        first_id TEXT NOT NULL, second_id TEXT,
                        game_id TEXT UNIQUE, room_code TEXT UNIQUE, winner_id TEXT,
                        UNIQUE(tournament_id, round_no, slot_no),
                        CHECK(second_id IS NULL OR first_id<>second_id),
                        CHECK(winner_id IS NULL OR winner_id=first_id OR winner_id=second_id),
                        CHECK(second_id IS NOT NULL OR (winner_id=first_id AND game_id IS NULL AND room_code IS NULL)),
                        CHECK(second_id IS NULL OR winner_id IS NULL OR game_id IS NOT NULL)
                    )
                    """);
                s.executeUpdate("CREATE TABLE IF NOT EXISTS retired_tournament_games(game_id TEXT PRIMARY KEY NOT NULL)");
            }
            return null;
        });
    }

    private static void insert(Connection c, Bracket b) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO tournaments(id,difficulty,mode,host_id,invitation,status,champion_awarded)
                VALUES(?,?,?,?,?,?,?)
                """)) {
            ps.setString(1, b.id.toString());
            ps.setString(2, b.difficulty.name());
            ps.setString(3, b.mode.name());
            ps.setString(4, string(b.host));
            ps.setString(5, b.invite);
            ps.setString(6, b.status.name());
            ps.setInt(7, b.championAwarded ? 1 : 0);
            ps.executeUpdate();
        }
        write(c, b);
    }

    private static void write(Connection c, Bracket b) throws SQLException {
        b.snapshot(); // validate the DTO before any stored state is replaced
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE tournaments SET status=?,champion_awarded=? WHERE id=?")) {
            ps.setString(1, b.status.name());
            ps.setInt(2, b.championAwarded ? 1 : 0);
            ps.setString(3, b.id.toString());
            ps.executeUpdate();
        }
        for (String sql : List.of("DELETE FROM tournament_matches WHERE tournament_id=?",
                "DELETE FROM tournament_entrants WHERE tournament_id=?")) {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, b.id.toString());
                ps.executeUpdate();
            }
        }
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO tournament_entrants(tournament_id,seed,profile_id,name,avatar,token_style,topics)
                VALUES(?,?,?,?,?,?,?)
                """)) {
            int seed = 0;
            for (Profile p : b.entrants) {
                ps.setString(1, b.id.toString());
                ps.setInt(2, ++seed);
                ps.setString(3, p.profileId().toString());
                ps.setString(4, p.name());
                ps.setString(5, p.avatarId());
                ps.setString(6, p.tokenStyle());
                ps.setString(7, String.join(",", p.preferredTopics().stream().map(Enum::name).toList()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO tournament_matches(tournament_id,round_no,slot_no,match_id,first_id,
                                               second_id,game_id,room_code,winner_id)
                VALUES(?,?,?,?,?,?,?,?,?)
                """)) {
            for (Slot slot : b.ordered()) {
                TournamentMatch m = slot.match();
                ps.setString(1, b.id.toString());
                ps.setInt(2, slot.round());
                ps.setInt(3, slot.position());
                ps.setString(4, m.matchId().toString());
                ps.setString(5, m.profileIds().getFirst().toString());
                ps.setString(6, m.profileIds().size() == 2 ? m.profileIds().get(1).toString() : null);
                ps.setString(7, string(m.gameId()));
                ps.setString(8, m.roomCode());
                ps.setString(9, m.finished() ? m.ranking().getFirst().toString() : null);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static Bracket load(Connection c, UUID id) throws SQLException {
        Objects.requireNonNull(id, "Tournament ID is required.");
        try {
            Bracket b;
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM tournaments WHERE id=?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NoSuchElementException("Tournament not found.");
                    b = new Bracket(id, Difficulty.valueOf(rs.getString("difficulty")),
                            GameMode.valueOf(rs.getString("mode")), uuid(rs.getString("host_id")),
                            rs.getString("invitation"), TournamentStatus.valueOf(rs.getString("status")),
                            rs.getInt("champion_awarded") != 0);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("""
                    SELECT * FROM tournament_entrants WHERE tournament_id=? ORDER BY seed
                    """)) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String topics = rs.getString("topics");
                        List<TopicId> preferences = topics.isEmpty() ? List.of()
                                : Arrays.stream(topics.split(",", -1)).map(TopicId::valueOf).toList();
                        b.entrants.add(new Profile(uuid(rs.getString("profile_id")), rs.getString("name"),
                                rs.getString("avatar"), rs.getString("token_style"), preferences));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("""
                    SELECT * FROM tournament_matches WHERE tournament_id=? ORDER BY round_no,slot_no
                    """)) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        UUID first = uuid(rs.getString("first_id")), second = uuid(rs.getString("second_id"));
                        UUID winner = uuid(rs.getString("winner_id"));
                        List<UUID> participants = second == null ? List.of(first) : List.of(first, second);
                        if (winner != null && !participants.contains(winner))
                            throw new StorageException("Stored winner is not a match participant.");
                        List<UUID> ranking = winner == null ? List.of() : second == null ? List.of(winner)
                                : List.of(winner, winner.equals(first) ? second : first);
                        b.slots.add(new Slot(rs.getInt("round_no"), rs.getInt("slot_no"),
                                new TournamentMatch(uuid(rs.getString("match_id")), participants,
                                        uuid(rs.getString("game_id")), rs.getString("room_code"), ranking, winner != null)));
                    }
                }
            }
            b.snapshot();
            return b;
        } catch (IllegalArgumentException | NullPointerException | IndexOutOfBoundsException e) {
            throw new StorageException("Invalid stored tournament.", e);
        }
    }

    private static boolean exists(Connection c, String sql, String key) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    private static UUID uuid(String value) { return value == null ? null : UUID.fromString(value); }
    private static String string(UUID value) { return value == null ? null : value.toString(); }
}
