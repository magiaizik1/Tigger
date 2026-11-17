
package Model;

import java.util.Random;

/**
 * Implements the normal dice rolling procedure.
 *
 * This class is a concrete implementation of the
 * DiceRollProcedure Template Method.
 *
 * It preserves the original dice rules from Iteration 1:
 * - EASY: Regular six-sided die only.
 * - MEDIUM: Regular die and Boost multiplier (1-3).
 * - HARD: Regular die and UltraBoost multiplier (1-6).
 *
 * The rolling sequence is inherited from DiceRollProcedure.
 * This class only defines the multiplier rules and roll type.
 *
 * @see DiceRollProcedure
 * @see DiceRollResult
 */
public final class NormalDiceRoll extends DiceRollProcedure {

    /**
     * Creates a normal dice rolling procedure.
     *
     * The injected Random instance allows deterministic
     * testing and preserves the existing dice behavior.
     *
     * @param random the random number generator
     * @throws IllegalArgumentException if random is null
     */
    public NormalDiceRoll(Random random) {
        super(random);
    }

    /**
     * Rolls the appropriate multiplier according to
     * the game's difficulty.
     *
     * EASY does not use a multiplier.
     * MEDIUM uses a three-sided Boost die.
     * HARD uses a six-sided UltraBoost die.
     *
     * @param difficulty the current game's difficulty
     * @return the multiplier value, or null for EASY
     * @throws IllegalArgumentException if the difficulty is unsupported
     */
    @Override
    protected Integer rollMultiplier(Difficulty difficulty) {

        switch (difficulty) {

            case EASY:
                return null;

            case MEDIUM:
                return rollDie(3);

            case HARD:
                return rollDie(6);

            default:
                throw new IllegalArgumentException(
                        "Unsupported difficulty: " + difficulty);
        }
    }

    /**
     * Identifies this procedure as a normal dice roll.
     *
     * Normal rolls follow the game's difficulty rules
     * and are processed by the regular turn mechanism.
     *
     * @return RollKind.NORMAL
     */
    @Override
    protected RollKind getRollKind() {
        return RollKind.NORMAL;
    }
}
