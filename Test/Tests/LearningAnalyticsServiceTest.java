package Tests;

import Model.StorageException;

import static Model.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.Difficulty;
import Model.LearningAnalyticsService;
import Model.TopicId;
import Model.LearningContracts.AnswerAttempt;
import Model.LearningContracts.TopicStats;

class LearningAnalyticsServiceTest {
    @TempDir Path directory;
    private final UUID profile = UUID.randomUUID();
    private final UUID game = UUID.randomUUID();
    private Path db;
    private LearningAnalyticsService learning;

    @BeforeEach
    void setUp() {
        db = directory.resolve("data/learning.db");
        learning = new LearningAnalyticsService(db);
    }

    private AnswerAttempt answer(UUID learner, TopicId topic, boolean correct, boolean practice) {
        return new AnswerAttempt(UUID.randomUUID(), game, learner, 1, topic,
                Difficulty.HARD, correct, practice, Instant.EPOCH);
    }

    @Test
    void failedInsertCanBeRetriedExactlyOnceAcrossRestarts() throws Exception {
        var attempt = answer(profile, REVIEWS, false, false);
        // Force a real SQLite failure after the service has opened its connection.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_attempt BEFORE INSERT ON attempts "
                    + "BEGIN SELECT RAISE(ABORT, 'simulated write failure'); END");
            assertThrows(StorageException.class, () -> learning.record(attempt));
            assertTrue(learning.aggregate().isEmpty());
            statement.execute("DROP TRIGGER reject_attempt");
        }
        new LearningAnalyticsService(db).record(attempt);
        var reopened = new LearningAnalyticsService(db);
        reopened.record(attempt);
        assertEquals(List.of(new TopicStats(REVIEWS, 1, 0)), reopened.stats(profile));
        assertEquals(new TopicStats(REVIEWS, 1, 0), reopened.aggregate().get(REVIEWS));
        assertEquals(List.of(REVIEWS), reopened.report(profile).recommendedTopics());
    }

    @Test
    void emptyProfileHasNoInventedHistoryOrRecommendations() {
        var report = learning.report(profile);
        assertEquals(0, report.attempts());
        assertEquals(0, report.correct());
        assertTrue(report.topics().isEmpty());
        assertTrue(report.recommendedTopics().isEmpty());
        assertThrows(NullPointerException.class, () -> learning.stats(null));
    }

    @Test
    void repeatedSubmissionAfterRestartIsCountedOnceAndKeepsPracticeFlag() throws Exception {
        var attempt = answer(profile, REQUIREMENTS, true, true);
        learning.record(attempt);
        var reopened = new LearningAnalyticsService(db);
        reopened.record(attempt);
        assertEquals(List.of(new TopicStats(REQUIREMENTS, 1, 1)), reopened.stats(profile));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT practice, game_id, answered_at FROM attempts")) {
            assertTrue(rows.next());
            assertTrue(rows.getBoolean("practice"));
            assertEquals(game.toString(), rows.getString("game_id"));
            assertEquals(Instant.EPOCH.toString(), rows.getString("answered_at"));
            assertFalse(rows.next());
        }
    }

    @Test
    void identicalAttemptRetriesSucceedButEveryConflictingFieldIsRejected() {
        var original = answer(profile, REVIEWS, true, false);
        learning.record(original);
        learning.record(original);
        var reopened = new LearningAnalyticsService(db);
        reopened.record(original);
        UUID otherProfile = UUID.randomUUID();
        var id = original.attemptId();
        var conflicts = List.of(
                new AnswerAttempt(id, UUID.randomUUID(), profile, 1, REVIEWS, Difficulty.HARD, true, false, Instant.EPOCH),
                new AnswerAttempt(id, game, otherProfile, 1, REVIEWS, Difficulty.HARD, true, false, Instant.EPOCH),
                new AnswerAttempt(id, game, profile, 2, REVIEWS, Difficulty.HARD, true, false, Instant.EPOCH),
                new AnswerAttempt(id, game, profile, 1, REQUIREMENTS, Difficulty.HARD, true, false, Instant.EPOCH),
                new AnswerAttempt(id, game, profile, 1, REVIEWS, Difficulty.EASY, true, false, Instant.EPOCH),
                new AnswerAttempt(id, game, profile, 1, REVIEWS, Difficulty.HARD, false, false, Instant.EPOCH),
                new AnswerAttempt(id, game, profile, 1, REVIEWS, Difficulty.HARD, true, true, Instant.EPOCH),
                new AnswerAttempt(id, game, profile, 1, REVIEWS, Difficulty.HARD, true, false, Instant.EPOCH.plusNanos(1)));
        for (var conflict : conflicts) {
            assertThrows(StorageException.class, () -> reopened.record(conflict),
                    "Conflicting immutable field must be rejected: " + conflict);
        }
        assertEquals(List.of(new TopicStats(REVIEWS, 1, 1)), reopened.stats(profile));
        assertTrue(reopened.stats(otherProfile).isEmpty());
        assertEquals(new TopicStats(REVIEWS, 1, 1), reopened.aggregate().get(REVIEWS));
        assertDoesNotThrow(() -> reopened.record(original));
    }

    @Test
    void separatesProfilesButAggregatesAnonymousCountsAcrossPlayers() {
        UUID other = UUID.randomUUID();
        learning.record(answer(profile, REVIEWS, true, false));
        learning.record(answer(other, REVIEWS, false, true));
        assertEquals(1, learning.report(profile).correct());
        assertEquals(0, learning.report(other).correct());
        assertEquals(1, learning.report(profile).attempts());
        assertEquals(new TopicStats(REVIEWS, 2, 1), learning.aggregate().get(REVIEWS));
        assertThrows(UnsupportedOperationException.class, () -> learning.aggregate().clear());
    }

    @Test
    void recommendsOnlyObservedTopicsBelowTargetOrWithLittlePractice() {
        for (int i = 0; i < 10; i++) {
            learning.record(answer(profile, REVIEWS, i < 7, false));
            learning.record(answer(profile, REQUIREMENTS, i < 6, false));
        }
        for (int i = 0; i < 3; i++) {
            learning.record(answer(profile, UI_DESIGN, true, false));
        }
        learning.record(answer(profile, DESIGN_PATTERNS, true, true));
        learning.record(answer(profile, UNCLASSIFIED, false, false));
        var report = learning.report(profile);
        assertEquals(25, report.attempts());
        assertEquals(17, report.correct());
        assertEquals(List.of(REQUIREMENTS, DESIGN_PATTERNS), report.recommendedTopics());
        assertEquals(report.recommendedTopics(), learning.recommend(profile, 3));
    }

    @Test
    void recommendationsRespectTheLimitAndBreakTiesDeterministically() {
        for (TopicId topic : List.of(UI_DESIGN, REVIEWS, REQUIREMENTS, DESIGN_PATTERNS)) {
            learning.record(answer(profile, topic, false, false));
        }
        assertEquals(List.of(REQUIREMENTS, REVIEWS, DESIGN_PATTERNS), learning.recommend(profile, 10));
        assertEquals(List.of(REQUIREMENTS), learning.recommend(profile, 1));
        assertTrue(learning.recommend(profile, 0).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> learning.recommend(profile, -1));
    }

    @Test
    void simultaneousConflictingAttemptsCommitOnlyOnePayload() throws Exception {
        var secondService = new LearningAnalyticsService(db);
        var first = answer(profile, REVIEWS, true, false);
        var second = new AnswerAttempt(first.attemptId(), first.gameId(), first.profileId(),
                first.questionId(), first.topic(), first.difficulty(), false, first.practice(),
                first.answeredAt());
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> recordConcurrently(start, learning, first));
            var b = pool.submit(() -> recordConcurrently(start, secondService, second));
            start.countDown();
            boolean firstWon = a.get(30, TimeUnit.SECONDS);
            boolean secondWon = b.get(30, TimeUnit.SECONDS);
            assertNotEquals(firstWon, secondWon);
            var winner = firstWon ? first : second;
            var loser = firstWon ? second : first;
            var reopened = new LearningAnalyticsService(db);
            assertDoesNotThrow(() -> reopened.record(winner));
            assertThrows(StorageException.class, () -> reopened.record(loser));
            assertEquals(List.of(new TopicStats(REVIEWS, 1, winner.correct() ? 1 : 0)),
                    reopened.stats(profile));
        }
    }

    private boolean recordConcurrently(CountDownLatch start, LearningAnalyticsService service,
                                        AnswerAttempt attempt) throws InterruptedException {
        start.await();
        try {
            service.record(attempt);
            return true;
        } catch (StorageException failure) {
            assertEquals("Conflicting learning attempt ID.", failure.getMessage());
            return false;
        }
    }

    @Test
    void concurrentRetriesAndDistinctAnswersAcrossConnectionsAreSafe() throws Exception {
        var second = new LearningAnalyticsService(db);
        var repeated = answer(profile, REVIEWS, true, false);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var writes = IntStream.range(0, 20).mapToObj(i -> pool.submit(() -> {
                var service = i % 2 == 0 ? learning : second;
                service.record(repeated);
                service.record(answer(profile, REVIEWS, false, false));
            })).toList();
            for (var write : writes) {
                write.get();
            }
        }
        assertEquals(List.of(new TopicStats(REVIEWS, 21, 1)), learning.stats(profile));
    }
}
