package Model;

import java.util.Objects;

/**
 * Returns the landed token to its castle.
 * MovementService performs the actual state change.
 */
public final class ReturnToCastleEffect implements SurpriseEffect {

    private final MovementService movementService;

    public ReturnToCastleEffect(MovementService movementService) {
        this.movementService = Objects.requireNonNull(
                movementService,
                "Movement service is required.");
    }

    @Override
    public SurpriseResult apply(Game game, Token sourceToken) {
        SurpriseService.requireGameToken(game, sourceToken);

        return new SurpriseResult(
                SurpriseType.RETURN_TO_CASTLE,
                false,
                movementService.sendToCastle(game, sourceToken));
    }
}