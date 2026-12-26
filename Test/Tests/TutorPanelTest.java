package Tests;

import Model.BonusContracts.QuestionDto;
import Model.Difficulty;
import Model.LearningContracts.SourceRef;
import Model.LearningContracts.TutorReply;
import Model.LearningContracts.TutorRequest;
import Model.TopicId;
import View.TutorPanel;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TutorPanelTest {
    private static final QuestionDto QUESTION = new QuestionDto(7, TopicId.REVIEWS,
            Difficulty.EASY, "What is a review?", List.of("A", "B", "C", "D"));

    @Test void matchingRequestIdCannotDisplayAnotherConversationsReply() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new TutorPanel();
            List<UUID> ids = new ArrayList<>();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setRequestAction((id, request) -> {
                ids.add(id);
                requests.add(request);
            });
            panel.open(UUID.randomUUID(), QUESTION);
            ask(panel, "Why?");
            var id = ids.getFirst();
            var otherSource = new SourceRef("private.pdf", 1, "Other profile");
            panel.appendReply(id, new TutorReply(UUID.randomUUID(), "Foreign reply",
                    List.of(otherSource), true, List.of("Foreign follow-up")));
            assertFalse(transcript(panel).getText().contains("Foreign"));
            assertFalse(transcript(panel).getText().contains("private.pdf"));
            assertTrue(component(panel, "tutorProgress", JProgressBar.class).isIndeterminate());

            var reply = new TutorReply(requests.getFirst().conversationId(), "Current explanation",
                    List.of(), false, List.of());
            panel.appendReply(id, reply);
            assertTrue(transcript(panel).getText().contains("Current explanation"));
            assertFalse(component(panel, "tutorProgress", JProgressBar.class).isIndeterminate());
        });
    }

    @Test void cannotAskBeforeOpeningConfirmedAnswer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setAskAction(requests::add);
            prompt(panel).setText("Explain this.");
            send(panel).doClick(0);
            assertTrue(requests.isEmpty());
            assertFalse(send(panel).isEnabled());
            assertFalse(transcript(panel).isEditable());
            assertThrows(NullPointerException.class, () -> panel.open(null, QUESTION));
            assertThrows(NullPointerException.class, () -> panel.open(UUID.randomUUID(), null));
        });
    }

    @Test void displaysQuestionAndOptionsAsReadOnlyTextAndUsesConfirmedEvent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setAskAction(requests::add);
            UUID event = UUID.randomUUID();
            panel.open(event, QUESTION);
            assertTrue(transcript(panel).getText().contains(QUESTION.text()));
            for (int i = 0; i < 4; i++)
                assertTrue(transcript(panel).getText().contains((i + 1) + ". " + QUESTION.options().get(i)));
            assertFalse(transcript(panel).isEditable());
            ask(panel, "  Explain reviews.  ");
            assertEquals(1, requests.size());
            assertEquals(event, requests.getFirst().eventId());
            assertEquals("Explain reviews.", requests.getFirst().message());
            assertFalse(send(panel).isEnabled());
            assertTrue(component(panel, "tutorProgress", JProgressBar.class).isIndeterminate());
            ask(panel, "Duplicate");
            assertEquals(1, requests.size());
        });
    }

    @Test void rendersLiteralReplyCitationsAndFollowUpsInSameConversation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setAskAction(requests::add);
            panel.open(UUID.randomUUID(), QUESTION);
            ask(panel, "Explain.");
            UUID conversation = requests.getFirst().conversationId();
            panel.appendReply(new TutorReply(conversation, "<html>Literal explanation</html>",
                    List.of(new SourceRef("lecture.pdf", 5, "Reviews")), true,
                    List.of("What about inspections?")));
            String rendered = transcript(panel).getText();
            assertTrue(rendered.contains("<html>Literal explanation</html>"));
            assertTrue(rendered.contains("lecture.pdf, page 5 (Reviews)"));
            assertTrue(rendered.contains("What about inspections?"));
            assertFalse(component(panel, "tutorProgress", JProgressBar.class).isVisible());
            ask(panel, "What about inspections?");
            assertEquals(2, requests.size());
            assertEquals(conversation, requests.getLast().conversationId());
            panel.appendReply(new TutorReply(conversation, "Not verified.", List.of(), false, List.of()));
            assertTrue(transcript(panel).getText().contains("not verified against course sources"));
        });
    }

    @Test void errorAllowsRetryWithoutChangingConversationOrEvent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setAskAction(requests::add);
            panel.open(UUID.randomUUID(), QUESTION);
            ask(panel, "Explain.");
            panel.showError("Storage unavailable.");
            assertTrue(transcript(panel).getText().contains("Storage unavailable."));
            JButton retry = component(panel, "tutorRetry", JButton.class);
            assertTrue(retry.isEnabled());
            retry.doClick(0);
            assertEquals(List.of(requests.getFirst(), requests.getFirst()), requests);
            assertFalse(retry.isEnabled());
            panel.appendReply(new TutorReply(requests.getFirst().conversationId(),
                    "Recovered.", List.of(), false, List.of()));
            assertTrue(transcript(panel).getText().contains("Recovered."));
            assertFalse(retry.isVisible());
        });
    }

    @Test void closeResetAndReopenRejectLateRepliesAndScopedErrors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<TutorRequest> requests = new ArrayList<>();
            AtomicInteger closes = new AtomicInteger();
            panel.setAskAction(requests::add);
            panel.setCloseAction(closes::incrementAndGet);
            panel.open(UUID.randomUUID(), QUESTION);
            ask(panel, "Old conversation.");
            UUID old = requests.getFirst().conversationId();
            component(panel, "tutorClose", JButton.class).doClick(0);
            assertEquals(1, closes.get());
            assertEquals("", transcript(panel).getText());
            panel.open(UUID.randomUUID(), QUESTION);
            ask(panel, "New conversation.");
            UUID current = requests.getLast().conversationId();
            assertNotEquals(old, current);
            panel.appendReply(new TutorReply(old, "Stale reply", List.of(), false, List.of()));
            panel.showError(old, "Stale error");
            assertFalse(transcript(panel).getText().contains("Stale"));
            assertFalse(send(panel).isEnabled());
            panel.appendReply(new TutorReply(current, "Current reply", List.of(), false, List.of()));
            assertTrue(transcript(panel).getText().contains("Current reply"));
            panel.reset();
            assertEquals("", transcript(panel).getText());
            assertFalse(prompt(panel).isEnabled());
        });
    }

    @Test void invalidPromptsBusyStateAndCallbackFailureAreHandled() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setAskAction(requests::add);
            panel.open(UUID.randomUUID(), QUESTION);
            for (String invalid : List.of(" ", "\u200B", "a".repeat(501))) {
                ask(panel, invalid);
                assertFalse(send(panel).isEnabled());
            }
            panel.setBusy(true);
            ask(panel, "Valid");
            assertTrue(requests.isEmpty());
            panel.setBusy(false);
            assertTrue(send(panel).isEnabled());
            panel.setAskAction(request -> { throw new IllegalStateException("internal failure"); });
            send(panel).doClick(0);
            assertTrue(component(panel, "tutorRetry", JButton.class).isEnabled());
            assertFalse(transcript(panel).getText().contains("internal failure"));
        });
    }

    private static void ask(TutorPanel panel, String message) {
        prompt(panel).setText(message);
        send(panel).doClick(0);
    }

    private static JTextField prompt(TutorPanel panel) {
        return component(panel, "tutorPrompt", JTextField.class);
    }

    private static JButton send(TutorPanel panel) {
        return component(panel, "tutorSend", JButton.class);
    }

    private static JTextArea transcript(TutorPanel panel) {
        return component(panel, "tutorTranscript", JTextArea.class);
    }

    private static <T extends Component> T component(Container container, String name, Class<T> type) {
        T result = find(container, name, type);
        if (result == null) throw new AssertionError("Missing component: " + name);
        return result;
    }

    private static <T extends Component> T find(Container container, String name, Class<T> type) {
        for (Component child : container.getComponents()) {
            if (name.equals(child.getName()) && type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T result = find(nested, name, type);
                if (result != null) return result;
            }
        }
        return null;
    }
    @Test void delayedCallbacksCannotCompleteNewRequestAfterRetry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            List<UUID> ids = new ArrayList<>();
            List<TutorRequest> requests = new ArrayList<>();
            panel.setRequestAction((id, request) -> {ids.add(id); requests.add(request);});
            panel.open(UUID.randomUUID(), QUESTION);
            ask(panel, "Explain.");
            panel.showRequestError(ids.getFirst(), "Failed.");
            component(panel, "tutorRetry", JButton.class).doClick(0);
            assertNotEquals(ids.getFirst(), ids.getLast());
            assertEquals(requests.getFirst(), requests.getLast());
            UUID conversation = requests.getFirst().conversationId();
            panel.appendReply(ids.getFirst(), new TutorReply(conversation, "Old reply.", List.of(), false, List.of()));
            panel.showRequestError(ids.getFirst(), "Old error.");
            panel.setBusy(ids.getFirst(), false);
            assertFalse(transcript(panel).getText().contains("Old reply."));
            assertFalse(transcript(panel).getText().contains("Old error."));
            panel.appendReply(ids.getLast(), new TutorReply(conversation, "Current response.", List.of(), false, List.of()));
            assertTrue(transcript(panel).getText().contains("Current response."));
        });
    }
    @Test void characterLimitMessageAt500And501() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorPanel panel = new TutorPanel();
            panel.setRequestAction((id, request) -> {});
            panel.open(UUID.randomUUID(), QUESTION);
            JTextField input = component(panel, "tutorPrompt", JTextField.class);
            JTextArea status = component(panel, "tutorStatus", JTextArea.class);
            JButton send = component(panel, "tutorSend", JButton.class);
            input.setText("x".repeat(500));
            assertTrue(send.isEnabled());
            input.setText("x".repeat(501));
            assertFalse(send.isEnabled());
            assertEquals("Maximum 500 characters.", status.getText());
        });
    }

}
