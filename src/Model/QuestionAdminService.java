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

    /** Compatibility API for immediate, non-UI operations; cannot validate an earlier display. */
    @Deprecated
    public synchronized void updateQuestion(AdminSession session, Question question) {
        requireAuthorized(session);
        validate(question);
        updateQuestion(session, currentQuestion(question.getId()), question);
    }

    /** Compatibility API for immediate, non-UI operations; cannot validate an earlier display. */
    @Deprecated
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

    /** UI mutations must carry the exact resulting readiness preview. */
    public synchronized void updateQuestion(AdminSession session, Question expected, Question replacement,
                                            QuestionBankImpact.Preview preview) {
        requireAuthorized(session);
        validate(expected);
        validate(replacement);
        repository.replaceQuestion(expected, replacement, Objects.requireNonNull(preview));
    }

    public synchronized void deleteQuestion(AdminSession session, Question expected, QuestionBankImpact.Preview preview) {
        requireAuthorized(session);
        validate(expected);
        repository.removeQuestion(expected, Objects.requireNonNull(preview));
    }

    /** Informational only; this does not reserve an ID. Use addDraft to insert. */
    public synchronized int nextQuestionId(AdminSession session) {
        requireAuthorized(session);
        return QuestionRepository.freeQuestionId(repository.loadAll());
    }

    /** Allocate and persist the question without a separate ID reservation. */
    public synchronized void addDraft(AdminSession session, String text, List<String> options,
                                      int correctIndex, Difficulty difficulty) {
        requireAuthorized(session);
        repository.insertDraft(text, options, correctIndex, difficulty);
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
