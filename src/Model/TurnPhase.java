package Model;

/** Defines the phases used to validate actions during a player's turn. */
public enum TurnPhase {
    WAITING_FOR_ROLL,
    WAITING_FOR_SELECTION,
    RESOLVING,

    // Iteration 2: an unresolved landing event blocks new user actions.
    WAITING_FOR_EVENT,

    // Iteration 3: terminal state; no further player actions.
    GAME_FINISHED
}
