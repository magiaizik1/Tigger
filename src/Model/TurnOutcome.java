package Model;

// Describes the result of turn processing for the game controller.
public enum TurnOutcome {
    WAIT_FOR_SELECTION,
    EXTRA_ROLL,
    NEXT_PLAYER,
    THIRD_SIX_CANCELLED,
    MOCK_MOVE_COMPLETED,
    WAIT_FOR_EVENT,

    // Iteration 3: the final ranking is available.
    GAME_FINISHED
}
