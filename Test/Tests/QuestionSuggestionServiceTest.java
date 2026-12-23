package Tests;

import Model.*;
import Model.Bonus.*;
import Model.Bonus.LearningContracts.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestionSuggestionServiceTest {
    @TempDir Path dir;
    private final CourseCorpus corpus = CourseCorpus.loadBundled();
    private final MemoryRepository repo = new MemoryRepository();
    private LearningAnalyticsService analytics;
    private QuestionSuggestionService service;
    private AdminAuthService auth;
    private AdminSession session;

    @BeforeEach void setup() throws Exception {
        auth = auth();
        session = auth.authenticate(TEST_PASSWORD.toCharArray()).orElseThrow();
        analytics = new LearningAnalyticsService(dir.resolve("learning.db"));
        service = new QuestionSuggestionService(corpus, repo, auth, analytics);
    }

    @Test void everyTemplateIsSourcedDistinctAndAvailableAgainstTheRealBank() {
        repo.data = new FileQuestionRepository().loadAll();
        var topics = EnumSet.noneOf(TopicId.class);
        for (var difficulty : Difficulty.values()) {
            var drafts = service.suggest(session, null, difficulty, 10);
            assertEquals(3, drafts.size());
            for (var draft : drafts) {
                assertTrue(topics.add(draft.topic()));
                assertEquals(difficulty, draft.difficulty());
                assertEquals(4, new HashSet<>(draft.options()).size());
                assertTrue(draft.correctIndex() >= 0 && draft.correctIndex() < 4);
                assertFalse(draft.explanation().isBlank());
                assertFalse(draft.sources().isEmpty());
                assertTrue(corpus.catalog().sources(draft.topic()).containsAll(draft.sources()));
            }
        }
        assertEquals(9, topics.size());
        assertEquals(0, repo.writes);
    }

    @Test void noSessionNoReadAndNoWrite() {
        assertThrows(SecurityException.class, () -> service.suggest(null, null, Difficulty.EASY, 1));
        auth.logout(session);
        assertThrows(SecurityException.class, () -> service.review(session, null, Difficulty.HARD, 1));
        assertEquals(0, repo.reads);
        assertEquals(0, repo.writes);
    }

    @Test void missingCoverageAndWeakResultsDriveRecommendations() {
        analytics.record(new AnswerAttempt(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, TopicId.UI_DESIGN, Difficulty.EASY, false, false, Instant.EPOCH));
        var review = service.review(session, null, Difficulty.EASY, 1);
        assertEquals(1, review.drafts().size());
        assertEquals(TopicId.UI_DESIGN, review.drafts().getFirst().topic());
        assertEquals(1, review.coverage().getFirst().attempts());
        var d = review.drafts().getFirst();
        repo.data = List.of(new Question(1, "Other", d.options(), 0, Difficulty.EASY, d.topic(), d.sources()));
        assertNotEquals(d.topic(), service.suggest(session, null, Difficulty.EASY, 1).getFirst().topic());
        assertTrue(service.suggest(session, null, Difficulty.EASY, 0).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> service.suggest(session, null, Difficulty.EASY, -1));
    }

    @Test void suppressesNearCopiesAndDoesNotInventMissingMaterial() throws Exception {
        var d = service.suggest(session, TopicId.REVIEWS, Difficulty.EASY, 1).getFirst();
        repo.data = List.of(new Question(1, "Please " + d.text().toUpperCase(Locale.ROOT),
                d.options(), d.correctIndex(), Difficulty.HARD));
        assertTrue(service.suggest(session, TopicId.REVIEWS, Difficulty.EASY, 1).isEmpty());
        assertTrue(service.suggest(session, TopicId.REVIEWS, Difficulty.HARD, 1).isEmpty());
        var fixture = CourseCorpusTest.fixture(dir, CourseCorpusTest.PASSAGE, CourseCorpusTest.ROW);
        assertTrue(new QuestionSuggestionService(fixture, repo, auth, analytics)
                .suggest(session, null, Difficulty.HARD, 1).isEmpty());
        Files.writeString(dir.resolve("suggestions.tsv"), "missing\tEASY\t0\tQ\tA\tB\tC\tD\tReason");
        assertThrows(StorageException.class, () -> CourseCorpus.load(dir));
    }

    @Test void selectedDifficultyDrivesRankingAndCountsRemainIndependent() {
        var refs = corpus.catalog().sources(TopicId.REVIEWS);
        var options = List.of("A", "B", "C", "D");
        var bank = new ArrayList<Question>();
        for (var id : corpus.catalog().selectableTopics()) {
            if (id != TopicId.REVIEWS) {
                bank.add(new Question(bank.size() + 1, id.name(), options, 0, Difficulty.EASY,
                        id, corpus.catalog().sources(id)));
            }
        }
        for (var level : List.of(Difficulty.MEDIUM, Difficulty.HARD, Difficulty.HARD)) {
            bank.add(new Question(bank.size() + 1, "Existing review", options, 0, level, TopicId.REVIEWS, refs));
        }
        repo.data = List.copyOf(bank);
        var result = service.review(session, null, Difficulty.EASY, 1);
        var row = result.coverage().getFirst();
        assertEquals(TopicId.REVIEWS, row.topic());
        assertEquals(3, row.questions());
        assertEquals(0, row.count(Difficulty.EASY));
        assertEquals(1, row.count(Difficulty.MEDIUM));
        assertEquals(2, row.count(Difficulty.HARD));
        assertEquals(TopicId.REVIEWS, result.drafts().getFirst().topic());
        assertNotEquals(TopicId.REVIEWS, service.review(session, null, Difficulty.HARD, 1)
                .coverage().getFirst().topic());
        assertEquals(0, repo.writes);
    }
}
