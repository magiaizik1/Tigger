package Tests;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import Model.*;
import Model.Bonus.*;
import Model.Bonus.LearningContracts.TutorRequest;

class BundledTutorTest {
    @Test void everySeedQuestionHasAContentMatchedAnswerAndExample() {
        var bank = new FileQuestionRepository().loadAll();
        var corpus = CourseCorpus.loadBundled();
        var tutor = new TutorService(new OfflineTutorProvider(corpus));
        assertEquals(42, bank.size());
        assertEquals(9, corpus.catalog().selectableTopics().size());
        UUID profile = UUID.randomUUID();
        for (Question q : bank) {
            var conversation = UUID.randomUUID();
            var event = UUID.randomUUID();
            assertNotEquals(TopicId.UNCLASSIFIED, q.getTopic());
            assertFalse(q.getSources().isEmpty());
            assertTrue(corpus.catalog().sources(q.getTopic()).containsAll(q.getSources()));
            var reply = tutor.ask(profile, q, new TutorRequest(conversation, event, "Why?"));
            assertTrue(reply.grounded(), "Missing explanation for " + q.getId());
            assertEquals(q.getSources(), reply.sources());
            int index = q.getCorrectOptionIndex();
            assertTrue(reply.answer().startsWith((char) ('A' + index) + ". " + q.getOptions().get(index)));
            var example = tutor.ask(profile, q, new TutorRequest(conversation, event, "Example?"));
            assertTrue(example.grounded());
            assertNotEquals(reply.answer(), example.answer());
        }
    }
}
