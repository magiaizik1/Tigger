package Tests;

import Model.Difficulty;
import Model.Question;
import View.QuestionAdminView;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.function.Predicate;
import static org.junit.jupiter.api.Assertions.*;

class QuestionAdminViewTest {
    @Test void removingSelectionClearsEditorAndEnablesOnlyAdd() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionAdminView view = new QuestionAdminView();
            Question q = new Question(1, "Selected question", List.of("A", "B", "C", "D"),
                    2, Difficulty.HARD);
            view.setQuestions(List.of(q));
            JTable table = find(view, JTable.class, t -> true);
            assertNotNull(table);
            table.setRowSelectionInterval(0, 0);
            assertEquals(1, view.getSelectedQuestionId().orElseThrow());
            assertEquals(q.getText(), view.getQuestionText());
            assertEquals(q.getOptions(), view.getAnswerOptions());
            assertEquals(2, view.getCorrectIndex());
            assertEquals(Difficulty.HARD, view.getSelectedDifficulty());
            assertFalse(button(view, "Add").isEnabled());

            table.clearSelection();

            assertTrue(view.getSelectedQuestionId().isEmpty());
            assertEquals("", view.getQuestionText());
            assertEquals(List.of("", "", "", ""), view.getAnswerOptions());
            assertEquals(-1, view.getCorrectIndex());
            assertEquals(Difficulty.values()[0], view.getSelectedDifficulty());
            assertTrue(button(view, "Add").isEnabled());
            assertFalse(button(view, "Update").isEnabled());
            assertFalse(button(view, "Delete").isEnabled());
        });
    }

    private static JButton button(Container root, String text) {
        JButton button = find(root, JButton.class, b -> text.equals(b.getText()));
        assertNotNull(button, "Missing button: " + text);
        return button;
    }

    private static <T extends Component> T find(Container root, Class<T> type, Predicate<T> match) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && match.test(type.cast(child))) return type.cast(child);
            if (child instanceof Container nested) {
                T result = find(nested, type, match);
                if (result != null) return result;
            }
        }
        return null;
    }
}
