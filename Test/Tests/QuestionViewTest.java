package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.KeyStroke;
import Model.BonusContracts.QuestionDto;
import Model.BonusContracts.AnswerDto;
import Model.Difficulty;
import Model.TopicId;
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

    @Test
    void tutorRequiresConfirmedAnswerAndUsesOnlyItsEventId() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<UUID> requested = new ArrayList<>();
            AtomicInteger answers = new AtomicInteger();
            QuestionView view = new QuestionView(index -> answers.incrementAndGet());
            view.setTutorAction(requested::add);
            view.setTopicLabeler(topic -> "Course reviews");
            view.showQuestion(bonusQuestion(10));
            JButton tutor = findButton(view, "Ask Tutor");
            JTextArea topic = (JTextArea) named(view, "question.topic");
            assertEquals("Topic: Course reviews", topic.getText());
            assertTrue(topic.isVisible());
            assertTrue(!tutor.isVisible() && !tutor.isEnabled());
            tutor.doClick(0);
            findButton(view, "B").doClick(0);
            assertEquals(1, answers.get());
            assertFalse(tutor.isEnabled(), "Submitting is not yet confirmation");
            assertTrue(requested.isEmpty());
            view.showAnswerFeedback(new AnswerDto(11, 1, 2, false, -1), UUID.randomUUID());
            assertFalse(tutor.isEnabled(), "Feedback for another question must be ignored");
            UUID confirmed = UUID.randomUUID();
            view.showAnswerFeedback(new AnswerDto(10, 1, 2, false, -1), confirmed);
            assertTrue(tutor.isVisible());
            assertTrue(tutor.isEnabled());
            assertEquals("Incorrect answer", ((JLabel) named(view, "question.feedback")).getText());
            assertEquals("Correct option", findButton(view, "C").getAccessibleContext().getAccessibleDescription());
            assertEquals("Your selection, incorrect", findButton(view, "B").getAccessibleContext().getAccessibleDescription());
            view.showAnswerFeedback(new AnswerDto(10, 1, 2, false, -1), UUID.randomUUID());
            tutor.doClick(0);
            assertEquals(List.of(confirmed), requested);
            assertEquals(1, answers.get());
        });
    }

    @Test
    void bonusResetAndLegacyQuestionInvalidateTutorAndOldFeedback() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<UUID> requested = new ArrayList<>();
            QuestionView view = new QuestionView(i -> {});
            view.setTutorAction(requested::add);
            view.showQuestion(bonusQuestion(1));
            view.showAnswerFeedback(new AnswerDto(1, 0, 0, true, 1), UUID.randomUUID());
            JButton tutor = findButton(view, "Ask Tutor");
            assertTrue(tutor.isEnabled());
            assertEquals("Correct answer", ((JLabel) named(view, "question.feedback")).getText());
            view.resetBonusQuestion();
            assertFalse(tutor.isVisible());
            assertFalse(named(view, "question.topic").isVisible());
            tutor.doClick(0);
            assertTrue(requested.isEmpty());
            view.showQuestion("Legacy", List.of("A", "B", "C", "D"), 1);
            view.showFeedback(true);
            assertFalse(tutor.isVisible());
            assertEquals("Correct option", findButton(view, "B").getAccessibleContext().getAccessibleDescription());
            view.showQuestion(bonusQuestion(2));
            assertNull(findButton(view, "B").getAccessibleContext().getAccessibleDescription());
            view.showAnswerFeedback(new AnswerDto(1, 0, 0, true, 1), UUID.randomUUID());
            assertFalse(tutor.isEnabled());
            UUID event = UUID.randomUUID();
            view.showAnswerFeedback(new AnswerDto(2, 0, 0, true, 1), event);
            tutor.doClick(0);
            assertEquals(List.of(event), requested);
            view.closeQuestion();
            tutor.doClick(0);
            assertEquals(List.of(event), requested);
        });
    }

    @Test
    void bonusKeyboardShortcutSubmitsOnlyOnceAndIsRemovedOnLegacyQuestion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<Integer> answers = new ArrayList<>();
            QuestionView view = new QuestionView(answers::add);
            view.showQuestion(bonusQuestion(1));
            KeyStroke key = KeyStroke.getKeyStroke(KeyEvent.VK_3, 0);
            Object binding = view.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(key);
            assertNotNull(binding);
            var action = view.getActionMap().get(binding);
            action.actionPerformed(new ActionEvent(view, ActionEvent.ACTION_PERFORMED, "3"));
            action.actionPerformed(new ActionEvent(view, ActionEvent.ACTION_PERFORMED, "3"));
            assertEquals(List.of(2), answers);
            view.showQuestion("Legacy", List.of("A", "B", "C", "D"));
            assertNull(view.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(key));
            action.actionPerformed(new ActionEvent(view, ActionEvent.ACTION_PERFORMED, "3"));
            assertEquals(List.of(2), answers);
        });
    }

    @Test
    void doubledTextKeepsLongAnswersScrollableAndTutorReachable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            view.setTutorAction(id -> {});
            String longText = "A long option that needs to wrap even with doubled font size. ".repeat(10);
            view.showQuestion(new QuestionDto(4, TopicId.REVIEWS, Difficulty.EASY,
                    "A long question. ".repeat(25), List.of("A", longText, "C", "D")));
            scaleFonts(view);
            layoutAt(view, 420, 360);
            JButton answer = findButton(view, longText);
            JTextArea wrapped = (JTextArea) answer.getComponent(0);
            assertLastCharacterInside(wrapped);
            JScrollPane scroll = (JScrollPane) java.util.Arrays.stream(view.getComponents())
                    .filter(JScrollPane.class::isInstance).findFirst().orElseThrow();
            assertTrue(scroll.getVerticalScrollBar().isVisible());
            assertFalse(scroll.getHorizontalScrollBar().isVisible());
            view.showAnswerFeedback(new AnswerDto(4, 1, 1, true, 2), UUID.randomUUID());
            view.showContinue(() -> {});
            layoutAt(view, 420, 360);
            JButton tutor = findButton(view, "Ask Tutor");
            JButton next = findButton(view, "Continue");
            assertTrue(tutor.isVisible() && tutor.getHeight() > 0);
            assertTrue(next.isVisible() && next.getHeight() > 0);
            assertTrue(tutor.getWidth() >= tutor.getPreferredSize().width);
            assertTrue(next.getWidth() >= next.getPreferredSize().width);
            JLabel mark = (JLabel) answer.getComponent(1);
            assertTrue(mark.getWidth() >= mark.getFontMetrics(mark.getFont()).stringWidth(mark.getText()));
            assertTrue(mark.getHeight() >= mark.getFontMetrics(mark.getFont()).getHeight());
            assertTrue(scroll.getViewport().getHeight() > 0);
        });
    }

    @Test
    void tutorButtonRequiresAnInstalledCallbackEvenAfterConfirmedFeedback() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            view.showQuestion(bonusQuestion(1));
            UUID event = UUID.randomUUID();
            view.showAnswerFeedback(new AnswerDto(1, 0, 0, true, 1), event);
            JButton tutor = findButton(view, "Ask Tutor");
            assertFalse(tutor.isVisible());
            List<UUID> requests = new ArrayList<>();
            view.setTutorAction(requests::add);
            tutor.doClick(0);
            assertEquals(List.of(event), requests);
            view.setTutorAction(null);
            tutor.doClick(0);
            assertEquals(List.of(event), requests);
        });
    }

    private static QuestionDto bonusQuestion(int id) {
        return new QuestionDto(id, TopicId.REVIEWS, Difficulty.EASY, "Which answer?", List.of("A", "B", "C", "D"));
    }

    private static Component named(Container container, String name) {
        for (Component child : container.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container nested) {
                Component component = named(nested, name);
                if (component != null) return component;
            }
        }
        return null;
    }

    private static void scaleFonts(Component component) {
        if (component.getFont() != null) component.setFont(component.getFont().deriveFont(component.getFont().getSize2D() * 2));
        // AnswerButton propagates its font internally to the wrapping label and mark.
        if (component instanceof JButton) return;
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) scaleFonts(child);
        }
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

    @Test void repeatedQuestionRejectsFeedbackFromEarlierOccurrence() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            QuestionDto question = new QuestionDto(1, TopicId.REQUIREMENTS, Difficulty.EASY, "Question",
                    List.of("A", "B", "C", "D"));
            UUID first = UUID.randomUUID(), second = UUID.randomUUID();
            view.setTutorAction(id -> {});
            view.showQuestion(question, first);
            view.showQuestion(question, second);
            view.showAnswerFeedback(new AnswerDto(1, 0, 0, true, 1), UUID.randomUUID(), first);
            assertFalse(findButton(view, "Ask Tutor").isVisible());
            assertTrue(findButton(view, "A").isEnabled());
            assertEquals(" ", ((JLabel) named(view, "question.feedback")).getText());
            view.showAnswerFeedback(new AnswerDto(1, 0, 0, true, 1), UUID.randomUUID(), second);
            assertTrue(findButton(view, "Ask Tutor").isVisible());
        });
    }
    @Test void highContrastToggleRestoresCurrentFeedbackColors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            UUID occurrence = UUID.randomUUID();
            view.showQuestion(bonusQuestion(1), occurrence);
            // Use named controls rather than UI implementation colors.
            JButton answer = (JButton) named(view, "question.answer.0");
            java.awt.Color normal = answer.getBackground();
            view.setHighContrast(true);
            assertEquals(java.awt.Color.BLACK, answer.getBackground());
            view.setHighContrast(false);
            assertEquals(normal, answer.getBackground());
            view.showAnswerFeedback(new AnswerDto(1, 0, 1, false, -1), UUID.randomUUID(), occurrence);
            java.awt.Color incorrect = answer.getBackground();
            java.awt.Color correct = ((JButton) named(view, "question.answer.1")).getBackground();
            view.setHighContrast(true);
            view.setHighContrast(false);
            assertEquals(incorrect, answer.getBackground());
            assertEquals(correct, ((JButton) named(view, "question.answer.1")).getBackground());
        });
    }

    @Test void incorrectFeedbackAndContinueFitNarrowDoubledText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            view.setTutorAction(id -> {});
            UUID occurrence = UUID.randomUUID();
            view.showQuestion(bonusQuestion(1), occurrence);
            scaleFonts(view);
            view.showAnswerFeedback(new AnswerDto(1, 0, 1, false, -1), UUID.randomUUID(), occurrence);
            view.showContinue(() -> {});
            layoutAt(view, 320, 420);
            JLabel feedback = (JLabel) named(view, "question.feedback");
            assertTrue(feedback.getWidth() >= feedback.getFontMetrics(feedback.getFont()).stringWidth(feedback.getText()));
            assertTrue(findButton(view, "Ask Tutor").getWidth() >= findButton(view, "Ask Tutor").getPreferredSize().width);
            assertTrue(findButton(view, "Continue").getWidth() >= findButton(view, "Continue").getPreferredSize().width);
        });
    }

    @Test void approvedQuestionPaletteRestoresAfterContrastChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuestionView view = new QuestionView(i -> {});
            view.showQuestion("Question", List.of("A", "B", "C", "D"));
            JTextArea prompt = (JTextArea) named(view, "question.prompt");
            assertEquals(new java.awt.Color(0x302347), prompt.getForeground());
            assertEquals(new java.awt.Color(0xFFFCF5), prompt.getBackground());
            view.setHighContrast(true);
            assertEquals(java.awt.Color.WHITE, prompt.getForeground());
            assertEquals(java.awt.Color.BLACK, prompt.getBackground());
            view.setHighContrast(false);
            assertEquals(new java.awt.Color(0x302347), prompt.getForeground());
            assertEquals(new java.awt.Color(0xFFFCF5), prompt.getBackground());
        });
    }

}
