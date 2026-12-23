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
    @Test void changingTopicClearsOldPagesAndCancelReturnsNoEvidence() throws Exception {
        var catalog = Model.Bonus.CourseCorpus.loadBundled().catalog();
        SwingUtilities.invokeAndWait(() -> {
            class Editor extends QuestionAdminView {
                boolean accept;
                @Override protected boolean confirmEvidence(JPanel panel) {
                    var topics = find(panel, JComboBox.class, t -> true);
                    var pages = find(panel, JList.class, t -> true);
                    assertEquals(-1, topics.getSelectedIndex());
                    topics.setSelectedIndex(0);
                    pages.setSelectedIndex(0);
                    assertFalse(pages.isSelectionEmpty());
                    topics.setSelectedIndex(1);
                    assertTrue(pages.isSelectionEmpty());
                    pages.setSelectedIndex(0);
                    return accept;
                }
            }
            var editor = new Editor();
            assertTrue(editor.chooseEvidence(catalog).isEmpty());
            editor.accept = true;
            var selection = editor.chooseEvidence(catalog).orElseThrow();
            assertEquals(catalog.selectableTopics().get(1), selection.topic());
            assertEquals(List.of(catalog.sources(selection.topic()).getFirst()), selection.sources());
        });
    }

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

    @Test void sortedRowsPreserveLiteralTextAndSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionAdminView view = new QuestionAdminView();
            Question first = new Question(2, "Plain", List.of("A", "B", "C", "D"),
                    0, Difficulty.EASY);
            Question target = new Question(17, "<html><b>שאלה & טקסט</b>",
                    List.of("א", "<html>ב & ג", "ד", "ה"), 1, Difficulty.HARD);
            view.setQuestions(List.of(first, target));
            JTable table = find(view, JTable.class, t -> true);
            assertNotNull(table);
            table.getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(0, SortOrder.DESCENDING)));
            assertEquals(17, table.getValueAt(0, 0));
            assertEquals(Integer.class, table.getColumnClass(0));
            assertLiteralCell(table, 0, 1, target.getText());
            for (int index = 0; index < 4; index++) {
                assertLiteralCell(table, 0, 3 + index, target.getOptions().get(index));
            }
            assertLiteralCell(table, 0, 7, target.getOptions().get(1));
            assertLiteralCell(table, 1, 1, first.getText());

            table.setRowSelectionInterval(0, 0);
            assertEquals(target.getId(), view.getSelectedQuestionId().orElseThrow());
            assertEquals(target.getText(), view.getQuestionText());
            assertEquals(target.getOptions(), view.getAnswerOptions());
            assertEquals(target.getCorrectOptionIndex(), view.getCorrectIndex());
            assertEquals(target.getDifficulty(), view.getSelectedDifficulty());
            table.clearSelection();
            assertFalse(button(view, "Update").isEnabled());
            assertFalse(button(view, "Delete").isEnabled());
        });
    }

    private static void assertLiteralCell(JTable table, int row, int column, String expected) {
        JLabel cell = assertInstanceOf(JLabel.class,
                table.prepareRenderer(table.getCellRenderer(row, column), row, column));
        assertEquals(expected, cell.getText());
        assertNull(cell.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
    }

    @Test void refreshClearsPriorMessagesForEmptyAndPopulatedBanks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionAdminView view = new QuestionAdminView();
            view.showError("Previous failure");
            JLabel status = find(view, JLabel.class,
                    label -> "Previous failure".equals(label.getToolTipText()));
            assertNotNull(status);
            view.setQuestions(List.of());
            assertNull(status.getToolTipText());
            assertEquals("No questions.", status.getText());

            view.showSuccess("Previous change");
            assertEquals("Previous change", status.getToolTipText());
            view.setQuestions(List.of(new Question(9, "Prompt",
                    List.of("A", "B", "C", "D"), 3, Difficulty.MEDIUM)));
            assertNull(status.getToolTipText());
            assertTrue(status.getText().startsWith("1 "));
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

    @Test void correctMarkerTracksChangesAndLogoutKeepsItsAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionAdminView view = new QuestionAdminView();
            view.setQuestions(List.of(new Question(2, "Example", List.of("A", "B", "C", "D"),
                    0, Difficulty.MEDIUM)));
            find(view, JTable.class, t -> true).setRowSelectionInterval(0, 0);
            JRadioButton first = find(view, JRadioButton.class, b -> "0".equals(b.getActionCommand()));
            JRadioButton last = find(view, JRadioButton.class, b -> "3".equals(b.getActionCommand()));
            var marked = first.getParent().getBackground();
            var plain = last.getParent().getBackground();
            assertNotEquals(marked, plain);
            last.doClick(0);
            assertEquals(3, view.getCorrectIndex());
            assertFalse(first.isSelected());
            assertEquals(plain, first.getParent().getBackground());
            assertEquals(marked, last.getParent().getBackground());
            assertTrue(last.getAccessibleContext().getAccessibleName().contains("Answer 4"));
            view.clearForm();
            assertEquals(plain, last.getParent().getBackground());
            JButton logout = button(view, "Logout");
            int[] calls = {0};
            view.setLogoutAction(() -> calls[0]++);
            view.setBusy(true);
            logout.doClick(0);
            assertEquals(0, calls[0]);
            view.setBusy(false);
            logout.doClick(0);
            assertEquals(1, calls[0]);
        });
    }
}
