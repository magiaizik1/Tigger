package Model;

import java.util.ArrayList;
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
        List<Question> questions = new ArrayList<>(repository.loadAll());
        if (indexOfId(questions, question.getId()) >= 0)
            throw new IllegalArgumentException("Question ID already exists.");
        questions.add(question);
        repository.saveAll(List.copyOf(questions));
    }

    public synchronized void updateQuestion(AdminSession session, Question question) {
        requireAuthorized(session);
        validate(question);
        List<Question> questions = new ArrayList<>(repository.loadAll());
        int index = indexOfId(questions, question.getId());
        if (index < 0) throw new IllegalArgumentException("Question ID does not exist.");
        questions.set(index, question);
        repository.saveAll(List.copyOf(questions));
    }

    public synchronized void deleteQuestion(AdminSession session, int questionId) {
        requireAuthorized(session);
        if (questionId <= 0) throw new IllegalArgumentException("Invalid question ID.");
        List<Question> questions = new ArrayList<>(repository.loadAll());
        int index = indexOfId(questions, questionId);
        if (index < 0) throw new IllegalArgumentException("Question ID does not exist.");
        questions.remove(index);
        repository.saveAll(List.copyOf(questions));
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

    private int indexOfId(List<Question> questions, int id) {
        for (int i = 0; i < questions.size(); i++)
            if (questions.get(i).getId() == id) return i;
        return -1;
    }
}
