package Model;

import java.util.Objects;

/**
 * Sends the landed token directly to the finish.
 * MovementService performs the actual state change.
 */
public final class DirectFinishEffect implements SurpriseEffect {

    private final MovementService movementService;

    public DirectFinishEffect(MovementService movementService) {
        this.movementService = Objects.requireNonNull(
                movementService,
                "Movement service is required.");
    }

    @Override
    public SurpriseResult apply(Game game, Token sourceToken) {
        SurpriseService.requireGameToken(game, sourceToken);

        return new SurpriseResult(
                SurpriseType.DIRECT_FINISH,
                false,
                movementService.sendToFinish(game, sourceToken));
    }
}