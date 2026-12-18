package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;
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
        assertEquals(List.of(fields(question(1, "First")),
                fields(new Question(2, "New one", OPTIONS, 1, Difficulty.EASY)),
                fields(question(3, "Third")),
                fields(new Question(4, "New two", OPTIONS, 2, Difficulty.MEDIUM)),
                fields(question(Integer.MAX_VALUE, "Maximum"))),
                rows.stream().map(QuestionIdAllocationRegressionTest::fields).toList());
    }

    @RepeatedTest(5)
    void concurrentDraftsAllocateDifferentIdsWithoutReplacingExistingRows() throws Exception {
        verifyConcurrentDrafts(false);
    }

    @RepeatedTest(5)
    void concurrentDraftsAtIntegerBoundary() throws Exception {
        verifyConcurrentDrafts(true);
    }

    private void verifyConcurrentDrafts(boolean atBoundary) throws Exception {
        Path database = directory.resolve("questions.db");
        var repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(atBoundary
                ? List.of(question(3, "Existing"), question(Integer.MAX_VALUE, "Maximum"))
                : List.of(question(3, "Existing")));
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
        assertEquals(atBoundary ? List.of(1, 2, 3, Integer.MAX_VALUE) : List.of(3, 4, 5),
                rows.stream().map(Question::getId).toList());
        assertEquals(fields(question(3, "Existing")), fields(rows.stream()
                .filter(q -> q.getId() == 3).findFirst().orElseThrow()));
        if (atBoundary) assertEquals(fields(question(Integer.MAX_VALUE, "Maximum")),
                fields(rows.getLast()));
        var left = rows.stream().filter(q -> q.getText().equals("Left")).findFirst().orElseThrow();
        var right = rows.stream().filter(q -> q.getText().equals("Right")).findFirst().orElseThrow();
        assertEquals(fields(new Question(left.getId(), "Left", OPTIONS, 0, Difficulty.EASY)), fields(left));
        assertEquals(fields(new Question(right.getId(), "Right", OPTIONS, 2, Difficulty.HARD)), fields(right));
    }

    @Test
    void invalidDraftLeavesEmptyRepositoryAndValidDraftsReceiveUniquePositiveIds() {
        var repository = new SqliteQuestionRepository(directory.resolve("empty.db"));
        repository.initializeIfFirstRun(List.of());
        assertThrows(IllegalArgumentException.class,
                () -> repository.insertDraft(" ", OPTIONS, 1, Difficulty.HARD));
        assertTrue(repository.loadAll().isEmpty());
        repository.insertDraft("Valid", OPTIONS, 1, Difficulty.HARD);
        repository.insertDraft("Another", OPTIONS, 2, Difficulty.MEDIUM);
        var loaded = repository.loadAll();
        assertEquals(2, loaded.size());
        assertEquals(2, loaded.stream().map(Question::getId).distinct().count());
        assertTrue(loaded.stream().allMatch(q -> q.getId() > 0));
        assertEquals(java.util.Set.of("Valid", "Another"),
                loaded.stream().map(Question::getText).collect(java.util.stream.Collectors.toSet()));
    }
    private static List<Object> fields(Question q) {
        return List.of(q.getId(), q.getText(), q.getDifficulty(), q.getOptions(), q.getCorrectOptionIndex());
    }
}
