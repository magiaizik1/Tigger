package Model;

import java.util.Objects;

/**
 * Requests a backward movement of three steps.
 * MovementService applies route, block and capture rules.
 */
public final class MoveBackThreeEffect implements SurpriseEffect {

    private final MovementService movementService;

    public MoveBackThreeEffect(MovementService movementService) {
        this.movementService = Objects.requireNonNull(
                movementService,
                "Movement service is required.");
    }

    @Override
    public SurpriseResult apply(Game game, Token sourceToken) {
        SurpriseService.requireGameToken(game, sourceToken);

        return new SurpriseResult(
                SurpriseType.MOVE_BACK_THREE,
                false,
                movementService.executeEffectMove(
                        game,
                        sourceToken,
                        -3,
                        MoveKind.SURPRISE_EFFECT));
    }
}