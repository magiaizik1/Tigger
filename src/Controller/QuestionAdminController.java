package Controller;

import Model.*;
import Model.Bonus.QuestionSuggestionService;
import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;
import View.Bonus.AdminSuggestionPanel;
import View.AdminLoginView;
import View.QuestionAdminView;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;

/** Coordinates authenticated administration and background I/O. */
public final class QuestionAdminController {
    private final QuestionAdminService service;
    private final AdminAuthService auth;
    private final AdminLoginView loginView;
    private final QuestionAdminView adminView;
    private final Function<char[], Optional<AdminSession>> authenticate;
    private AdminSession session;
    private QuestionSuggestionService suggestions;
    private AdminSuggestionPanel suggestionPanel;
    private SwingWorker<QuestionSuggestionService.Review, Void> pendingSuggestion;
    private boolean busy;
    private boolean loggingIn;
    private boolean questionBankLoaded;
    private List<Question> displayedQuestions = List.of();
    private volatile long requestVersion;
    private final Object loginLock = new Object();
    private Runnable showAdmin = () -> {};
    private Runnable showStart = () -> {};

    public QuestionAdminController(QuestionAdminService service, AdminAuthService auth,
                                   AdminLoginView loginView, QuestionAdminView adminView) {
        this(service, auth, loginView, adminView, auth::authenticate);
    }

    // Package-private seam for deterministic asynchronous login tests.
    QuestionAdminController(QuestionAdminService service, AdminAuthService auth,
                            AdminLoginView loginView, QuestionAdminView adminView,
                            Function<char[], Optional<AdminSession>> authenticate) {
        this.authenticate = Objects.requireNonNull(authenticate);
        this.service = Objects.requireNonNull(service);
        this.auth = Objects.requireNonNull(auth);
        this.loginView = Objects.requireNonNull(loginView);
        this.adminView = Objects.requireNonNull(adminView);
        loginView.setLoginAction(this::handleLogin);
        loginView.setCancelAction(this::handleLogout);
        adminView.setLogoutAction(this::handleLogout);
        adminView.setAddAction(() -> {
            if (adminView.matchesDraft()) {
                handleAddDraft(adminView.getQuestionText(), adminView.getAnswerOptions(),
                        adminView.getCorrectIndex(), adminView.getSelectedDifficulty(),
                        adminView.getSelectedTopic(), adminView.getSources());
            } else {
                handleAddDraft(adminView.getQuestionText(), adminView.getAnswerOptions(),
                        adminView.getCorrectIndex(), adminView.getSelectedDifficulty());
            }
        });
        adminView.setUpdateAction(() -> {
            try {
                handleUpdateQuestion(new Question(adminView.getSelectedQuestionId().orElseThrow(),
                        adminView.getQuestionText(), adminView.getAnswerOptions(),
                        adminView.getCorrectIndex(), adminView.getSelectedDifficulty()));
            } catch (IllegalArgumentException | java.util.NoSuchElementException ex) {
                adminView.showError("Select a question and complete all fields correctly.");
            }
        });
        adminView.setDeleteAction(this::handleDeleteQuestion);
    }

    public void setSuggestionService(QuestionSuggestionService service) {
        cancelSuggestions();
        suggestions = Objects.requireNonNull(service);
        suggestionPanel = new AdminSuggestionPanel(this.service.topicCatalog().orElseThrow());
        suggestionPanel.setSuggestAction(this::handleSuggest);
        suggestionPanel.setUseDraftAction(draft -> {
            if (canPreviewChange()) adminView.fillDraft(draft);
        });
        adminView.setSuggestionPanel(suggestionPanel);
    }

    private void cancelSuggestions() {
        if (pendingSuggestion != null) pendingSuggestion.cancel(true);
        pendingSuggestion = null;
        if (suggestionPanel != null) suggestionPanel.reset();
    }

    public void handleSuggest(TopicId topic, Difficulty difficulty) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> handleSuggest(topic, difficulty));
            return;
        }
        if (!canPreviewChange() || suggestions == null) return;
        cancelSuggestions();
        var owner = session;
        var provider = suggestions;
        suggestionPanel.setLoading(true);
        pendingSuggestion = new SwingWorker<>() {
            @Override protected QuestionSuggestionService.Review doInBackground() {
                return provider.review(owner, topic, difficulty, 3);
            }
            @Override protected void done() {
                if (pendingSuggestion != this || owner != session || isCancelled()) return;
                pendingSuggestion = null;
                if (!auth.isAuthorized(owner)) { handleLogout(); return; }
                try {
                    var result = get();
                    suggestionPanel.showCoverage(result.coverage());
                    suggestionPanel.showSuggestions(result.drafts());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    suggestionPanel.showFailure();
                } catch (ExecutionException ex) {
                    suggestionPanel.showFailure();
                }
            }
        };
        pendingSuggestion.execute();
    }

    public void setNavigationActions(Runnable showAdmin, Runnable showStart) {
        this.showAdmin = Objects.requireNonNull(showAdmin);
        this.showStart = Objects.requireNonNull(showStart);
    }

    public void handleLogin(char[] password) {
        char[] copy = password == null ? new char[0] : password.clone();
        if (password != null) Arrays.fill(password, '\0');
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> handleLogin(copy));
            return;
        }
        if (busy || session != null) { Arrays.fill(copy, '\0'); return; }
        busy = loggingIn = true;
        long version = ++requestVersion;
        loginView.setBusy(true);
        loginView.clearPassword();
        new SwingWorker<Optional<AdminSession>, Void>() {
            @Override protected Optional<AdminSession> doInBackground() {
                try {
                    synchronized (loginLock) {
                        if (version != requestVersion) return Optional.empty();
                        Optional<AdminSession> result = authenticate.apply(copy);
                        if (version != requestVersion) {
                            result.ifPresent(auth::logout);
                            return Optional.empty();
                        }
                        return result;
                    }
                }
                finally { Arrays.fill(copy, '\0'); }
            }
            @Override protected void done() {
                Optional<AdminSession> result;
                try { result = get(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); result = Optional.empty(); }
                catch (ExecutionException ex) { result = Optional.empty(); }
                if (version != requestVersion) {
                    Optional<AdminSession> stale = result;
                    if (stale.isPresent()) new SwingWorker<Void, Void>() {
                        @Override protected Void doInBackground() {
                            synchronized (loginLock) { stale.ifPresent(auth::logout); }
                            return null;
                        }
                    }.execute();
                    return;
                }
                busy = loggingIn = false;
                loginView.setBusy(false);
                if (result.isEmpty()) { loginView.showError("Login failed. Check your password."); return; }
                session = result.get();
                questionBankLoaded = false;
                adminView.clearQuestions();
                showAdmin.run();
                refreshQuestions();
            }
        }.execute();
    }

    public void handleLogout() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::handleLogout); return;
        }
        if (busy && !loggingIn) return; // let committed operation finish before logout
        cancelSuggestions();
        ++requestVersion;
        if (session != null) auth.logout(session);
        session = null;
        questionBankLoaded = false;
        displayedQuestions = List.of();
        busy = loggingIn = false;
        loginView.setBusy(false);
        loginView.clearPassword();
        adminView.clearQuestions();
        adminView.setBusy(false);
        showStart.run();
    }

    /** Used by Main to prevent closing during a storage operation. */
    public boolean isBusy() { return busy; }

    public boolean isStorageBusy() { return busy && !loggingIn; }

    public void handleAddQuestion(Question question) {
        runOperation(s -> service.addQuestion(s, question), "Question added.");
    }
    public void handleUpdateQuestion(Question question) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> handleUpdateQuestion(question));
            return;
        }
        if (!canPreviewChange()) return;
        if (question == null) { adminView.showError("Invalid question data."); return; }
        Question original;
        try { original = displayedQuestion(question.getId()); }
        catch (IllegalArgumentException ex) { adminView.showError(ex.getMessage()); return; }
        QuestionBankImpact.Preview preview = confirmImpact(original, question);
        if (preview == null) return;
        var catalog = service.topicCatalog();
        if (catalog.isEmpty()) {
            runOperation(s -> service.updateQuestion(s, original, question, preview), "Question updated.");
            return;
        }
        adminView.chooseEvidence(catalog.get()).ifPresent(evidence ->
                runOperation(s -> service.updateWithSources(s, original, question, preview,
                        evidence.topic(), evidence.sources()), "Question updated."));
    }
    public void handleDeleteQuestion(int questionId) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> handleDeleteQuestion(questionId));
            return;
        }
        if (!canPreviewChange()) return;
        Question original;
        try { original = displayedQuestion(questionId); }
        catch (IllegalArgumentException ex) { adminView.showError(ex.getMessage()); return; }
        QuestionBankImpact.Preview preview = confirmImpact(original, null);
        if (preview == null) return;
        runOperation(s -> service.deleteQuestion(s, original, preview), "Question deleted.");
    }
    private boolean canPreviewChange() {
        if (busy) return false;
        if (session == null || !auth.isAuthorized(session)) {
            adminView.showError("Administrator login required.");
            return false;
        }
        if (!questionBankLoaded) {
            adminView.showError("Question bank unavailable. Reopen management to reload.");
            return false;
        }
        return true;
    }

    private QuestionBankImpact.Preview confirmImpact(Question original, Question replacement) {
        var proposed = new java.util.ArrayList<>(displayedQuestions);
        proposed.removeIf(q -> q.getId() == original.getId());
        if (replacement != null) proposed.add(replacement);
        QuestionBankImpact before = QuestionBankImpact.from(displayedQuestions);
        QuestionBankImpact after = QuestionBankImpact.from(proposed);
        return !after.worsens(before) || adminView.confirmBankImpact(after.description()) ? new QuestionBankImpact.Preview(before, after) : null;
    }

    private Question displayedQuestion(int id) {
        return displayedQuestions.stream().filter(q -> q.getId() == id)
                .findFirst().orElseThrow(() -> new IllegalArgumentException(
                        "Question no longer displayed. Reopen management to reload."));
    }
    public void refreshQuestions() { runOperation(null, null); }
    public void handleAddDraft(String text, List<String> options, int correctIndex, Difficulty difficulty) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> handleAddDraft(text, options, correctIndex, difficulty));
            return;
        }
        var catalog = service.topicCatalog();
        if (catalog.isEmpty()) {
            runOperation(s -> service.addDraft(s, text, options, correctIndex, difficulty), "Question added.");
            return;
        }
        if (!canPreviewChange()) return;
        adminView.chooseEvidence(catalog.get()).ifPresent(evidence ->
                handleAddDraft(text, options, correctIndex, difficulty, evidence.topic(), evidence.sources()));
    }

    public void handleAddDraft(String text, List<String> options, int correctIndex, Difficulty difficulty,
                               TopicId topic, List<SourceRef> refs) {
        runOperation(s -> service.addDraft(s, text, options, correctIndex, difficulty, topic, refs),
                "Question added.");
    }

    @FunctionalInterface private interface Mutation { void apply(AdminSession s); }
    private record OperationResult(List<Question> questions, boolean committed, String error) {}

    private void runOperation(Mutation mutation, String success) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> runOperation(mutation, success)); return;
        }
        if (busy) return;
        if (session == null || !auth.isAuthorized(session)) { adminView.showError("Administrator login required."); return; }
        if (mutation != null && !questionBankLoaded) {
            adminView.showError("Question bank unavailable. Reopen management to reload.");
            return;
        }
        cancelSuggestions();
        AdminSession expected = session;
        long version = ++requestVersion;
        busy = true;
        adminView.setBusy(true);
        adminView.showLoading();
        new SwingWorker<OperationResult, Void>() {
            @Override protected OperationResult doInBackground() {
                boolean committed = false;
                try {
                    if (mutation != null) { mutation.apply(expected); committed = true; }
                    return new OperationResult(service.getQuestions(expected), committed, null);
                } catch (IllegalArgumentException ex) {
                    String message = ex.getMessage();
                    return new OperationResult(null, committed,
                            message == null || message.isBlank() ? "Invalid question data." : message);
                } catch (SecurityException ex) {
                    return new OperationResult(null, committed, "Administrator login required.");
                } catch (StorageException ex) {
                    return new OperationResult(null, committed, "Unable to access the question bank.");
                }
            }
            @Override protected void done() {
                if (version != requestVersion || session != expected) return;
                busy = false;
                adminView.setBusy(false);
                if (!auth.isAuthorized(expected)) { handleLogout(); return; }
                try {
                    OperationResult result = get();
                    if (result.error() != null) {
                        if (result.committed()) {
                            invalidateQuestionBank();
                            adminView.showError(success + " Refresh failed. Reopen management to reload.");
                        } else {
                            if (mutation == null || result.error().contains("Reopen management to reload")) invalidateQuestionBank();
                            adminView.showError(result.error());
                        }
                        return;
                    }
                    displayedQuestions = List.copyOf(result.questions());
                    adminView.setQuestions(displayedQuestions);
                    questionBankLoaded = true;
                    QuestionBankImpact impact = QuestionBankImpact.from(result.questions());
                    if (success != null || !impact.supportsQuestionGames())
                        adminView.showSuccess((success == null ? "" : success + " ") + impact.description());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    invalidateQuestionBank();
                    adminView.showError("Operation interrupted. Reload before retrying.");
                } catch (ExecutionException ex) {
                    invalidateQuestionBank();
                    adminView.showError("Operation status unknown. Reload before retrying.");
                }
            }
        }.execute();
    }

    private void invalidateQuestionBank() {
        questionBankLoaded = false;
        displayedQuestions = List.of();
        adminView.clearQuestions();
    }

}
