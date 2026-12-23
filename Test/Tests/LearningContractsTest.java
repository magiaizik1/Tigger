package Tests;

import static org.junit.jupiter.api.Assertions.*;
import static Model.Bonus.TopicId.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import Model.Bonus.LearningContracts.*;
import Model.Difficulty;

class LearningContractsTest {
    private final UUID profile = UUID.randomUUID();
    private final SourceRef source = new SourceRef("fixture.pdf", 1, "Example");

    @Test
    void sourcesUseLocalFileNamesAndOneBasedPages() {
        assertEquals(1, source.page());
        for (String path : List.of("../file.pdf", "dir\\file.pdf", "https://example.org/file")) {
            assertThrows(IllegalArgumentException.class, () -> new SourceRef(path, 1, "Example"));
        }
        assertThrows(IllegalArgumentException.class, () -> new SourceRef("file.pdf", 0, "Intro"));
        assertThrows(IllegalArgumentException.class, () -> new Passage("a", UNCLASSIFIED, "Text", source));
    }

    @Test
    void legacyAttemptsAreCountableButNotRecommended() {
        AnswerAttempt attempt = new AnswerAttempt(UUID.randomUUID(), UUID.randomUUID(),
                profile, 2, UNCLASSIFIED, Difficulty.MEDIUM, false, false, Instant.EPOCH);
        assertEquals(UNCLASSIFIED, attempt.topic());
        assertThrows(IllegalArgumentException.class, () -> new TopicStats(REVIEWS, 1, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new LearningReport(profile, 0, 0, List.of(), List.of(UNCLASSIFIED)));
    }

    @Test
    void reportRetainsItsOwnLists() {
        var topics = new ArrayList<>(List.of(new TopicStats(REVIEWS, 2, 1)));
        var recommended = new ArrayList<>(List.of(REVIEWS));
        var report = new LearningReport(profile, 2, 1, topics, recommended);
        topics.clear();
        recommended.clear();
        assertEquals(2, report.topics().getFirst().attempts());
        assertEquals(List.of(REVIEWS), report.recommendedTopics());
        assertThrows(UnsupportedOperationException.class, () -> report.topics().clear());
    }

    @Test
    void groundedRepliesRequireEvidenceAndSnapshotBothLists() {
        var sources = new ArrayList<>(List.of(source));
        var prompts = new ArrayList<>(List.of("Why?"));
        var reply = new TutorReply(profile, "Answer", sources, true, prompts);
        sources.clear();
        prompts.clear();
        assertEquals(List.of(source), reply.sources());
        assertEquals(List.of("Why?"), reply.followUps());
        assertThrows(IllegalArgumentException.class,
                () -> new TutorReply(profile, "Answer", sources, true, prompts));
        assertThrows(IllegalArgumentException.class, () -> new TutorRequest(profile, profile, " "));
    }

    @Test
    void draftsKeepTheirOptionsAndRejectEquivalentChoicesOrMissingEvidence() {
        var options = new ArrayList<>(List.of("A", "B", "C", "D"));
        var sources = new ArrayList<>(List.of(source));
        var draft = new QuestionDraft(REVIEWS, Difficulty.EASY, "Q", options, 3, "Why", sources);
        options.set(3, " a ");
        assertEquals("D", draft.options().get(3));
        assertThrows(IllegalArgumentException.class,
                () -> new QuestionDraft(REVIEWS, Difficulty.EASY, "Q", options, 3, "Why", sources));
        sources.clear();
        assertEquals(List.of(source), draft.sources());
        assertThrows(IllegalArgumentException.class,
                () -> new QuestionDraft(REVIEWS, Difficulty.EASY, "Q", draft.options(), 0, "Why", sources));
    }
}
