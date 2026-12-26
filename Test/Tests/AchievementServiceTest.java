package Tests;

import Model.AchievementService;
import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.EventKind;
import Model.BonusContracts.GameEvent;
import Model.Difficulty;
import Model.ExtraContracts.Achievement;
import Model.ExtraContracts.PracticeResult;
import Model.LearningAnalyticsService;
import Model.LearningContracts.AnswerAttempt;
import Model.LearningContracts.TopicStats;
import Model.PlayerColor;
import Model.TopicId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class AchievementServiceTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String FIRST_CORRECT = "first_correct_answer";
    private static final String FIVE_CORRECT = "five_correct_answers";
    private static final String FIRST_WIN = "first_win";
    private static final String FIRST_CAPTURE = "first_capture";
    private static final String COMPLETED_PRACTICE = "completed_practice";
    private static final String CHAMPION = "tournament_champion";
    private static final String REVIEWS_MASTERY = "topic_mastery:REVIEWS";
    private static final String REQUIREMENTS_MASTERY = "topic_mastery:REQUIREMENTS";

    @TempDir Path directory;
    private Path db;
    private LearningAnalyticsService learning;
    private AchievementService achievements;
    private UUID profileId;

    @BeforeEach void setUp() {
        db = directory.resolve("learning.db");
        learning = new LearningAnalyticsService(db);
        achievements = new AchievementService(db, CLOCK);
        profileId = UUID.randomUUID();
    }

    private AnswerAttempt attempt(UUID profile, UUID session, TopicId topic, boolean correct,
                                  boolean practice) {
        return new AnswerAttempt(UUID.randomUUID(), session, profile, 1, topic,
                Difficulty.MEDIUM, correct, practice, NOW);
    }

    private GameEvent answer(AnswerAttempt attempt) {
        return new GameEvent(attempt.attemptId(), EventKind.ANSWERED, PlayerColor.RED, null,
                attempt.questionId(), "Answer confirmed.",
                new AnswerDto(attempt.questionId(), attempt.correct() ? 0 : 1, 0, attempt.correct(), 0));
    }

    private void practice(AnswerAttempt attempt) {
        learning.record(attempt);
        achievements.onPracticeAttempt(attempt);
    }

    private void gameAnswer(AnswerAttempt attempt) {
        learning.record(attempt);
        achievements.onGameEvent(attempt.profileId(), attempt.gameId(), answer(attempt));
    }

    private Set<String> ids(UUID profile) {
        return achievements.list(profile).stream().map(Achievement::id).collect(Collectors.toSet());
    }

    @Test void pendingAwardsSurviveRestartAndSettleSeparatelyForEachPlayer() {
        UUID game = UUID.randomUUID();
        UUID opponent = UUID.randomUUID();
        gameAnswer(attempt(profileId, game, TopicId.REVIEWS, true, false));
        gameAnswer(attempt(opponent, game, TopicId.REVIEWS, false, false));

        achievements = new AchievementService(db, CLOCK);
        assertTrue(ids(profileId).isEmpty());
        achievements.onGameFinished(opponent, game, 1);
        assertEquals(Set.of(FIRST_WIN), ids(opponent));
        assertTrue(ids(profileId).isEmpty());

        achievements = new AchievementService(db, CLOCK);
        achievements.onGameFinished(profileId, game, 2);
        achievements.onGameFinished(opponent, game, 1);
        achievements.onGameFinished(profileId, game, 2);
        assertEquals(Set.of(FIRST_CORRECT), ids(profileId));
        assertEquals(Set.of(FIRST_WIN), ids(opponent));
        assertEquals(1, achievements.list(profileId).size());
        assertEquals(1, achievements.list(opponent).size());
    }

    @Test void gameAwardsArePendingUntilConfirmedFinish() {
        UUID game = UUID.randomUUID();
        AnswerAttempt correct = attempt(profileId, game, TopicId.REVIEWS, true, false);
        gameAnswer(correct);
        var capture = new GameEvent(UUID.randomUUID(), EventKind.CAPTURE, PlayerColor.RED,
                4, null, "Token captured.", null);
        achievements.onGameEvent(profileId, game, capture);
        assertTrue(ids(profileId).isEmpty());

        achievements.onGameFinished(profileId, game, 1);
        assertEquals(Set.of(FIRST_CORRECT, FIRST_CAPTURE, FIRST_WIN), ids(profileId));
        assertTrue(achievements.list(profileId).stream().allMatch(a -> a.earnedAt().equals(NOW)));
    }

    @Test void firstWinOnlyForFirstPlaceAndProfilesRemainSeparate() {
        UUID game = UUID.randomUUID();
        UUID opponent = UUID.randomUUID();
        achievements.onGameFinished(opponent, game, 2);
        achievements.onGameFinished(profileId, game, 1);
        assertEquals(Set.of(FIRST_WIN), ids(profileId));
        assertTrue(ids(opponent).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> achievements.onGameFinished(opponent, game, 1));
    }

    @Test void retriesAndReplayDeliveryNeverGrantTheSameAchievementTwice() {
        UUID game = UUID.randomUUID();
        AnswerAttempt correct = attempt(profileId, game, TopicId.REVIEWS, true, false);
        gameAnswer(correct);
        gameAnswer(correct);
        achievements.onGameFinished(profileId, game, 1);
        List<Achievement> original = achievements.list(profileId);

        // Restart with a later clock; already-earned timestamps do not change.
        achievements = new AchievementService(db, Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC));
        achievements.onGameEvent(profileId, game, answer(correct));
        achievements.onGameFinished(profileId, game, 1);
        assertEquals(original, achievements.list(profileId));
        assertEquals(Set.of(FIRST_WIN, FIRST_CORRECT), ids(profileId));
        assertThrows(UnsupportedOperationException.class, () -> achievements.list(profileId).clear());
    }

    @Test void fiveCorrectAnswersCountDistinctEventsAcrossGameAndPractice() {
        UUID session = UUID.randomUUID();
        AnswerAttempt first = attempt(profileId, session, TopicId.REVIEWS, true, true);
        practice(first);
        for (int i = 0; i < 6; i++) practice(first);
        practice(attempt(profileId, session, TopicId.REVIEWS, false, true));
        practice(attempt(profileId, session, TopicId.REVIEWS, true, true));
        practice(attempt(profileId, session, TopicId.REVIEWS, true, true));
        practice(attempt(profileId, session, TopicId.REVIEWS, true, true));
        assertEquals(Set.of(FIRST_CORRECT), ids(profileId));

        UUID game = UUID.randomUUID();
        gameAnswer(attempt(profileId, game, TopicId.REVIEWS, true, false));
        assertFalse(ids(profileId).contains(FIVE_CORRECT));
        achievements.onGameFinished(profileId, game, 2);
        assertEquals(Set.of(FIRST_CORRECT, FIVE_CORRECT), ids(profileId));
    }

    @Test void masteryRequiresAtLeastTenAttemptsAndEightyPercent() {
        UUID session = UUID.randomUUID();
        for (int i = 0; i < 9; i++) {
            practice(attempt(profileId, session, TopicId.REVIEWS, i < 7, true));
        }
        assertFalse(ids(profileId).contains(REVIEWS_MASTERY));

        // Exactly 8/10 qualifies, including previously incorrect attempts.
        AnswerAttempt tenth = attempt(profileId, session, TopicId.REVIEWS, true, true);
        practice(tenth);
        practice(tenth);
        assertTrue(ids(profileId).contains(REVIEWS_MASTERY));
        assertEquals(10, learning.report(profileId).attempts());
        assertEquals(8, learning.report(profileId).correct());

        for (int i = 0; i < 10; i++) {
            practice(attempt(profileId, session, TopicId.REQUIREMENTS, i < 7, true));
        }
        assertFalse(ids(profileId).contains(REQUIREMENTS_MASTERY));
        assertTrue(ids(profileId).contains(REVIEWS_MASTERY));
    }

    @Test void masteryUsesActualLearningDataAcrossCompletedGamesAndPractice() {
        UUID game = UUID.randomUUID();
        for (int i = 0; i < 6; i++) {
            gameAnswer(attempt(profileId, game, TopicId.REVIEWS, true, false));
        }
        UUID session = UUID.randomUUID();
        for (int i = 0; i < 4; i++) {
            practice(attempt(profileId, session, TopicId.REVIEWS, i < 2, true));
        }
        assertFalse(ids(profileId).contains(REVIEWS_MASTERY));
        achievements.onGameFinished(profileId, game, 2);
        assertTrue(ids(profileId).contains(REVIEWS_MASTERY));
        assertEquals(10, learning.report(profileId).attempts());
        assertEquals(8, learning.report(profileId).correct());
    }

    @Test void abandonedGamesNeverAwardOrContributeToMastery() {
        UUID game = UUID.randomUUID();
        for (int i = 0; i < 9; i++) {
            gameAnswer(attempt(profileId, game, TopicId.REVIEWS, true, false));
        }
        achievements.onGameEvent(profileId, game, new GameEvent(UUID.randomUUID(),
                EventKind.CAPTURE, PlayerColor.RED, 4, null, "Captured.", null));
        var abandonment = new GameEvent(UUID.randomUUID(), EventKind.ABANDONED, null,
                null, null, "Game abandoned.", null);
        achievements.onGameEvent(null, game, abandonment);
        achievements = new AchievementService(db, CLOCK);
        achievements.onGameEvent(null, game, abandonment);
        achievements.onGameFinished(profileId, game, 1);
        assertTrue(ids(profileId).isEmpty());

        practice(attempt(profileId, UUID.randomUUID(), TopicId.REVIEWS, true, true));
        assertEquals(Set.of(FIRST_CORRECT), ids(profileId));
        assertEquals(10, learning.report(profileId).attempts()); // Not deleting learning history.
        assertFalse(ids(profileId).contains(REVIEWS_MASTERY));
    }

    @Test void emptyPracticeDoesNotQualifyAndCompletionIsIdempotent() {
        achievements.onPracticeFinished(profileId, new PracticeResult(UUID.randomUUID(), 0, 0, List.of()));
        assertTrue(ids(profileId).isEmpty());

        UUID session = UUID.randomUUID();
        practice(attempt(profileId, session, TopicId.REVIEWS, false, true));
        var result = new PracticeResult(session, 1, 0, List.of(new TopicStats(TopicId.REVIEWS, 1, 0)));
        achievements.onPracticeFinished(profileId, result);
        achievements.onPracticeFinished(profileId, result);
        assertEquals(Set.of(COMPLETED_PRACTICE), ids(profileId));
    }

    @Test void completionCannotAwardForUnknownOrIncompletePractice() {
        UUID session = UUID.randomUUID();
        var result = new PracticeResult(session, 2, 1, List.of(new TopicStats(TopicId.REVIEWS, 2, 1)));
        assertThrows(IllegalArgumentException.class, () -> achievements.onPracticeFinished(profileId, result));
        practice(attempt(profileId, session, TopicId.REVIEWS, true, true));
        assertThrows(IllegalArgumentException.class, () -> achievements.onPracticeFinished(profileId, result));
        assertFalse(ids(profileId).contains(COMPLETED_PRACTICE));
        practice(attempt(profileId, session, TopicId.REVIEWS, false, true));
        achievements.onPracticeFinished(profileId, result);
        assertTrue(ids(profileId).contains(COMPLETED_PRACTICE));
    }

    @Test void topicMasteryIsSeparatePerClassifiedTopic() {
        UUID session = UUID.randomUUID();
        for (int i = 0; i < 10; i++) {
            practice(attempt(profileId, session, TopicId.REVIEWS, true, true));
            practice(attempt(profileId, session, TopicId.REQUIREMENTS, true, true));
            practice(attempt(profileId, session, TopicId.UNCLASSIFIED, true, true));
        }
        assertTrue(ids(profileId).contains(REVIEWS_MASTERY));
        assertTrue(ids(profileId).contains(REQUIREMENTS_MASTERY));
        assertFalse(ids(profileId).contains("topic_mastery:UNCLASSIFIED"));
    }

    @Test void tournamentChampionOnlyOnceAcrossTournamentsAndRestart() {
        UUID tournament = UUID.randomUUID();
        achievements.onTournamentFinished(profileId, tournament);
        achievements.onTournamentFinished(profileId, tournament);
        achievements.onTournamentFinished(profileId, UUID.randomUUID());
        achievements = new AchievementService(db, CLOCK);
        assertEquals(Set.of(CHAMPION), ids(profileId));
        assertTrue(ids(UUID.randomUUID()).isEmpty());
    }

    @Test void questionShownAndOtherNonAchievementEventsDoNotAward() {
        UUID game = UUID.randomUUID();
        var shown = new GameEvent(UUID.randomUUID(), EventKind.QUESTION_SHOWN, PlayerColor.RED,
                null, 1, "Question shown.", null);
        achievements.onGameEvent(profileId, game, shown);
        achievements.onGameFinished(profileId, game, 2);
        assertTrue(ids(profileId).isEmpty());
    }

    @Test void rejectsInvalidPlacementAndNonPracticeInput() {
        var gameAttempt = attempt(profileId, UUID.randomUUID(), TopicId.REVIEWS, true, false);
        assertThrows(IllegalArgumentException.class, () -> achievements.onPracticeAttempt(gameAttempt));
        assertThrows(IllegalArgumentException.class, () -> achievements.onGameFinished(profileId, gameAttempt.gameId(), 0));
        assertThrows(IllegalArgumentException.class, () -> achievements.onGameFinished(profileId, gameAttempt.gameId(), 5));
        assertTrue(ids(profileId).isEmpty());
    }

    @Test void concurrentDuplicateEventsFromTwoInstancesRemainIdempotent() throws Exception {
        var second = new AchievementService(db, CLOCK);
        UUID session = UUID.randomUUID();
        AnswerAttempt event = attempt(profileId, session, TopicId.REVIEWS, true, true);
        learning.record(event);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await();
                for (int i = 0; i < 5; i++) achievements.onPracticeAttempt(event);
                return null;
            });
            var b = pool.submit(() -> {
                start.await();
                for (int i = 0; i < 5; i++) second.onPracticeAttempt(event);
                return null;
            });
            start.countDown();
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        }
        assertEquals(Set.of(FIRST_CORRECT), ids(profileId));
        assertEquals(1, learning.report(profileId).attempts());
    }
}
