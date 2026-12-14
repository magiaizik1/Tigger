package Model;

import java.util.List;

/**
 * Defines the storage operations available to the question service.
 */
public interface QuestionRepository {

    /**
     * Loads all questions from the configured source.
     *
     * @throws StorageException if the source cannot be read or parsed
     */
    List<Question> loadAll();

    /**
     * Replaces the stored questions when the repository supports editing.
     */
    void saveAll(List<Question> questions);

    /** Insert without replacing unrelated questions. */
    default void insertQuestion(Question question) {
        synchronized (this) {
            List<Question> current = new java.util.ArrayList<>(loadAll());
            if (current.stream().anyMatch(q -> q.getId() == question.getId())) {
                throw new IllegalArgumentException("Question ID already exists.");
            }
            current.add(question);
            saveAll(List.copyOf(current));
        }
    }

    /**
     * Compare the displayed question with the stored value before replacing it.
     * Persistent repositories must override this method with an atomic operation
     * across repository instances. The fallback supports in-memory repositories.
     */
    default void replaceQuestion(Question expected, Question replacement) {
        if (expected.getId() != replacement.getId()) {
            throw new IllegalArgumentException("Question ID cannot change.");
        }
        synchronized (this) {
            List<Question> current = new java.util.ArrayList<>(loadAll());
            int index = matchingIndex(current, expected);
            current.set(index, replacement);
            saveAll(List.copyOf(current));
        }
    }

    /** Delete only if the stored question still matches the displayed question. */
    default void removeQuestion(Question expected) {
        synchronized (this) {
            List<Question> current = new java.util.ArrayList<>(loadAll());
            current.remove(matchingIndex(current, expected));
            saveAll(List.copyOf(current));
        }
    }

    private static int matchingIndex(List<Question> current, Question expected) {
        for (int index = 0; index < current.size(); index++) {
            Question question = current.get(index);
            if (question.getId() == expected.getId()
                    && question.getText().equals(expected.getText())
                    && question.getDifficulty() == expected.getDifficulty()
                    && question.getOptions().equals(expected.getOptions())
                    && question.getCorrectOptionIndex() == expected.getCorrectOptionIndex()) {
                return index;
            }
        }
        throw new IllegalArgumentException("Question changed or was deleted. Reopen management to reload.");
    }
}