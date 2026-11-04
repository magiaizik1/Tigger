package Model;

import java.util.List;
import java.util.Map;

/**
 * שינוי חלוקת עבודה לאור פניות ולצורכי איזון
 * Represents the game board and validates its structure.
 * Owner: Ofri
 * TODO: Implement according to Iteration 1 development plan, section 6.4.
 */
public class Board {

    private final Difficulty difficulty;
    private final List<BoardPath> commonPaths;
    private final Map<PlayerColor, BoardPath> homePaths;
    private final Map<PlayerColor, BoardPosition> startSquares;

    public Board(
            Difficulty difficulty,
            List<BoardPath> commonPaths,
            Map<PlayerColor, BoardPath> homePaths,
            Map<PlayerColor, BoardPosition> startSquares) {

        this.difficulty = difficulty;
        this.commonPaths = commonPaths;
        this.homePaths = homePaths;
        this.startSquares = startSquares;

        validateBoard();

        // Freeze common path squares
        for (BoardPath path : commonPaths) {
            for (Square square : path.getSquares()) {
                square.freeze();
            }
        }

        // Freeze home path squares
        for (BoardPath path : homePaths.values()) {
            for (Square square : path.getSquares()) {
                square.freeze();
            }
        }
    }

    public void validateBoard() {
        // TODO:  Implement board validation according to section 6.4.
    }
}