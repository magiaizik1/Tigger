
package Model;

import java.util.Random;

/**
 * Implements the special UltraBoost dice rolling procedure.
 *
 * This class is a concrete implementation of the
 * DiceRollProcedure Template Method.
 *
 * Iteration 2:
 * Special rolls are triggered by specific game events
 * and always use:
 * - A regular six-sided die (1-6).
 * - An UltraBoost multiplier (1-6).
 *
 * Unlike normal rolls, special rolls use UltraBoost
 * regardless of the game's difficulty.
 *
 * The rolling sequence is inherited from DiceRollProcedure.
 * This class only defines the multiplier rule and roll type.
 *
 * Special rolls do not affect the consecutive sixes counter
 * or the player's eligibility for a regular extra roll.
 * These rules are managed separately by TurnManager.
 *
 * @see DiceRollProcedure
 * @see DiceRollResult
 * @see RollKind
 */
public final class SpecialDiceRoll extends DiceRollProcedure {

    /**
     * Creates a special dice rolling procedure.
     *
     * The injected Random instance allows deterministic
     * unit testing and consistent random number generation.
     *
     * @param random the random number generator
     * @throws IllegalArgumentException if random is null
     */
    public SpecialDiceRoll(Random random) {
        super(random);
    }

    /**
     * Rolls an UltraBoost multiplier independently
     * of the game's difficulty.
     *
     * Unlike NormalDiceRoll:
     * - EASY uses UltraBoost instead of no multiplier.
     * - MEDIUM uses UltraBoost instead of Boost.
     * - HARD continues to use UltraBoost.
     *
     * The multiplier is always between 1 and 6.
     *
     * Movement on the common path is calculated by
     * DiceRollResult using:
     *
     * regularValue * (multiplierValue - 1)
     *
     * Movement on the home path uses only the regular
     * die value, without applying the multiplier.
     *
     * @param difficulty the current game's difficulty
     * @return an UltraBoost multiplier between 1 and 6
     */
    @Override
    protected Integer rollMultiplier(Difficulty difficulty) {
        return rollDie(6);
    }

    /**
     * Identifies this procedure as a special dice roll.
     *
     * @return RollKind.SPECIAL
     */
    @Override
    protected RollKind getRollKind() {
        return RollKind.SPECIAL;
    }
}
