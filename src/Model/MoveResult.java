
package Model;

import java.util.List;
import java.util.Objects;

/**
 * Holds the result of a completed token movement.
 */
public final class MoveResult {

    private final Move move;
    private final List<Token> capturedTokens;
    private final TokenState resultingState;
    private final BoardPosition resultingPosition;

    public MoveResult(Move move, List<Token> capturedTokens,
                      TokenState resultingState, BoardPosition resultingPosition) {

        this.move = Objects.requireNonNull(move, "Move is required");
        this.resultingState = Objects.requireNonNull(resultingState, "Resulting state is required");
        this.capturedTokens = List.copyOf(
                Objects.requireNonNull(capturedTokens, "Captured tokens are required"));

        boolean requiresPosition = resultingState == TokenState.COMMON_PATH
                || resultingState == TokenState.HOME_PATH;

        if (requiresPosition && resultingPosition == null) {
            throw new IllegalArgumentException("Resulting position is required");
        }

        if (!requiresPosition && resultingPosition != null) {
            throw new IllegalArgumentException("Castle and finished tokens cannot have a board position");
        }

        if (move.getPath().getDestinationState() != resultingState
                || !Objects.equals(move.getPath().getDestinationPosition(),
                        resultingPosition)) {
            throw new IllegalArgumentException(
                    "Move result must match the move destination");
        }

        this.resultingPosition = resultingPosition;
    }

    public Move getMove() {
        return move;
    }

    public List<Token> getCapturedTokens() {
        return capturedTokens;
    }

    public TokenState getResultingState() {
        return resultingState;
    }

    public BoardPosition getResultingPosition() {
        return resultingPosition;
    }
}
