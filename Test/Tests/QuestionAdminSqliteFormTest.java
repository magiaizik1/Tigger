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
}
