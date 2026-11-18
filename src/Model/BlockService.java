
package Model;

import java.util.Objects;
import java.util.Optional;

/**
 * Handles double-block detection in the Ludo game.
 *
 * Iteration 2 - I2-O1.
 *
 * Responsibilities:
 * - Detect two or more tokens of the same color on one square.
 * - Identify double blocks that prevent opponent movement.
 * - Allow a player to pass through their own double blocks.
 * - Find the first blocking position along a movement path.
 * - Support both forward and backward movement.
 *
 * This service does not modify the game state.
 * Block creation and removal are reflected automatically
 * through the current positions of the players' tokens.
 *
 * Movement validation and execution belong to MovementService.
 */
public final class BlockService {

    /**
     * Checks whether a board position contains a double block.
     *
     * A double block consists of at least two active tokens
     * belonging to the same player on the same position.
     *
     * @param game the current game
     * @param position the position to inspect
     * @return true if a double block exists
     */
    public boolean isDoubleBlock(
            Game game,
            BoardPosition position) {

        validatePosition(game, position);

        return hasDoubleBlock(game, position, null);
    }

    /**
     * Checks whether a double block belongs to an opponent
     * of the moving player.
     *
     * A player's own double block does not prevent that player
     * from moving through or landing on the position.
     *
     * @param game the current game
     * @param mover the player attempting to move
     * @param position the position to inspect
     * @return true if an opponent's double block occupies
     *         the position
     */
    public boolean blocksOpponent(
            Game game,
            Player mover,
            BoardPosition position) {

        validatePlayer(game, mover);
        validatePosition(game, position);

        return hasDoubleBlock(
                game,
                position,
                mover.getColor()
        );
    }

    /**
     * Finds the first opponent double block along a movement path.
     *
     * Positions are checked in traversal order, allowing the
     * same method to support forward and backward movement.
     *
     * The destination is also checked to prevent landing
     * directly on an opponent's double block.
     *
     * @param game the current game
     * @param mover the player attempting to move
     * @param path the proposed movement path
     * @return the first blocking position, or Optional.empty()
     *         when the path is not blocked
     */
    public Optional<BoardPosition> findFirstBlock(
            Game game,
            Player mover,
            MovePath path) {

        validatePlayer(game, mover);
        Objects.requireNonNull(path, "path is required");

        // Check every position in the movement order.
        for (BoardPosition position : path.getTraversedPositions()) {

            if (blocksOpponent(game, mover, position)) {
                return Optional.of(position);
            }
        }

        // Also check the final destination in case it was
        // not included in the traversed positions.
        BoardPosition destination = path.getDestinationPosition();

        if (destination != null
                && blocksOpponent(game, mover, destination)) {

            return Optional.of(destination);
        }

        return Optional.empty();
    }

    /**
     * Checks whether any eligible player has at least
     * two active tokens on the specified position.
     *
     * When excludedColor is provided, tokens belonging
     * to that color are ignored.
     *
     * @param game the current game
     * @param position the position to inspect
     * @param excludedColor the color to ignore, or null
     * @return true if a matching double block exists
     */
    private boolean hasDoubleBlock(
            Game game,
            BoardPosition position,
            PlayerColor excludedColor) {

        for (Player player : game.getPlayers()) {

            // A player is never blocked by their own color.
            if (player.getColor() == excludedColor) {
                continue;
            }

            int tokenCount = 0;

            for (Token token : player.getTokens()) {

                // Tokens in the castle or already finished
                // cannot form a double block on the board.
                if ((token.isOnCommonPath()
                        || token.isOnHomePath())
                        && position.equals(token.getPosition())) {

                    tokenCount++;

                    if (tokenCount >= 2) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * Validates that the moving player belongs to the game.
     *
     * @param game the current game
     * @param mover the moving player
     */
    private void validatePlayer(Game game, Player mover) {

        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(mover, "mover is required");

        if (!game.getPlayers().contains(mover)) {
            throw new IllegalArgumentException(
                    "Moving player does not belong to this game");
        }
    }

    /**
     * Validates that the position exists on the current board.
     *
     * @param game the current game
     * @param position the position to validate
     */
    private void validatePosition(
            Game game,
            BoardPosition position) {

        Objects.requireNonNull(game, "game is required");

        if (!game.getBoard().containsPosition(position)) {
            throw new IllegalArgumentException(
                    "Position does not exist on this board: "
                            + position);
        }
    }
}
