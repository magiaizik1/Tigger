package Model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.util.function.Supplier;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;

/**
 * Stores questions in a local SQLite database.
 * Supports persistent storage and transactional replacement
 * of the question bank.
 */
public final class SqliteQuestionRepository
        implements QuestionRepository {

    private final Path databasePath;
    private static final Object INITIALIZATION_MONITOR = new Object();

    private static final String CREATE_TABLE = """
            CREATE TABLE questions (
                id INTEGER PRIMARY KEY CHECK (id > 0),
                difficulty TEXT NOT NULL
                    CHECK (difficulty IN ('EASY', 'MEDIUM', 'HARD')),
                text TEXT NOT NULL CHECK (length(trim(text)) > 0),
                option0 TEXT NOT NULL CHECK (length(trim(option0)) > 0),
                option1 TEXT NOT NULL CHECK (length(trim(option1)) > 0),
                option2 TEXT NOT NULL CHECK (length(trim(option2)) > 0),
                option3 TEXT NOT NULL CHECK (length(trim(option3)) > 0),
                correct_index INTEGER NOT NULL
                    CHECK (typeof(correct_index) = 'integer'
                       AND correct_index BETWEEN 0 AND 3),
                topic_id TEXT NOT NULL DEFAULT 'UNCLASSIFIED',
                source_refs TEXT NOT NULL DEFAULT ''
            )
            """;

    private static final String SELECT_QUESTIONS = """
            SELECT id, typeof(id) AS id_type, difficulty, text,
                   option0, option1, option2, option3,
                   correct_index, topic_id, source_refs,
                   typeof(correct_index) AS correct_index_type
            FROM questions
            ORDER BY id
            """;

    private static final String INSERT_QUESTION = """
            INSERT INTO questions (
                id, difficulty, text,
                option0, option1, option2, option3,
                correct_index, topic_id, source_refs
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    public SqliteQuestionRepository(Path databasePath) {
        this.databasePath = Objects.requireNonNull(
                databasePath, "Database path is required.")
                .toAbsolutePath()
                .normalize();
    }

    /**
     * Creates and populates the database on the first run.
     * An existing database is validated rather than overwritten.
     */
    public void initializeIfFirstRun(List<Question> seed) {
        initializeIfFirstRun(() -> seed);
    }

    /** Seed is read only after an exclusive initialization lock confirms it is needed. */
    void initializeIfFirstRun(Supplier<List<Question>> seed) {
        synchronized (INITIALIZATION_MONITOR) {
            try {
                Path directory = Files.createDirectories(databasePath.getParent());
                Path lockFile = directory.resolve(databasePath.getFileName() + ".init.lock");
                try (FileChannel channel = FileChannel.open(lockFile,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     FileLock lock = channel.lock()) {
                    initializeLocked(seed);
                }
            } catch (IOException | SecurityException failure) {
                throw new StorageException("Cannot initialize the question database.", failure);
            }
        }
    }

    // The lock also covers validation of a file reserved by another process.
    private synchronized void initializeLocked(Supplier<List<Question>> seed) {
        if (Files.exists(databasePath)) {
            loadAll();
            return;
        }

        List<Question> supplied = seed.get();
        validateQuestions(supplied);
        List<Question> snapshot = List.copyOf(supplied);

        boolean created = false;

        try {
            Files.createDirectories(databasePath.getParent());

            // Reserve the database file without overwriting
            // an existing question bank.
            Files.createFile(databasePath);
            created = true;

            try (Connection connection = openConnection()) {

                connection.setAutoCommit(false);

                try {
                    createSchema(connection);
                    insertQuestions(connection, snapshot);

                    connection.commit();

                } catch (SQLException | RuntimeException failure) {

                    rollback(connection, failure);
                    throw failure;
                }
            }

        } catch (IOException | SQLException | RuntimeException failure) {

            // Remove an incomplete database created by this attempt.
            if (created) {
                try {
                    Files.deleteIfExists(databasePath);
                } catch (IOException | SecurityException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }

            throw new StorageException(
                    "Cannot initialize the question database.",
                    failure);
        }
    }
    @Override
    public synchronized List<Question> loadAll() {

        try (Connection connection = openExisting()) {
            return readQuestions(connection);
        } catch (SQLException | IllegalArgumentException | NullPointerException failure) {
            throw new StorageException("Cannot load questions from the database.", failure);
        }
    }

    private List<Question> readQuestions(Connection connection) throws SQLException {
        List<Question> questions = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(SELECT_QUESTIONS);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {

                if (!"integer".equals(result.getString("id_type"))) {
                    throw new StorageException(
                            "Invalid question ID type in database.");
                }

                long id = result.getLong("id");

                if (result.wasNull()
                        || id <= 0
                        || id > Integer.MAX_VALUE) {

                    throw new StorageException(
                            "Invalid question ID in database.");
                }

                String correctIndexType =
                        result.getString("correct_index_type");

                if (!"integer".equals(correctIndexType)) {
                    throw new StorageException(
                            "Invalid correct answer index type in database.");
                }

                long storedCorrectIndex =
                        result.getLong("correct_index");

                if (result.wasNull()
                        || storedCorrectIndex < 0
                        || storedCorrectIndex > 3) {

                    throw new StorageException(
                            "Invalid correct answer index in database.");
                }

                int correctIndex = (int) storedCorrectIndex;

                Difficulty difficulty = Difficulty.valueOf(
                        result.getString("difficulty"));

                List<String> options = List.of(
                        result.getString("option0"),
                        result.getString("option1"),
                        result.getString("option2"),
                        result.getString("option3"));

                Question question = new Question(
                        (int) id,
                        result.getString("text"),
                        options,
                        correctIndex,
                        difficulty,
                        TopicId.valueOf(result.getString("topic_id")),
                        FileQuestionRepository.decodeSources(result.getString("source_refs")));

                questions.add(question);
            }

            validateQuestions(questions);

            return List.copyOf(questions);

        }
    }

    /**
     * Replaces the stored question bank in a single transaction.
     * If any operation fails, the previous data is preserved.
     */
    @Override
    public synchronized void saveAll(List<Question> questions) {

        validateQuestions(questions);

        List<Question> snapshot = List.copyOf(questions);

        try (Connection connection = openExisting()) {

            connection.setAutoCommit(false);

            try {

                try (PreparedStatement statement =
                             connection.prepareStatement(
                                     "DELETE FROM questions")) {

                    statement.executeUpdate();
                }

                insertQuestions(connection, snapshot);

                connection.commit();

            } catch (SQLException | RuntimeException failure) {

                rollback(connection, failure);
                throw failure;
            }

        } catch (SQLException | RuntimeException failure) {

            throw new StorageException(
                    "Cannot save questions to the database.",
                    failure);
        }
    }

    private static final String EXPECTED_QUESTION = """
            id = ? AND difficulty = ? AND text = ?
            AND option0 = ? AND option1 = ? AND option2 = ? AND option3 = ?
            AND correct_index = ? AND topic_id = ? AND source_refs = ?
            """;

    private static final String REPLACE_QUESTION = """
                UPDATE questions SET difficulty = ?, text = ?,
                    option0 = ?, option1 = ?, option2 = ?, option3 = ?, correct_index = ?,
                    topic_id = ?, source_refs = ?
                WHERE
                """ + EXPECTED_QUESTION;

    @Override
    public synchronized void insertDraft(String text, List<String> options, int correctIndex, Difficulty difficulty) {
        insertValidatedDraft(new Question(1, text, options, correctIndex, difficulty));
    }

    @Override
    public synchronized void insertDraft(String text, List<String> options, int correctIndex,
                                         Difficulty difficulty, TopicId topic, List<SourceRef> sources) {
        if (topic == null || topic == TopicId.UNCLASSIFIED) {
            throw new IllegalArgumentException("A classified topic is required.");
        }
        insertValidatedDraft(new Question(1, text, options, correctIndex, difficulty, topic, sources));
    }

    private void insertValidatedDraft(Question draft) {
        String sql = """
                INSERT INTO questions (id, difficulty, text, option0, option1, option2, option3, correct_index,
                                       topic_id, source_refs)
                SELECT CASE
                    WHEN COALESCE(MAX(id), 0) < 2147483647 THEN COALESCE(MAX(id), 0) + 1
                    ELSE (SELECT MIN(candidate) FROM (
                        SELECT 1 AS candidate
                        UNION ALL
                        SELECT id + 1 FROM questions WHERE id < 2147483647
                    ) AS candidates
                    WHERE NOT EXISTS (SELECT 1 FROM questions AS existing WHERE existing.id = candidates.candidate))
                END, ?, ?, ?, ?, ?, ?, ?, ?, ?
                FROM questions
                HAVING COALESCE(MAX(id), 0) < 2147483647
                    OR NOT EXISTS (SELECT 1 FROM questions WHERE id = 1)
                    OR EXISTS (SELECT 1 FROM questions AS q WHERE q.id < 2147483647
                        AND NOT EXISTS (SELECT 1 FROM questions AS next WHERE next.id = q.id + 1))
                """;
        executeQuestionChange(sql, statement -> bindQuestion(statement, 1, draft, false),
                "No free question ID is available.");
    }

    @Override
    public synchronized void insertQuestion(Question question) {
        validateQuestions(List.of(question));
        executeQuestionChange(INSERT_QUESTION + " ON CONFLICT(id) DO NOTHING",
                statement -> bindQuestion(statement, 1, question, true),
                "Question ID already exists.");
    }

    @Override
    public synchronized void replaceQuestion(Question expected, Question replacement) {
        replaceQuestion(expected, replacement, null);
    }

    @Override
    public synchronized void replaceQuestion(Question expected, Question replacement, QuestionBankImpact.Preview preview) {
        validateQuestions(List.of(expected));
        validateQuestions(List.of(replacement));
        if (expected.getId() != replacement.getId()) {
            throw new IllegalArgumentException("Question ID cannot change.");
        }
        executeQuestionChange(REPLACE_QUESTION, statement -> {
                    bindQuestion(statement, 1, replacement, false);
                    bindQuestion(statement, 10, expected, true);
                }, "Question changed or was deleted. Reopen management to reload.", preview);
    }

    @Override
    public synchronized void removeQuestion(Question expected) {
        removeQuestion(expected, null);
    }

    @Override
    public synchronized void removeQuestion(Question expected, QuestionBankImpact.Preview preview) {
        validateQuestions(List.of(expected));
        executeQuestionChange("DELETE FROM questions WHERE " + EXPECTED_QUESTION,
                statement -> bindQuestion(statement, 1, expected, true),
                "Question changed or was deleted. Reopen management to reload.", preview);
    }

    @FunctionalInterface
    private interface StatementBinding {
        void bind(PreparedStatement statement) throws SQLException;
    }

    private void executeQuestionChange(String sql, StatementBinding binding, String conflictMessage) {
        executeQuestionChange(sql, binding, conflictMessage, null);
    }

    private void executeQuestionChange(String sql, StatementBinding binding, String conflictMessage,
                                       QuestionBankImpact.Preview preview) {
        try (Connection connection = openExisting()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                if (preview != null) {
                    // Start a write transaction before inspecting the bank; no rows are modified.
                    try (PreparedStatement lock = connection.prepareStatement("UPDATE questions SET id = id WHERE 0")) {
                        lock.executeUpdate();
                    }
                    QuestionBankImpact.requirePreview(preview.before(), readImpact(connection));
                }
                binding.bind(statement);
                if (statement.executeUpdate() != 1) {
                    throw new IllegalArgumentException(conflictMessage);
                }
                // The UPDATE/DELETE has acquired SQLite's writer lock. Read the
                // resulting bank inside this same transaction before committing.
                if (preview != null) QuestionBankImpact.requirePreview(preview.after(), readImpact(connection));
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                rollback(connection, failure);
                throw failure;
            }
        } catch (SQLException failure) {
            throw new StorageException("Cannot change the question database.", failure);
        }
    }

    private QuestionBankImpact readImpact(Connection connection) throws SQLException {
        int total = 0;
        var missing = java.util.EnumSet.allOf(Difficulty.class);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT difficulty, COUNT(*) FROM questions GROUP BY difficulty");
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                total = Math.addExact(total, rows.getInt(2));
                missing.remove(Difficulty.valueOf(rows.getString(1)));
            }
        }
        return new QuestionBankImpact(total, missing);
    }

    private void bindQuestion(PreparedStatement statement, int index,
                              Question question, boolean includeId) throws SQLException {
        if (includeId) statement.setInt(index++, question.getId());
        statement.setString(index++, question.getDifficulty().name());
        statement.setString(index++, question.getText());
        for (String option : question.getOptions()) {
            statement.setString(index++, option);
        }
        statement.setInt(index++, question.getCorrectOptionIndex());
        statement.setString(index++, question.getTopic().name());
        statement.setString(index, FileQuestionRepository.encodeSources(question.getSources()));
    }

    /** Upgrade legacy files on the first read or write, including direct repository use. */
    private Connection openExisting() throws SQLException {
        ensureDatabaseExists();
        Connection connection = openConnection();
        try {
            if (!hasMetadata(connection)) migrate(connection);
            return connection;
        } catch (SQLException | RuntimeException failure) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private boolean hasMetadata(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT COUNT(*) FROM pragma_table_info('questions')
                     WHERE name IN ('topic_id', 'source_refs')
                     """)) {
            rows.next();
            int columns = rows.getInt(1);
            if (columns == 1) throw new StorageException("Incomplete question metadata schema.");
            return columns == 2;
        }
    }

    private void migrate(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            // Another process may have upgraded the table before we got the write lock.
            statement.executeUpdate("UPDATE questions SET id = id WHERE 0");
            if (!hasMetadata(connection)) {
                statement.executeUpdate("ALTER TABLE questions ADD COLUMN topic_id TEXT NOT NULL DEFAULT 'UNCLASSIFIED'");
                statement.executeUpdate("ALTER TABLE questions ADD COLUMN source_refs TEXT NOT NULL DEFAULT ''");
                readQuestions(connection); // Invalid legacy rows must roll back both columns.
            }
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            rollback(connection, failure);
            throw failure;
        }
        connection.setAutoCommit(true);
    }

    // Frozen eight-column seed from before the course-material revision.
    // The SQL predicate also requires UNCLASSIFIED and empty references.
    private static Question previousSeed(int id) {
        return switch (id) {
            case 22 -> new Question(22,
                    "Discount rules must be selectable per order without subclassing Order. New rules should not require editing its calculation method. Which design fits?",
                    List.of("Store one global discount in a Singleton",
                            "Delegate to a Strategy supplied for each order",
                            "Wrap all rules in a Facade with a fixed switch",
                            "Clone the order using Prototype before pricing"),
                    1, Difficulty.HARD);
            case 28 -> new Question(28,
                    "A changed requirement affects several modules. The team must identify linked tests and spot requirements with no tests. Which record supports both tasks?",
                    List.of("A list of commits ordered by date",
                            "A summary of total branch coverage",
                            "A dependency graph of modules alone",
                            "A matrix linking requirement IDs to modules and test cases"),
                    3, Difficulty.HARD);
            case 42 -> new Question(42,
                    "A question bank update fails after some rows have been written. Which design best preserves the previously saved valid bank?",
                    List.of("Ignore the failure and display a success message",
                            "Commit each row separately and retry only the failed row",
                            "Perform the entire update in one transaction and roll it back on failure",
                            "Delete the existing bank and rebuild it from default questions"),
                    2, Difficulty.HARD);
            default -> null;
        };
    }

    /**
     * Backfill only unchanged legacy rows. Compare the full original content under
     * the write lock, never just an ID that may have been reused by an administrator.
     */
    synchronized void applySeedMetadata(List<Question> seed) {
        validateQuestions(seed);
        if (seed.stream().noneMatch(q -> q.getTopic() != TopicId.UNCLASSIFIED)) return;
        String sql = "UPDATE questions SET topic_id = ?, source_refs = ? WHERE " + EXPECTED_QUESTION;
        try (Connection connection = openExisting()) {
            connection.setAutoCommit(false);
            try (var update = connection.prepareStatement(sql);
                 var replace = connection.prepareStatement(REPLACE_QUESTION)) {
                for (Question q : seed) {
                    if (q.getTopic() == TopicId.UNCLASSIFIED) continue;
                    update.setString(1, q.getTopic().name());
                    update.setString(2, FileQuestionRepository.encodeSources(q.getSources()));
                    Question legacy = new Question(q.getId(), q.getText(), q.getOptions(),
                            q.getCorrectOptionIndex(), q.getDifficulty());
                    bindQuestion(update, 3, legacy, true);
                    update.addBatch();

                    Question previous = previousSeed(q.getId());
                    if (previous != null) {
                        bindQuestion(replace, 1, q, false);
                        bindQuestion(replace, 10, previous, true);
                        replace.addBatch();
                    }
                }
                update.executeBatch();
                replace.executeBatch();
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                rollback(connection, failure);
                throw failure;
            }
        } catch (SQLException failure) {
            throw new StorageException("Cannot apply packaged question metadata.", failure);
        }
    }

    /**
     * Opens a connection to the configured SQLite database.
     */
    private Connection openConnection() throws SQLException {

        return DriverManager.getConnection(
                "jdbc:sqlite:" + databasePath);
    }

    /**
     * Creates the question table and its integrity constraints.
     */
    private void createSchema(Connection connection)
            throws SQLException {

        try (PreparedStatement statement =
                     connection.prepareStatement(CREATE_TABLE)) {

            statement.executeUpdate();
        }
    }

    /**
     * Inserts questions using parameterized SQL statements.
     */
    private void insertQuestions(
            Connection connection,
            List<Question> questions) throws SQLException {

        try (PreparedStatement statement =
                     connection.prepareStatement(INSERT_QUESTION)) {

            for (Question question : questions) {

                bindQuestion(statement, 1, question, true);
                statement.addBatch();
            }

            statement.executeBatch();
        }
    }

    /**
     * Validates question content and unique positive IDs
     * before changing the database.
     */
    private void validateQuestions(List<Question> questions) {

        if (questions == null) {
            throw new StorageException(
                    "Question list is required.");
        }

        Set<Integer> ids = new HashSet<>();

        for (Question question : questions) {

            if (question == null) {
                throw new StorageException(
                        "Question list contains a null question.");
            }

            if (question.getId() <= 0) {
                throw new StorageException(
                        "Question ID must be positive.");
            }

            if (!ids.add(question.getId())) {
                throw new StorageException(
                        "Duplicate question ID: "
                                + question.getId());
            }

            try {
                new Question(
                        question.getId(),
                        question.getText(),
                        question.getOptions(),
                        question.getCorrectOptionIndex(),
                        question.getDifficulty(),
                        question.getTopic(),
                        question.getSources());

            } catch (IllegalArgumentException failure) {

                throw new StorageException(
                        "Invalid question: " + question.getId(),
                        failure);
            }
        }
    }

    /**
     * Prevents accidental creation of an empty database
     * during normal loading or saving.
     */
    private void ensureDatabaseExists() {

        if (!Files.isRegularFile(databasePath)) {
            throw new StorageException(
                    "Question database is missing or invalid.");
        }
    }

    /**
     * Rolls back a failed transaction while preserving
     * the original failure.
     */
    private void rollback(
            Connection connection, Throwable failure) {

        try {
            connection.rollback();

        } catch (SQLException rollbackFailure) {

            failure.addSuppressed(rollbackFailure);
        }
    }
}