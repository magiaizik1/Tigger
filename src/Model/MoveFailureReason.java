
package Model;

/**
 * Represents the possible reasons for an invalid move.
 */

public enum MoveFailureReason {
    WRONG_PLAYER,
    WRONG_PHASE,
    TOKEN_FINISHED,
    SIX_REQUIRED,
    BLOCKED,
    EXCEEDS_FINISH,
    INVALID_PATH,
    NO_LEGAL_MOVE
}
