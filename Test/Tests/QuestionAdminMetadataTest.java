package Tests;

import static org.junit.jupiter.api.Assertions.*;
import static Tests.OfriTestSupport.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import Model.AdminAuthService;
import Model.AdminSession;
import Model.Difficulty;
import Model.Question;
import Model.QuestionAdminService;
import Model.QuestionBankImpact;
import Model.TopicCatalog;
import Model.TopicId;
import Model.LearningContracts.SourceRef;

class QuestionAdminMetadataTest {
    private final MemoryRepository repository = new MemoryRepository();
    private final List<SourceRef> refs = List.of(new SourceRef("fixture.pdf", 1, "Topic"));
    private final List<String> options = List.of("A", "B", "C", "D");
    private AdminAuthService auth;
    private AdminSession session;
    private QuestionAdminService service;

    @BeforeEach
    void setUp() throws Exception {
        auth = auth();
        session = auth.authenticate(TEST_PASSWORD.toCharArray()).orElseThrow();
        var catalog = new TopicCatalog(Map.of(TopicId.REVIEWS, "Reviews"), Map.of(TopicId.REVIEWS, refs));
        service = new QuestionAdminService(repository, auth, catalog);
    }

    @AfterEach
    void tearDown() {
        if (auth.isAuthorized(session)) auth.logout(session);
    }

    @Test
    void oneValidCitationCannotAuthorizeAnAdditionalUnverifiedSource() {
        var mixed = List.of(refs.getFirst(), new SourceRef("fixture.pdf", 99, "Topic"));
        var original = new Question(1, "Original", options, 1, Difficulty.EASY, TopicId.REVIEWS, refs);
        repository.data = List.of(original);
        var impact = QuestionBankImpact.from(repository.data);
        var preview = new QuestionBankImpact.Preview(impact, impact);
        var edit = new Question(1, "Edited", options, 1, Difficulty.EASY);
        assertThrows(IllegalArgumentException.class, () ->
                service.addDraft(session, "Draft", options, 1, Difficulty.EASY, TopicId.REVIEWS, mixed));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateWithSources(session, original, edit, preview, TopicId.REVIEWS, mixed));
        assertEquals(0, repository.writes);
        assertEquals(refs, repository.data.getFirst().getSources());
        assertEquals("Original", repository.data.getFirst().getText());
    }

    @Test
    void authorizedDraftPersistsOnlyAfterExplicitSubmission() {
        service.addDraft(session, "Q", options, 1, Difficulty.HARD, TopicId.REVIEWS, refs);
        assertEquals(1, repository.writes);
        var saved = repository.loadAll().getLast();
        assertEquals(TopicId.REVIEWS, saved.getTopic());
        assertEquals(refs, saved.getSources());
    }

    @Test
    void revokedSessionIsRejectedBeforeValidationOrStorage() {
        auth.logout(session);
        assertThrows(SecurityException.class, () -> service.addDraft(session, null, null, -1, null, null, null));
        assertEquals(0, repository.reads);
        assertEquals(0, repository.writes);
    }

    @Test
    void catalogModeRejectsMissingOrUnverifiedSourcesIncludingLegacyWritePaths() {
        assertThrows(IllegalArgumentException.class, () -> service.addDraft(session, "Q", options, 1,
                Difficulty.HARD, TopicId.REVIEWS, List.of(new SourceRef("fixture.pdf", 2, "Topic"))));
        assertThrows(IllegalArgumentException.class, () -> service.addDraft(session, "Q", options, 1,
                Difficulty.HARD, TopicId.UI_DESIGN, refs));
        assertThrows(IllegalArgumentException.class, () -> service.addDraft(session, "Q", options, 1,
                Difficulty.HARD, TopicId.UNCLASSIFIED, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> service.addDraft(session, "Q", options, 1, Difficulty.HARD));
        assertThrows(IllegalArgumentException.class, () -> service.addQuestion(session, question(3)));
        assertEquals(0, repository.writes);
    }

    @Test
    void previewUpdateCanClassifyAnOldRowButCannotRemoveItsEvidence() {
        var original = repository.data.getFirst();
        var updated = new Question(1, "Q", options, 1, Difficulty.EASY, TopicId.REVIEWS, refs);
        var impact = QuestionBankImpact.from(repository.data);
        var preview = new QuestionBankImpact.Preview(impact, impact);
        service.updateQuestion(session, original, updated, preview);
        assertThrows(IllegalArgumentException.class, () -> service.updateQuestion(session, updated, original, preview));
        var legacy = new QuestionAdminService(repository, auth);
        assertThrows(IllegalArgumentException.class, () -> legacy.updateQuestion(session, updated, original));
        assertEquals(refs, repository.data.getFirst().getSources());
        assertEquals(1, repository.writes);
    }

    @Test
    void unavailableCatalogCannotApproveUnverifiedDrafts() {
        var legacy = new QuestionAdminService(repository, auth);
        assertThrows(IllegalStateException.class, () -> legacy.addDraft(session, "Q", options, 1,
                Difficulty.EASY, TopicId.REVIEWS, refs));
        assertEquals(0, repository.writes);
    }

    @Test
    @SuppressWarnings("deprecation")
    void legacyEditsCannotSilentlyInheritThePreviousEvidence() {
        var legacy = new QuestionAdminService(repository, auth);
        var original = new Question(1, "Original", options, 1, Difficulty.EASY, TopicId.REVIEWS, refs);
        repository.data = List.of(original);
        var impact = QuestionBankImpact.from(repository.data);
        var preview = new QuestionBankImpact.Preview(impact, impact);
        for (var edit : List.of(new Question(1, "Edited", options, 1, Difficulty.EASY),
                new Question(1, "Original", options.reversed(), 1, Difficulty.EASY),
                new Question(1, "Original", options, 2, Difficulty.EASY),
                new Question(1, "Original", options, 1, Difficulty.HARD))) {
            assertThrows(IllegalArgumentException.class, () -> legacy.updateQuestion(session, original, edit, preview));
            assertThrows(IllegalArgumentException.class, () -> legacy.updateQuestion(session, edit));
            assertThrows(IllegalArgumentException.class, () -> legacy.updateQuestion(session, original, edit));
        }
        assertEquals(0, repository.writes);
        legacy.updateQuestion(session, original, new Question(1, "Original", options, 1, Difficulty.EASY), preview);
        assertEquals(refs, repository.data.getFirst().getSources());
    }

    @Test
    void changingSubjectRequiresAReviewedSourceForTheSelectedTopic() {
        var corpus = Model.CourseCorpus.loadBundled();
        var catalog = corpus.catalog();
        service = new QuestionAdminService(repository, auth, catalog);
        var oldTopic = TopicId.DESIGN_PATTERNS;
        var newTopic = TopicId.WHITE_BLACK_TESTING;
        var oldRefs = List.of(catalog.sources(oldTopic).getFirst());
        var newRefs = List.of(catalog.sources(newTopic).getFirst());
        var original = new Question(1, "Which pattern?", options, 1, Difficulty.EASY, oldTopic, oldRefs);
        repository.data = List.of(original);
        var impact = QuestionBankImpact.from(repository.data);
        var preview = new QuestionBankImpact.Preview(impact, impact);
        var edit = new Question(1, "Which test?", options, 2, Difficulty.EASY, oldTopic, oldRefs);
        assertThrows(IllegalArgumentException.class, () -> service.updateQuestion(session, original, edit, preview));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateWithSources(session, original, edit, preview, newTopic, oldRefs));
        assertEquals(0, repository.writes);
        service.updateWithSources(session, original, edit, preview, newTopic, newRefs);
        var saved = repository.data.getFirst();
        assertEquals(newTopic, saved.getTopic());
        assertEquals(newRefs, saved.getSources());
        assertTrue(corpus.explanationFor(saved).isEmpty());
        assertThrows(IllegalArgumentException.class, () ->
                service.updateWithSources(session, original, edit, preview, newTopic, newRefs));
        var revised = new Question(1, "Which test technique?", options, 2, Difficulty.EASY);
        service.updateWithSources(session, saved, revised, preview, newTopic, newRefs);
        assertEquals(revised.getText(), repository.data.getFirst().getText());
    }
}
