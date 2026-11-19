
package Model;

import java.util.Objects;

/**
 * Represents the result of a move validation.
 */
public final class MoveValidation {

    private final boolean valid;
    private final MoveFailureReason failureReason;

    private MoveValidation(boolean valid, MoveFailureReason failureReason) {
        this.valid = valid;
        this.failureReason = failureReason;
    }

    public static MoveValidation success() {
        return new MoveValidation(true, null);
    }

    public static MoveValidation failure(MoveFailureReason reason) {
        Objects.requireNonNull(reason, "Failure reason is required");
        return new MoveValidation(false, reason);
    }

    public boolean isValid() {
        return valid;
    }

    public MoveFailureReason getFailureReason() {
        return failureReason;
    }
}
