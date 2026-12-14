package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class QuestionIdAllocationRegressionTest {
    @TempDir Path directory;
    private static final List<String> OPTIONS = List.of("A", "B", "C", "D");

    private Question question(int id, String text) {
        return new Question(id, text, OPTIONS, 1, Difficulty.HARD);
    }

    @Test
    void allocatesTwoDistinctFreeIdsAtIntegerBoundary() {
        Path database = directory.resolve("questions.db");
        var repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(
                question(1, "First"), question(3, "Third"),
                question(Integer.MAX_VALUE, "Maximum")));
        repository.insertDraft("New one", OPTIONS, 1, Difficulty.EASY);
        new SqliteQuestionRepository(database).insertDraft("New two", OPTIONS, 2, Difficulty.MEDIUM);
        var rows = new SqliteQuestionRepository(database).loadAll();
        assertEquals(List.of(1, 2, 3, 4, Integer.MAX_VALUE),
                rows.stream().map(Question::getId).toList());
        assertEquals(List.of("First", "New one", "Third", "New two", "Maximum"),
                rows.stream().map(Question::getText).toList());
        assertEquals(2, rows.get(3).getCorrectOptionIndex());
    }

    @Test
    void concurrentDraftsAllocateDifferentIdsWithoutReplacingExistingRows() throws Exception {
        Path database = directory.resolve("questions.db");
        var repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(question(3, "Existing")));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                repository.insertDraft("Left", OPTIONS, 0, Difficulty.EASY);
                return null;
            });
            var second = executor.submit(() -> {
                start.await();
                new SqliteQuestionRepository(database).insertDraft("Right", OPTIONS, 2, Difficulty.HARD);
                return null;
            });
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        var rows = new SqliteQuestionRepository(database).loadAll();
        assertEquals(List.of(3, 4, 5), rows.stream().map(Question::getId).toList());
        assertEquals("Existing", rows.get(0).getText());
        assertEquals(java.util.Set.of("Left", "Right"),
                java.util.Set.of(rows.get(1).getText(), rows.get(2).getText()));
    }

    @Test
    void emptyRepositoryStartsAtOneAndInvalidDraftDoesNotConsumeId() {
        var repository = new SqliteQuestionRepository(directory.resolve("empty.db"));
        repository.initializeIfFirstRun(List.of());
        assertThrows(IllegalArgumentException.class,
                () -> repository.insertDraft(" ", OPTIONS, 1, Difficulty.HARD));
        repository.insertDraft("Valid", OPTIONS, 1, Difficulty.HARD);
        assertEquals(1, repository.loadAll().get(0).getId());
    }
}
