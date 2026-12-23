package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;
import Model.Difficulty;
import Model.Question;

class QuestionMetadataTest {
    private final List<String> choices = List.of("A", "B", "C", "D");
    private final SourceRef source = new SourceRef("fixture.pdf", 1, "Topic");

    @Test
    void existingConstructorPreservesLegacyQuestions() {
        var question = new Question(3, "Question?", choices, 2, Difficulty.HARD);
        assertEquals(TopicId.UNCLASSIFIED, question.getTopic());
        assertTrue(question.getSources().isEmpty());
        assertTrue(question.isCorrect(2));
    }

    @Test
    void addedEvidenceDoesNotChangeAnswerOrderOrExposeMutableLists() {
        var refs = new ArrayList<>(List.of(source));
        var question = new Question(3, "Question?", choices, 2, Difficulty.HARD, TopicId.REVIEWS, refs);
        refs.clear();
        assertEquals(TopicId.REVIEWS, question.getTopic());
        assertEquals(List.of(source), question.getSources());
        assertThrows(UnsupportedOperationException.class, () -> question.getSources().clear());
        assertEquals(choices, question.getOptions());
        assertTrue(question.isCorrect(2));
    }

    @Test
    void rejectsIncompleteMetadata() {
        assertThrows(IllegalArgumentException.class, () -> new Question(3, "Q", choices, 1,
                Difficulty.EASY, TopicId.REVIEWS, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Question(3, "Q", choices, 1,
                Difficulty.EASY, TopicId.UNCLASSIFIED, List.of(source)));
        assertThrows(IllegalArgumentException.class, () -> new Question(3, "Q", choices, 1,
                Difficulty.EASY, null, List.of(source)));
    }
}
