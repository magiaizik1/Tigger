
package Model;

public class DiceRollResult {

    private final Difficulty difficulty;
    private final int regularValue;
    private final Integer multiplierValue;

    public DiceRollResult(
            Difficulty difficulty,
            int regularValue,
            Integer multiplierValue) {

        if (difficulty == null) {
            throw new IllegalArgumentException(
                    "Difficulty cannot be null");
        }

        if (regularValue < 1 || regularValue > 6) {
            throw new IllegalArgumentException(
                    "Regular die value must be between 1 and 6");
        }

        switch (difficulty) {
            case EASY:
                if (multiplierValue != null) {
                    throw new IllegalArgumentException(
                            "Easy mode must not have a multiplier");
                }
                break;

            case MEDIUM:
                if (multiplierValue == null
                        || multiplierValue < 1
                        || multiplierValue > 3) {
                    throw new IllegalArgumentException(
                            "Boost value must be between 1 and 3");
                }
                break;

            case HARD:
                if (multiplierValue == null
                        || multiplierValue < 1
                        || multiplierValue > 6) {
                    throw new IllegalArgumentException(
                            "UltraBoost value must be between 1 and 6");
                }
                break;
        }

        this.difficulty = difficulty;
        this.regularValue = regularValue;
        this.multiplierValue = multiplierValue;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public int getRegularValue() {
        return regularValue;
    }

    public Integer getMultiplierValue() {
        return multiplierValue;
    }

    public int getCommonPathSteps() {
        if (difficulty == Difficulty.EASY) {
            return regularValue;
        }

        return regularValue * (multiplierValue - 1);
    }

    public int getHomePathSteps() {
        return regularValue;
    }

    public boolean isSix() {
        return regularValue == 6;
    }

    public boolean canExitCastle() {
        return regularValue == 6;
    }
}
