package Model;

/**
 * Describes the current processing phase of a single landing event.
 */
public enum PendingEventPhase {
    WAITING_FOR_INPUT,
    RESOLVING,
    COMPLETED
}