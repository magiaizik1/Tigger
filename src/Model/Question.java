package Model;

import java.util.List;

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

    /**
     * Creates a question and preserves the supplied order of its answer options.
     *
     * @throws IllegalArgumentException if the question ID is not positive,
     *         the question text or an option is blank or null,
     *         there are not exactly four distinct options,
     *         the correct option index is outside 0–3,
     *         or the difficulty is null
     */
    public Question(int id, String text, List<String> options,
                    int correctOptionIndex, Difficulty difficulty) {
    	if (id <= 0) {
    	    throw new IllegalArgumentException("Question ID must be positive.");
    	}

        if (text == null || stripVisibleWhitespace(text).isEmpty()) {
            throw new IllegalArgumentException("Question text is required.");
        }

        if (options == null || options.size() != 4) {
            throw new IllegalArgumentException("A question must have exactly four options.");
        }

        for (String option : options) {
            if (option == null || stripVisibleWhitespace(option).isEmpty()) {
                throw new IllegalArgumentException("Answer options must contain text.");
            }
        }

        long distinctOptions = options.stream()
                .map(Question::stripVisibleWhitespace)
                .map(option -> option.toLowerCase(java.util.Locale.ROOT))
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

        this.id = id;
        this.text = text;
        // Keep the answer order fixed so the correct index always refers to the same option.
        this.options = List.copyOf(options);
        this.correctOptionIndex = correctOptionIndex;
        this.difficulty = difficulty;
    }

    private static boolean isVisibleWhitespace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    private static String stripVisibleWhitespace(String value) {
        int start = 0;
        int end = value.length();

        while (start < end) {
            int codePoint = value.codePointAt(start);
            if (!isVisibleWhitespace(codePoint)) break;
            start += Character.charCount(codePoint);
        }

        while (end > start) {
            int codePoint = value.codePointBefore(end);
            if (!isVisibleWhitespace(codePoint)) break;
            end -= Character.charCount(codePoint);
        }

        return value.substring(start, end);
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