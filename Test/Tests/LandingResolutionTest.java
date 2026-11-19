package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import Model.Difficulty;
import Model.LandingResolution;
import Model.LandingStatus;
import Model.PendingEvent;
import Model.PendingEventType;
import Model.Player;
import Model.PlayerColor;
import Model.Question;
import Model.QuestionAnswerResult;

/** Tests the result contract across the different landing event states. */
class LandingResolutionTest {

    private static PendingEvent waitingQuestion() {
        Player actor = new Player("Actor", PlayerColor.RED, 0);
        Question question = new Question(1, "Question?", List.of("A", "B", "C", "D"), 2,
                Difficulty.MEDIUM);
        return new PendingEvent(PendingEventType.QUESTION, actor,
                actor.getTokens().get(0), question, null, null);
    }

    @Test
    void waitingForInputRequiresAPendingEvent() {
        PendingEvent pending = waitingQuestion();
        LandingResolution result = new LandingResolution(LandingStatus.WAITING_FOR_INPUT,
                pending, List.of(), null, List.of("Choose an answer"));
        assertEquals(LandingStatus.WAITING_FOR_INPUT, result.getStatus());
        assertSame(pending, result.getPendingEvent());
        assertEquals(List.of("Choose an answer"), result.getNotices());
        assertThrows(IllegalArgumentException.class,
                () -> new LandingResolution(LandingStatus.WAITING_FOR_INPUT,
                        null, List.of(), null, List.of()));
    }

    @Test
    void completedAndIntermediateNonwaitingStatusesDoNotExposeAPendingEvent() {
        for (LandingStatus status : LandingStatus.values()) {
            if (status == LandingStatus.WAITING_FOR_INPUT) continue;
            LandingResolution result = new LandingResolution(status, null, List.of(),
                    null, List.of());
            assertEquals(status, result.getStatus());
            assertNull(result.getPendingEvent());
            assertThrows(IllegalArgumentException.class,
                    () -> new LandingResolution(status, waitingQuestion(), List.of(), null, List.of()));
        }
    }

    @Test
    void alreadyResolvingOrCompletedEventCannotBePresentedAsAwaitingInput() {
        PendingEvent resolving = waitingQuestion();
        resolving.markResolving();
        assertThrows(IllegalArgumentException.class,
                () -> new LandingResolution(LandingStatus.WAITING_FOR_INPUT,
                        resolving, List.of(), null, List.of()));
        resolving.markCompleted();
        assertThrows(IllegalArgumentException.class,
                () -> new LandingResolution(LandingStatus.WAITING_FOR_INPUT,
                        resolving, List.of(), null, List.of()));
    }

    @Test
    void answerFeedbackIsReturnedAlongsideTheCompletedEventStatus() {
        QuestionAnswerResult answer = new QuestionAnswerResult(false, -2);
        LandingResolution result = new LandingResolution(LandingStatus.CHAIN_COMPLETED,
                null, List.of(), answer, List.of("Incorrect answer", "Moved back two squares"));
        assertSame(answer, result.getAnswerResult());
        assertFalse(result.getAnswerResult().isCorrect());
        assertEquals(-2, result.getAnswerResult().getMovementDelta());
        assertEquals(2, result.getNotices().size());
    }

    @Test
    void noticesAreDefensivelyCopiedAndCannotBeModified() {
        List<String> notices = new ArrayList<>(List.of("First"));
        LandingResolution result = new LandingResolution(LandingStatus.CHAIN_COMPLETED,
                null, List.of(), null, notices);
        notices.add("Injected");
        assertEquals(List.of("First"), result.getNotices());
        assertThrows(UnsupportedOperationException.class, () -> result.getNotices().add("Injected"));
        assertThrows(UnsupportedOperationException.class, () -> result.getMoveResults().clear());
    }

    @Test
    void invalidResultDataIsRejectedEarly() {
        assertThrows(RuntimeException.class,
                () -> new LandingResolution(null, null, List.of(), null, List.of()));
        assertThrows(RuntimeException.class,
                () -> new LandingResolution(LandingStatus.NO_EVENT, null, null, null, List.of()));
        assertThrows(RuntimeException.class,
                () -> new LandingResolution(LandingStatus.NO_EVENT, null, List.of(), null, null));
    }
}
