package Tests;

import Controller.QuestionAdminController;
import Model.*;
import View.*;
import org.junit.jupiter.api.*;
import javax.swing.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestionAdminControllerTest {
    private MemoryRepository repository;
    private QuestionAdminController controller;
    private AdminLoginView login;
    private TrackingView view;
    private final AtomicInteger adminNavigations = new AtomicInteger(), startNavigations = new AtomicInteger();

    private static class TrackingView extends QuestionAdminView {
        String status = "";
        int rows;
        boolean busy;
        @Override public void setQuestions(List<Question> questions) {
            super.setQuestions(questions); rows = questions.size();
        }
        @Override public void showSuccess(String message) { super.showSuccess(message); status = message; }
        @Override public void showError(String message) { super.showError(message); status = "ERROR:" + message; }
        @Override public void setBusy(boolean busy) { super.setBusy(busy); this.busy = busy; }
        @Override protected boolean confirmDeletion(int id) { return false; }
    }
    @BeforeEach void setUp() throws Exception {
        var auth = auth();
        repository = new MemoryRepository();
        edt(() -> {
            login = new AdminLoginView();
            view = new TrackingView();
            controller = new QuestionAdminController(new QuestionAdminService(repository, auth), auth, login, view);
            controller.setNavigationActions(adminNavigations::incrementAndGet, startNavigations::incrementAndGet);
        });
    }
    @AfterEach void tearDown() throws Exception { edt(controller::handleLogout); }
    private void login() throws Exception {
        edt(() -> controller.handleLogin(TEST_PASSWORD.toCharArray()));
        await(() -> adminNavigations.get() == 1 && !view.busy && view.rows == 2);
    }
    @Test void validLoginNavigatesAndLoads() throws Exception { login(); assertEquals(1, adminNavigations.get()); }
    @Test void invalidLoginStaysOnLogin() throws Exception {
        edt(() -> controller.handleLogin("wrong".toCharArray()));
        await(() -> !controller.isBusy());
        assertEquals(0, adminNavigations.get());
        assertEquals(0, repository.reads);
        login();
    }
    @Test void logoutClearsSensitiveRows() throws Exception {
        login(); edt(controller::handleLogout);
        assertEquals(0, edt(() -> view.rows));
        assertEquals(1, startNavigations.get());
    }
    @Test void showSuccessOnlyAfterCommit() throws Exception {
        login(); edt(() -> controller.handleAddQuestion(question(3)));
        await(() -> !view.busy && view.status.startsWith("Question added."));
        assertEquals(1, repository.writes);
        assertEquals(3, edt(() -> view.rows));
    }
    @Test void failedSaveShowsError() throws Exception {
        login(); repository.failSave = true;
        edt(() -> controller.handleDeleteQuestion(1));
        await(() -> !view.busy && view.status.startsWith("ERROR:"));
        assertEquals(0, repository.writes);
        assertEquals(2, edt(() -> view.rows));
    }
    @Test void deleteCancelDoesNotCallService() throws Exception {
        login();
        edt(() -> {
            JTable table = find(view, JTable.class, t -> true);
            table.setRowSelectionInterval(0, 0);
            button(view, "Delete").doClick();
        });
        assertEquals(0, repository.writes);
    }
    @Test void lateLoginCannotNavigate() throws Exception {
        edt(() -> { controller.handleLogin(TEST_PASSWORD.toCharArray()); controller.handleLogout(); });
        // Wait for a second attempt to complete; obsolete success must not navigate.
        login();
        assertEquals(1, adminNavigations.get());
        assertEquals(1, startNavigations.get());
    }
}
