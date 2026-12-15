package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;


import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.DefaultQuestionRepository;
import Model.Difficulty;
import Model.FileQuestionRepository;
import Model.Question;
import Model.StorageException;

/** Tests the actual UTF-8 question-bank storage boundary, not parser internals. */
class QuestionRepositoryTest {

    @TempDir Path tempDirectory;

    private Path write(String content) throws IOException {
        Path file = tempDirectory.resolve("questions.tsv");
        return Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static String row(int id, String level, int correct, String question) {
        return id + "\t" + level + "\t" + correct + "\t" + question
                + "\tAnswer A\tAnswer B\tAnswer C\tAnswer D";
    }

    @Test
    void readsUtf8TextAndPreservesQuestionAndAnswerOrder() throws Exception {
        String file = row(10, "EASY", 3, "מהי תשובה נכונה?") + "\n"
                + row(11, "HARD", 1, "Second question") + "\n";
        List<Question> result = new FileQuestionRepository(write(file)).loadAll();
        assertEquals(2, result.size());
        assertEquals(10, result.get(0).getId());
        assertEquals("מהי תשובה נכונה?", result.get(0).getText());
        assertEquals(Difficulty.EASY, result.get(0).getDifficulty());
        assertEquals(3, result.get(0).getCorrectOptionIndex());
        assertEquals(List.of("Answer A", "Answer B", "Answer C", "Answer D"),
                result.get(0).getOptions());
        assertEquals(11, result.get(1).getId());
        assertEquals(Difficulty.HARD, result.get(1).getDifficulty());
    }

    @Test
    void blankLinesDoNotProducePhantomQuestions() throws Exception {
        List<Question> result = new FileQuestionRepository(write("\n"
                + row(1, "MEDIUM", 0, "First") + "\n\n"
                + row(2, "HARD", 2, "Second") + "\n")).loadAll();
        assertEquals(2, result.size());
    }

    @Test
    void rejectsDuplicateIdsEvenAcrossDifferentDifficulties() throws Exception {
        Path file = write(row(1, "EASY", 0, "First") + "\n"
                + row(1, "HARD", 1, "Second"));
        assertThrows(StorageException.class, () -> new FileQuestionRepository(file).loadAll());
    }

    @Test
    void duplicateAnswerOptionsCauseStorageException() throws Exception {
        Path file = write("1\tEASY\t0\tQuestion\tFirst\tFirst\tThird\tFourth");
        StorageException failure = assertThrows(StorageException.class,
                () -> new FileQuestionRepository(file).loadAll());

        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
    }

    @Test
    void rejectsMalformedRowsRatherThanSkippingThem() throws Exception {
        List<String> malformed = List.of(
                "1\tEASY\t0\tQuestion\tA\tB\tC", // 7 columns
                row(1, "EASY", 0, "Question") + "\textra", // 9 columns
                row(1, "UNKNOWN", 0, "Question"),
                row(1, "EASY", -1, "Question"),
                row(1, "EASY", 4, "Question"),
                row(1, "EASY", 0, ""),
                "one\tEASY\t0\tQuestion\tA\tB\tC\tD",
                "1\tEASY\tunknown\tQuestion\tA\tB\tC\tD",
                "1\tEASY\t0\tQuestion\tA\tB\tC\t" // trailing blank answer
        );
        for (String invalid : malformed) {
            Path file = write(invalid);
            assertThrows(StorageException.class,
                    () -> new FileQuestionRepository(file).loadAll(),
                    "Malformed row should not be silently accepted: " + invalid);
        }
    }

    @Test
    void aMalformedRowAfterValidRowsFailsTheEntireLoad() throws Exception {
        Path file = write(row(1, "EASY", 0, "Valid") + "\n"
                + "2\tMEDIUM\t0\tBroken\tA\tB\tC");
        assertThrows(StorageException.class, () -> new FileQuestionRepository(file).loadAll());
    }

    @Test
    void nonexistentFileThrowsStorageException() {
        Path missing = tempDirectory.resolve("does-not-exist.tsv");
        assertThrows(StorageException.class, () -> new FileQuestionRepository(missing).loadAll());
    }

    @Test
    void loadedQuestionsCannotBeAlteredThroughReturnedList() throws Exception {
        List<Question> loaded = new FileQuestionRepository(write(row(1, "EASY", 0, "Valid"))).loadAll();
        assertThrows(UnsupportedOperationException.class, () -> loaded.clear());
    }

    @Test
    void bundledQuestionBankContainsAtLeastFortyUniqueQuestionsAcrossAllLevels() {

        List<Question> questions =
                new FileQuestionRepository().loadAll();

        assertTrue(questions.size() >= 40,
                "The bundled question bank must contain at least 40 questions");

        assertEquals(
                (long) questions.size(),
                questions.stream()
                        .map(Question::getId)
                        .distinct()
                        .count());

        for (Difficulty level : Difficulty.values()) {

            assertTrue(
                    questions.stream()
                            .anyMatch(q -> q.getDifficulty() == level),
                    "The bundled question bank lacks " + level);
        }
    }

    @Test
    void defaultRepositoryIsSharedSingleton() {
        DefaultQuestionRepository first =
                DefaultQuestionRepository.getInstance();

        DefaultQuestionRepository second =
                DefaultQuestionRepository.getInstance();

        assertNotNull(first);
        assertSame(first, second);
    }

    @Test
    void fileQuestionRepositoryIsReadOnly() throws Exception {
        FileQuestionRepository repository =
                new FileQuestionRepository(
                        write(row(1, "EASY", 0, "Valid")));

        assertThrows(UnsupportedOperationException.class,
                () -> repository.saveAll(List.of()));
    }

    @Test
    void bundledPromptsAreDistinctAfterWhitespaceNormalization() {
        List<Question> questions = new FileQuestionRepository().loadAll();
        assertFalse(questions.isEmpty(), "Packaged question bank must not be empty");
        java.util.Map<String, Integer> firstIdByPrompt = new java.util.HashMap<>();
        for (Question question : questions) {
            String context = "Question ID " + question.getId();
            String key = normalizedBundledPrompt(question.getText());
            assertFalse(key.isEmpty(), context);
            Integer previousId = firstIdByPrompt.putIfAbsent(key, question.getId());
            assertNull(previousId, () -> "Duplicate bundled prompt: question IDs "
                    + previousId + " and " + question.getId());
            assertEquals(4, question.getOptions().size(), context);
            assertTrue(question.getCorrectOptionIndex() >= 0
                    && question.getCorrectOptionIndex() < question.getOptions().size(), context);
        }
    }

    @Test
    void bundledPromptNormalizationIgnoresCaseAndMixedWhitespace() {
        assertEquals("what is mvc?", normalizedBundledPrompt(
                " \tWHAT\u00A0 IS\u2003MVC? \n"));
        assertEquals("מהי שאלה?", normalizedBundledPrompt(" מהי\u00A0\u2003שאלה? "));
        assertNotEquals(normalizedBundledPrompt("What is MVC?"),
                normalizedBundledPrompt("What is Scrum?"));
    }

    // Quality check for the bundled resource only; not a runtime validation rule.
    private static String normalizedBundledPrompt(String prompt) {
        return prompt.replaceAll("(?U)\\s+", " ").strip()
                .toLowerCase(java.util.Locale.ROOT);
    }
}
