package Model;

import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.QuestionDto;
import Model.ExtraContracts.PracticeResult;
import Model.ExtraContracts.PracticeSnapshot;
import Model.LearningContracts.AnswerAttempt;
import Model.LearningContracts.TopicStats;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

/**
 * An isolated practice session. It never changes a game, board, or game history.
 * The controller owns the session and calls persistence operations off the EDT.
 * LearningAnalyticsService and AchievementService must use the same database.
 */
public final class PracticeSession {
    private final UUID id;
    private final UUID profileId;
    private final List<TopicId> topics;
    private final List<Question> questions;
    private final LearningAnalyticsService analytics;
    private final AchievementService achievements;
    private final Map<UUID, Question> answered = new HashMap<>();
    private final Map<TopicId, TopicStats> topicStats = new EnumMap<>(TopicId.class);

    private int index;
    private int correct;
    private AnswerDto lastAnswer;
    private UUID lastAnswerEventId;
    private boolean finished;

    /**
     * Keeps the original selection, timestamp and ID if either persistence call fails.
     * No feedback or tutor access is published until both calls succeed.
     */
    private record PendingSubmission(AnswerDto answer, AnswerAttempt attempt) {}
    private PendingSubmission pending;

    public PracticeSession(UUID profileId, List<TopicId> topics, Difficulty difficulty,
                           int count, QuestionRepository repo, Random random,
                           LearningAnalyticsService analytics, AchievementService achievements) {
        this.id = UUID.randomUUID();
        this.profileId = Objects.requireNonNull(profileId, "Profile ID is required.");
        Objects.requireNonNull(difficulty, "Difficulty is required.");
        Objects.requireNonNull(repo, "Question repository is required.");
        Objects.requireNonNull(random, "Random is required.");
        this.analytics = Objects.requireNonNull(analytics, "Learning analytics is required.");
        this.achievements = Objects.requireNonNull(achievements, "Achievement service is required.");
        if (count != 5 && count != 10 && count != 15) {
            throw new IllegalArgumentException("Choose 5, 10 or 15 questions.");
        }
        List<TopicId> selected = validateTopics(topics);

        // Read once. Question is immutable, including its options and source references.
        List<Question> bank = List.copyOf(repo.loadAll());
        if (bank.stream().map(Question::getId).distinct().count() != bank.size()) {
            throw new IllegalArgumentException("Question bank contains duplicate question IDs.");
        }
        List<Question> atDifficulty = bank.stream()
                .filter(q -> q.getDifficulty() == difficulty)
                .toList();

        if (selected.isEmpty() && !atDifficulty.isEmpty()) {
            // Prefer the highest-ranked recommendation that actually has questions
            // at this difficulty. Without one, use the general pool.
            selected = analytics.recommend(profileId, 3).stream()
                    .filter(topic -> atDifficulty.stream().anyMatch(q -> q.getTopic() == topic))
                    .findFirst()
                    .map(List::of)
                    .orElseGet(List::of);
        }
        this.topics = selected;

        List<Question> pool = new ArrayList<>();
        for (Question question : atDifficulty) {
            if (selected.isEmpty() || selected.contains(question.getTopic())) {
                pool.add(question);
            }
        }
        // Sorting before shuffling makes a seeded draw independent of repository order.
        pool.sort(Comparator.comparingInt(Question::getId));
        Collections.shuffle(pool, random);
        this.questions = List.copyOf(pool.subList(0, Math.min(count, pool.size())));
        this.finished = questions.isEmpty();
    }

    private static List<TopicId> validateTopics(List<TopicId> topics) {
        if (topics == null || topics.size() > 3
                || topics.stream().anyMatch(t -> t == null || t == TopicId.UNCLASSIFIED)
                || new HashSet<>(topics).size() != topics.size()) {
            throw new IllegalArgumentException("Choose up to three different course topics.");
        }
        return List.copyOf(topics);
    }

    public synchronized PracticeSnapshot snapshot() {
        QuestionDto question = finished ? null : questionDto(questions.get(index));
        return new PracticeSnapshot(id, finished ? questions.size() : index + 1,
                questions.size(), question, lastAnswer, lastAnswerEventId, finished, correct, topics);
    }

    /**
     * Accepts exactly one answer for the current question. If persistence fails,
     * retry the same answer index; changing the selected answer is not allowed.
     */
    public synchronized PracticeSnapshot submit(int answerIndex) {
        if (finished || lastAnswer != null) {
            throw new IllegalStateException("There is no unanswered practice question.");
        }
        Question question = questions.get(index);
        if (answerIndex < 0 || answerIndex >= question.getOptions().size()) {
            throw new IllegalArgumentException("Answer index must be between 0 and 3.");
        }

        if (pending == null) {
            boolean isCorrect = question.isCorrect(answerIndex);
            AnswerDto answer = new AnswerDto(question.getId(), answerIndex,
                    question.getCorrectOptionIndex(), isCorrect, 0);
            UUID eventId = answerEventId(question.getId());
            pending = new PendingSubmission(answer, new AnswerAttempt(eventId, id, profileId,
                    question.getId(), question.getTopic(), question.getDifficulty(),
                    isCorrect, true, Instant.now()));
        } else if (pending.answer().selectedIndex() != answerIndex) {
            throw new IllegalStateException("Retry the original answer after a storage failure.");
        }

        // Both services are idempotent by attempt/event ID. The analytics row must
        // exist first because achievements may evaluate mastery using that row.
        analytics.record(pending.attempt());
        achievements.onPracticeAttempt(pending.attempt());

        lastAnswer = pending.answer();
        lastAnswerEventId = pending.attempt().attemptId();
        answered.put(lastAnswerEventId, question);
        int increment = lastAnswer.correct() ? 1 : 0;
        correct += increment;
        TopicStats previous = topicStats.getOrDefault(question.getTopic(),
                new TopicStats(question.getTopic(), 0, 0));
        topicStats.put(question.getTopic(), new TopicStats(question.getTopic(),
                previous.attempts() + 1, previous.correct() + increment));
        pending = null;
        return snapshot();
    }

    /** Moves forward only after a confirmed answer. The final Next completes the session. */
    public synchronized PracticeSnapshot next() {
        if (finished || lastAnswer == null) {
            throw new IllegalStateException("Submit an answer before continuing.");
        }
        boolean finalQuestion = index + 1 == questions.size();
        if (finalQuestion) {
            // Publish finished only after the award callback succeeds. On failure
            // the final answer stays visible and the same Next can be retried.
            achievements.onPracticeFinished(profileId, completedResult());
        }
        index++;
        lastAnswer = null;
        lastAnswerEventId = null;
        finished = finalQuestion;
        return snapshot();
    }

    public synchronized PracticeResult result() {
        if (!finished) {
            throw new IllegalStateException("The practice session is not finished.");
        }
        return completedResult();
    }

    private PracticeResult completedResult() {
        return new PracticeResult(id, questions.size(), correct, List.copyOf(topicStats.values()));
    }

    /**
     * Returns only a confirmed answered question from this session, for the
     * trusted controller/tutor. The controller must authenticate the session owner.
     */
    public synchronized Optional<Question> answeredQuestion(UUID eventId) {
        return Optional.ofNullable(answered.get(eventId));
    }

    /** Null before submission, on a new question, or after completion. */
    public synchronized UUID lastAnswerEventId() {
        return lastAnswerEventId;
    }

    private UUID answerEventId(int questionId) {
        return UUID.nameUUIDFromBytes(("practice:" + id + ":" + questionId)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static QuestionDto questionDto(Question question) {
        return new QuestionDto(question.getId(), question.getTopic(), question.getDifficulty(),
                question.getText(), question.getOptions());
    }
}
