package Tests;

import Model.CourseCorpus;
import Model.FileQuestionRepository;

import static Tests.CourseCorpusTest.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import Model.OfflineTutorProvider;
import Model.Question;
import Model.LearningContracts.*;

class OfflineTutorProviderTest {
    @TempDir Path dir;
    private OfflineTutorProvider tutor;
    private final UUID conversation = UUID.randomUUID();
    private final UUID event = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        tutor = new OfflineTutorProvider(fixture(dir, PASSAGE +
                "\np2\tREVIEWS\tInspections check standards.\tfixture.pdf\t3\tInspection", ROW));
    }

    private TutorRequest ask(String text) {
        return new TutorRequest(conversation, event, text);
    }

    @Test void exampleAfterAnUnsupportedPromptReturnsToTheReviewedBacklogSource() {
        var provider = new OfflineTutorProvider(CourseCorpus.loadBundled());
        var question = new FileQuestionRepository().loadAll().stream()
                .filter(q -> q.getId() == 19).findFirst().orElseThrow();
        var first = provider.reply(question, ask("Why?"), List.of());
        var unrelated = provider.reply(question, ask("What is quantum mechanics?"), List.of(first));
        assertFalse(unrelated.grounded());
        assertTrue(unrelated.sources().isEmpty());

        var example = provider.reply(question, ask("Show an example"), List.of(first, unrelated));
        assertTrue(example.grounded());
        assertEquals(question.getSources(), example.sources());
        assertEquals(conversation, example.conversationId());
        assertTrue(example.answer().contains("Product Owner"));
        assertTrue(example.answer().contains("Product Backlog"));
        assertNotEquals(first.answer(), example.answer());
    }

    @Test void identifiesTheCorrectOptionAndExplainsWithASource() {
        var reply = tutor.reply(Q, ask("Why?"), List.of());
        assertTrue(reply.grounded());
        assertTrue(reply.answer().startsWith("B. B"));
        assertTrue(reply.answer().contains("Peers check the work."));
        assertEquals(2, reply.sources().getFirst().page());
        var example = tutor.reply(Q, ask(reply.followUps().getFirst()), List.of(reply));
        assertEquals("Reviewers record defects.", example.answer());
    }

    @Test void findsRelatedTermsAndComparesOnlySupportedConcepts() {
        var reply = tutor.reply(Q, ask("Compare peer review and inspection"), List.of());
        assertEquals(2, reply.sources().size());
        assertFalse(tutor.reply(Q, ask("Compare inspection and astrology"), List.of()).grounded());
        assertFalse(tutor.reply(Q, ask("What is quantum mechanics?"), List.of()).grounded());
    }

    @Test void neverProvidesAnExplanationForAnEditedQuestion() {
        var changed = new Question(7, "New question", Q.getOptions(), 1, Q.getDifficulty());
        var reply = tutor.reply(changed, ask("Why?"), List.of());
        assertFalse(reply.grounded());
        assertTrue(reply.sources().isEmpty());
    }
}
