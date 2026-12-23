package Model.Bonus;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import Model.Difficulty;
import Model.TextValidation;

/** Immutable data exchanged by game, practice, tutoring and administration. */
public final class LearningContracts {
    private LearningContracts() {}

    public record SourceRef(String fileName, int page, String heading) {
        public SourceRef {
            requireText(fileName, "Source file");
            requireText(heading, "Source heading");
            if (page < 1 || fileName.contains("/") || fileName.contains("\\")
                    || fileName.contains(":") || fileName.equals(".") || fileName.equals("..")
                    || fileName.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Expected a file name and a one-based page number.");
            }
        }
    }

    public record Passage(String id, TopicId topic, String summary, SourceRef source) {
        public Passage {
            requireText(id, "Passage ID");
            requireClassified(topic);
            requireText(summary, "Summary");
            Objects.requireNonNull(source);
        }
    }

    /** attemptId is the stable answer event ID, including on a retry. */
    public record AnswerAttempt(UUID attemptId, UUID gameId, UUID profileId,
                                int questionId, TopicId topic, Difficulty difficulty,
                                boolean correct, boolean practice, Instant answeredAt) {
        public AnswerAttempt {
            Objects.requireNonNull(attemptId);
            Objects.requireNonNull(gameId);
            Objects.requireNonNull(profileId);
            Objects.requireNonNull(topic);
            Objects.requireNonNull(difficulty);
            Objects.requireNonNull(answeredAt);
            if (questionId <= 0) {
                throw new IllegalArgumentException("Question ID must be positive.");
            }
        }
    }

    public record TopicStats(TopicId topic, int attempts, int correct) {
        public TopicStats {
            Objects.requireNonNull(topic);
            validateCounts(attempts, correct);
        }
    }

    public record LearningReport(UUID profileId, int attempts, int correct,
                                 List<TopicStats> topics, List<TopicId> recommendedTopics) {
        public LearningReport {
            Objects.requireNonNull(profileId);
            validateCounts(attempts, correct);
            topics = List.copyOf(topics);
            recommendedTopics = List.copyOf(recommendedTopics);
            if (recommendedTopics.size() > 3 || recommendedTopics.contains(TopicId.UNCLASSIFIED)
                    || recommendedTopics.stream().distinct().count() != recommendedTopics.size()) {
                throw new IllegalArgumentException("Expected up to three distinct course topics.");
            }
        }
    }

    public record TutorRequest(UUID conversationId, UUID eventId, String message) {
        public TutorRequest {
            Objects.requireNonNull(conversationId);
            Objects.requireNonNull(eventId);
            requireText(message, "Tutor message");
        }
    }

    public record TutorReply(UUID conversationId, String answer, List<SourceRef> sources,
                             boolean grounded, List<String> followUps) {
        public TutorReply {
            Objects.requireNonNull(conversationId);
            requireText(answer, "Tutor reply");
            sources = List.copyOf(sources);
            followUps = List.copyOf(followUps);
            if (grounded && sources.isEmpty()) {
                throw new IllegalArgumentException("A grounded reply needs a source.");
            }
        }
    }

    /** An administrator must review and approve the draft before it can be saved. */
    public record QuestionDraft(TopicId topic, Difficulty difficulty, String text,
                                List<String> options, int correctIndex, String explanation,
                                List<SourceRef> sources) {
        public QuestionDraft {
            requireClassified(topic);
            Objects.requireNonNull(difficulty);
            requireText(text, "Question");
            requireText(explanation, "Explanation");
            options = List.copyOf(options);
            sources = List.copyOf(sources);
            if (options.size() != 4 || correctIndex < 0 || correctIndex >= options.size()
                    || options.stream().anyMatch(option -> !TextValidation.hasVisibleContent(option))
                    || options.stream().map(TextValidation::comparisonKey).distinct().count() != 4) {
                throw new IllegalArgumentException("Expected four distinct options and a valid answer index.");
            }
            if (sources.isEmpty()) {
                throw new IllegalArgumentException("A draft needs a source.");
            }
        }
    }

    private static void requireText(String text, String field) {
        if (!TextValidation.hasVisibleContent(text)) {
            throw new IllegalArgumentException(field + " is required.");
        }
    }

    private static void requireClassified(TopicId topic) {
        if (topic == null || topic == TopicId.UNCLASSIFIED) {
            throw new IllegalArgumentException("A course topic is required.");
        }
    }

    private static void validateCounts(int attempts, int correct) {
        if (correct < 0 || correct > attempts) {
            throw new IllegalArgumentException("Correct answers must be between zero and attempts.");
        }
    }
}
