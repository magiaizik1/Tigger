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
    @Test
    void practiceCannotReportMoreCorrectAnswersThanQuestionsAnswered() {
        UUID session = UUID.randomUUID();

        var question = new QuestionDto(3, TopicId.REVIEWS, Difficulty.EASY,
                "Which item?", List.of("A", "B", "C", "D"));

        assertThrows(IllegalArgumentException.class, () ->
                new PracticeSnapshot(session, 1, 5, question,
                        null, null, false, 5, List.of()));

        assertThrows(IllegalArgumentException.class, () ->
                new PracticeSnapshot(session, 3, 5, question,
                        null, null, false, 3, List.of()));

        assertEquals(2,
                new PracticeSnapshot(session, 3, 5, question,
                        null, null, false, 2, List.of()).correct());

        assertEquals(5,
                new PracticeSnapshot(session, 5, 5, null,
                        null, null, true, 5, List.of()).correct());
    }
    @Test
    void practiceTotalCorrectIncludesTheCurrentAnswerOutcome() {
        UUID session = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        var question = new QuestionDto(3, TopicId.REVIEWS, Difficulty.EASY,
                "Which item?", List.of("A", "B", "C", "D"));

        var correct = new AnswerDto(3, 0, 0, true, 0);
        var incorrect = new AnswerDto(3, 1, 0, false, 0);

        assertEquals(3, new PracticeSnapshot(session, 3, 5, question,
                correct, event, false, 3, List.of()).correct());

        assertThrows(IllegalArgumentException.class, () ->
                new PracticeSnapshot(session, 3, 5, question,
                        correct, event, false, 4, List.of()));

        assertThrows(IllegalArgumentException.class, () ->
                new PracticeSnapshot(session, 3, 5, question,
                        correct, event, false, 0, List.of()));

        assertEquals(2, new PracticeSnapshot(session, 3, 5, question,
                incorrect, event, false, 2, List.of()).correct());

        assertThrows(IllegalArgumentException.class, () ->
                new PracticeSnapshot(session, 3, 5, question,
                        incorrect, event, false, 3, List.of()));
    }
    @Test
    void onlineTournamentRequiresHostButLocalTournamentDoesNot() {
        UUID tournament = UUID.randomUUID();
        UUID host = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class, () ->
                new TournamentSnapshot(tournament, TournamentStatus.CREATED,
                        Difficulty.EASY, GameMode.ONLINE,
                        null, List.of(), List.of(), List.of()));

        assertEquals(host,
                new TournamentSnapshot(tournament, TournamentStatus.CREATED,
                        Difficulty.EASY, GameMode.ONLINE,
                        host, List.of(), List.of(), List.of()).hostProfileId());

        assertNull(
                new TournamentSnapshot(tournament, TournamentStatus.CREATED,
                        Difficulty.EASY, GameMode.LOCAL,
                        null, List.of(), List.of(), List.of()).hostProfileId());
    }
    @Test
    void completedTwoPlayerMatchRequiresGameIdButByeDoesNot() {
        UUID match = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID game = UUID.randomUUID();

        List<UUID> participants = List.of(first, second);

        assertThrows(IllegalArgumentException.class, () ->
                new TournamentMatch(match, participants,
                        null, null, participants, true));

        assertEquals(game,
                new TournamentMatch(match, participants,
                        game, null, participants, true).gameId());

        assertNull(
                new TournamentMatch(match, participants,
                        null, null, List.of(), false).gameId());

        assertNull(
                new TournamentMatch(match, List.of(first),
                        null, null, List.of(first), true).gameId());
    }
    @Test
    void finishedTournamentRejectsUnfinishedMatches() {
        List<Profile> entrants = java.util.stream.IntStream.range(0, 4)
                .mapToObj(i -> new Profile(UUID.randomUUID(),
                        "Player " + i, "default", "default", List.of()))
                .toList();

        List<UUID> ranking = entrants.stream()
                .map(Profile::profileId).toList();

        UUID tournament = UUID.randomUUID();
        UUID match = UUID.randomUUID();

        List<UUID> participants = ranking.subList(0, 2);

        var unfinished = new TournamentMatch(match, participants,
                null, null, List.of(), false);

        var finished = new TournamentMatch(match, participants,
                UUID.randomUUID(), null, participants, true);

        assertThrows(IllegalArgumentException.class, () ->
                new TournamentSnapshot(tournament, TournamentStatus.FINISHED,
                        Difficulty.EASY, GameMode.LOCAL, null,
                        entrants, List.of(unfinished), ranking));

        assertEquals(TournamentStatus.FINISHED,
                new TournamentSnapshot(tournament, TournamentStatus.FINISHED,
                        Difficulty.EASY, GameMode.LOCAL, null,
                        entrants, List.of(finished), ranking).status());

        assertEquals(TournamentStatus.IN_PROGRESS,
                new TournamentSnapshot(tournament, TournamentStatus.IN_PROGRESS,
                        Difficulty.EASY, GameMode.LOCAL, null,
                        entrants, List.of(unfinished), List.of()).status());
    }
}
