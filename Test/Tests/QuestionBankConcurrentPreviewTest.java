package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class QuestionBankConcurrentPreviewTest {
    @TempDir Path directory;

    private static List<Question> seed(int count) {
        List<Question> rows = new ArrayList<>();
        for (int id = 1; id <= count; id++) {
            rows.add(new Question(id, "Question " + id, List.of("A","B","C","D"),
                    1, Difficulty.values()[(id - 1) % 3]));
        }
        return rows;
    }

    private static QuestionBankImpact.Preview deletion(List<Question> bank, int id) {
        return new QuestionBankImpact.Preview(QuestionBankImpact.from(bank),
                QuestionBankImpact.from(bank.stream().filter(q -> q.getId() != id).toList()));
    }

    private static List<List<Object>> contents(List<Question> rows) {
        return rows.stream().map(q -> List.<Object>of(q.getId(), q.getText(),
                q.getDifficulty(), q.getOptions(), q.getCorrectOptionIndex())).toList();
    }

    @Test void secondAdministratorMustReloadBeforeReducingThirtyToTwentyNine() {
        Path db = directory.resolve("questions.db");
        var first = new SqliteQuestionRepository(db);
        first.initializeIfFirstRun(seed(31));
        var second = new SqliteQuestionRepository(db);
        var snapshotA = first.loadAll();
        var snapshotB = second.loadAll();
        first.removeQuestion(snapshotA.get(0), deletion(snapshotA, 1));
        var remaining = first.loadAll();
        assertEquals(30, remaining.size());
        var stale = assertThrows(IllegalArgumentException.class,
                () -> second.removeQuestion(snapshotB.get(1), deletion(snapshotB, 2)));
        assertTrue(stale.getMessage().contains("reload"));
        assertEquals(contents(remaining), contents(second.loadAll()));

        // After a new preview and explicit approval, the same operation is allowed.
        var reviewed = second.loadAll();
        var approved = deletion(reviewed, 2);
        assertTrue(approved.after().worsens(approved.before()));
        second.removeQuestion(reviewed.get(0), approved);
        assertEquals(29, first.loadAll().size());
        assertFalse(QuestionBankImpact.from(first.loadAll()).supportsQuestionGames());
        var service = new QuestionService(first, new java.util.Random(1));
        assertDoesNotThrow(() -> service.validateRepositoryForGame(Difficulty.EASY));
        assertThrows(StorageException.class, () -> service.validateRepositoryForGame(Difficulty.MEDIUM));
        assertThrows(StorageException.class, () -> service.validateRepositoryForGame(Difficulty.HARD));
        second.insertDraft("Repair", List.of("A","B","C","D"), 1, Difficulty.EASY);
        assertDoesNotThrow(() -> service.validateRepositoryForGame(Difficulty.MEDIUM));
        assertDoesNotThrow(() -> service.validateRepositoryForGame(Difficulty.HARD));
    }

    @Test void sameAfterImpactIsNotEnoughIfBeforeImpactChanged() {
        Path db = directory.resolve("levels.db");
        var first = new SqliteQuestionRepository(db);
        var rows = new ArrayList<>(seed(30));
        // ID 1 is the sole EASY question; the concurrent edit introduces HARD.
        for (int i = 1; i < rows.size(); i++) {
            Question q = rows.get(i);
            rows.set(i, new Question(q.getId(), q.getText(), q.getOptions(), 1, Difficulty.MEDIUM));
        }
        first.initializeIfFirstRun(rows);
        var second = new SqliteQuestionRepository(db);
        var shown = second.loadAll();
        Question original = shown.get(0);
        Question replacement = new Question(1, original.getText(), original.getOptions(), 1, Difficulty.HARD);
        var proposed = new ArrayList<>(shown);
        proposed.set(0, replacement);
        var preview = new QuestionBankImpact.Preview(QuestionBankImpact.from(shown),
                QuestionBankImpact.from(proposed));
        Question other = shown.get(1);
        first.replaceQuestion(other, new Question(other.getId(), other.getText(),
                other.getOptions(), 1, Difficulty.HARD));
        var current = first.loadAll();
        var actualAfter = new ArrayList<>(current);
        actualAfter.set(0, replacement);
        assertNotEquals(preview.before(), QuestionBankImpact.from(current));
        assertEquals(preview.after(), QuestionBankImpact.from(actualAfter));
        assertThrows(IllegalArgumentException.class,
                () -> second.replaceQuestion(original, replacement, preview));
        assertEquals(contents(current), contents(second.loadAll()));
    }

    @Test void successfulSqlMutationRollsBackWhenAfterPreviewDiffers() {
        Path db = directory.resolve("rollback.db");
        var repository = new SqliteQuestionRepository(db);
        repository.initializeIfFirstRun(seed(30));
        var before = repository.loadAll();
        Question original = before.get(0);
        var impact = QuestionBankImpact.from(before);
        var correct = deletion(before, original.getId());
        // The before-impact is correct, but the after-impact incorrectly predicts no deletion.
        var incorrect = new QuestionBankImpact.Preview(impact, impact);
        assertEquals(correct.before(), incorrect.before());
        assertNotEquals(correct.after(), incorrect.after());
        var failure = assertThrows(IllegalArgumentException.class,
                () -> repository.removeQuestion(original, incorrect));
        assertTrue(failure.getMessage().contains("reload"));
        assertEquals(contents(before), contents(new SqliteQuestionRepository(db).loadAll()));
        // Same SQL and row succeed with the correct after-impact.
        repository.removeQuestion(original, correct);
        assertEquals(contents(before.subList(1, before.size())),
                contents(new SqliteQuestionRepository(db).loadAll()));
    }
}
