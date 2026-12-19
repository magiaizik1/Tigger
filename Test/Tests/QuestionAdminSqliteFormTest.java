package Tests;

import Controller.QuestionAdminController;
import Controller.QuestionAdminControllerTestAccess;
import Model.*;
import View.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestionAdminSqliteFormTest {
    @TempDir Path directory;

    private static final class TestView extends QuestionAdminView {
        boolean allowDelete;
        boolean allowImpact;
        int impactPrompts;
        String status = "";
        @Override protected boolean confirmDeletion(int id) { return allowDelete; }
        @Override public boolean confirmBankImpact(String description) {
            impactPrompts++;
            return allowImpact;
        }
        @Override public void showSuccess(String message) {
            super.showSuccess(message);
            status = message;
        }
        @Override public void showError(String message) {
            super.showError(message);
            status = "ERROR: " + message;
        }
    }

    private static <T extends Component> List<T> components(Container root, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) result.add(type.cast(child));
            if (child instanceof Container nested) result.addAll(components(nested, type));
        }
        return result;
    }

    private static void selectId(TestView view, int id) {
        JTable table = find(view, JTable.class, t -> true);
        for (int row = 0; row < table.getRowCount(); row++) {
            if (Integer.valueOf(id).equals(table.getValueAt(row, 0))) {
                table.setRowSelectionInterval(row, row);
                assertEquals(id, view.getSelectedQuestionId().orElseThrow());
                return;
            }
        }
        fail("Missing question ID " + id);
    }

    private static Question read(Path database, int id) {
        return new SqliteQuestionRepository(database).loadAll().stream()
                .filter(q -> q.getId() == id).findFirst().orElseThrow();
    }

    @Test void realFormActionsPersistAndLogoutRevokesSession() throws Exception {
        Path database = directory.resolve("questions.db");
        var repository = new SqliteQuestionRepository(database);
        List<Question> seed = new ArrayList<>();
        for (int id = 1; id <= 30; id++) {
            seed.add(new Question(id, "Seed " + id, List.of("A", "B", "C", "D"),
                    0, Difficulty.values()[id % 3]));
        }
        repository.initializeIfFirstRun(seed);
        var authentication = auth();
        var session = new AtomicReference<AdminSession>();
        var navigation = new AtomicInteger();
        var start = new AtomicInteger();
        var login = edt(AdminLoginView::new);
        var view = edt(TestView::new);
        var controller = edt(() -> {
            var result = QuestionAdminControllerTestAccess.create(
                    new QuestionAdminService(repository, authentication), authentication,
                    login, view, password -> {
                        var authenticated = authentication.authenticate(password);
                        authenticated.ifPresent(session::set);
                        return authenticated;
                    });
            result.setNavigationActions(navigation::incrementAndGet, start::incrementAndGet);
            return result;
        });

        try {
            edt(() -> {
                find(login, JPasswordField.class, f -> true).setText(TEST_PASSWORD);
                button(login, "LOGIN").doClick();
            });
            await(() -> navigation.get() == 1 && !controller.isBusy()
                    && find(view, JTable.class, t -> true).getRowCount() == 30);

            edt(() -> {
                find(view, JTextArea.class, t -> true).setText("Added through form");
                var fields = components(view, JTextField.class);
                assertEquals(4, fields.size());
                for (int i = 0; i < 4; i++) fields.get(i).setText("Option " + i);
                components(view, JRadioButton.class).get(2).doClick();
                find(view, JComboBox.class, b -> true).setSelectedItem(Difficulty.HARD);
                button(view, "Add").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question added."));
            Question added = read(database, 31);
            assertEquals("Added through form", added.getText());
            assertEquals(Difficulty.HARD, added.getDifficulty());
            assertEquals(2, added.getCorrectOptionIndex());
            assertEquals(List.of("Option 0", "Option 1", "Option 2", "Option 3"), added.getOptions());

            edt(() -> {
                JTable table = find(view, JTable.class, t -> true);
                table.getRowSorter().toggleSortOrder(0);
                table.getRowSorter().toggleSortOrder(0);
                assertEquals(31, table.getValueAt(0, 0));
                selectId(view, 31);
                find(view, JTextArea.class, t -> true).setText("Edited after sorting");
                button(view, "Update").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question updated."));
            assertEquals("Edited after sorting", read(database, 31).getText());
            assertEquals("Seed 1", read(database, 1).getText());

            edt(() -> {
                selectId(view, 31);
                view.allowDelete = false;
                button(view, "Delete").doClick();
                assertFalse(controller.isBusy());
            });
            assertEquals(31, new SqliteQuestionRepository(database).loadAll().size());

            edt(() -> {
                view.allowDelete = true;
                button(view, "Delete").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question deleted."));
            assertEquals(30, new SqliteQuestionRepository(database).loadAll().size());
            assertEquals(0, edt(() -> view.impactPrompts).intValue());

            edt(() -> {
                selectId(view, 1);
                view.allowImpact = false;
                button(view, "Delete").doClick();
                assertFalse(controller.isBusy());
                assertEquals(1, view.impactPrompts);
            });
            assertEquals(30, new SqliteQuestionRepository(database).loadAll().size());

            edt(() -> {
                selectId(view, 1);
                view.allowImpact = true;
                button(view, "Delete").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question deleted."));
            assertEquals(29, new SqliteQuestionRepository(database).loadAll().size());
            assertEquals(2, edt(() -> view.impactPrompts).intValue());

            edt(() -> button(view, "Logout").doClick());
            assertEquals(1, start.get());
            assertFalse(authentication.isAuthorized(session.get()));
            edt(() -> {
                assertEquals(0, find(view, JTable.class, t -> true).getRowCount());
                assertFalse(button(view, "Add").isEnabled());
                assertFalse(button(view, "Update").isEnabled());
                assertFalse(button(view, "Delete").isEnabled());
                controller.handleDeleteQuestion(1);
                assertFalse(controller.isBusy());
            });
            assertEquals(29, new SqliteQuestionRepository(database).loadAll().size());
        } finally {
            edt(controller::handleLogout);
        }
    }
    private static List<List<Object>> contents(Path database) {
        return new SqliteQuestionRepository(database).loadAll().stream()
                .map(q -> List.<Object>of(q.getId(), q.getText(), q.getDifficulty(),
                        q.getOptions(), q.getCorrectOptionIndex())).toList();
    }

    private static void fillDraft(TestView view, String text, List<String> answers, Difficulty level) {
        view.clearForm();
        find(view, JTextArea.class, t -> true).setText(text);
        var fields = components(view, JTextField.class);
        for (int i = 0; i < 4; i++) fields.get(i).setText(answers.get(i));
        components(view, JRadioButton.class).get(0).doClick();
        find(view, JComboBox.class, b -> true).setSelectedItem(level);
    }

    @Test void invalidUnicodeDraftsNeverWriteAndStaleUpdateRequiresReload() throws Exception {
        Path database = directory.resolve("invalid-and-stale.db");
        var repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(
                new Question(1, "Original", List.of("A", "B", "C", "D"), 0, Difficulty.EASY)));
        var authentication = auth();
        var login = edt(AdminLoginView::new);
        var view = edt(TestView::new);
        var controller = edt(() -> QuestionAdminControllerTestAccess.create(
                new QuestionAdminService(repository, authentication), authentication,
                login, view, authentication::authenticate));
        try {
            edt(() -> {
                find(login, JPasswordField.class, f -> true).setText(TEST_PASSWORD);
                button(login, "LOGIN").doClick();
            });
            await(() -> !controller.isBusy() && find(view, JTable.class, t -> true).getRowCount() == 1);
            var before = contents(database);
            List<List<String>> invalidAnswers = List.of(
                    List.of("A", "B", "C", "D"),
                    List.of("A", "\u00A0", "C", "D"),
                    List.of("First", "\u202FFIRST\u00A0", "C", "D"),
                    List.of("A", "\u200E", "C", "D"),
                    List.of("A", "A\u200B", "C", "D"),
                    List.of("A", "B", "C", "D"));
            for (int i = 0; i < invalidAnswers.size(); i++) {
                int index = i;
                edt(() -> {
                    view.status = "";
                    fillDraft(view, index == 0 ? "\u2003\u00A0" : index == 5 ? "\u200B" : "Valid question?",
                            invalidAnswers.get(index), Difficulty.EASY);
                    button(view, "Add").doClick();
                });
                await(() -> !controller.isBusy() && view.status.startsWith("ERROR:"));
                assertEquals(before, contents(database), "Invalid form submission " + index);
            }

            var original = read(database, 1);
            var replacement = new Question(1, "Changed elsewhere", List.of("W", "X", "Y", "Z"),
                    2, Difficulty.EASY);
            new SqliteQuestionRepository(database).replaceQuestion(original, replacement);
            var current = contents(database);
            edt(() -> {
                selectId(view, 1);
                view.status = "";
                find(view, JTextArea.class, t -> true).setText("Stale form edit");
                button(view, "Update").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("ERROR:"));
            edt(() -> {
                assertTrue(view.status.contains("reload"));
                assertNotNull(find(view, JLabel.class,
                        label -> label.getText() != null && label.getText().contains("reload")));
                assertFalse(button(view, "Update").isEnabled());
                assertFalse(button(view, "Delete").isEnabled());
            });
            assertEquals(current, contents(database));
        } finally {
            edt(controller::handleLogout);
        }
    }

    @Test void lastDifficultyChangeRequiresConfirmationAndRepairDoesNot() throws Exception {
        Path database = directory.resolve("levels.db");
        var repository = new SqliteQuestionRepository(database);
        var seed = new ArrayList<Question>();
        for (int id = 1; id <= 30; id++) {
            seed.add(new Question(id, "Seed " + id, List.of("A", "B", "C", "D"), 0,
                    id == 1 ? Difficulty.HARD : id == 2 ? Difficulty.EASY : Difficulty.MEDIUM));
        }
        repository.initializeIfFirstRun(seed);
        var authentication = auth();
        var login = edt(AdminLoginView::new);
        var view = edt(TestView::new);
        var controller = edt(() -> QuestionAdminControllerTestAccess.create(
                new QuestionAdminService(repository, authentication), authentication,
                login, view, authentication::authenticate));
        try {
            edt(() -> {
                find(login, JPasswordField.class, f -> true).setText(TEST_PASSWORD);
                button(login, "LOGIN").doClick();
            });
            await(() -> !controller.isBusy() && find(view, JTable.class, t -> true).getRowCount() == 30);
            var before = contents(database);
            edt(() -> {
                selectId(view, 1);
                find(view, JComboBox.class, b -> true).setSelectedItem(Difficulty.MEDIUM);
                view.allowImpact = false;
                button(view, "Update").doClick();
                assertFalse(controller.isBusy());
                assertEquals(1, view.impactPrompts);
            });
            assertEquals(before, contents(database));
            edt(() -> {
                view.allowImpact = true;
                button(view, "Update").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question updated."));
            assertEquals(Difficulty.MEDIUM, read(database, 1).getDifficulty());
            assertEquals(2, edt(() -> view.impactPrompts).intValue());
            var questions = new QuestionService(repository, new java.util.Random(1));
            assertDoesNotThrow(() -> questions.validateRepositoryForGame(Difficulty.EASY));
            assertThrows(StorageException.class, () -> questions.validateRepositoryForGame(Difficulty.MEDIUM));
            assertThrows(StorageException.class, () -> questions.validateRepositoryForGame(Difficulty.HARD));

            edt(() -> {
                selectId(view, 1);
                find(view, JComboBox.class, b -> true).setSelectedItem(Difficulty.HARD);
                view.allowImpact = false;
                button(view, "Update").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question updated."));
            assertEquals(2, edt(() -> view.impactPrompts).intValue());
            assertEquals(before, contents(database));

            edt(() -> {
                selectId(view, 3);
                view.allowDelete = true;
                view.allowImpact = true;
                button(view, "Delete").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question deleted."));
            assertEquals(29, contents(database).size());
            edt(() -> {
                view.allowImpact = false;
                fillDraft(view, "Repair", List.of("A", "B", "C", "D"), Difficulty.MEDIUM);
                button(view, "Add").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question added."));
            assertEquals(30, contents(database).size());
            assertEquals(3, edt(() -> view.impactPrompts).intValue());
            assertDoesNotThrow(() -> questions.validateRepositoryForGame(Difficulty.MEDIUM));
            assertDoesNotThrow(() -> questions.validateRepositoryForGame(Difficulty.HARD));
        } finally {
            edt(controller::handleLogout);
        }
    }


    @Test void reachingThirtyWithoutAllLevelsStillRequiresRepair() throws Exception {
        Path database = directory.resolve("count-and-level-repair.db");
        var repository = new SqliteQuestionRepository(database);
        List<Question> seed = new ArrayList<>();
        for (int id = 1; id <= 29; id++) {
            seed.add(new Question(id, "Seed " + id, List.of("A", "B", "C", "D"), id % 4,
                    id == 1 ? Difficulty.EASY : Difficulty.MEDIUM));
        }
        repository.initializeIfFirstRun(seed);
        List<List<Object>> initial = contents(database);
        assertEquals(29, initial.size());
        assertGameReadiness(database, false);

        var authentication = auth();
        var login = edt(AdminLoginView::new);
        var view = edt(TestView::new);
        var controller = edt(() -> QuestionAdminControllerTestAccess.create(
                new QuestionAdminService(repository, authentication), authentication,
                login, view, authentication::authenticate));
        try {
            edt(() -> {
                find(login, JPasswordField.class, f -> true).setText(TEST_PASSWORD);
                button(login, "LOGIN").doClick();
            });
            await(() -> !controller.isBusy()
                    && find(view, JTable.class, t -> true).getRowCount() == 29
                    && view.status.contains("29 / 30")
                    && view.status.contains("Missing levels: HARD"));
            assertTrue(edt(() -> view.status.contains("MEDIUM and HARD cannot start")));
            assertEquals(initial, contents(database));

            List<String> options = List.of("First", "Second", "Third", "Fourth");
            edt(() -> {
                view.allowImpact = false;
                view.status = "";
                fillDraft(view, "Count repaired", options, Difficulty.MEDIUM);
                button(view, "Add").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question added."));
            List<List<Object>> afterAddition = new ArrayList<>(initial);
            afterAddition.add(List.of(30, "Count repaired", Difficulty.MEDIUM, options, 0));
            assertEquals(afterAddition, contents(database));
            assertGameReadiness(database, false);
            edt(() -> {
                assertEquals(30, find(view, JTable.class, t -> true).getRowCount());
                assertEquals(0, view.impactPrompts, "Improving count must not require confirmation");
                assertTrue(view.status.contains("30 / 30"));
                assertTrue(view.status.contains("Missing levels: HARD"));
                assertTrue(view.status.contains("MEDIUM and HARD cannot start"));
                assertTrue(view.status.contains("EASY remains available"));
                selectId(view, 30);
                view.status = "";
                find(view, JComboBox.class, b -> true).setSelectedItem(Difficulty.HARD);
                button(view, "Update").doClick();
            });
            await(() -> !controller.isBusy() && view.status.startsWith("Question updated."));
            List<List<Object>> repaired = new ArrayList<>(initial);
            repaired.add(List.of(30, "Count repaired", Difficulty.HARD, options, 0));
            assertEquals(repaired, contents(database), "Only the intended difficulty may change");
            assertGameReadiness(database, true);
            edt(() -> {
                assertEquals(30, find(view, JTable.class, t -> true).getRowCount());
                assertEquals(0, view.impactPrompts, "Restoring a missing level must not require confirmation");
                assertTrue(view.status.contains("30 / 30"));
                assertTrue(view.status.contains("Missing levels: none"));
                assertFalse(view.status.contains("cannot start"));
            });
        } finally {
            edt(controller::handleLogout);
        }
    }

    private static void assertGameReadiness(Path database, boolean ready) {
        // Reopen the actual SQLite database rather than relying on the controller's cache.
        var reopened = new SqliteQuestionRepository(database);
        var questions = new QuestionService(reopened, new java.util.Random(1));
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = new BoardGenerator(new java.util.Random(1)).createBoard(difficulty);
            if (difficulty == Difficulty.EASY) {
                assertDoesNotThrow(() -> questions.validateRepositoryForGame(difficulty));
                assertTrue(questions.loadValidatedQuestionsForGame(board).isEmpty());
            } else if (ready) {
                assertDoesNotThrow(() -> questions.validateRepositoryForGame(difficulty));
                assertEquals(30, questions.loadValidatedQuestionsForGame(board).size());
            } else {
                assertThrows(StorageException.class, () -> questions.validateRepositoryForGame(difficulty));
                assertThrows(StorageException.class, () -> questions.loadValidatedQuestionsForGame(board));
            }
        }
    }
}
