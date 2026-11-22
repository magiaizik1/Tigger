package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Controller.QuestionController;
import Model.Difficulty;
import Model.Question;
import View.QuestionView;

/** FR-31: only one submitted answer may reach the controller for each shown question. */
class QuestionControllerTest {

    private static Question sample() {
        return new Question(13, "What is MVC?", List.of("A", "B", "C", "D"), 2, Difficulty.EASY);
    }

    private static void onEdt(Runnable action) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) action.run();
        else SwingUtilities.invokeAndWait(action);
    }

    @Test
    void selectedAnswerIsDeliveredWithTheCurrentEventIdExactlyOnce() throws Exception {
        AtomicReference<QuestionController> controller = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<UUID> observedId = new AtomicReference<>();
        AtomicInteger observedAnswer = new AtomicInteger(-1);
        UUID firstId = UUID.randomUUID();
        onEdt(() -> {
            QuestionView view = new QuestionView(i -> controller.get().handleAnswer(i));
            controller.set(new QuestionController(view, (id, answer) -> {
                calls.incrementAndGet(); observedId.set(id); observedAnswer.set(answer);
            }));
            controller.get().showQuestion(firstId, sample());
            controller.get().handleAnswer(2);
            // Duplicate delivery, e.g. a queued Swing click, must be ignored.
            controller.get().handleAnswer(2);
        });
        assertEquals(1, calls.get());
        assertEquals(firstId, observedId.get());
        assertEquals(2, observedAnswer.get());
    }

    @Test
    void closingQuestionInvalidatesPreviousAnswerAndNewQuestionCanBeAnswered() throws Exception {
        AtomicReference<QuestionController> controller = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<UUID> observedId = new AtomicReference<>();
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        onEdt(() -> {
            QuestionView view = new QuestionView(i -> controller.get().handleAnswer(i));
            controller.set(new QuestionController(view, (id, answer) -> {
                observedId.set(id); calls.incrementAndGet();
            }));
            controller.get().showQuestion(firstId, sample());
            controller.get().closeQuestion();
            controller.get().handleAnswer(0); // stale click must not be delivered
            controller.get().showQuestion(secondId, sample());
            controller.get().handleAnswer(1);
        });
        assertEquals(1, calls.get());
        assertEquals(secondId, observedId.get());
    }

    @Test
    void invalidChoiceCannotBeForwardedToGameLogic() throws Exception {
        AtomicReference<QuestionController> controller = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        onEdt(() -> {
            QuestionView view = new QuestionView(i -> controller.get().handleAnswer(i));
            controller.set(new QuestionController(view, (id, answer) -> calls.incrementAndGet()));
            controller.get().showQuestion(UUID.randomUUID(), sample());
            for (int invalid : new int[]{-1, 4, 100}) {
                try { controller.get().handleAnswer(invalid); }
                catch (IllegalArgumentException expected) { /* Explicit rejection is valid */ }
            }
        });
        assertEquals(0, calls.get());
    }
}
