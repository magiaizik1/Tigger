
package Model;

import java.util.List;

/**
 * Holds the positions and destination of a token movement.
 */
public final class MovePath {

    private final List<BoardPosition> traversedPositions;
    private final BoardPosition destinationPosition;
    private final TokenState destinationState;

    public MovePath(List<BoardPosition> traversedPositions,
                    BoardPosition destinationPosition, TokenState destinationState) {

        if (traversedPositions == null) {
            throw new IllegalArgumentException("Traversed positions are required");
        }

        for (BoardPosition position : traversedPositions) {
            if (position == null) {
                throw new IllegalArgumentException("Traversed positions cannot contain null");
            }
        }

        if (destinationState == null) {
            throw new IllegalArgumentException("Destination state is required");
        }

        boolean requiresPosition = destinationState == TokenState.COMMON_PATH
                || destinationState == TokenState.HOME_PATH;

        if (requiresPosition && destinationPosition == null) {
            throw new IllegalArgumentException("Destination position is required");
        }

        if (!requiresPosition && destinationPosition != null) {
            throw new IllegalArgumentException("Castle and finished tokens cannot have a board position");
        }

        if (requiresPosition && !traversedPositions.isEmpty()
                && !destinationPosition.equals(traversedPositions.getLast())) {
            throw new IllegalArgumentException(
                    "Destination must match the last traversed position");
        }

        this.traversedPositions = List.copyOf(traversedPositions);
        this.destinationPosition = destinationPosition;
        this.destinationState = destinationState;
    }

    public List<BoardPosition> getTraversedPositions() {
        return traversedPositions;
    }

    public BoardPosition getDestinationPosition() {
        return destinationPosition;
    }

    public TokenState getDestinationState() {
        return destinationState;
    }
}
