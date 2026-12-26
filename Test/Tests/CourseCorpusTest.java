package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CourseCorpusTest {
    @TempDir Path dir;
    static final String PASSAGE = "p1\tREVIEWS\tReviewers record defects.\tfixture.pdf\t2\tPeer review";
    static final String ROW = "7\tHARD\t1\tWho checks?\tA\tB\tC\tD\tp1\tPeers check the work.";
    static final Question Q = new Question(7, "Who checks?", List.of("A","B","C","D"), 1, Difficulty.HARD);

    static CourseCorpus fixture(Path dir, String passages, String answers) throws Exception {
        Files.writeString(dir.resolve("passages.tsv"), passages);
        Files.writeString(dir.resolve("explanations.tsv"), answers);
        return CourseCorpus.load(dir);
    }

    @Test void backlogQuestionMatchesManuallyVerifiedAgileChangeSlide() {
        // Manually reviewed against Lecture09-SoftwareQualityInfrastructureComponents(1).pdf,
        // PDF page 47, "Change Management and Agile Methods".
        // The slide states that Scrum change requests become Product Backlog items,
        // ordered by the Product Owner. The board-theme passage is an illustrative
        // application of that rule, not a quotation from the lecture.
        // Pin the reviewed content independently of the TSV files so a consistent
        // but incorrect edit to all three resources requires a new source review.
        var corpus = CourseCorpus.loadBundled();
        var source = new LearningContracts.SourceRef(
                "Lecture09-SoftwareQualityInfrastructureComponents(1).pdf", 47,
                "Change Management and Agile Methods");
        var passage = corpus.byTopic(TopicId.LIFECYCLE_AGILE).stream()
                .filter(p -> p.id().equals("q19-1")).findFirst().orElseThrow();
        assertEquals(source, passage.source());
        assertEquals("A Product Owner orders a request for a new board theme in the Product Backlog for future planning.",
                passage.summary());
        var question = new FileQuestionRepository().loadAll().stream()
                .filter(q -> q.getId() == 19).findFirst().orElseThrow();
        assertEquals("A customer requests a feature for a future Sprint. Where should the team record and prioritize it with other proposed product changes?",
                question.getText());
        assertEquals(TopicId.LIFECYCLE_AGILE, question.getTopic());
        assertEquals(List.of(source), question.getSources());
        assertEquals("Product Backlog", question.getOptions().get(question.getCorrectOptionIndex()));

        var explanation = corpus.explanationFor(question).orElseThrow();
        assertEquals(TopicId.LIFECYCLE_AGILE, explanation.topic());
        assertEquals(List.of(source), explanation.sources());
        assertEquals("Product Backlog", explanation.options().get(explanation.correctIndex()));
        assertEquals("A future change enters the Product Backlog, where the Product Owner orders it alongside other work.",
                explanation.explanation());
    }

    @Test void verifiesIdentityAndRejectsReusedIds() throws Exception {
        var corpus = fixture(dir, PASSAGE, ROW);
        assertEquals(2, corpus.explanationFor(Q).orElseThrow().sources().getFirst().page());
        for (var changed : List.of(
                new Question(7, "Edited", Q.getOptions(), 1, Difficulty.HARD),
                new Question(7, Q.getText(), Q.getOptions().reversed(), 1, Difficulty.HARD),
                new Question(7, Q.getText(), Q.getOptions(), 0, Difficulty.HARD),
                new Question(7, Q.getText(), Q.getOptions(), 1, Difficulty.EASY))) {
            assertTrue(corpus.explanationFor(changed).isEmpty());
        }
    }

    @Test void filtersSearchAndBuildsCatalog() throws Exception {
        var corpus = fixture(dir, PASSAGE, ROW);
        assertEquals(List.of(TopicId.REVIEWS), corpus.catalog().selectableTopics());
        assertEquals(1, corpus.search(TopicId.REVIEWS, "DEFECTS?", 1).size());
        assertTrue(corpus.search(TopicId.UI_DESIGN, "defects", 1).isEmpty());
        assertTrue(corpus.search(TopicId.REVIEWS, "unknown", 1).isEmpty());
        assertTrue(corpus.search(TopicId.REVIEWS, "defects", 0).isEmpty());
    }

    @Test void rejectsMissingDuplicateOrUnlinkedResources() {
        assertThrows(StorageException.class, () -> CourseCorpus.load(dir));
        assertThrows(StorageException.class, () -> fixture(dir, PASSAGE, ROW.replace("p1", "absent")));
        assertThrows(StorageException.class, () -> fixture(dir, PASSAGE, ROW + "\n" + ROW));
        assertThrows(StorageException.class, () -> fixture(dir, PASSAGE + "\n" + PASSAGE, ROW));
        assertThrows(StorageException.class, () -> fixture(dir, PASSAGE.replace("fixture", "../fixture"), ROW));
    }
}
