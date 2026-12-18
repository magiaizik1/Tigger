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
                       AND correct_index BETWEEN 0 AND 3)
            )
            """;

    private static final String SELECT_QUESTIONS = """
            SELECT id, typeof(id) AS id_type, difficulty, text,
                   option0, option1, option2, option3,
                   correct_index,
                   typeof(correct_index) AS correct_index_type
            FROM questions
            ORDER BY id
            """;

    private static final String INSERT_QUESTION = """
            INSERT INTO questions (
                id, difficulty, text,
                option0, option1, option2, option3,
                correct_index
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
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

        ensureDatabaseExists();

        List<Question> questions = new ArrayList<>();

        try (Connection connection = openConnection();
             PreparedStatement statement =
                     connection.prepareStatement(SELECT_QUESTIONS);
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
                        difficulty);

                questions.add(question);
            }

            validateQuestions(questions);

            return List.copyOf(questions);

        } catch (SQLException
                | IllegalArgumentException
                | NullPointerException failure) {

            throw new StorageException(
                    "Cannot load questions from the database.",
                    failure);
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

        ensureDatabaseExists();

        try (Connection connection = openConnection()) {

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
            AND correct_index = ?
            """;

    @Override
    public synchronized void insertDraft(String text, List<String> options, int correctIndex, Difficulty difficulty) {
        // Validate before acquiring the database write lock.
        Question draft = new Question(1, text, options, correctIndex, difficulty);
        String sql = """
                INSERT INTO questions (id, difficulty, text, option0, option1, option2, option3, correct_index)
                SELECT CASE
                    WHEN COALESCE(MAX(id), 0) < 2147483647 THEN COALESCE(MAX(id), 0) + 1
                    ELSE (SELECT MIN(candidate) FROM (
                        SELECT 1 AS candidate
                        UNION ALL
                        SELECT id + 1 FROM questions WHERE id < 2147483647
                    ) AS candidates
                    WHERE NOT EXISTS (SELECT 1 FROM questions AS existing WHERE existing.id = candidates.candidate))
                END, ?, ?, ?, ?, ?, ?, ?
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
        executeQuestionChange("""
                UPDATE questions SET difficulty = ?, text = ?,
                    option0 = ?, option1 = ?, option2 = ?, option3 = ?, correct_index = ?
                WHERE
                """ + EXPECTED_QUESTION, statement -> {
                    bindQuestion(statement, 1, replacement, false);
                    bindQuestion(statement, 8, expected, true);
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
        ensureDatabaseExists();
        try (Connection connection = openConnection()) {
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
        statement.setInt(index, question.getCorrectOptionIndex());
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

                List<String> options = question.getOptions();

                statement.setInt(1, question.getId());

                statement.setString(
                        2, question.getDifficulty().name());

                statement.setString(3, question.getText());

                statement.setString(4, options.get(0));
                statement.setString(5, options.get(1));
                statement.setString(6, options.get(2));
                statement.setString(7, options.get(3));

                statement.setInt(
                        8, question.getCorrectOptionIndex());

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
                        question.getDifficulty());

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