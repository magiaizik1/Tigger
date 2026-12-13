package Model;

import java.util.Objects;

// Provides a fixed availability result for iteration 1.
public final class MockMoveAvailability implements MoveAvailability {

    private final boolean legalMoveAvailable;

    public MockMoveAvailability(boolean legalMoveAvailable) {
        this.legalMoveAvailable = legalMoveAvailable;
    }

    @Override
    public boolean hasLegalMove(Game game, DiceRollResult result) {
        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(result, "result is required");

        return legalMoveAvailable;
    }
}