package Model;

import java.util.List;
import java.util.Objects;

/** Authorized, serialized question-bank operations. */
public final class QuestionAdminService {
    private final QuestionRepository repository;
    private final AdminAuthService authService;

    public QuestionAdminService(QuestionRepository repository, AdminAuthService authService) {
        this.repository = Objects.requireNonNull(repository);
        this.authService = Objects.requireNonNull(authService);
    }

    public synchronized List<Question> getQuestions(AdminSession session) {
        requireAuthorized(session);
        return List.copyOf(repository.loadAll());
    }

    public synchronized void addQuestion(AdminSession session, Question question) {
        requireAuthorized(session);
        validate(question);
        repository.insertQuestion(question);
    }

    public synchronized void updateQuestion(AdminSession session, Question question) {
        requireAuthorized(session);
        validate(question);
        updateQuestion(session, currentQuestion(question.getId()), question);
    }

    public synchronized void deleteQuestion(AdminSession session, int questionId) {
        requireAuthorized(session);
        if (questionId <= 0) throw new IllegalArgumentException("Invalid question ID.");
        deleteQuestion(session, currentQuestion(questionId));
    }

    /** Update using the immutable question originally displayed to the administrator. */
    public synchronized void updateQuestion(AdminSession session, Question expected, Question replacement) {
        requireAuthorized(session);
        validate(expected);
        validate(replacement);
        repository.replaceQuestion(expected, replacement);
    }

    /** Delete using the immutable question originally displayed to the administrator. */
    public synchronized void deleteQuestion(AdminSession session, Question expected) {
        requireAuthorized(session);
        validate(expected);
        repository.removeQuestion(expected);
    }

    public synchronized int nextQuestionId(AdminSession session) {
        requireAuthorized(session);
        int max = 0;
        for (Question q : repository.loadAll()) max = Math.max(max, q.getId());
        if (max == Integer.MAX_VALUE) throw new IllegalStateException("No new sequential ID is available.");
        return max + 1;
    }

    private void requireAuthorized(AdminSession session) {
        if (!authService.isAuthorized(session)) throw new SecurityException("Administrator login required.");
    }

    private static void validate(Question question) {
        if (question == null || question.getId() <= 0)
            throw new IllegalArgumentException("A question with a positive ID is required.");
    }

    private Question currentQuestion(int id) {
        return repository.loadAll().stream().filter(q -> q.getId() == id)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Question ID does not exist."));
    }
}
