package Model;

import java.util.Objects;

/**
 * Opens the opponent-selection flow for the
 * MOVE_OPPONENT_BACK surprise.
 *
 * LandingResolver coordinates opponent selection,
 * the regular die roll and token selection.
 * MovementService performs the resulting movement.
 */
public final class MoveOpponentBackEffect
        implements SurpriseEffect {

    @Override
    public SurpriseResult apply(
            Game game,
            Token sourceToken) {

        Objects.requireNonNull(
                game,
                "Game is required.");

        Objects.requireNonNull(
                sourceToken,
                "Source token is required.");

        Player owner = sourceToken.getOwner();

        if (!game.getPlayers().contains(owner)
                || !owner.ownsToken(sourceToken)) {

            throw new IllegalArgumentException(
                    "Source token does not belong to this game.");
        }

        return new SurpriseResult(
                SurpriseType.MOVE_OPPONENT_BACK,
                true,
                null);
    }
}