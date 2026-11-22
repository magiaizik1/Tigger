package Model;

import java.util.Objects;

/**
 * Holds the context and input for one pending landing event.
 *
 * The acting player owns the current turn. The source token may
 * belong to an opponent when a previous effect moved that token.
 */
public final class PendingEvent {

    private final PendingEventType eventType;
    private final Player actingPlayer;
    private final Token sourceToken;
    private final Question question;

    private PendingEventPhase phase =
            PendingEventPhase.WAITING_FOR_INPUT;

    private Player selectedOpponent;
    private Integer opponentRoll;

    public PendingEvent(
            PendingEventType eventType,
            Player actingPlayer,
            Token sourceToken,
            Question question,
            Player selectedOpponent,
            Integer opponentRoll) {

        this.eventType = Objects.requireNonNull(
                eventType, "Event type is required.");

        this.actingPlayer = Objects.requireNonNull(
                actingPlayer, "Acting player is required.");

        this.sourceToken = Objects.requireNonNull(
                sourceToken, "Source token is required.");

        if ((eventType == PendingEventType.QUESTION)
                != (question != null)) {

            throw new IllegalArgumentException(
                    "Only a question event requires a question.");
        }

        boolean requiresOpponent =
                eventType == PendingEventType.OPPONENT_ROLL
                        || eventType
                        == PendingEventType.OPPONENT_TOKEN_SELECTION;

        if (requiresOpponent != (selectedOpponent != null)
                || selectedOpponent == actingPlayer) {

            throw new IllegalArgumentException(
                    "Invalid opponent for " + eventType);
        }

        if ((eventType
                == PendingEventType.OPPONENT_TOKEN_SELECTION)
                != (opponentRoll != null)) {

            throw new IllegalArgumentException(
                    "Only token selection requires a recorded roll.");
        }

        if (opponentRoll != null) {
            validateRoll(opponentRoll);
        }

        this.question = question;
        this.selectedOpponent = selectedOpponent;
        this.opponentRoll = opponentRoll;
    }

    public PendingEventType getEventType() {
        return eventType;
    }

    public PendingEventPhase getPhase() {
        return phase;
    }

    public Player getActingPlayer() {
        return actingPlayer;
    }

    public Token getSourceToken() {
        return sourceToken;
    }

    public Question getQuestion() {
        return question;
    }

    public Player getSelectedOpponent() {
        return selectedOpponent;
    }

    public Integer getOpponentRoll() {
        return opponentRoll;
    }

    public void selectOpponent(Player opponent) {

        if (eventType != PendingEventType.OPPONENT_SELECTION
                || phase != PendingEventPhase.WAITING_FOR_INPUT
                || selectedOpponent != null) {

            throw new IllegalStateException(
                    "This event cannot accept another opponent.");
        }

        Objects.requireNonNull(opponent, "Opponent is required.");

        if (opponent == actingPlayer) {
            throw new IllegalArgumentException(
                    "The acting player cannot be selected "
                            + "as the opponent.");
        }

        selectedOpponent = opponent;
    }

    public void setOpponentRoll(int roll) {

        if (eventType != PendingEventType.OPPONENT_ROLL
                || phase != PendingEventPhase.WAITING_FOR_INPUT
                || opponentRoll != null) {

            throw new IllegalStateException(
                    "This event cannot accept another opponent roll.");
        }

        validateRoll(roll);
        opponentRoll = roll;
    }

    /**
     * Starts resolution only after the required input is available.
     */
    public void markResolving() {

        if (phase != PendingEventPhase.WAITING_FOR_INPUT) {
            throw new IllegalStateException(
                    "The event is no longer waiting for input.");
        }

        if (eventType == PendingEventType.OPPONENT_SELECTION
                && selectedOpponent == null) {

            throw new IllegalStateException(
                    "An opponent must be selected before resolving.");
        }

        if (eventType == PendingEventType.OPPONENT_ROLL
                && opponentRoll == null) {

            throw new IllegalStateException(
                    "An opponent roll is required before resolving.");
        }

        phase = PendingEventPhase.RESOLVING;
    }

    /**
     * Completes an event whose effect has already been resolved.
     */
    public void markCompleted() {

        if (phase != PendingEventPhase.RESOLVING) {
            throw new IllegalStateException(
                    "Only a resolving event can be completed.");
        }

        phase = PendingEventPhase.COMPLETED;
    }

    /**
     * Closes a waiting event whose required input is no longer available.
     *
     * This transition applies no movement or turn entitlement.
     */
    public void cancelWithoutEffect() {

        if (phase != PendingEventPhase.WAITING_FOR_INPUT) {
            throw new IllegalStateException(
                    "Only a waiting event can be cancelled.");
        }

        phase = PendingEventPhase.COMPLETED;
    }

    private static void validateRoll(int roll) {

        if (roll < 1 || roll > 6) {
            throw new IllegalArgumentException(
                    "Opponent roll must be between 1 and 6.");
        }
    }
}