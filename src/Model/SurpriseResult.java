package Model;

import java.util.Objects;

/**
 * Represents the result of applying a surprise-square effect.
 *
 * A movement result is present when the effect immediately moves a token.
 * Effects that wait for player input or do not move a token may return null.
 */
public final class SurpriseResult {

    private final SurpriseType type;
    private final boolean requiresInput;
    private final MoveResult movementResult;

    /**
     * Creates the result of a surprise effect.
     *
     * @param type the surprise effect that was applied
     * @param requiresInput whether the effect requires further player input
     * @param movementResult the completed movement, or null if there was none
     */
    public SurpriseResult(
            SurpriseType type,
            boolean requiresInput,
            MoveResult movementResult) {

        this.type = Objects.requireNonNull(type, "Surprise type is required.");
        this.requiresInput = requiresInput;
        this.movementResult = movementResult;
    }

    public SurpriseType getType() {
        return type;
    }

    public boolean requiresInput() {
        return requiresInput;
    }

    public MoveResult getMovementResult() {
        return movementResult;
    }
}