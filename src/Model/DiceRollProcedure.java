
package Model;

import java.util.Random;

/**
 * Defines the shared dice rolling procedure using the
 * Template Method design pattern.
 *
 * The algorithm consists of three steps:
 * 1. Roll the regular six-sided die.
 * 2. Roll the appropriate multiplier, if required.
 * 3. Create the final DiceRollResult.
 *
 * Subclasses customize the multiplier and roll type
 * without changing the overall rolling procedure.
 *
 * Iteration 2:
 * Supports both normal rolls and special UltraBoost rolls,
 * while preserving the dice rules from Iteration 1.
 */
public abstract class DiceRollProcedure {

    private final Random random;

    /**
     * Creates a dice rolling procedure with an injected
     * random number generator.
     *
     * Using an injected Random instance allows deterministic
     * unit testing.
     *
     * @param random the random number generator
     * @throws IllegalArgumentException if random is null
     */
    protected DiceRollProcedure(Random random) {

        if (random == null) {
            throw new IllegalArgumentException(
                    "Random cannot be null");
        }

        this.random = random;
    }

    /**
     * Template Method defining the complete dice roll sequence.
     *
     * The sequence is fixed for all roll types:
     * 1. Validate the difficulty.
     * 2. Roll the regular die.
     * 3. Obtain the multiplier from the subclass.
     * 4. Create the dice roll result.
     *
     * This method is final to prevent subclasses from
     * changing the required algorithm sequence.
     *
     * @param difficulty the current game's difficulty
     * @return the completed dice roll result
     * @throws IllegalArgumentException if difficulty is null
     */
    public final DiceRollResult roll(Difficulty difficulty) {

        if (difficulty == null) {
            throw new IllegalArgumentException(
                    "Difficulty cannot be null");
        }

        // Step 1: Roll the regular six-sided die.
        int regularValue = rollDie(6);

        // Step 2: Apply the subclass-specific multiplier rule.
        Integer multiplierValue = rollMultiplier(difficulty);

        // Step 3: Build the result with the correct roll type.
        return new DiceRollResult(
                difficulty,
                regularValue,
                multiplierValue,
                getRollKind()
        );
    }

    /**
     * Generates a random die value between 1 and the
     * specified number of sides, inclusive.
     *
     * Shared by normal and special rolling procedures.
     *
     * @param sides the number of sides on the die
     * @return a random value between 1 and sides
     * @throws IllegalArgumentException if sides is not positive
     */
    protected final int rollDie(int sides) {

        if (sides <= 0) {
            throw new IllegalArgumentException(
                    "Number of die sides must be positive");
        }

        return random.nextInt(sides) + 1;
    }

    /**
     * Defines the multiplier calculation for this roll type.
     *
     * Normal rolls follow the game's difficulty:
     * EASY uses no multiplier.
     * MEDIUM uses Boost (1-3).
     * HARD uses UltraBoost (1-6).
     *
     * Special rolls always use UltraBoost (1-6),
     * regardless of difficulty.
     *
     * @param difficulty the current game's difficulty
     * @return the multiplier value, or null when not required
     */
    protected abstract Integer rollMultiplier(Difficulty difficulty);

    /**
     * Identifies the type of dice roll produced
     * by this procedure.
     *
     * @return NORMAL or SPECIAL
     */
    protected abstract RollKind getRollKind();
}
