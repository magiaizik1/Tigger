package Model;

import java.util.List;
import java.util.Objects;

/**
 * Represents the result of processing a landing event.
 *
 * The result may contain an event waiting for input, movements that
 * have already occurred, answer feedback, and messages for the view.
 */
public final class LandingResolution {

    private final LandingStatus status;
    private final PendingEvent pendingEvent;
    private final List<MoveResult> moveResults;
    private final QuestionAnswerResult answerResult;
    private final List<String> notices;

    /**
     * Creates a landing result and validates its pending-event state.
     *
     * @param status the current status of the landing-event chain
     * @param pendingEvent the event awaiting input, or null
     * @param moveResults completed movements from this resolution
     * @param answerResult feedback for an answer, or null
     * @param notices messages to display to the player
     */
    public LandingResolution(
            LandingStatus status,
            PendingEvent pendingEvent,
            List<MoveResult> moveResults,
            QuestionAnswerResult answerResult,
            List<String> notices) {

        this.status = Objects.requireNonNull(
                status, "Landing status is required.");

        // An event is present exactly when the chain is waiting for input.
        if ((status == LandingStatus.WAITING_FOR_INPUT)
                != (pendingEvent != null)) {
            throw new IllegalArgumentException(
                    "Landing status does not match the pending event.");
        }

        if (pendingEvent != null
                && pendingEvent.getPhase()
                        != PendingEventPhase.WAITING_FOR_INPUT) {
            throw new IllegalArgumentException(
                    "The pending event must be waiting for input.");
        }

        this.pendingEvent = pendingEvent;

        // Keep defensive copies so callers cannot modify the stored lists.
        this.moveResults = List.copyOf(
                Objects.requireNonNull(moveResults, "Move results are required."));
        this.answerResult = answerResult;
        this.notices = List.copyOf(
                Objects.requireNonNull(notices, "Notices are required."));
    }

    public LandingStatus getStatus() {
        return status;
    }

    public PendingEvent getPendingEvent() {
        return pendingEvent;
    }

    public List<MoveResult> getMoveResults() {
        return moveResults;
    }

    public QuestionAnswerResult getAnswerResult() {
        return answerResult;
    }

    public List<String> getNotices() {
        return notices;
    }
}