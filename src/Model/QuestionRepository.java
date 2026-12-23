package Model;

import java.util.List;

import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;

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

    /** Choose a positive ID, preferring the next sequential value. */
    static int freeQuestionId(List<Question> questions) {
        var ids = new java.util.TreeSet<Integer>();
        for (Question question : questions) ids.add(question.getId());
        if (ids.isEmpty()) return 1;
        if (ids.last() < Integer.MAX_VALUE) return ids.last() + 1;
        long candidate = 1;
        for (int id : ids) {
            if (id > candidate) break;
            if (id == candidate) candidate++;
        }
        if (candidate > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("No free question ID is available.");
        }
        return (int) candidate;
    }

    /** Allocate and insert a draft in one repository operation. */
    default void insertDraft(String text, List<String> options, int correctIndex, Difficulty difficulty) {
        synchronized (this) {
            insertQuestion(new Question(freeQuestionId(loadAll()), text, options, correctIndex, difficulty));
        }
    }

    /** Insert a sourced draft without breaking legacy repository implementations. */
    default void insertDraft(String text, List<String> options, int correctIndex, Difficulty difficulty,
                             TopicId topic, List<SourceRef> sources) {
        if (topic == null || topic == TopicId.UNCLASSIFIED) {
            throw new IllegalArgumentException("A classified topic is required.");
        }
        synchronized (this) {
            insertQuestion(new Question(freeQuestionId(loadAll()), text, options, correctIndex,
                    difficulty, topic, sources));
        }
    }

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

    /** Commit only when the resulting readiness equals the preview shown to the user. */
    default void replaceQuestion(Question expected, Question replacement, QuestionBankImpact.Preview preview) {
        synchronized (this) {
            if (expected.getId() != replacement.getId()) throw new IllegalArgumentException("Question ID cannot change.");
            List<Question> current = new java.util.ArrayList<>(loadAll());
            QuestionBankImpact.requirePreview(preview.before(), QuestionBankImpact.from(current));
            current.set(matchingIndex(current, expected), replacement);
            QuestionBankImpact.requirePreview(preview.after(), QuestionBankImpact.from(current));
            saveAll(List.copyOf(current));
        }
    }

    default void removeQuestion(Question expected, QuestionBankImpact.Preview preview) {
        synchronized (this) {
            List<Question> current = new java.util.ArrayList<>(loadAll());
            QuestionBankImpact.requirePreview(preview.before(), QuestionBankImpact.from(current));
            current.remove(matchingIndex(current, expected));
            QuestionBankImpact.requirePreview(preview.after(), QuestionBankImpact.from(current));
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
                    && question.getTopic() == expected.getTopic()
                    && question.getSources().equals(expected.getSources())
                    && question.getCorrectOptionIndex() == expected.getCorrectOptionIndex()) {
                return index;
            }
        }
        throw new IllegalArgumentException("Question changed or was deleted. Reopen management to reload.");
    }
}