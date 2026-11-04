
package Model;

import java.util.Random;

public class Dice {

    private final Random random;

    public Dice() {
        this(new Random());
    }

    public Dice(Random random) {
        if (random == null) {
            throw new IllegalArgumentException(
                    "Random cannot be null");
        }

        this.random = random;
    }

    public DiceRollResult roll(Difficulty difficulty) {

        if (difficulty == null) {
            throw new IllegalArgumentException(
                    "Difficulty cannot be null");
        }

        int regularValue = rollRegularDie();
        Integer multiplierValue = null;

        switch (difficulty) {
            case EASY:
                break;

            case MEDIUM:
                multiplierValue = rollBoost();
                break;

            case HARD:
                multiplierValue = rollUltraBoost();
                break;
        }

        return new DiceRollResult(
                difficulty,
                regularValue,
                multiplierValue
        );
    }

    private int rollRegularDie() {
        return random.nextInt(6) + 1;
    }

    private int rollBoost() {
        return random.nextInt(3) + 1;
    }

    private int rollUltraBoost() {
        return random.nextInt(6) + 1;
    }
}
