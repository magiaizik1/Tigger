package Model;

import java.util.List;
import java.util.Objects;

import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicCatalog;
import Model.Bonus.TopicId;

/** Authorized, serialized question-bank operations. */
public final class QuestionAdminService {
    private final QuestionRepository repository;
    private final AdminAuthService authService;
    private final TopicCatalog catalog;

    /** Legacy callers can continue managing their original, unclassified bank. */
    public QuestionAdminService(QuestionRepository repository, AdminAuthService authService) {
        this.repository = Objects.requireNonNull(repository);
        this.authService = Objects.requireNonNull(authService);
        this.catalog = null;
    }

    /** Supply the verified course catalog when enabling topic-aware management. */
    public QuestionAdminService(QuestionRepository repository, AdminAuthService authService, TopicCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog);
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
        validateWrite(null, question);
        repository.insertQuestion(question);
    }

    /** Compatibility API for immediate, non-UI operations; cannot validate an earlier display. */
    @Deprecated
    public synchronized void updateQuestion(AdminSession session, Question question) {
        requireAuthorized(session);
        validate(question);
        Question expected = currentQuestion(question.getId());
        updateQuestion(session, expected, question);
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
        repository.replaceQuestion(expected, checkedEdit(expected, replacement));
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
        repository.replaceQuestion(expected, checkedEdit(expected, replacement), Objects.requireNonNull(preview));
    }

    /** A fresh selection can explicitly reconfirm the same source after a wording change. */
    public synchronized void updateWithSources(AdminSession session, Question expected, Question edit,
            QuestionBankImpact.Preview preview, TopicId topic, List<SourceRef> sources) {
        requireAuthorized(session);
        validate(expected);
        validate(edit);
        var replacement = new Question(edit.getId(), edit.getText(), edit.getOptions(),
                edit.getCorrectOptionIndex(), edit.getDifficulty(), topic, verifiedSources(topic, sources));
        repository.replaceQuestion(expected, replacement, Objects.requireNonNull(preview));
    }

    public java.util.Optional<TopicCatalog> topicCatalog() {
        return java.util.Optional.ofNullable(catalog);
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
        if (catalog != null) throw new IllegalArgumentException("A topic and verified sources are required.");
        repository.insertDraft(text, options, correctIndex, difficulty);
    }

    public synchronized void addDraft(AdminSession session, String text, List<String> options,
                                      int correctIndex, Difficulty difficulty, TopicId topic,
                                      List<SourceRef> sources) {
        requireAuthorized(session);
        List<SourceRef> verified = verifiedSources(topic, sources);
        repository.insertDraft(text, options, correctIndex, difficulty, topic, verified);
    }

    private Question checkedEdit(Question original, Question edit) {
        boolean unchanged = original.getId() == edit.getId()
                && original.getText().equals(edit.getText())
                && original.getOptions().equals(edit.getOptions())
                && original.getCorrectOptionIndex() == edit.getCorrectOptionIndex()
                && original.getDifficulty() == edit.getDifficulty();
        if (original.getTopic() != TopicId.UNCLASSIFIED) {
            if (unchanged && catalog == null && edit.getTopic() == TopicId.UNCLASSIFIED) return original;
            if (!unchanged && original.getTopic() == edit.getTopic()
                    && original.getSources().equals(edit.getSources())) {
                throw new IllegalArgumentException("Review the topic and sources for the edited question.");
            }
        }
        validateWrite(original, edit);
        return edit;
    }

    private void validateWrite(Question expected, Question replacement) {
        // A legacy form cannot silently strip a sourced question of its references.
        if (catalog == null && replacement.getTopic() == TopicId.UNCLASSIFIED
                && (expected == null || expected.getTopic() == TopicId.UNCLASSIFIED)) {
            return;
        }
        verifiedSources(replacement.getTopic(), replacement.getSources());
    }

    private List<SourceRef> verifiedSources(TopicId topic, List<SourceRef> sources) {
        if (topic == null || topic == TopicId.UNCLASSIFIED || sources == null || sources.isEmpty()) {
            throw new IllegalArgumentException("A topic and verified sources are required.");
        }
        if (catalog == null) {
            throw new IllegalStateException("The verified course catalog is unavailable.");
        }
        List<SourceRef> snapshot = List.copyOf(sources);
        if (!catalog.selectableTopics().contains(topic) || !catalog.sources(topic).containsAll(snapshot)) {
            throw new IllegalArgumentException("The selected sources do not match the course topic.");
        }
        return snapshot;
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
