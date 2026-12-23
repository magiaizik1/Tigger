package Model;

import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.GameMode;
import Model.BonusContracts.QuestionDto;
import Model.LearningContracts.TopicStats;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable contracts shared by profile, practice, tutorial and tournament clients. */
public final class ExtraContracts {
    private ExtraContracts() {}

    public record Profile(UUID profileId, String name, String avatarId, String tokenStyle,
                          List<TopicId> preferredTopics) {
        public Profile {
            Objects.requireNonNull(profileId, "Profile ID is required.");
            requireText(name, "Name");
            requireText(avatarId, "Avatar ID");
            requireText(tokenStyle, "Token style");
            name = name.strip();
            preferredTopics = preferences(preferredTopics);
        }
    }

    public record Achievement(String id, String name, String description, Instant earnedAt) {
        public Achievement {
            requireText(id, "Achievement ID");
            requireText(name, "Achievement name");
            requireText(description, "Achievement description");
            Objects.requireNonNull(earnedAt, "Earned time is required.");
        }
    }

    public record PracticeSnapshot(UUID sessionId, int questionNumber, int total,
                                   QuestionDto question, AnswerDto lastAnswer, UUID lastAnswerEventId,
                                   boolean finished, int correct, List<TopicId> topics) {
        public PracticeSnapshot {
            Objects.requireNonNull(sessionId);
            topics = preferences(topics);
            validateCounts(total, correct);
            if (questionNumber < 0 || questionNumber > total
                    || (!finished && questionNumber == 0)
                    || (finished && questionNumber != total)) {
                throw new IllegalArgumentException("Invalid question number.");
            }
            if (finished != (question == null)
                    || (lastAnswer == null) != (lastAnswerEventId == null)
                    || (finished && lastAnswer != null)) {
                throw new IllegalArgumentException("Invalid practice state.");
            }
            if (lastAnswer != null && lastAnswer.questionId() != question.id()) {
                throw new IllegalArgumentException("Answer must match the current question.");
            }
            int previouslyAnswered = finished ? total : questionNumber - 1;
            int currentCorrect = lastAnswer != null && lastAnswer.correct() ? 1 : 0;

            if (correct < currentCorrect || correct > previouslyAnswered + currentCorrect) {
                throw new IllegalArgumentException(
                        "Correct answer count does not match answered questions.");
            }
        }
    }

    public record PracticeResult(UUID sessionId, int total, int correct, List<TopicStats> topics) {
        public PracticeResult {
            Objects.requireNonNull(sessionId);
            validateCounts(total, correct);
            topics = List.copyOf(topics);
            if (topics.stream().map(TopicStats::topic).distinct().count() != topics.size()
                    || topics.stream().mapToLong(TopicStats::attempts).sum() != total
                    || topics.stream().mapToLong(TopicStats::correct).sum() != correct) {
                throw new IllegalArgumentException("Practice topic counts must match the result.");
            }
        }
    }

    public enum TutorialStep {
        SETUP, ROLL, CHOOSE_TOKEN, MOVE, QUESTION,
        SURPRISE, BLOCK_CAPTURE, FINISH, ACCESSIBILITY
    }

    public record TutorialState(TutorialStep step, String instruction, boolean completed) {
        public TutorialState {
            Objects.requireNonNull(step);
            requireText(instruction, "Instruction");
        }
    }

    public enum TournamentStatus { CREATED, IN_PROGRESS, FINISHED }

    public record TournamentMatch(UUID matchId, List<UUID> profileIds, UUID gameId,
                                  String roomCode, List<UUID> ranking, boolean finished) {
        public TournamentMatch {
            Objects.requireNonNull(matchId);
            profileIds = unique(profileIds, "Match participants");
            ranking = unique(ranking, "Match ranking");
            if (profileIds.isEmpty() || profileIds.size() > 2
                    || !profileIds.containsAll(ranking)
                    || (finished ? ranking.size() != profileIds.size() : !ranking.isEmpty())) {
                throw new IllegalArgumentException("Invalid tournament match.");
            }
            if (finished && profileIds.size() == 2 && gameId == null) {
                throw new IllegalArgumentException(
                        "A completed two-player match requires a game ID.");
            }
            if (roomCode != null) requireText(roomCode, "Room code");
        }
    }

    public record TournamentSnapshot(UUID tournamentId, TournamentStatus status, Difficulty difficulty,
                                     GameMode mode, UUID hostProfileId, List<Profile> entrants,
                                     List<TournamentMatch> matches, List<UUID> finalRanking) {
        public TournamentSnapshot {
            Objects.requireNonNull(tournamentId);
            Objects.requireNonNull(status);
            Objects.requireNonNull(difficulty);
            Objects.requireNonNull(mode);
            if (mode == GameMode.ONLINE && hostProfileId == null) {
                throw new IllegalArgumentException(
                        "An online tournament requires a host profile ID.");
            }
            entrants = List.copyOf(entrants);
            matches = List.copyOf(matches);
            finalRanking = unique(finalRanking, "Final ranking");
            List<UUID> entrantIds = entrants.stream().map(Profile::profileId).toList();
            unique(entrantIds, "Tournament entrants");
            unique(matches.stream().map(TournamentMatch::matchId).toList(), "Match IDs");
            if (entrants.size() > 8 || (status != TournamentStatus.CREATED && entrants.size() < 4)
                    || !entrantIds.containsAll(finalRanking)
                    || (status == TournamentStatus.FINISHED
                        ? finalRanking.size() != entrants.size() : !finalRanking.isEmpty())
                    || matches.stream().anyMatch(match -> !entrantIds.containsAll(match.profileIds()))
                    || (status == TournamentStatus.FINISHED
                        && matches.stream().anyMatch(match -> !match.finished()))) {
                throw new IllegalArgumentException("Invalid tournament state.");
            }
        }
    }

    private static List<TopicId> preferences(List<TopicId> topics) {
        List<TopicId> copy = unique(topics, "Preferred topics");
        if (copy.size() > 3 || copy.contains(TopicId.UNCLASSIFIED)) {
            throw new IllegalArgumentException("Choose up to three different course topics.");
        }
        return copy;
    }

    private static <T> List<T> unique(List<T> items, String label) {
        List<T> copy = List.copyOf(items);
        if (copy.stream().distinct().count() != copy.size()) {
            throw new IllegalArgumentException(label + " must be unique.");
        }
        return copy;
    }

    private static void requireText(String value, String label) {
        if (!TextValidation.hasVisibleContent(value)) {
            throw new IllegalArgumentException(label + " is required.");
        }
    }

    private static void validateCounts(int total, int correct) {
        if (total < 0 || correct < 0 || correct > total) {
            throw new IllegalArgumentException("Invalid answer counts.");
        }
    }
}
