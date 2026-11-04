package Model;

// Represents a logical board position; Board validates path existence and bounds.
public record BoardPosition(String pathId, int squareIndex) {

    public BoardPosition {
        if (pathId == null || pathId.isBlank()) {
            throw new IllegalArgumentException(
                "pathId is required"
            );
        }

        if (squareIndex < 0) {
            throw new IllegalArgumentException(
                "squareIndex must be non-negative"
            );
        }
    }
}