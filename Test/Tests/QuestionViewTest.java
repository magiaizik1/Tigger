package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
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

    @Test
    void longAnswersWrapAtNarrowWidthAndStillSubmitOnlyOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger submissions = new AtomicInteger();
            AtomicInteger selected = new AtomicInteger(-1);
            QuestionView view = new QuestionView(index -> {
                selected.set(index);
                submissions.incrementAndGet();
            });
            String longAnswer = "An answer with several words that must remain readable "
                    .repeat(3) + "end of the answer text.";
            assertEquals(188, longAnswer.length());
            List<String> options = List.of("First", longAnswer, "A < B & B > C", "Last");
            view.showQuestion("Choose the correct answer", options);
            layoutAt(view, 780, 300);
            JButton answer = findButton(view, longAnswer);
            JTextArea label = (JTextArea) answer.getComponent(0);
            assertEquals(longAnswer, label.getText());
            assertTrue(label.getLineWrap());
            assertTrue(answer.getHeight() > findButton(view, "First").getHeight());
            assertLastCharacterInside(label);
            int wideHeight = answer.getHeight();

            layoutAt(view, 420, 300);
            assertTrue(answer.getHeight() > wideHeight, "Narrower width must increase wrapped height");
            assertLastCharacterInside(label);
            assertEquals("A < B & B > C", ((JTextArea) findButton(view, options.get(2))
                    .getComponent(0)).getText(), "Answer content is plain text, not HTML");
            assertSame(answer, SwingUtilities.getDeepestComponentAt(answer,
                    label.getX() + 1, label.getY() + 1), "The label must not intercept mouse clicks");
            answer.doClick(0);
            findButton(view, "Last").doClick(0);
            answer.doClick(0);
            assertEquals(1, selected.get());
            assertEquals(1, submissions.get());
        });
    }

    @Test
    void longQuestionAndAnswersScrollWithoutHidingContinueAndResetForNextQuestion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(index -> {});
            String longText = "A deliberately long text that wraps across multiple lines. ".repeat(14);
            view.showQuestion(longText, List.of(longText + "A", longText + "B", longText + "C", longText + "D"));
            layoutAt(view, 500, 220);
            JScrollPane scroll = java.util.Arrays.stream(view.getComponents())
                    .filter(JScrollPane.class::isInstance).map(JScrollPane.class::cast)
                    .findFirst().orElseThrow();
            assertTrue(scroll.getVerticalScrollBar().isVisible());
            assertFalse(scroll.getHorizontalScrollBar().isVisible());
            JButton last = findButton(view, longText + "D");
            assertLastCharacterInside((JTextArea) last.getComponent(0));
            scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum());
            Rectangle visible = scroll.getViewport().getViewRect();
            assertTrue(visible.contains(last.getX() + 1, last.getY() + last.getHeight() - 1),
                    "Scrolling must expose the bottom of the last answer");
            view.showFeedback(true);
            AtomicInteger continued = new AtomicInteger();
            view.showContinue(continued::incrementAndGet);
            layoutAt(view, 500, 220);
            JButton next = findButton(view, "Continue");
            assertTrue(next.isVisible());
            assertTrue(next.getHeight() > 0);
            assertFalse(SwingUtilities.isDescendingFrom(next, scroll), "Continue stays outside the scroll area");
            next.doClick(0);
            next.doClick(0);
            assertEquals(1, continued.get());
            view.showQuestion("New question", List.of("A", "B", "C", "D"));
            layoutAt(view, 500, 220);
            assertEquals(new Point(), scroll.getViewport().getViewPosition());
            assertFalse(scroll.getVerticalScrollBar().isVisible());
            assertTrue(findButton(view, "A").isEnabled());
        });
    }

    private static void assertLastCharacterInside(JTextArea label) {
        try {
            Rectangle end = label.modelToView2D(label.getDocument().getLength()).getBounds();
            assertTrue(end.y + end.height <= label.getHeight(), "The last line must fit inside the answer");
        } catch (javax.swing.text.BadLocationException e) {
            throw new AssertionError(e);
        }
    }

    private static void layoutAt(QuestionView view, int width, int height) {
        view.setSize(width, height);
        // Lay out the viewport and then its width-dependent rows before painting.
        for (int pass = 0; pass < 3; pass++) layoutTree(view);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { view.printAll(graphics); } finally { graphics.dispose(); }
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested) layoutTree(nested);
        }
    }

}
