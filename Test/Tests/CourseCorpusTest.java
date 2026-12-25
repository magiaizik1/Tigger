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

    @Test void backlogQuestionIsLinkedToTheReviewedAgileChangeSlide() {
        var corpus = CourseCorpus.loadBundled();
        var source = new LearningContracts.SourceRef(
                "Lecture09-SoftwareQualityInfrastructureComponents(1).pdf", 47,
                "Change Management and Agile Methods");
        var passage = corpus.byTopic(TopicId.LIFECYCLE_AGILE).stream()
                .filter(p -> p.id().equals("q19-1")).findFirst().orElseThrow();
        assertEquals(source, passage.source());
        var question = new FileQuestionRepository().loadAll().stream()
                .filter(q -> q.getId() == 19).findFirst().orElseThrow();
        var explanation = corpus.explanationFor(question).orElseThrow();
        assertEquals(TopicId.LIFECYCLE_AGILE, explanation.topic());
        assertEquals(List.of(source), explanation.sources());
        assertEquals("Product Backlog", explanation.options().get(explanation.correctIndex()));
        assertTrue(explanation.explanation().contains("Product Owner"));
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
