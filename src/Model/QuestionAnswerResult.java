package Model;

/**
 * Holds the outcome of an answer and the requested movement in board steps.
 */
public final class QuestionAnswerResult {

    private final boolean correct;
    private final int movementDelta;

    public QuestionAnswerResult(boolean correct, int movementDelta) {
        this.correct = correct;
        this.movementDelta = movementDelta;
    }

    public boolean isCorrect() {
        return correct;
    }

    /**
     * Returns a positive value for forward movement and a negative value for retreat.
     */
    public int getMovementDelta() {
        return movementDelta;
    }
}