package Model;

import Model.BonusContracts.EventKind;
import Model.BonusContracts.GameEvent;
import Model.ExtraContracts.Achievement;
import Model.ExtraContracts.PracticeResult;
import Model.LearningContracts.AnswerAttempt;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Awards persistent, display-only achievements for confirmed human activity.
 *
 * Use the same SQLite path as LearningAnalyticsService. Learning attempts are
 * recorded by the coordinator/practice session before notifying this service.
 * The event ledger stores achievement source IDs, not a second question bank
 * or a second set of topic statistics.
 */
public final class AchievementService {
    private static final String GAME_CORRECT = "GAME_CORRECT";
    private static final String GAME_INCORRECT = "GAME_INCORRECT";
    private static final String GAME_CAPTURE = "GAME_CAPTURE";
    private static final String PRACTICE_CORRECT = "PRACTICE_CORRECT";
    private static final String PRACTICE_INCORRECT = "PRACTICE_INCORRECT";

    private final Path db;
    private final Clock clock;

    public AchievementService(Path db, Clock clock) {
        this.db = Objects.requireNonNull(db).toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock);
        // Ensure the authoritative learning schema exists, without copying it.
        new LearningAnalyticsService(this.db);
        transaction(connection -> {
            execute(connection, """
                    CREATE TABLE IF NOT EXISTS achievement_awards (
                        profile_id TEXT NOT NULL,
                        achievement_id TEXT NOT NULL,
                        name TEXT NOT NULL,
                        description TEXT NOT NULL,
                        earned_at TEXT NOT NULL,
                        source_id TEXT NOT NULL,
                        PRIMARY KEY (profile_id, achievement_id)
                    )
                    """);
            execute(connection, """
                    CREATE TABLE IF NOT EXISTS achievement_games (
                        game_id TEXT PRIMARY KEY NOT NULL,
                        state TEXT NOT NULL CHECK(state IN ('ACTIVE', 'FINISHED', 'ABANDONED'))
                    )
                    """);
            execute(connection, """
                    CREATE TABLE IF NOT EXISTS achievement_game_finishes (
                        game_id TEXT NOT NULL,
                        profile_id TEXT NOT NULL,
                        placement INTEGER NOT NULL CHECK(placement BETWEEN 1 AND 4),
                        PRIMARY KEY (game_id, profile_id),
                        UNIQUE (game_id, placement)
                    )
                    """);
            execute(connection, """
                    CREATE TABLE IF NOT EXISTS achievement_events (
                        event_id TEXT PRIMARY KEY NOT NULL,
                        profile_id TEXT NOT NULL,
                        session_id TEXT NOT NULL,
                        kind TEXT NOT NULL CHECK(kind IN (
                            'GAME_CORRECT', 'GAME_INCORRECT', 'GAME_CAPTURE',
                            'PRACTICE_CORRECT', 'PRACTICE_INCORRECT'
                        ))
                    )
                    """);
            execute(connection, """
                    CREATE INDEX IF NOT EXISTS achievement_events_profile
                    ON achievement_events(profile_id, session_id, kind)
                    """);
        });
    }

    /**
     * The coordinator forwards only real human events, never bot/demo/replay
     * events. Game achievements remain pending until a confirmed finish.
     * An abandonment applies to the entire game, even without an actor profile.
     */
    public void onGameEvent(UUID profileId, UUID gameId, GameEvent event) {
        Objects.requireNonNull(gameId);
        Objects.requireNonNull(event);
        if (event.kind() == EventKind.ABANDONED) {
            transaction(connection -> {
                ensureGame(connection, gameId);
                execute(connection, """
                        UPDATE achievement_games SET state = 'ABANDONED'
                        WHERE game_id = ? AND state = 'ACTIVE'
                        """, gameId);
            });
            return;
        }
        if (event.kind() != EventKind.ANSWERED && event.kind() != EventKind.CAPTURE) {
            return;
        }
        Objects.requireNonNull(profileId, "Actor profile ID is required.");
        if (event.actor() == null) {
            throw new IllegalArgumentException("An achievement event requires an actor.");
        }
        String kind = event.kind() == EventKind.CAPTURE ? GAME_CAPTURE
                : event.answer().correct() ? GAME_CORRECT : GAME_INCORRECT;

        transaction(connection -> {
            ensureGame(connection, gameId);
            if (!"ACTIVE".equals(gameState(connection, gameId))) {
                return; // Abandoned or completed sessions cannot add new events.
            }
            rememberEvent(connection, event.eventId(), profileId, gameId, kind);
        });
    }

    /** Call after LearningAnalyticsService.record(attempt). */
    public void onPracticeAttempt(AnswerAttempt attempt) {
        Objects.requireNonNull(attempt);
        if (!attempt.practice()) {
            throw new IllegalArgumentException("Expected a confirmed practice attempt.");
        }
        transaction(connection -> {
            rememberEvent(connection, attempt.attemptId(), attempt.profileId(),
                    attempt.gameId(), attempt.correct() ? PRACTICE_CORRECT : PRACTICE_INCORRECT);
            awardAnswerMilestones(connection, attempt.profileId());
            awardTopicMastery(connection, attempt.profileId(), attempt.attemptId());
        });
    }

    public void onPracticeFinished(UUID profileId, PracticeResult result) {
        Objects.requireNonNull(profileId);
        Objects.requireNonNull(result);
        if (result.total() == 0) return; // An empty pool is not a completed practice.
        transaction(connection -> {
            requireCompletedPractice(connection, profileId, result);
            award(connection, profileId, "completed_practice", "Completed Practice",
                    "Complete a non-empty practice session.", result.sessionId());
            awardAnswerMilestones(connection, profileId);
            awardTopicMastery(connection, profileId, result.sessionId());
        });
    }

    /** Called only for the winning profile when a real tournament finishes. */
    public void onTournamentFinished(UUID profileId, UUID tournamentId) {
        Objects.requireNonNull(profileId);
        Objects.requireNonNull(tournamentId);
        transaction(connection -> award(connection, profileId, "tournament_champion",
                "Tournament Champion", "Win a tournament.", tournamentId));
    }

    /**
     * Called once per human participant at actual game completion, after all
     * accepted answer events have been persisted by the coordinator.
     * Repeating an identical completion is safe.
     */
    public void onGameFinished(UUID profileId, UUID gameId, int placement) {
        Objects.requireNonNull(profileId);
        Objects.requireNonNull(gameId);
        if (placement < 1 || placement > 4) {
            throw new IllegalArgumentException("Placement must be between 1 and 4.");
        }

        transaction(connection -> {
            ensureGame(connection, gameId);
            if ("ABANDONED".equals(gameState(connection, gameId))) return;

            Integer previous = existingPlacement(connection, gameId, profileId);
            if (previous != null && previous != placement) {
                throw new IllegalArgumentException("Conflicting placement for this game.");
            }
            if (previous == null) {
                try (var query = prepared(connection, """
                        SELECT 1 FROM achievement_game_finishes
                        WHERE game_id = ? AND placement = ?
                        """, gameId, placement);
                     var rows = query.executeQuery()) {
                    if (rows.next()) {
                        throw new IllegalArgumentException("Placement is already assigned.");
                    }
                }
                execute(connection, """
                        INSERT INTO achievement_game_finishes(game_id, profile_id, placement)
                        VALUES (?, ?, ?)
                        """, gameId, profileId, placement);
            }
            execute(connection, """
                    UPDATE achievement_games SET state = 'FINISHED'
                    WHERE game_id = ? AND state = 'ACTIVE'
                    """, gameId);

            if (placement == 1) {
                award(connection, profileId, "first_win", "First Win",
                        "Finish a game in first place.", gameId);
            }
            awardAnswerMilestones(connection, profileId);
            awardFirstCapture(connection, profileId);
            awardTopicMastery(connection, profileId, gameId);
        });
    }

    /** Returns an immutable list scoped to one profile. */
    public List<Achievement> list(UUID profileId) {
        Objects.requireNonNull(profileId);
        try (Connection connection = open();
             var query = prepared(connection, """
                     SELECT achievement_id, name, description, earned_at
                     FROM achievement_awards WHERE profile_id = ?
                     """, profileId);
             var rows = query.executeQuery()) {
            var result = new ArrayList<Achievement>();
            while (rows.next()) {
                result.add(new Achievement(rows.getString("achievement_id"), rows.getString("name"),
                        rows.getString("description"), Instant.parse(rows.getString("earned_at"))));
            }
            result.sort(Comparator.comparing(Achievement::earnedAt).thenComparing(Achievement::id));
            return List.copyOf(result);
        } catch (SQLException | IllegalArgumentException e) {
            throw new StorageException("Could not read achievements.", e);
        }
    }

    private static void requireCompletedPractice(Connection connection, UUID profileId,
                                                 PracticeResult result) throws SQLException {
        try (var query = prepared(connection, """
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN kind = 'PRACTICE_CORRECT' THEN 1 ELSE 0 END), 0) AS correct
                FROM achievement_events
                WHERE profile_id = ? AND session_id = ?
                    AND kind IN ('PRACTICE_CORRECT', 'PRACTICE_INCORRECT')
                """, profileId, result.sessionId());
             var rows = query.executeQuery()) {
            if (!rows.next() || rows.getInt("total") != result.total()
                    || rows.getInt("correct") != result.correct()) {
                throw new IllegalArgumentException("Practice result does not match confirmed attempts.");
            }
        }
    }

    private void awardAnswerMilestones(Connection connection, UUID profileId) throws SQLException {
        // Eligible game events require a completed game for this participant.
        // Practice attempts are eligible immediately after a confirmed answer.
        List<UUID> correct = eventIds(connection, """
                SELECT e.event_id FROM achievement_events e
                WHERE e.profile_id = ? AND (
                    e.kind = 'PRACTICE_CORRECT' OR (
                        e.kind = 'GAME_CORRECT' AND EXISTS (
                            SELECT 1 FROM achievement_game_finishes f
                            WHERE f.game_id = e.session_id AND f.profile_id = e.profile_id
                        )
                    )
                )
                ORDER BY e.rowid
                LIMIT 5
                """, profileId);
        if (!correct.isEmpty()) {
            award(connection, profileId, "first_correct_answer", "First Correct Answer",
                    "Answer a question correctly.", correct.getFirst());
        }
        if (correct.size() == 5) {
            award(connection, profileId, "five_correct_answers", "5 Correct Answers",
                    "Answer five questions correctly.", correct.get(4));
        }
    }

    private void awardFirstCapture(Connection connection, UUID profileId) throws SQLException {
        List<UUID> captures = eventIds(connection, """
                SELECT e.event_id FROM achievement_events e
                JOIN achievement_game_finishes f
                    ON f.game_id = e.session_id AND f.profile_id = e.profile_id
                WHERE e.profile_id = ? AND e.kind = 'GAME_CAPTURE'
                ORDER BY e.rowid LIMIT 1
                """, profileId);
        if (!captures.isEmpty()) {
            award(connection, profileId, "first_capture", "First Capture",
                    "Capture a token in a completed game.", captures.getFirst());
        }
    }

    /**
     * LearningAnalyticsService owns the attempts table. Its public aggregate
     * API also counts unfinished games, so this query reads the same source
     * rows and filters by the achievement ledger/completion state. No learning
     * statistics are stored here. Practice and completed game answers count;
     * abandoned games never contribute to a mastery medal.
     */
    private void awardTopicMastery(Connection connection, UUID profileId, UUID sourceId)
            throws SQLException {
        List<TopicId> mastered = new ArrayList<>();
        try (var query = prepared(connection, """
                SELECT a.topic_id
                FROM attempts a
                JOIN achievement_events e
                    ON e.event_id = a.attempt_id AND e.profile_id = a.profile_id
                    AND e.session_id = a.game_id
                WHERE a.profile_id = ? AND a.topic_id <> 'UNCLASSIFIED' AND (
                    (a.practice = 1 AND e.kind IN ('PRACTICE_CORRECT', 'PRACTICE_INCORRECT'))
                    OR
                    (a.practice = 0 AND e.kind IN ('GAME_CORRECT', 'GAME_INCORRECT')
                        AND EXISTS (
                            SELECT 1 FROM achievement_game_finishes f
                            WHERE f.game_id = a.game_id AND f.profile_id = a.profile_id
                        ))
                )
                GROUP BY a.topic_id
                HAVING COUNT(*) >= 10 AND SUM(a.correct) * 5 >= COUNT(*) * 4
                """, profileId);
             var rows = query.executeQuery()) {
            while (rows.next()) mastered.add(TopicId.valueOf(rows.getString("topic_id")));
        }
        for (TopicId topic : mastered) {
            String label = topicLabel(topic);
            award(connection, profileId, "topic_mastery:" + topic.name(), "Topic Mastery: " + label,
                    "Reach at least 80% correct answers after 10 attempts in " + label + ".", sourceId);
        }
    }

    private static String topicLabel(TopicId topic) {
        return switch (topic) {
            case REQUIREMENTS -> "Requirements";
            case LIFECYCLE_AGILE -> "Life Cycle & Agile";
            case REVIEWS -> "Reviews";
            case MODELING_ARCHITECTURE -> "Modeling & Architecture";
            case DESIGN_PATTERNS -> "Design Patterns";
            case UI_DESIGN -> "User Interface Design";
            case WHITE_BLACK_TESTING -> "White/Black Box Testing";
            case TESTING_LIFECYCLE -> "Testing During Life Cycle";
            case SOFTWARE_EVOLUTION -> "Software Evolution";
            case UNCLASSIFIED -> "Unclassified";
        };
    }

    private void award(Connection connection, UUID profileId, String id, String name,
                       String description, UUID sourceId) throws SQLException {
        execute(connection, """
                INSERT INTO achievement_awards
                    (profile_id, achievement_id, name, description, earned_at, source_id)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(profile_id, achievement_id) DO NOTHING
                """, profileId, id, name, description, clock.instant().toString(), sourceId);
    }

    private static void rememberEvent(Connection connection, UUID eventId, UUID profileId,
                                      UUID sessionId, String kind) throws SQLException {
        execute(connection, """
                INSERT INTO achievement_events(event_id, profile_id, session_id, kind)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(event_id) DO NOTHING
                """, eventId, profileId, sessionId, kind);
        try (var query = prepared(connection, """
                SELECT profile_id, session_id, kind FROM achievement_events WHERE event_id = ?
                """, eventId);
             var rows = query.executeQuery()) {
            if (!rows.next() || !profileId.toString().equals(rows.getString("profile_id"))
                    || !sessionId.toString().equals(rows.getString("session_id"))
                    || !kind.equals(rows.getString("kind"))) {
                throw new IllegalArgumentException("Conflicting achievement source event.");
            }
        }
    }

    private static void ensureGame(Connection connection, UUID gameId) throws SQLException {
        execute(connection, """
                INSERT INTO achievement_games(game_id, state) VALUES (?, 'ACTIVE')
                ON CONFLICT(game_id) DO NOTHING
                """, gameId);
    }

    private static String gameState(Connection connection, UUID gameId) throws SQLException {
        try (var query = prepared(connection, "SELECT state FROM achievement_games WHERE game_id = ?", gameId);
             var rows = query.executeQuery()) {
            if (!rows.next()) throw new SQLException("Achievement game state is missing.");
            return rows.getString("state");
        }
    }

    private static Integer existingPlacement(Connection connection, UUID gameId, UUID profileId)
            throws SQLException {
        try (var query = prepared(connection, """
                SELECT placement FROM achievement_game_finishes WHERE game_id = ? AND profile_id = ?
                """, gameId, profileId);
             var rows = query.executeQuery()) {
            return rows.next() ? rows.getInt("placement") : null;
        }
    }

    private static List<UUID> eventIds(Connection connection, String sql, UUID profileId)
            throws SQLException {
        List<UUID> result = new ArrayList<>();
        try (var query = prepared(connection, sql, profileId);
             var rows = query.executeQuery()) {
            while (rows.next()) result.add(UUID.fromString(rows.getString("event_id")));
        }
        return result;
    }

    private Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + db);
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    private static PreparedStatement prepared(Connection connection, String sql, Object... args)
            throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < args.length; i++) {
                Object value = args[i];
                statement.setObject(i + 1, value instanceof UUID ? value.toString() : value);
            }
            return statement;
        } catch (SQLException e) {
            statement.close();
            throw e;
        }
    }

    private static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = prepared(connection, sql, args)) {
            statement.executeUpdate();
        }
    }

    @FunctionalInterface
    private interface Transaction { void run(Connection connection) throws SQLException; }

    /** A SQLite write lock serializes concurrent instances; rollback is atomic. */
    private void transaction(Transaction action) {
        try (Connection connection = open(); var statement = connection.createStatement()) {
            statement.execute("BEGIN IMMEDIATE");
            try {
                action.run(connection);
                statement.execute("COMMIT");
            } catch (SQLException | RuntimeException e) {
                try {
                    statement.execute("ROLLBACK");
                } catch (SQLException rollbackFailure) {
                    e.addSuppressed(rollbackFailure);
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new StorageException("Could not save achievements.", e);
        }
    }
}
