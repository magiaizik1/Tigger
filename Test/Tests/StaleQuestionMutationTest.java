package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static Tests.OfriTestSupport.auth;
import static Tests.OfriTestSupport.TEST_PASSWORD;

class StaleQuestionMutationTest {
    @TempDir Path directory;

    private Question question(int id, String text) {
        return new Question(id, text, List.of("A", "B", "C", "D"), 1, Difficulty.HARD);
    }

    @Test
    void oldUpdateAndDeleteCannotOverwriteReplacementWithReusedId() throws Exception {
        Path database = directory.resolve("questions.db");
        var first = new SqliteQuestionRepository(database);
        first.initializeIfFirstRun(List.of(question(1, "Keep"), question(2, "Original")));
        var second = new SqliteQuestionRepository(database);
        var authentication = auth();
        var session = authentication.authenticate(TEST_PASSWORD.toCharArray()).orElseThrow();
        try {
            var left = new QuestionAdminService(first, authentication);
            var right = new QuestionAdminService(second, authentication);
            Question stale = left.getQuestions(session).get(1);
            right.deleteQuestion(session, stale);
            right.addDraft(session, "Replacement", List.of("One", "Two", "Three", "Four"), 2, Difficulty.EASY);
            right.updateQuestion(session, question(1, "Keep"), question(1, "Unrelated edit"));
            assertThrows(IllegalArgumentException.class,
                    () -> left.updateQuestion(session, stale, question(2, "Old draft")));
            assertThrows(IllegalArgumentException.class,
                    () -> left.deleteQuestion(session, stale));
            var reopened = new SqliteQuestionRepository(database).loadAll();
            assertEquals(List.of(fields(question(1, "Unrelated edit")),
                    fields(new Question(2, "Replacement", List.of("One", "Two", "Three", "Four"), 2, Difficulty.EASY))),
                    reopened.stream().map(StaleQuestionMutationTest::fields).toList());
        } finally {
            authentication.logout(session);
        }
    }

    @Test
    void independentEditsPreserveBothRowsAndFailedWriteRollsBack() throws Exception {
        Path database = directory.resolve("questions.db");
        var first = new SqliteQuestionRepository(database);
        var original = question(1, "Original");
        var unrelated = question(2, "Other");
        first.initializeIfFirstRun(List.of(original, unrelated));
        var second = new SqliteQuestionRepository(database);
        second.replaceQuestion(unrelated, question(2, "Other changed"));
        var changed = question(1, "Updated");
        first.replaceQuestion(original, changed);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TRIGGER reject_delete BEFORE DELETE ON questions
                    WHEN OLD.id = 1 BEGIN SELECT RAISE(ABORT, 'forced failure'); END
                    """);
        }
        assertThrows(StorageException.class, () -> first.removeQuestion(changed));
        assertThrows(IllegalArgumentException.class, () -> second.removeQuestion(original));
        assertEquals(List.of(fields(changed), fields(question(2, "Other changed"))),
                new SqliteQuestionRepository(database).loadAll().stream().map(StaleQuestionMutationTest::fields).toList());
    }
    private static List<Object> fields(Question q) {
        return List.of(q.getId(), q.getText(), q.getDifficulty(), q.getOptions(), q.getCorrectOptionIndex());
    }

    @Test
    void deletedQuestionWithoutReplacementCannotBeUpdatedOrDeletedAgain() {
        Path database = directory.resolve("removed.db");
        var first = new SqliteQuestionRepository(database);
        var removed = question(1, "Removed");
        var retained = question(2, "Retained");
        first.initializeIfFirstRun(List.of(removed, retained));
        var second = new SqliteQuestionRepository(database);
        second.removeQuestion(removed);
        var updateFailure = assertThrows(IllegalArgumentException.class,
                () -> first.replaceQuestion(removed, question(1, "Stale update")));
        var deleteFailure = assertThrows(IllegalArgumentException.class,
                () -> first.removeQuestion(removed));
        assertTrue(updateFailure.getMessage().contains("reload"));
        assertTrue(deleteFailure.getMessage().contains("reload"));
        assertEquals(List.of(fields(retained)),
                second.loadAll().stream().map(StaleQuestionMutationTest::fields).toList());
    }
}
