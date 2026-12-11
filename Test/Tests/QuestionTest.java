package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import Model.Difficulty;
import Model.Question;

/** Black-box tests for the question data contract and valid answer boundaries. */
class QuestionTest {

    private static Question create(List<String> answers, int correctIndex) {
        return new Question(17, "Which answer is correct?", answers, correctIndex, Difficulty.EASY);
    }

    @Test
    void acceptsEachOfFourCorrectAnswerPositions() {
        List<String> choices = List.of("First", "Second", "Third", "Fourth");
        for (int correct = 0; correct < 4; correct++) {
            Question question = create(choices, correct);
            assertEquals(17, question.getId());
            assertEquals("Which answer is correct?", question.getText());
            assertEquals(Difficulty.EASY, question.getDifficulty());
            assertEquals(correct, question.getCorrectOptionIndex());
            assertEquals(choices, question.getOptions());
            for (int selected = 0; selected < 4; selected++) {
                assertEquals(correct == selected, question.isCorrect(selected));
            }
        }
    }

    @Test
    void rejectsMissingBlankOrWrongNumberOfAnswers() {
    	assertThrows(IllegalArgumentException.class,
    	        () -> create(null, 0));
        for (int size : new int[]{0, 1, 3, 5}) {
            List<String> answers = new ArrayList<>();
            for (int i = 0; i < size; i++) answers.add("Answer " + i);
            assertThrows(IllegalArgumentException.class, () -> create(answers, 0));
        }
        assertThrows(IllegalArgumentException.class,
                () -> create(Arrays.asList("A", null, "C", "D"), 0));
        assertThrows(IllegalArgumentException.class,
                () -> create(List.of("A", " ", "C", "D"), 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"First", "FIRST", " First "})
    void rejectsDuplicateAnswerOptions(String duplicate) {
        assertThrows(IllegalArgumentException.class,
                () -> create(List.of("First", duplicate, "Third", "Fourth"), 0));
    }

    @Test
    void rejectsInvalidQuestionTextDifficultyAndCorrectAnswerIndex() {
        List<String> answers = List.of("A", "B", "C", "D");
        assertThrows(IllegalArgumentException.class,
                () -> new Question(1, null, answers, 0, Difficulty.EASY));
        assertThrows(IllegalArgumentException.class,
                () -> new Question(1, "  ", answers, 0, Difficulty.EASY));
        assertThrows(IllegalArgumentException.class,
                () -> new Question(1, "Valid?", answers, 0, null));
        for (int invalid : new int[]{-1, 4, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> create(answers, invalid));
        }
    }

    @Test
    void invalidSelectedAnswerIndexesAreRejected() {
        Question question = create(List.of("A", "B", "C", "D"), 0);
        for (int invalid : new int[]{-1, 4, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> question.isCorrect(invalid));
        }
    }

    @Test
    void questionDoesNotExposeMutableAnswersOrChangeTheirOrder() {
        List<String> original = new ArrayList<>(List.of("A", "B", "C", "D"));
        Question question = create(original, 2);
        original.set(2, "Tampered");
        assertEquals("C", question.getOptions().get(2));
        assertEquals(List.of("A", "B", "C", "D"), question.getOptions());
        assertThrows(UnsupportedOperationException.class,
                () -> question.getOptions().set(2, "Tampered"));
        assertTrue(question.isCorrect(2));
    }
    @Test
    void rejectsZeroQuestionId() {
        List<String> answers = List.of("A", "B", "C", "D");

        assertThrows(IllegalArgumentException.class,
                () -> new Question(0, "Valid question?",
                        answers, 0, Difficulty.EASY));
    }

    @Test
    void rejectsNegativeQuestionIds() {
        List<String> answers = List.of("A", "B", "C", "D");

        for (int invalidId : new int[]{-1, -10, Integer.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Question(invalidId, "Valid question?",
                            answers, 0, Difficulty.EASY));
        }
    }
}
