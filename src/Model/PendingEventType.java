package Model;

/**
 * Identifies the action expected by the current landing event.
 */
public enum PendingEventType {
    QUESTION,
    OPPONENT_SELECTION,
    OPPONENT_ROLL,
    OPPONENT_TOKEN_SELECTION,
    SPECIAL_TURN
}