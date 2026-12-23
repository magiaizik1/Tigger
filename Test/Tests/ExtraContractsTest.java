package Tests;

import Model.ExtraContracts.*;
import Model.TopicId;
import Model.BonusContracts.*;
import Model.LearningContracts.TopicStats;
import Model.Difficulty;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ExtraContractsTest {
    @Test void profileRetainsTopicPriorityAndCopiesList() {
        var ranked = new ArrayList<>(List.of(TopicId.REVIEWS, TopicId.REQUIREMENTS));
        var profile = new Profile(UUID.randomUUID(), "  Adi  ", "default", "default", ranked);
        ranked.clear();
        assertEquals("Adi", profile.name());
        assertEquals(List.of(TopicId.REVIEWS, TopicId.REQUIREMENTS), profile.preferredTopics());
        assertThrows(UnsupportedOperationException.class, () -> profile.preferredTopics().clear());
    }

    @Test void rejectsDuplicateExcessAndUnclassifiedPreferences() {
        UUID id = UUID.randomUUID();
        for (var ranked : List.of(List.of(TopicId.REVIEWS, TopicId.REVIEWS),
                List.of(TopicId.UNCLASSIFIED),
                List.of(TopicId.REVIEWS, TopicId.REQUIREMENTS, TopicId.UI_DESIGN, TopicId.DESIGN_PATTERNS))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Profile(id, "Adi", "default", "default", ranked));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new Profile(id, "\u200B\u00A0", "default", "default", List.of()));
    }

    @Test void practiceHasNoAnswerBeforeSubmissionOrAfterCompletion() {
        UUID id = UUID.randomUUID();
        var question = new QuestionDto(1, TopicId.REVIEWS, Difficulty.EASY,
                "Which item?", List.of("A", "B", "C", "D"));
        var answer = new AnswerDto(1, 0, 0, true, 1);
        UUID event = UUID.randomUUID();
        assertNull(new PracticeSnapshot(id, 1, 1, question, null, null, false, 0, List.of()).lastAnswer());
        assertEquals(event, new PracticeSnapshot(id, 1, 1, question, answer, event, false, 1, List.of()).lastAnswerEventId());
        assertNull(new PracticeSnapshot(id, 1, 1, null, null, null, true, 1, List.of()).question());
        assertThrows(IllegalArgumentException.class,
                () -> new PracticeSnapshot(id, 1, 1, question, answer, null, false, 1, List.of()));
    }

    @Test void validatesPracticeCountsAndDefensivelyCopiesStatistics() {
        var stats = new ArrayList<>(List.of(new TopicStats(TopicId.REVIEWS, 1, 1)));
        var result = new PracticeResult(UUID.randomUUID(), 1, 1, stats);
        stats.clear();
        assertEquals(1, result.topics().size());
        assertThrows(IllegalArgumentException.class,
                () -> new PracticeResult(result.sessionId(), 2, 1, result.topics()));
    }

    @Test void tournamentRankingMustMatchParticipants() {
        var one = UUID.randomUUID();
        var two = UUID.randomUUID();
        var players = new ArrayList<>(List.of(one, two));
        var match = new TournamentMatch(UUID.randomUUID(), players, null, null, List.of(), false);
        players.clear();
        assertEquals(List.of(one, two), match.profileIds());
        assertThrows(IllegalArgumentException.class,
                () -> new TournamentMatch(match.matchId(), match.profileIds(), UUID.randomUUID(),
                        null, List.of(one, UUID.randomUUID()), true));
        var achievement = new Achievement("win", "First Win", "Win a game.", Instant.EPOCH);
        assertEquals(Instant.EPOCH, achievement.earnedAt());
    }
}
