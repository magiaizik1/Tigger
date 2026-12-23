package Model;

import java.util.List;

import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;

/**
 * An immutable quiz question with four answer options and one correct answer.
 * Answer indexes are zero-based (0–3).
 */
public final class Question {

    private final int id;
    private final String text;
    private final List<String> options;
    private final int correctOptionIndex;
    private final Difficulty difficulty;
    private final TopicId topic;
    private final List<SourceRef> sources;

    /**
     * Reads a legacy question that has no topic or source metadata.
     *
     * @throws IllegalArgumentException if the question ID is not positive,
     *         the question text or an option is blank or null,
     *         there are not exactly four distinct options,
     *         the correct option index is outside 0–3,
     *         or the difficulty is null
     */
    public Question(int id, String text, List<String> options,
                    int correctOptionIndex, Difficulty difficulty) {
        this(id, text, options, correctOptionIndex, difficulty, TopicId.UNCLASSIFIED, List.of());
    }

    /** Classified questions require evidence. Only legacy questions may omit it. */
    public Question(int id, String text, List<String> options, int correctOptionIndex,
                    Difficulty difficulty, TopicId topic, List<SourceRef> sources) {
        if (id <= 0) {
            throw new IllegalArgumentException("Question ID must be positive.");
        }

        if (!TextValidation.hasVisibleContent(text)) {
            throw new IllegalArgumentException("Question text is required.");
        }

        if (options == null || options.size() != 4) {
            throw new IllegalArgumentException("A question must have exactly four options.");
        }

        for (String option : options) {
            if (!TextValidation.hasVisibleContent(option)) {
                throw new IllegalArgumentException("Answer options must contain text.");
            }
        }

        long distinctOptions = options.stream()
                .map(TextValidation::comparisonKey)
                .distinct()
                .count();
        if (distinctOptions != options.size()) {
            throw new IllegalArgumentException("Answer options must be distinct.");
        }

        if (correctOptionIndex < 0 || correctOptionIndex >= options.size()) {
            throw new IllegalArgumentException("Correct option index must be between 0 and 3.");
        }

        if (difficulty == null) {
            throw new IllegalArgumentException("Question difficulty is required.");
        }

        if (topic == null || sources == null || (topic == TopicId.UNCLASSIFIED) != sources.isEmpty()) {
            throw new IllegalArgumentException("Provide both a course topic and its sources, or neither.");
        }

        this.topic = topic;
        this.sources = List.copyOf(sources);
        this.id = id;
        this.text = text;
        // Keep the answer order fixed so the correct index always refers to the same option.
        this.options = List.copyOf(options);
        this.correctOptionIndex = correctOptionIndex;
        this.difficulty = difficulty;
    }

    public TopicId getTopic() {
        return topic;
    }

    public List<SourceRef> getSources() {
        return sources;
    }

    public int getId() {
        return id;
    }

    public String getText() {
        return text;
    }

    /**
     * Returns the unmodifiable options in display order.
     */
    public List<String> getOptions() {
        return options;
    }

    public int getCorrectOptionIndex() {
        return correctOptionIndex;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    /**
     * Returns whether the selected option is correct.
     *
     * @param answerIndex the zero-based index selected by the player
     * @throws IllegalArgumentException if the index is outside 0–3
     */
    public boolean isCorrect(int answerIndex) {
        if (answerIndex < 0 || answerIndex >= options.size()) {
            throw new IllegalArgumentException("Answer index must be between 0 and 3.");
        }

        return answerIndex == correctOptionIndex;
    }
}