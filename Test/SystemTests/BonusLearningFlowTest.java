package SystemTests;

import Model.*;
import Model.LearningContracts.TutorRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static Model.Difficulty.MEDIUM;
import static Model.TopicId.LIFECYCLE_AGILE;
import static org.junit.jupiter.api.Assertions.*;

class BonusLearningFlowTest {
    @TempDir Path directory;

    @Test
    void practiceRetryAndCitedFollowUpFeedPrivateReportsAndAnApprovedDraft() throws Exception {
        var bankPath = directory.resolve("questions.db");
        var bank = new SqliteQuestionRepository(bankPath);
        bank.initializeIfFirstRun(new FileQuestionRepository().loadAll());
        var corpus = CourseCorpus.loadBundled();
        var db = directory.resolve("learning.db");
        var analytics = new LearningAnalyticsService(db);
        var awards = new AchievementService(db, Clock.systemUTC());
        var learner = UUID.randomUUID();
        var other = UUID.randomUUID();
        var session = new PracticeSession(learner, List.of(LIFECYCLE_AGILE), MEDIUM,
                5, bank, new Random(19), analytics, awards);
        var initial = session.snapshot();
        assertEquals(19, initial.question().id());
        assertNull(initial.lastAnswer());

        // Fail the first real SQLite write, then retry through the same practice session.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var sql = connection.createStatement()) {
            sql.execute("CREATE TRIGGER fail_once BEFORE INSERT ON attempts "
                    + "BEGIN SELECT RAISE(ABORT, 'simulated write failure'); END");
            assertThrows(StorageException.class, () -> session.submit(0));
            assertEquals(initial, session.snapshot());
            assertNull(session.lastAnswerEventId());
            assertEquals(0, analytics.report(learner).attempts());
            sql.execute("DROP TRIGGER fail_once");
        }
        assertTrue(session.submit(0).lastAnswer().correct());
        assertThrows(IllegalStateException.class, () -> session.submit(0));
        var event = session.lastAnswerEventId();
        var question = session.answeredQuestion(event).orElseThrow();
        var tutor = new TutorService(new OfflineTutorProvider(corpus));
        var conversation = UUID.randomUUID();
        var first = tutor.ask(learner, question, new TutorRequest(conversation, event, "Why?"));
        assertTrue(first.grounded());
        assertEquals(question.getSources(), first.sources());
        assertEquals(47, first.sources().getFirst().page());
        var example = tutor.ask(learner, question,
                new TutorRequest(conversation, event, "Show an example"));
        assertTrue(example.grounded());
        assertEquals(first.sources(), example.sources());
        assertTrue(example.answer().contains("Product Backlog"));
        assertTrue(session.next().finished());
        assertEquals(1, session.result().correct());

        var second = new PracticeSession(other, List.of(LIFECYCLE_AGILE), MEDIUM,
                5, bank, new Random(19), analytics, awards);
        assertTrue(second.answeredQuestion(event).isEmpty());
        assertFalse(second.submit(1).lastAnswer().correct());
        second.next();
        var reopened = new LearningAnalyticsService(db);
        assertEquals(1, reopened.report(learner).attempts());
        assertEquals(1, reopened.report(learner).correct());
        assertEquals(1, reopened.report(other).attempts());
        assertEquals(0, reopened.report(other).correct());

        var credentials = directory.resolve("admin.properties");
        String password = UUID.randomUUID().toString();
        AdminAuthConfig.initialize(credentials, password.toCharArray());
        var auth = AdminAuthConfig.load(credentials).orElseThrow();
        var admin = auth.authenticate(password.toCharArray()).orElseThrow();
        var suggestions = new QuestionSuggestionService(corpus, bank, auth, reopened);
        var manager = new QuestionAdminService(bank, auth, corpus.catalog());
        var review = suggestions.review(admin, LIFECYCLE_AGILE, MEDIUM, 1);
        var coverage = review.coverage().stream().filter(c -> c.topic() == LIFECYCLE_AGILE)
                .findFirst().orElseThrow();
        assertEquals(2, coverage.attempts());
        assertEquals(1, coverage.correct());
        var draft = review.drafts().getFirst();
        assertFalse(draft.sources().isEmpty());
        assertTrue(corpus.catalog().sources(draft.topic()).containsAll(draft.sources()));
        String edited = "In a Scrum project, " + draft.text();
        assertEquals(42, bank.loadAll().size());
        manager.addDraft(admin, edited, draft.options(), draft.correctIndex(), draft.difficulty(),
                draft.topic(), draft.sources());
        auth.logout(admin);
        assertThrows(SecurityException.class, () -> suggestions.review(admin, LIFECYCLE_AGILE, MEDIUM, 1));
        var saved = new SqliteQuestionRepository(bankPath).loadAll();
        assertEquals(43, saved.size());
        assertEquals(1, saved.stream().filter(q -> q.getText().equals(edited)
                && q.getTopic() == draft.topic() && q.getSources().equals(draft.sources())).count());
    }
}
