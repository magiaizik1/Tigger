package Tests;

import Model.AchievementService;
import Model.CourseCorpus;
import Model.Difficulty;
import Model.FileQuestionRepository;
import Model.LearningAnalyticsService;
import Model.LearningContracts.AnswerAttempt;
import Model.LearningContracts.SourceRef;
import Model.LearningContracts.TopicStats;
import Model.LearningContracts.TutorRequest;
import Model.OfflineTutorProvider;
import Model.PracticeSession;
import Model.Question;
import Model.QuestionRepository;
import Model.StorageException;
import Model.TopicId;
import Model.TutorService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static Model.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

class PracticeSessionTest {
    @TempDir Path directory;
    private final UUID profile = UUID.randomUUID();
    private Path database;
    private LearningAnalyticsService analytics;
    private AchievementService achievements;

    @BeforeEach
    void setUp() {
        database = directory.resolve("learning.db");
        analytics = new LearningAnalyticsService(database);
        achievements = new AchievementService(database, Clock.systemUTC());
    }

    /** Mutable in-memory question repository; no production bank is changed. */
    private static final class Bank implements QuestionRepository {
        private List<Question> values;
        private int loads;
        private int writes;
        private Bank(List<Question> questions) { values = new ArrayList<>(questions); }
        @Override public List<Question> loadAll() { loads++; return values; }
        @Override public void saveAll(List<Question> questions) {
            writes++;
            values = new ArrayList<>(questions);
        }
    }

    private static Question question(int id, TopicId topic, Difficulty difficulty) {
        return new Question(id, "Question " + id, List.of("A", "B", "C", "D"),
                1, difficulty, topic, List.of(new SourceRef("fixture.pdf", 1, "Test fixture")));
    }

    private static List<Question> questions(int count, TopicId topic, Difficulty difficulty) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> question(i, topic, difficulty)).toList();
    }

    private PracticeSession session(List<TopicId> topics, Difficulty difficulty, int count, Bank bank) {
        return new PracticeSession(profile, topics, difficulty, count, bank, new Random(42),
                analytics, achievements);
    }

    private Set<String> awards() {
        return new HashSet<>(achievements.list(profile).stream().map(a -> a.id()).toList());
    }

    private static UUID eventId(UUID sessionId, int questionId) {
        return UUID.nameUUIDFromBytes(("practice:" + sessionId + ":" + questionId)
                .getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void emptyPoolIsFinishedWithZeroResultsAndNoAchievement() {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 5,
                new Bank(List.of(question(1, REQUIREMENTS, Difficulty.EASY))));
        var snapshot = session.snapshot();
        assertTrue(snapshot.finished());
        assertEquals(0, snapshot.questionNumber());
        assertEquals(0, snapshot.total());
        assertNull(snapshot.question());
        assertNull(snapshot.lastAnswer());
        assertNull(snapshot.lastAnswerEventId());
        assertEquals(0, session.result().total());
        assertEquals(0, session.result().correct());
        assertTrue(session.result().topics().isEmpty());
        assertThrows(IllegalStateException.class, () -> session.submit(0));
        assertThrows(IllegalStateException.class, session::next);
        assertEquals(0, analytics.report(profile).attempts());
        assertTrue(awards().isEmpty());
    }

    @Test
    void smallPoolUsesOnlyRequestedTopicsAndDifficultyWithoutRepeats() {
        Bank bank = new Bank(List.of(question(1, REVIEWS, Difficulty.EASY),
                question(2, REQUIREMENTS, Difficulty.EASY), question(3, UI_DESIGN, Difficulty.EASY),
                question(4, REVIEWS, Difficulty.HARD), question(5, REVIEWS, Difficulty.EASY)));
        PracticeSession session = session(List.of(REQUIREMENTS, REVIEWS), Difficulty.EASY, 10, bank);
        assertEquals(3, session.snapshot().total());
        assertEquals(List.of(REQUIREMENTS, REVIEWS), session.snapshot().topics());
        Set<Integer> seen = new HashSet<>();
        while (!session.snapshot().finished()) {
            var q = session.snapshot().question();
            assertTrue(seen.add(q.id()));
            assertEquals(Difficulty.EASY, q.difficulty());
            assertTrue(List.of(REQUIREMENTS, REVIEWS).contains(q.topic()));
            session.submit(1);
            session.next();
        }
        assertEquals(Set.of(1, 2, 5), seen);
        assertEquals(3, session.result().correct());
        assertEquals(1, bank.loads);
        assertEquals(0, bank.writes);
    }

    @Test
    void allowedSessionSizesCapThePoolAtFiveTenOrFifteen() {
        Bank bank = new Bank(questions(20, REVIEWS, Difficulty.MEDIUM));
        for (int count : List.of(5, 10, 15)) {
            assertEquals(count, session(List.of(REVIEWS), Difficulty.MEDIUM, count, bank).snapshot().total());
        }
        assertEquals(0, analytics.report(profile).attempts());
    }

    @Test
    void invalidCountAndTopicsAndDuplicateQuestionIdsAreRejected() {
        Bank bank = new Bank(questions(5, REVIEWS, Difficulty.EASY));
        assertThrows(IllegalArgumentException.class,
                () -> session(List.of(), Difficulty.EASY, 0, bank));
        assertThrows(IllegalArgumentException.class,
                () -> session(List.of(), Difficulty.EASY, 7, bank));
        assertThrows(IllegalArgumentException.class,
                () -> session(List.of(REVIEWS, REVIEWS), Difficulty.EASY, 5, bank));
        assertThrows(IllegalArgumentException.class,
                () -> session(List.of(UNCLASSIFIED), Difficulty.EASY, 5, bank));
        assertThrows(IllegalArgumentException.class,
                () -> session(List.of(REVIEWS, REQUIREMENTS, UI_DESIGN, DESIGN_PATTERNS),
                        Difficulty.EASY, 5, bank));
        assertThrows(IllegalArgumentException.class,
                () -> session(null, Difficulty.EASY, 5, bank));
        assertThrows(IllegalArgumentException.class,
                () -> session(List.of(), Difficulty.EASY, 5, new Bank(List.of(
                        question(1, REVIEWS, Difficulty.EASY),
                        question(1, REQUIREMENTS, Difficulty.HARD)))));
        assertEquals(0, analytics.report(profile).attempts());
    }

    @Test
    void automaticSelectionUsesHighestAvailableRecommendationAtRequestedDifficulty() {
        analytics.record(new AnswerAttempt(UUID.randomUUID(), UUID.randomUUID(), profile, 20,
                REVIEWS, Difficulty.HARD, false, false, Instant.EPOCH));
        analytics.record(new AnswerAttempt(UUID.randomUUID(), UUID.randomUUID(), profile, 21,
                REQUIREMENTS, Difficulty.EASY, true, false, Instant.EPOCH));
        Bank bank = new Bank(List.of(question(1, REVIEWS, Difficulty.HARD),
                question(2, REQUIREMENTS, Difficulty.EASY), question(3, UI_DESIGN, Difficulty.EASY)));
        assertEquals(List.of(REVIEWS, REQUIREMENTS), analytics.recommend(profile, 3));
        PracticeSession session = session(List.of(), Difficulty.EASY, 5, bank);
        assertEquals(List.of(REQUIREMENTS), session.snapshot().topics());
        assertEquals(1, session.snapshot().total());
        assertEquals(REQUIREMENTS, session.snapshot().question().topic());
    }

    @Test
    void noAvailableRecommendationFallsBackToGeneralPoolButExplicitTopicsNeverDo() {
        analytics.record(new AnswerAttempt(UUID.randomUUID(), UUID.randomUUID(), profile, 20,
                REVIEWS, Difficulty.HARD, false, true, Instant.EPOCH));
        Bank bank = new Bank(List.of(question(1, REQUIREMENTS, Difficulty.EASY),
                question(2, UI_DESIGN, Difficulty.EASY),
                new Question(3, "Legacy question", List.of("A", "B", "C", "D"), 1, Difficulty.EASY)));
        PracticeSession general = session(List.of(), Difficulty.EASY, 5, bank);
        assertTrue(general.snapshot().topics().isEmpty());
        assertEquals(3, general.snapshot().total());
        PracticeSession explicit = session(List.of(REVIEWS), Difficulty.EASY, 5, bank);
        assertTrue(explicit.snapshot().finished());
        assertEquals(0, explicit.result().total());
    }

    @Test
    void bankIsFrozenEvenIfRepositoryAndTopicSelectionAreEdited() {
        Bank bank = new Bank(questions(2, REVIEWS, Difficulty.EASY));
        List<TopicId> selected = new ArrayList<>(List.of(REVIEWS));
        PracticeSession session = session(selected, Difficulty.EASY, 5, bank);
        selected.clear();
        bank.values.clear();
        bank.values.add(question(9, REQUIREMENTS, Difficulty.EASY));
        Set<Integer> actualIds = new HashSet<>();
        while (!session.snapshot().finished()) {
            actualIds.add(session.snapshot().question().id());
            session.submit(1);
            session.next();
        }
        assertEquals(Set.of(1, 2), actualIds);
        assertEquals(List.of(REVIEWS), session.snapshot().topics());
        assertEquals(1, bank.loads);
        assertEquals(0, bank.writes);
    }

    @Test
    void sameSeedAndBankGiveSameOrderButSessionsHaveDifferentIds() {
        List<Question> list = new ArrayList<>(questions(8, REVIEWS, Difficulty.EASY));
        PracticeSession first = session(List.of(REVIEWS), Difficulty.EASY, 5, new Bank(list));
        Collections.reverse(list);
        PracticeSession other = session(List.of(REVIEWS), Difficulty.EASY, 5, new Bank(list));
        assertNotEquals(first.snapshot().sessionId(), other.snapshot().sessionId());
        while (!first.snapshot().finished()) {
            assertEquals(first.snapshot().question(), other.snapshot().question());
            assertNotEquals(first.submit(1).lastAnswerEventId(), other.submit(1).lastAnswerEventId());
            first.next();
            other.next();
        }
    }

    @Test
    void wrongIndexAndDuplicateSubmissionCannotRecordOrChangeAnswer() {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 5,
                new Bank(questions(2, REVIEWS, Difficulty.EASY)));
        var before = session.snapshot();
        assertThrows(IllegalStateException.class, session::next);
        assertThrows(IllegalStateException.class, session::result);
        assertThrows(IllegalArgumentException.class, () -> session.submit(-1));
        assertThrows(IllegalArgumentException.class, () -> session.submit(4));
        assertEquals(before, session.snapshot());
        assertEquals(0, analytics.report(profile).attempts());
        var answered = session.submit(0);
        assertFalse(answered.lastAnswer().correct());
        assertEquals(1, answered.lastAnswer().correctIndex());
        assertEquals(0, answered.lastAnswer().movementDelta());
        assertThrows(IllegalStateException.class, () -> session.submit(1));
        assertThrows(IllegalStateException.class, () -> session.submit(0));
        assertEquals(answered, session.snapshot());
        assertEquals(1, analytics.report(profile).attempts());
        assertEquals(0, analytics.report(profile).correct());
        var next = session.next();
        assertEquals(2, next.questionNumber());
        assertNull(next.lastAnswer());
        assertNull(session.lastAnswerEventId());
    }

    @Test
    void tutorReceivesOnlyConfirmedFrozenQuestionAndNoAnswerLeaksBeforeSubmission() {
        Question known = new FileQuestionRepository().loadAll().stream()
                .filter(q -> q.getTopic() != UNCLASSIFIED).findFirst().orElseThrow();
        PracticeSession session = session(List.of(known.getTopic()), known.getDifficulty(), 5,
                new Bank(List.of(known)));
        UUID event = eventId(session.snapshot().sessionId(), known.getId());
        TutorService tutor = new TutorService(new OfflineTutorProvider(CourseCorpus.loadBundled()));
        TutorRequest request = new TutorRequest(UUID.randomUUID(), event, "Why?");
        assertNull(session.lastAnswerEventId());
        assertTrue(session.answeredQuestion(event).isEmpty());
        assertThrows(IllegalStateException.class,
                () -> tutor.ask(profile, session.answeredQuestion(event).orElse(null), request));
        assertEquals(known.getOptions(), session.snapshot().question().options());
        var answered = session.submit(known.getCorrectOptionIndex());
        assertEquals(event, answered.lastAnswerEventId());
        assertEquals(event, session.lastAnswerEventId());
        assertSame(known, session.answeredQuestion(event).orElseThrow());
        assertTrue(session.answeredQuestion(UUID.randomUUID()).isEmpty());
        assertNotNull(tutor.ask(profile, session.answeredQuestion(event).orElseThrow(), request));
        session.next();
        assertTrue(session.snapshot().finished());
        assertNull(session.lastAnswerEventId());
        // Previously answered events remain available for this authenticated session only.
        assertTrue(session.answeredQuestion(event).isPresent());
    }

    @Test
    void resultAndLearningStatisticsMatchConfirmedAnswersAndCompletionAward() throws Exception {
        Bank bank = new Bank(List.of(question(1, REVIEWS, Difficulty.EASY),
                question(2, REVIEWS, Difficulty.EASY), question(3, REQUIREMENTS, Difficulty.EASY)));
        PracticeSession session = session(List.of(REVIEWS, REQUIREMENTS), Difficulty.EASY, 5, bank);
        UUID sessionId = session.snapshot().sessionId();
        while (!session.snapshot().finished()) {
            boolean right = session.snapshot().question().topic() == REVIEWS;
            session.submit(right ? 1 : 0);
            assertFalse(awards().contains("completed_practice"));
            session.next();
        }
        var result = session.result();
        assertEquals(sessionId, result.sessionId());
        assertEquals(3, result.total());
        assertEquals(2, result.correct());
        assertEquals(Set.of(new TopicStats(REVIEWS, 2, 2), new TopicStats(REQUIREMENTS, 1, 0)),
                Set.copyOf(result.topics()));
        assertEquals(result.topics(), analytics.stats(profile));
        assertEquals(Set.of("first_correct_answer", "completed_practice"), awards());
        assertNull(session.snapshot().question());
        assertNull(session.snapshot().lastAnswer());
        assertEquals(3, session.snapshot().questionNumber());
        assertThrows(IllegalStateException.class, session::next);
        assertThrows(IllegalStateException.class, () -> session.submit(1));

        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var query = connection.prepareStatement("SELECT COUNT(*) FROM attempts WHERE game_id = ? AND profile_id = ? AND practice = 1")) {
            query.setString(1, sessionId.toString());
            query.setString(2, profile.toString());
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(3, rows.getInt(1));
            }
        }
        assertFalse(Files.exists(directory.resolve("Game.csv")));
        // A different profile must not receive these attempts or medals.
        UUID other = UUID.randomUUID();
        assertTrue(analytics.stats(other).isEmpty());
        assertTrue(achievements.list(other).isEmpty());
    }

    @Test
    void fiveCorrectAndTopicMasteryAreAwardedThroughExistingAchievementService() {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 10,
                new Bank(questions(10, REVIEWS, Difficulty.EASY)));
        for (int i = 0; i < 10; i++) {
            session.submit(i < 8 ? 1 : 0);
            session.next();
        }
        assertEquals(8, session.result().correct());
        assertTrue(awards().containsAll(Set.of("first_correct_answer", "five_correct_answers",
                "topic_mastery:REVIEWS", "completed_practice")));
        assertFalse(awards().contains("first_win"));
        assertFalse(awards().contains("first_capture"));
    }

    @Test
    void failedAnalyticsWriteCanBeRetriedWithoutChangingTheAnswer() throws Exception {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 5,
                new Bank(questions(1, REVIEWS, Difficulty.EASY)));
        var before = session.snapshot();
        execute("CREATE TRIGGER fail_attempt BEFORE INSERT ON attempts BEGIN SELECT RAISE(ABORT, 'test failure'); END");
        assertThrows(StorageException.class, () -> session.submit(1));
        assertEquals(before, session.snapshot());
        assertEquals(0, analytics.report(profile).attempts());
        assertThrows(IllegalStateException.class, () -> session.submit(0));
        assertThrows(IllegalStateException.class, session::next);
        execute("DROP TRIGGER fail_attempt");
        assertTrue(session.submit(1).lastAnswer().correct());
        assertEquals(1, analytics.report(profile).attempts());
        session.next();
        assertTrue(session.snapshot().finished());
    }

    @Test
    void failedAchievementWriteReusesTheAlreadyPersistedAttemptAndItsEventId() throws Exception {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 5,
                new Bank(questions(1, REVIEWS, Difficulty.EASY)));
        var before = session.snapshot();
        UUID event = eventId(before.sessionId(), before.question().id());
        execute("CREATE TRIGGER fail_event BEFORE INSERT ON achievement_events BEGIN SELECT RAISE(ABORT, 'test failure'); END");
        assertThrows(StorageException.class, () -> session.submit(1));
        assertEquals(before, session.snapshot());
        assertTrue(session.answeredQuestion(event).isEmpty());
        assertEquals(1, analytics.report(profile).attempts());
        assertThrows(IllegalStateException.class, () -> session.submit(0));
        String timestamp = attemptTimestamp(event);
        execute("DROP TRIGGER fail_event");
        assertEquals(event, session.submit(1).lastAnswerEventId());
        assertEquals(timestamp, attemptTimestamp(event));
        assertEquals(1, analytics.report(profile).attempts());
        assertEquals(1, analytics.report(profile).correct());
        assertEquals(Set.of("first_correct_answer"), awards());
        session.next();
        assertTrue(awards().contains("completed_practice"));
    }

    @Test
    void failedCompletionCanRetryNextWithoutAnotherAttemptOrDuplicateAward() throws Exception {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 5,
                new Bank(questions(1, REVIEWS, Difficulty.EASY)));
        var feedback = session.submit(1);
        execute("CREATE TRIGGER fail_finish BEFORE INSERT ON achievement_awards "
                + "WHEN NEW.achievement_id = 'completed_practice' BEGIN SELECT RAISE(ABORT, 'test failure'); END");
        assertThrows(StorageException.class, session::next);
        assertEquals(feedback, session.snapshot());
        assertThrows(IllegalStateException.class, session::result);
        execute("DROP TRIGGER fail_finish");
        assertTrue(session.next().finished());
        assertEquals(1, session.result().total());
        assertEquals(1, analytics.report(profile).attempts());
        assertEquals(Set.of("first_correct_answer", "completed_practice"), awards());
    }

    @Test
    void concurrentSubmissionsAcceptOnlyOneAnswer() throws Exception {
        PracticeSession session = session(List.of(REVIEWS), Difficulty.EASY, 5,
                new Bank(questions(1, REVIEWS, Difficulty.EASY)));
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> submitAfter(start, session, 0));
            var second = executor.submit(() -> submitAfter(start, session, 1));
            start.countDown();
            assertTrue(first.get(10, TimeUnit.SECONDS) ^ second.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, analytics.report(profile).attempts());
        assertNotNull(session.snapshot().lastAnswer());
    }

    private static boolean submitAfter(CountDownLatch start, PracticeSession session, int answer)
            throws InterruptedException {
        start.await();
        try {
            session.submit(answer);
            return true;
        } catch (IllegalStateException rejected) {
            return false;
        }
    }

    private void execute(String sql) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private String attemptTimestamp(UUID eventId) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var query = connection.prepareStatement("SELECT answered_at FROM attempts WHERE attempt_id = ?")) {
            query.setString(1, eventId.toString());
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                String time = rows.getString(1);
                assertFalse(rows.next());
                return time;
            }
        }
    }
}
