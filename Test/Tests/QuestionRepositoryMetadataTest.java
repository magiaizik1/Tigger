package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import Model.Difficulty;
import Model.Question;
import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;
import Tests.OfriTestSupport.MemoryRepository;

class QuestionRepositoryMetadataTest {
    private final MemoryRepository repository = new MemoryRepository();
    private final List<String> options = List.of("A", "B", "C", "D");
    private final List<SourceRef> refs = List.of(new SourceRef("fixture.pdf", 1, "Topic"));

    @Test
    void defaultOverloadAllocatesAnIdAndRetainsSources() {
        repository.insertDraft("Q", options, 2, Difficulty.MEDIUM, TopicId.REVIEWS, refs);
        var saved = repository.loadAll().getLast();
        assertEquals(3, saved.getId());
        assertEquals(TopicId.REVIEWS, saved.getTopic());
        assertEquals(refs, saved.getSources());
        assertEquals(1, repository.writes);
    }

    @Test
    void enrichedDraftCannotUseLegacyDefaults() {
        assertThrows(IllegalArgumentException.class, () -> repository.insertDraft(
                "Q", options, 2, Difficulty.HARD, TopicId.UNCLASSIFIED, List.of()));
        assertThrows(IllegalArgumentException.class, () -> repository.insertDraft(
                "Q", options, 2, Difficulty.HARD, TopicId.REVIEWS, List.of()));
        assertEquals(0, repository.writes);
    }

    @Test
    void metadataOnlyChangesInvalidateEditsAndDeletes() {
        var original = new Question(1, "Q", options, 0, Difficulty.EASY, TopicId.REVIEWS, refs);
        for (Question current : List.of(
                new Question(1, "Q", options, 0, Difficulty.EASY, TopicId.REQUIREMENTS, refs),
                new Question(1, "Q", options, 0, Difficulty.EASY, TopicId.REVIEWS,
                        List.of(new SourceRef("fixture.pdf", 2, "Topic"))))) {
            repository.data = List.of(current);
            assertThrows(IllegalArgumentException.class, () -> repository.removeQuestion(original));
            assertThrows(IllegalArgumentException.class, () -> repository.replaceQuestion(original, original));
            assertEquals(List.of(current), repository.loadAll());
        }
        assertEquals(0, repository.writes);
    }
}
