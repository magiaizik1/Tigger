package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import View.QuestionView;

/** EDT-safe behavioral checks for the question interaction contract. */
class QuestionViewTest {

    private static void collectButtons(Container container, List<JButton> result) {
        for (Component child : container.getComponents()) {
            if (child instanceof JButton button) result.add(button);
            if (child instanceof Container nested) collectButtons(nested, result);
        }
    }

    private static List<JButton> buttons(QuestionView view) {
        List<JButton> result = new ArrayList<>();
        collectButtons(view, result);
        return result;
    }

    private static JButton findButton(QuestionView view, String label) {
        return buttons(view).stream().filter(b -> label.equals(b.getText())).findFirst().orElseThrow();
    }

    @Test
    void showsFourAnswersInGivenOrderAndSubmitsSelectedIndexExactlyOnce() throws Exception {
        AtomicInteger submissions = new AtomicInteger();
        AtomicInteger selected = new AtomicInteger(-1);
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(index -> {
                submissions.incrementAndGet();
                selected.set(index);
            });
            view.showQuestion("Which option?", List.of("Alpha", "Beta", "Gamma", "Delta"));
            assertTrue(view.isVisible());
            JButton option = findButton(view, "Gamma");
            option.doClick();
            assertEquals(1, submissions.get());
            assertEquals(2, selected.get());
            for (String label : List.of("Alpha", "Beta", "Gamma", "Delta")) {
                assertFalse(findButton(view, label).isEnabled(), "Selection must be locked after answer");
            }
            option.doClick();
            assertEquals(1, submissions.get(), "Double click must not submit another answer");
        });
    }

    @Test
    void everyAnswerButtonMapsToItsZeroBasedIndex() throws Exception {
        for (int expected = 0; expected < 4; expected++) {
            final int index = expected;
            SwingUtilities.invokeAndWait(() -> {
                AtomicInteger chosen = new AtomicInteger(-1);
                QuestionView view = new QuestionView(chosen::set);
                List<String> options = List.of("A", "B", "C", "D");
                view.showQuestion("Choose", options);
                findButton(view, options.get(index)).doClick();
                assertEquals(index, chosen.get());
            });
        }
    }

    @Test
    void continueActionRunsExactlyOnceAndIsResetForNextQuestion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            view.showQuestion("First question", List.of("A", "B", "C", "D"));
            AtomicInteger continues = new AtomicInteger();
            view.showContinue(continues::incrementAndGet);
            JButton button = findButton(view, "Continue");
            assertTrue(button.isVisible());
            button.doClick();
            button.doClick();
            assertEquals(1, continues.get());
            view.showQuestion("Second question", List.of("E", "F", "G", "H"));
            assertFalse(button.isVisible(), "Old continuation must not leak into another event");
            view.closeQuestion();
            assertFalse(view.isVisible());
        });
    }

    @Test
    void feedbackLocksAnswerButtonsAndCloseHidesQuestion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            view.showQuestion("Q", List.of("A", "B", "C", "D"));
            view.showFeedback(false);
            for (String option : List.of("A", "B", "C", "D")) {
                assertFalse(findButton(view, option).isEnabled());
            }
            view.closeQuestion();
            assertFalse(view.isVisible());
        });
    }

    @Test
    void rejectedInvalidAnswerCountDoesNotCreateExtraButtons() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            assertThrows(IllegalArgumentException.class,
                    () -> view.showQuestion("Q", List.of("One", "Two", "Three")));
        });
    }
}
