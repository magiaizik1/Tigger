package Model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import Model.LearningContracts.AnswerAttempt;
import Model.LearningContracts.LearningReport;
import Model.LearningContracts.TopicStats;

/**
 * Persistent learning history, independent of game rankings. Callers submit only
 * confirmed human answers (game or practice), never bot, preview or replay events.
 */
public final class LearningAnalyticsService {
    private static final int MAX_RECOMMENDATIONS = 3;
    private static final int MIN_ATTEMPTS = 3;
    private static final double TARGET_ACCURACY = 0.70;

    private static final String CREATE_ATTEMPTS = """
            CREATE TABLE IF NOT EXISTS attempts (
                attempt_id TEXT PRIMARY KEY NOT NULL,
                game_id TEXT NOT NULL,
                profile_id TEXT NOT NULL,
                question_id INTEGER NOT NULL CHECK(question_id > 0),
                topic_id TEXT NOT NULL,
                difficulty TEXT NOT NULL,
                correct INTEGER NOT NULL CHECK(correct IN (0, 1)),
                practice INTEGER NOT NULL CHECK(practice IN (0, 1)),
                answered_at TEXT NOT NULL
            )
            """;
    private static final String INSERT_ATTEMPT = """
            INSERT INTO attempts (attempt_id, game_id, profile_id, question_id, topic_id,
                                  difficulty, correct, practice, answered_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(attempt_id) DO NOTHING
            """;
    private static final String SELECT_ATTEMPT = """
            SELECT game_id, profile_id, question_id, topic_id, difficulty,
                   correct, practice, answered_at
            FROM attempts WHERE attempt_id = ?
            """;
    private static final String COUNTS = """
            SELECT topic_id, COUNT(*) AS total, SUM(correct) AS successes
            FROM attempts
            """;

    private final Path database;

    public LearningAnalyticsService(Path database) {
        this.database = database.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.database.getParent());
            try (var connection = open(); var statement = connection.createStatement()) {
                statement.executeUpdate(CREATE_ATTEMPTS);
                statement.executeUpdate("""
                        CREATE INDEX IF NOT EXISTS attempts_profile_topic
                        ON attempts(profile_id, topic_id)
                        """);
            }
        } catch (IOException | SQLException e) {
            throw new StorageException("Could not initialize learning history.", e);
        }
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + database);
    }

    /** Identical retries are safe across processes; conflicting IDs are rejected. */
    public void record(AnswerAttempt attempt) {
        Objects.requireNonNull(attempt);
        try (var connection = open()) {
            connection.setAutoCommit(false);
            try (var insert = connection.prepareStatement(INSERT_ATTEMPT)) {
                insert.setString(1, attempt.attemptId().toString());
                insert.setString(2, attempt.gameId().toString());
                insert.setString(3, attempt.profileId().toString());
                insert.setInt(4, attempt.questionId());
                insert.setString(5, attempt.topic().name());
                insert.setString(6, attempt.difficulty().name());
                insert.setBoolean(7, attempt.correct());
                insert.setBoolean(8, attempt.practice());
                insert.setString(9, attempt.answeredAt().toString());
                if (insert.executeUpdate() == 0 && !matchesStoredAttempt(connection, attempt)) {
                    throw new StorageException("Conflicting learning attempt ID.");
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } catch (SQLException e) {
            throw new StorageException("Could not save the learning attempt.", e);
        }
    }

    private static boolean matchesStoredAttempt(Connection connection, AnswerAttempt attempt)
            throws SQLException {
        try (var query = connection.prepareStatement(SELECT_ATTEMPT)) {
            query.setString(1, attempt.attemptId().toString());
            try (var row = query.executeQuery()) {
                return row.next()
                        && attempt.gameId().toString().equals(row.getString("game_id"))
                        && attempt.profileId().toString().equals(row.getString("profile_id"))
                        && attempt.questionId() == row.getInt("question_id")
                        && attempt.topic().name().equals(row.getString("topic_id"))
                        && attempt.difficulty().name().equals(row.getString("difficulty"))
                        && (attempt.correct() ? 1 : 0) == row.getInt("correct")
                        && (attempt.practice() ? 1 : 0) == row.getInt("practice")
                        && attempt.answeredAt().toString().equals(row.getString("answered_at"));
            }
        }
    }

    public LearningReport report(UUID profileId) {
        // Derive totals and recommendations from one read, even during concurrent games.
        List<TopicStats> topics = stats(profileId);
        int attempts = topics.stream().mapToInt(TopicStats::attempts).sum();
        int correct = topics.stream().mapToInt(TopicStats::correct).sum();
        return new LearningReport(profileId, attempts, correct, topics,
                recommendations(topics, MAX_RECOMMENDATIONS));
    }

    public List<TopicStats> stats(UUID profileId) {
        return List.copyOf(counts(Objects.requireNonNull(profileId)).values());
    }

    /** Only the authorized admin service should expose these anonymous counts. */
    public Map<TopicId, TopicStats> aggregate() {
        return Map.copyOf(counts(null));
    }

    private Map<TopicId, TopicStats> counts(UUID profileId) {
        String sql = COUNTS + (profileId == null ? "" : " WHERE profile_id = ?") + " GROUP BY topic_id";
        var result = new EnumMap<TopicId, TopicStats>(TopicId.class);
        try (var connection = open(); var query = connection.prepareStatement(sql)) {
            if (profileId != null) {
                query.setString(1, profileId.toString());
            }
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    var topic = TopicId.valueOf(rows.getString("topic_id"));
                    result.put(topic, new TopicStats(topic, rows.getInt("total"), rows.getInt("successes")));
                }
            }
            return result;
        } catch (SQLException | IllegalArgumentException e) {
            throw new StorageException("Could not read learning statistics.", e);
        }
    }

    /**
     * Recommend observed topics below 70% accuracy or with fewer than three attempts.
     * Prioritize lower accuracy, then fewer attempts, then stable topic order.
     */
    public List<TopicId> recommend(UUID profileId, int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("Recommendation limit must be non-negative.");
        }
        return recommendations(stats(profileId), limit);
    }

    private static List<TopicId> recommendations(List<TopicStats> topics, int limit) {
        return topics.stream()
                .filter(stats -> stats.topic() != TopicId.UNCLASSIFIED)
                .filter(stats -> stats.attempts() < MIN_ATTEMPTS || accuracy(stats) < TARGET_ACCURACY)
                .sorted(Comparator.comparingDouble(LearningAnalyticsService::accuracy)
                        .thenComparingInt(TopicStats::attempts).thenComparing(TopicStats::topic))
                .limit(Math.min(limit, MAX_RECOMMENDATIONS))
                .map(TopicStats::topic)
                .toList();
    }

    // A grouped database row always contains at least one attempt.
    private static double accuracy(TopicStats stats) {
        return (double) stats.correct() / stats.attempts();
    }
}
