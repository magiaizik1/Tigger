
package Model;

import java.util.List;
import java.util.Objects;

/**
 * Handles token captures in the Ludo game.
 *
 * Iteration 2 - I2-O2.
 *
 * Responsibilities:
 * - Identify protected board squares.
 * - Capture a single opponent token on a legal landing.
 * - Support captures after forward or backward movement.
 * - Return captured tokens to their castle.
 * - Return the list of captured tokens.
 *
 * Protected squares:
 * - START
 * - SAFE
 * - SURPRISE
 * - HOME
 *
 * QUESTION squares are not protected and allow captures.
 *
 * This service is called by MovementService only after
 * the movement has been validated and completed.
 *
 * Turn management and landing events are handled separately.
 */
public final class CaptureService {

    /**
     * Checks whether a board position is protected
     * against token captures.
     *
     * Protected positions include start squares,
     * safe squares, surprise squares, and home squares.
     *
     * Question squares do not provide capture protection.
     *
     * @param board the current game board
     * @param position the position to inspect
     * @return true if the position is protected
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if the position
     *         does not exist on the board
     */
    public boolean isProtected(
            Board board,
            BoardPosition position) {

        Objects.requireNonNull(
                board, "board is required");

        Objects.requireNonNull(
                position, "position is required");

        SquareType type = board.getSquare(position).getType();

        return type == SquareType.START
                || type == SquareType.SAFE
                || type == SquareType.SURPRISE
                || type == SquareType.HOME;
    }

    /**
     * Captures an opponent token at the moving token's
     * current destination, when a capture is allowed.
     *
     * This method must be called only after a legal
     * movement has been completed by MovementService.
     *
     * Capture rules:
     * - The moving token must be on a common path.
     * - The destination must not be protected.
     * - Exactly one opponent token must occupy the destination.
     * - Tokens belonging to the moving player are ignored.
     * - A captured token is returned to its castle.
     *
     * If the destination contains multiple opponent tokens,
     * no capture is performed. MovementService is responsible
     * for preventing illegal landings on double blocks.
     *
     * The same rules apply to forward and backward movement.
     *
     * @param game the current game
     * @param movingToken the token that completed the movement
     * @return an immutable list containing the captured token,
     *         or an empty list if no capture occurred
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if the moving token
     *         does not belong to the game
     * @throws IllegalStateException if the moving token has
     *         an invalid position on the common path
     */
    public List<Token> captureAtDestination(
            Game game,
            Token movingToken) {

        Objects.requireNonNull(
                game, "game is required");

        Objects.requireNonNull(
                movingToken, "movingToken is required");

        Player owner = movingToken.getOwner();

        // Verify that the moving token belongs to this game.
        if (!game.getPlayers().contains(owner)
                || !owner.ownsToken(movingToken)) {

            throw new IllegalArgumentException(
                    "Moving token does not belong to this game");
        }

        // Captures are possible only on the common path.
        if (!movingToken.isOnCommonPath()) {
            return List.of();
        }

        BoardPosition destination = movingToken.getPosition();

        // Verify that the completed movement has a valid destination.
        if (destination == null
                || !game.getBoard().containsPosition(destination)) {

            throw new IllegalStateException(
                    "Moving token has no valid board position");
        }

        // Protected squares never allow captures.
        if (isProtected(game.getBoard(), destination)) {
            return List.of();
        }

        Token capturedToken = null;

        // Inspect opponent tokens occupying the destination.
        for (Player player : game.getPlayers()) {

            // A player cannot capture their own tokens.
            if (player == owner) {
                continue;
            }

            for (Token token : player.getTokens()) {

                if (token.isOnCommonPath()
                        && destination.equals(token.getPosition())) {

                    // Multiple opponent tokens cannot be captured
                    // through the single-token capture rule.
                    if (capturedToken != null) {
                        return List.of();
                    }

                    capturedToken = token;
                }
            }
        }

        // No opponent token was found at the destination.
        if (capturedToken == null) {
            return List.of();
        }

        // Perform the capture only after all checks pass.
        capturedToken.returnToCastle();

        return List.of(capturedToken);
    }
}
