package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.Difficulty;
import Model.Question;
import Model.SqliteQuestionRepository;
import Model.StorageException;

class QuestionRepositoryPersistenceTest {

    @TempDir
    Path tempDirectory;

    private Question question(int id, Difficulty difficulty) {
        return new Question(
                id,
                "Question " + id,
                List.of("Answer A", "Answer B",
                        "Answer C", "Answer D"),
                id % 4,
                difficulty);
    }

    private List<Question> initialQuestions() {
        return List.of(
                question(1, Difficulty.EASY),
                question(2, Difficulty.MEDIUM),
                question(3, Difficulty.HARD));
    }

    private void assertQuestionsMatch(
            List<Question> expected,
            List<Question> actual) {

        assertEquals(expected.size(), actual.size());

        for (int i = 0; i < expected.size(); i++) {
            Question first = expected.get(i);
            Question second = actual.get(i);

            assertEquals(first.getId(), second.getId());
            assertEquals(first.getText(), second.getText());
            assertEquals(first.getDifficulty(),
                    second.getDifficulty());
            assertEquals(first.getOptions(),
                    second.getOptions());
            assertEquals(first.getCorrectOptionIndex(),
                    second.getCorrectOptionIndex());
        }
    }

    @Test
    void questionsPersistAcrossRepositoryInstances() {
        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository first =
                new SqliteQuestionRepository(database);

        first.initializeIfFirstRun(initialQuestions());

        List<Question> updated = List.of(
                question(10, Difficulty.HARD),
                question(11, Difficulty.EASY));

        first.saveAll(updated);

        SqliteQuestionRepository second =
                new SqliteQuestionRepository(database);

        assertQuestionsMatch(updated, second.loadAll());
    }

    @Test
    void initializationPreservesExistingDatabase() {
        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository first =
                new SqliteQuestionRepository(database);

        first.initializeIfFirstRun(initialQuestions());

        List<Question> updated = List.of(
                question(20, Difficulty.MEDIUM),
                question(21, Difficulty.HARD));

        first.saveAll(updated);

        SqliteQuestionRepository second =
                new SqliteQuestionRepository(database);

        second.initializeIfFirstRun(initialQuestions());

        assertQuestionsMatch(updated, second.loadAll());
    }

    @Test
    void missingDatabaseThrowsStorageException() {
        Path database = tempDirectory.resolve("missing.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        assertThrows(StorageException.class,
                repository::loadAll);

        assertThrows(StorageException.class,
                () -> repository.saveAll(initialQuestions()));

        assertFalse(Files.exists(database));
    }

    @Test
    void corruptedDatabaseIsRejectedWithoutBeingOverwritten()
            throws Exception {

        Path database = tempDirectory.resolve("corrupted.db");

        Files.writeString(database, "Invalid SQLite database");

        byte[] originalContent = Files.readAllBytes(database);

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        assertThrows(StorageException.class,
                repository::loadAll);

        assertThrows(StorageException.class,
                () -> repository.initializeIfFirstRun(
                        initialQuestions()));

        assertThrows(StorageException.class,
                () -> repository.saveAll(initialQuestions()));

        assertArrayEquals(originalContent,
                Files.readAllBytes(database));
    }

    @Test
    void failedTransactionRestoresPreviousQuestions()
            throws Exception {

        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        List<Question> original = initialQuestions();

        repository.initializeIfFirstRun(original);

        try (Connection connection =
                     DriverManager.getConnection(
                             "jdbc:sqlite:" + database);
             Statement statement =
                     connection.createStatement()) {

            statement.executeUpdate("""
                    CREATE TRIGGER reject_question
                    BEFORE INSERT ON questions
                    WHEN NEW.id = 99
                    BEGIN
                        SELECT RAISE(ABORT, 'Forced insert failure');
                    END
                    """);
        }

        List<Question> replacement = List.of(
                question(98, Difficulty.EASY),
                question(99, Difficulty.HARD));

        assertThrows(StorageException.class,
                () -> repository.saveAll(replacement));

        SqliteQuestionRepository reopened =
                new SqliteQuestionRepository(database);

        assertQuestionsMatch(original, reopened.loadAll());
    }

    @Test
    void databaseConstraintRejectsFractionalAnswerIndex()
            throws Exception {

        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        List<Question> original = initialQuestions();

        repository.initializeIfFirstRun(original);

        try (Connection connection =
                     DriverManager.getConnection(
                             "jdbc:sqlite:" + database);
             Statement statement =
                     connection.createStatement()) {

            assertThrows(SQLException.class,
                    () -> statement.executeUpdate("""
                            UPDATE questions
                            SET correct_index = 1.5
                            WHERE id = 1
                            """));
        }

        assertQuestionsMatch(original, repository.loadAll());
    }

    @Test
    void loadingRejectsInvalidStoredAnswerIndexTypes()
            throws Exception {

        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        repository.initializeIfFirstRun(initialQuestions());

        for (String invalidValue :
                List.of("1.5", "'invalid'", "X'01'")) {

            try (Connection connection =
                         DriverManager.getConnection(
                                 "jdbc:sqlite:" + database);
                 Statement statement =
                         connection.createStatement()) {

                statement.execute(
                        "PRAGMA ignore_check_constraints = ON");

                assertEquals(1, statement.executeUpdate(
                        "UPDATE questions SET correct_index = "
                                + invalidValue + " WHERE id = 1"));
            }

            assertThrows(StorageException.class,
                    repository::loadAll,
                    "Invalid stored index: " + invalidValue);
        }
    }

    @Test
    void loadingRejectsFractionalQuestionId()
            throws Exception {

        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        try (Connection connection =
                     DriverManager.getConnection(
                             "jdbc:sqlite:" + database);
             Statement statement =
                     connection.createStatement()) {

            statement.executeUpdate("""
                    CREATE TABLE questions (
                        id REAL PRIMARY KEY,
                        difficulty TEXT NOT NULL,
                        text TEXT NOT NULL,
                        option0 TEXT NOT NULL,
                        option1 TEXT NOT NULL,
                        option2 TEXT NOT NULL,
                        option3 TEXT NOT NULL,
                        correct_index INTEGER NOT NULL
                    )
                    """);

            assertEquals(1, statement.executeUpdate("""
                    INSERT INTO questions VALUES (
                        1.5, 'EASY', 'Question',
                        'Answer A', 'Answer B',
                        'Answer C', 'Answer D', 0
                    )
                    """));
        }

        StorageException failure = assertThrows(
                StorageException.class, repository::loadAll);

        assertEquals("Invalid question ID type in database.",
                failure.getMessage());
    }

    @Test
    void duplicateIdsRejectedAtomically() {

        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        List<Question> original = initialQuestions();

        repository.initializeIfFirstRun(original);

        List<Question> duplicates = List.of(
                question(10, Difficulty.EASY),
                question(10, Difficulty.HARD));

        assertThrows(StorageException.class,
                () -> repository.saveAll(duplicates));

        SqliteQuestionRepository reopened =
                new SqliteQuestionRepository(database);

        assertQuestionsMatch(original, reopened.loadAll());
    }

    @Test
    void unavailablePathRaisesStorageException()
            throws Exception {

        Path blockedParent =
                tempDirectory.resolve("blocked-parent");

        Files.writeString(blockedParent, "Existing file");

        byte[] original = Files.readAllBytes(blockedParent);

        Path database = blockedParent.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        assertThrows(StorageException.class,
                () -> repository.initializeIfFirstRun(
                        initialQuestions()));

        assertThrows(StorageException.class,
                repository::loadAll);

        assertThrows(StorageException.class,
                () -> repository.saveAll(initialQuestions()));

        assertFalse(Files.exists(database));

        assertArrayEquals(
                original,
                Files.readAllBytes(blockedParent));
    }

    @Test
    void invalidQuestionRejectedBeforeWrite()
            throws Exception {

        Path database = tempDirectory.resolve("questions.db");

        SqliteQuestionRepository repository =
                new SqliteQuestionRepository(database);

        List<Question> original = initialQuestions();

        repository.initializeIfFirstRun(original);

        byte[] originalContent = Files.readAllBytes(database);

        List<Question> invalid = Arrays.asList(
                question(10, Difficulty.EASY),
                null);

        assertThrows(StorageException.class,
                () -> repository.saveAll(invalid));

        assertArrayEquals(
                originalContent,
                Files.readAllBytes(database));

        SqliteQuestionRepository reopened =
                new SqliteQuestionRepository(database);

        assertQuestionsMatch(original, reopened.loadAll());
    }

    @Test
    void simultaneousFirstRunFromIndependentRepositoriesProducesOneCompleteBank() throws Exception {
        Path database = java.nio.file.Files.createTempDirectory("tigger-question-init").resolve("questions.db");
        try {
            List<Question> first = List.of(new Question(1, "First bank", List.of("A", "B", "C", "D"), 0, Difficulty.EASY));
            List<Question> second = List.of(new Question(2, "Second bank", List.of("A", "B", "C", "D"), 1, Difficulty.HARD));
            var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
            var ready = new java.util.concurrent.CountDownLatch(2);
            var start = new java.util.concurrent.CountDownLatch(1);
            try {
                var a = executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    new SqliteQuestionRepository(database).initializeIfFirstRun(first);
                    return null;
                });
                var b = executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    new SqliteQuestionRepository(database).initializeIfFirstRun(second);
                    return null;
                });
                assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
                start.countDown();
                a.get(10, java.util.concurrent.TimeUnit.SECONDS);
                b.get(10, java.util.concurrent.TimeUnit.SECONDS);
                List<Question> loaded = new SqliteQuestionRepository(database).loadAll();
                assertEquals(1, loaded.size());
                Question preserved = loaded.getFirst();
                Question expected = preserved.getId() == 1 ? first.getFirst() : second.getFirst();
                assertEquals(expected.getId(), preserved.getId());
                assertEquals(expected.getText(), preserved.getText());
                assertEquals(expected.getOptions(), preserved.getOptions());
                assertEquals(expected.getDifficulty(), preserved.getDifficulty());
                assertEquals(expected.getCorrectOptionIndex(), preserved.getCorrectOptionIndex());
            } finally {
                executor.shutdownNow();
            }
        } finally {
            try (var files = java.nio.file.Files.walk(database.getParent())) {
                for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    java.nio.file.Files.deleteIfExists(file);
                }
            }
        }
    }

}