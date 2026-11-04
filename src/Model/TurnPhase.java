package Model;

// Defines turn stages used by TurnManager to validate player actions.
public enum TurnPhase {
    WAITING_FOR_ROLL,
    WAITING_FOR_SELECTION,
    RESOLVING
}