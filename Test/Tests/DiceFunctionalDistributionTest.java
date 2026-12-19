package Tests;

import Model.Dice;
import Model.DiceRollResult;
import Model.Difficulty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** FR-10–12 and FR-27: observable outcomes, independent of how randomness is implemented. */
class DiceFunctionalDistributionTest {
    private static final int TRIALS = 60_000;

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void normalDiceAreUniformAndMovementMatchesTheRule(Difficulty difficulty) {
        checkDistribution(difficulty, false);
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void specialUltraBoostIsUniformInEveryDifficulty(Difficulty difficulty) {
        checkDistribution(difficulty, true);
    }

    private static void checkDistribution(Difficulty difficulty, boolean special) {
        Dice dice = new Dice(new Random(20261218L + difficulty.ordinal() + (special ? 10 : 0)));
        int sides = special || difficulty == Difficulty.HARD ? 6
                : difficulty == Difficulty.MEDIUM ? 3 : 0;
        int[] regularCounts = new int[6];
        int[] multiplierCounts = new int[sides];
        int[][] combinations = new int[6][sides];
        for (int trial = 0; trial < TRIALS; trial++) {
            DiceRollResult result = special ? dice.rollSpecial(difficulty) : dice.roll(difficulty);
            int regular = result.getRegularValue();
            assertTrue(regular >= 1 && regular <= 6);
            regularCounts[regular - 1]++;
            assertEquals(difficulty, result.getDifficulty());
            assertEquals(special, result.isSpecialRoll());
            assertEquals(regular, result.getHomePathSteps());
            assertEquals(regular == 6, result.canExitCastle());
            if (sides == 0) {
                assertNull(result.getMultiplierValue());
                assertEquals(regular, result.getCommonPathSteps());
            } else {
                int multiplier = result.getMultiplierValue();
                assertTrue(multiplier >= 1 && multiplier <= sides);
                multiplierCounts[multiplier - 1]++;
                combinations[regular - 1][multiplier - 1]++;
                assertEquals(regular * (multiplier - 1), result.getCommonPathSteps());
            }
        }
        // A fixed seed makes the check reproducible; tolerance is conservative
        // and chosen against the probability in the specification, not current counts.
        assertUniform(regularCounts, 0.012);
        if (sides > 0) {
            assertUniform(multiplierCounts, 0.012);
            double expectedPair = 1.0 / (6 * sides);
            for (int[] row : combinations) {
                for (int count : row) {
                    assertEquals(expectedPair, count / (double) TRIALS, 0.007,
                            "Regular and multiplier outcomes must not be artificially correlated");
                }
            }
        }
    }

    private static void assertUniform(int[] counts, double tolerance) {
        for (int count : counts) {
            assertEquals(1.0 / counts.length, count / (double) TRIALS, tolerance);
        }
    }
}
