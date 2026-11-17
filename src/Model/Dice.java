
package Model;

import java.util.Random;

/**
 * Handles dice rolling in the Ludo game.
 *
 * Iteration 1:
 * Supports regular dice rolls according to the game's difficulty.
 *
 * Iteration 2:
 * Integrates the Template Method design pattern to support
 * both normal rolls and special UltraBoost rolls.
 *
 * The existing constructors and roll(Difficulty) method
 * remain available to preserve Iteration 1 compatibility.
 *
 * Dice is responsible only for generating dice results.
 * Turn rules, consecutive sixes, and extra turns are
 * managed separately by TurnManager.
 *
 * @see DiceRollProcedure
 * @see NormalDiceRoll
 * @see SpecialDiceRoll
 * @see DiceRollResult
 */
public class Dice {

    private final Random random;

    // Iteration 2: Dice rolling procedures.
    private final DiceRollProcedure normalRollProcedure;
    private final DiceRollProcedure specialRollProcedure;

    /**
     * Creates a Dice instance with a new random generator.
     *
     * Preserves the default constructor from Iteration 1.
     */
    public Dice() {
        this(new Random());
    }

    /**
     * Creates a Dice instance with an injected random generator.
     *
     * The same Random instance is shared by both rolling
     * procedures to preserve deterministic testing.
     *
     * @param random the random number generator
     * @throws IllegalArgumentException if random is null
     */
    public Dice(Random random) {

        if (random == null) {
            throw new IllegalArgumentException(
                    "Random cannot be null");
        }

        this.random = random;

        // Iteration 2: Initialize the Template Method implementations.
        this.normalRollProcedure = new NormalDiceRoll(this.random);
        this.specialRollProcedure = new SpecialDiceRoll(this.random);
    }

    /**
     * Performs a normal dice roll according to game difficulty.
     *
     * EASY: Regular die only (1-6).
     * MEDIUM: Regular die (1-6) and Boost (1-3).
     * HARD: Regular die (1-6) and UltraBoost (1-6).
     *
     * Iteration 2:
     * Delegates the rolling algorithm to NormalDiceRoll.
     *
     * The original public method signature and behavior
     * are preserved for Iteration 1 compatibility.
     *
     * @param difficulty the current game's difficulty
     * @return the normal dice roll result
     * @throws IllegalArgumentException if difficulty is null
     */
    public DiceRollResult roll(Difficulty difficulty) {

        if (difficulty == null) {
            throw new IllegalArgumentException(
                    "Difficulty cannot be null");
        }

        return normalRollProcedure.roll(difficulty);
    }

    /**
     * Performs a special UltraBoost roll.
     *
     * Iteration 2:
     * Special rolls always use a regular six-sided die
     * and a six-sided UltraBoost multiplier, regardless
     * of the game's difficulty.
     *
     * The rolling sequence is delegated to SpecialDiceRoll
     * through the DiceRollProcedure Template Method.
     *
     * A special roll does not directly change the active
     * player, consecutive sixes counter, or extra roll
     * eligibility. These responsibilities belong to TurnManager.
     *
     * @param gameDifficulty the current game's difficulty
     * @return the special UltraBoost dice roll result
     * @throws IllegalArgumentException if gameDifficulty is null
     */
    public DiceRollResult rollSpecial(Difficulty gameDifficulty) {

        if (gameDifficulty == null) {
            throw new IllegalArgumentException(
                    "Difficulty cannot be null");
        }

        return specialRollProcedure.roll(gameDifficulty);
    }

    /**
     * Original Iteration 1 helper for rolling a regular die.
     *
     * Retained unchanged for compatibility with the
     * existing implementation. The Template Method now
     * performs this operation for normal and special rolls.
     *
     * @return a value between 1 and 6
     */
    private int rollRegularDie() {
        return random.nextInt(6) + 1;
    }

    /**
     * Original Iteration 1 helper for rolling a Boost die.
     *
     * Retained unchanged. NormalDiceRoll now handles
     * the Boost multiplier in MEDIUM difficulty.
     *
     * @return a value between 1 and 3
     */
    private int rollBoost() {
        return random.nextInt(3) + 1;
    }

    /**
     * Original Iteration 1 helper for rolling an UltraBoost die.
     *
     * Retained unchanged. NormalDiceRoll and SpecialDiceRoll
     * now handle UltraBoost through the Template Method.
     *
     * @return a value between 1 and 6
     */
    private int rollUltraBoost() {
        return random.nextInt(6) + 1;
    }
}
