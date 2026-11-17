
package Model;

/**
 * Represents the result of a dice roll in the Ludo game.
 *
 * Stores the game's difficulty, the regular die value,
 * the optional multiplier value, and the type of roll.
 *
 * Iteration 2:
 * Supports special UltraBoost rolls independently of the
 * game's difficulty, while preserving all regular roll behavior.
 */
public class DiceRollResult {

    private final Difficulty difficulty;
    private final int regularValue;
    private final Integer multiplierValue;

    // Iteration 2: Distinguishes regular rolls from special rolls.
    private final RollKind rollKind;

    /**
     * Creates a regular dice roll result.
     *
     * Preserves the original Iteration 1 constructor.
     *
     * @param difficulty the game's difficulty
     * @param regularValue the regular die value (1-6)
     * @param multiplierValue the multiplier value, or null in EASY mode
     */
    public DiceRollResult(
            Difficulty difficulty,
            int regularValue,
            Integer multiplierValue) {

        this(difficulty, regularValue, multiplierValue, RollKind.NORMAL);
    }

    /**
     * Creates a dice roll result with an explicit roll type.
     *
     * Normal rolls follow the multiplier rules of the game's difficulty.
     * Special rolls use an UltraBoost multiplier (1-6) in every difficulty.
     *
     * @param difficulty the game's difficulty
     * @param regularValue the regular die value (1-6)
     * @param multiplierValue the multiplier value
     * @param rollKind the type of dice roll
     * @throws IllegalArgumentException if any value is invalid
     */
    public DiceRollResult(
            Difficulty difficulty,
            int regularValue,
            Integer multiplierValue,
            RollKind rollKind) {

        if (difficulty == null) {
            throw new IllegalArgumentException(
                    "Difficulty cannot be null");
        }

        if (rollKind == null) {
            throw new IllegalArgumentException(
                    "Roll kind cannot be null");
        }

        if (regularValue < 1 || regularValue > 6) {
            throw new IllegalArgumentException(
                    "Regular die value must be between 1 and 6");
        }

        if (rollKind == RollKind.SPECIAL) {

            // A special roll always uses UltraBoost, even in EASY or MEDIUM.
            if (multiplierValue == null
                    || multiplierValue < 1
                    || multiplierValue > 6) {
                throw new IllegalArgumentException(
                        "Special UltraBoost value must be between 1 and 6");
            }

        } else {

            // Preserve the original difficulty-based validation.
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
        }

        this.difficulty = difficulty;
        this.regularValue = regularValue;
        this.multiplierValue = multiplierValue;
        this.rollKind = rollKind;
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

    /**
     * Returns the type of dice roll.
     *
     * @return NORMAL or SPECIAL
     */
    public RollKind getRollKind() {
        return rollKind;
    }

    /**
     * Checks whether the roll was triggered by a special event.
     *
     * @return true for a special UltraBoost roll
     */
    public boolean isSpecialRoll() {
        return rollKind == RollKind.SPECIAL;
    }

    /**
     * Calculates movement steps on the common path.
     *
     * Normal EASY rolls use the regular die value.
     * Normal MEDIUM and HARD rolls use the multiplier formula.
     * Special rolls always use the UltraBoost multiplier formula,
     * regardless of the game's difficulty.
     *
     * @return the number of common path steps
     */
    public int getCommonPathSteps() {

        // Special rolls must be checked before the EASY mode rule.
        if (isSpecialRoll()) {
            return regularValue * (multiplierValue - 1);
        }

        if (difficulty == Difficulty.EASY) {
            return regularValue;
        }

        return regularValue * (multiplierValue - 1);
    }

    /**
     * Returns movement steps on the home path.
     *
     * The multiplier does not affect movement on the home path.
     *
     * @return the regular die value
     */
    public int getHomePathSteps() {
        return regularValue;
    }

    /**
     * Checks whether the regular die shows six.
     *
     * @return true if the regular die value is six
     */
    public boolean isSix() {
        return regularValue == 6;
    }

    /**
     * Checks whether the roll allows a token to exit the castle.
     *
     * @return true if the regular die value is six
     */
    public boolean canExitCastle() {
        return regularValue == 6;
    }
}
