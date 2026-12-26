package Tests;

import Controller.QuestionAdminController;
import Controller.QuestionAdminControllerTestAccess;
import Model.*;
import View.*;
import org.junit.jupiter.api.*;
import javax.swing.*;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicInteger;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestionAdminControllerTest {
    private MemoryRepository repository;
    private ControlledRepository controlledRepository;
    private AdminAuthService auth;
    private QuestionAdminController controller;
    private AdminLoginView login;
    private TrackingView view;
    private final AtomicInteger adminNavigations = new AtomicInteger(), startNavigations = new AtomicInteger();

    private static class TrackingView extends QuestionAdminView {
        String status = "";
        int rows;
        boolean busy;
        boolean approveImpact;
        int impactPrompts;
        @Override public void setQuestions(List<Question> questions) {
            super.setQuestions(questions); rows = questions.size();
        }
        @Override public void showSuccess(String message) { super.showSuccess(message); status = message; }
        @Override public void showError(String message) { super.showError(message); status = "ERROR:" + message; }
        @Override public void setBusy(boolean busy) { super.setBusy(busy); this.busy = busy; }
        @Override protected boolean confirmDeletion(int id) { return false; }
        @Override
        public boolean confirmBankImpact(String description) {
            impactPrompts++;
            return approveImpact;
        }
    }
    /** Adds deterministic blocking/failure points without changing the shared fixture. */
    private static final class ControlledRepository implements QuestionRepository {
        final MemoryRepository delegate;
        final AtomicInteger attempts = new AtomicInteger();
        volatile CountDownLatch saveEntered, releaseSave;
        volatile boolean failRefreshAfterCommit;
        volatile boolean rejectSaveWithoutMessage;

        ControlledRepository(MemoryRepository delegate) { this.delegate = delegate; }
        @Override public List<Question> loadAll() {
            if (failRefreshAfterCommit && delegate.writes > 0)
                throw new StorageException("Refresh failed after commit");
            return delegate.loadAll();
        }
        @Override public void saveAll(List<Question> questions) {
            attempts.incrementAndGet();
            CountDownLatch entered = saveEntered, release = releaseSave;
            if (entered != null && release != null) {
                entered.countDown();
                awaitLatch(release);
            }
            if (rejectSaveWithoutMessage) throw new IllegalArgumentException();
            delegate.saveAll(questions);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS))
                throw new AssertionError("Timed out waiting for controlled operation");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    @BeforeEach void setUp() throws Exception {
        auth = auth();
        repository = new MemoryRepository();
        controlledRepository = new ControlledRepository(repository);
        createController(auth::authenticate);
    }

    private void createController(Function<char[], Optional<AdminSession>> authenticate) throws Exception {
        edt(() -> {
            login = new AdminLoginView();
            view = new TrackingView();
            controller = QuestionAdminControllerTestAccess.create(
                    new QuestionAdminService(controlledRepository, auth), auth, login, view, authenticate);
            controller.setNavigationActions(adminNavigations::incrementAndGet, startNavigations::incrementAndGet);
        });
    }
    @AfterEach void tearDown() throws Exception { edt(controller::handleLogout); }
    private void login() throws Exception {
        edt(() -> controller.handleLogin(TEST_PASSWORD.toCharArray()));
        await(() -> adminNavigations.get() == 1 && !view.busy && view.rows == 2);
    }
    @Test void duplicateSubmissionAndLogoutCannotInterruptAnInFlightCommit() throws Exception {
        login();
        controlledRepository.saveEntered = new CountDownLatch(1);
        controlledRepository.releaseSave = new CountDownLatch(1);
        try {
            edt(() -> controller.handleAddQuestion(question(3)));
            awaitLatch(controlledRepository.saveEntered);
            edt(() -> {
                controller.handleAddQuestion(question(3));
                controller.handleLogout();
                assertTrue(controller.isStorageBusy());
                assertEquals(0, startNavigations.get());
                assertEquals(1, controlledRepository.attempts.get());
            });
        } finally {
            controlledRepository.releaseSave.countDown();
        }
        await(() -> !controller.isBusy() && view.rows == 3);
        edt(() -> {
            controller.handleLogout();
            controller.handleAddQuestion(question(4));
            assertFalse(controller.isBusy());
            assertEquals(0, view.rows);
            assertEquals(1, startNavigations.get());
        });
        assertEquals(1, controlledRepository.attempts.get());
        assertEquals(1, repository.writes);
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
        login();
        controlledRepository.saveEntered = new CountDownLatch(1);
        controlledRepository.releaseSave = new CountDownLatch(1);
        try {
            edt(() -> controller.handleAddQuestion(question(3)));
            awaitLatch(controlledRepository.saveEntered);
            edt(() -> {
                assertTrue(view.busy);
                assertFalse(view.status.startsWith("Question added."));
                assertFalse(button(view, "Add").isEnabled());
                assertEquals(0, repository.writes);
                assertEquals(2, view.rows);
            });
        } finally {
            controlledRepository.releaseSave.countDown();
        }
        await(() -> !view.busy && view.status.startsWith("Question added."));
        assertEquals(1, repository.writes);
        assertEquals(3, edt(() -> view.rows));
    }
    @Test void failedSaveShowsError() throws Exception {
        login();
        List<Question> original = repository.data;
        repository.failSave = true;
        edt(() -> {
            view.approveImpact = true;
            controller.handleDeleteQuestion(1);
        });
        await(() -> !view.busy && view.status.startsWith("ERROR:"));
        assertEquals(1, edt(() -> view.impactPrompts));
        assertEquals(1, controlledRepository.attempts.get());
        assertEquals("ERROR:Unable to access the question bank.", edt(() -> view.status));
        assertEquals(original, repository.data);
        assertEquals(0, repository.writes);
        assertEquals(2, edt(() -> view.rows));
    }
    @Test void decliningBankImpactKeepsTheBankEditable() throws Exception {
        login();
        List<Question> original = repository.data;
        edt(() -> {
            controller.handleDeleteQuestion(1);
            assertEquals(1, view.impactPrompts);
            assertFalse(controller.isBusy());
            assertTrue(button(view, "Add").isEnabled());
            assertEquals(2, view.rows);
        });
        assertEquals(0, controlledRepository.attempts.get());
        assertEquals(0, repository.writes);
        assertEquals(original, repository.data);
    }

    @Test void deleteCancelDoesNotCallService() throws Exception {
        login();
        edt(() -> {
            JTable table = find(view, JTable.class, t -> true);
            table.setRowSelectionInterval(0, 0);
            button(view, "Delete").doClick();
            assertEquals(0, view.impactPrompts);
            assertFalse(controller.isBusy());
        });
        assertEquals(0, repository.writes);
    }
    @Test void postCommitRefreshFailureBlocksMutationsUntilReload() throws Exception {
        login();
        controlledRepository.failRefreshAfterCommit = true;
        edt(() -> controller.handleAddQuestion(question(3)));
        await(() -> !view.busy && view.status.contains("Refresh failed"));
        assertEquals(1, repository.writes);
        assertEquals(3, repository.data.size());
        edt(() -> {
            assertEquals(0, view.rows);
            assertFalse(button(view, "Add").isEnabled());
            assertFalse(button(view, "Update").isEnabled());
            assertFalse(button(view, "Delete").isEnabled());
            assertTrue(button(view, "Logout").isEnabled());

            // Controller entry points must also reject mutations without a valid snapshot.
            controller.handleAddQuestion(question(4));
            controller.handleAddDraft("Draft", List.of("A", "B", "C", "D"), 1, Difficulty.EASY);
            controller.handleUpdateQuestion(question(1));
            controller.handleDeleteQuestion(1);
            assertFalse(controller.isBusy());
            assertEquals(1, repository.writes);
        });

        controlledRepository.failRefreshAfterCommit = false;
        edt(controller::refreshQuestions);
        await(() -> !view.busy && view.rows == 3);
        assertTrue(edt(() -> button(view, "Add").isEnabled()));
        edt(() -> controller.handleAddQuestion(question(4)));
        await(() -> !view.busy && view.rows == 4);
        assertEquals(2, repository.writes);
    }

    @Test void validationFailureWithoutMessageStillShowsError() throws Exception {
        login();
        controlledRepository.rejectSaveWithoutMessage = true;
        edt(() -> controller.handleAddQuestion(question(3)));
        await(() -> !view.busy && view.status.startsWith("ERROR:"));
        assertEquals(0, repository.writes);
        assertEquals(2, edt(() -> view.rows));
        assertTrue(edt(() -> button(view, "Add").isEnabled()));
    }

    @Test void lateLoginCannotNavigate() throws Exception {
        CountDownLatch authenticated = new CountDownLatch(1);
        CountDownLatch releaseResult = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        AtomicReference<AdminSession> obsolete = new AtomicReference<>();
        createController(password -> {
            Optional<AdminSession> result = auth.authenticate(password);
            if (first.getAndSet(false)) {
                obsolete.set(result.orElseThrow());
                authenticated.countDown();
                awaitLatch(releaseResult);
            }
            return result;
        });
        try {
            edt(() -> controller.handleLogin(TEST_PASSWORD.toCharArray()));
            awaitLatch(authenticated);
            assertNotNull(obsolete.get());
            assertTrue(obsolete.get().isAuthenticated());
            edt(controller::handleLogout);
            assertEquals(0, adminNavigations.get());
            assertEquals(1, startNavigations.get());
        } finally {
            releaseResult.countDown();
        }

        // The first authentication succeeded but its result was released only
        // after logout. Wait for the obsolete session to actually be revoked.
        await(() -> !obsolete.get().isAuthenticated());
        assertEquals(0, adminNavigations.get());
        assertEquals(0, repository.reads);
        login();
        assertEquals(1, adminNavigations.get());
        assertEquals(1, startNavigations.get());
    }
}
