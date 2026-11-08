
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.Dice;
import Model.DiceRollResult;
import Model.Difficulty;

class DiceTest {

    @Test
    void easyModeUsesRegularDieOnly() {
        DiceRollResult result =
                new DiceRollResult(Difficulty.EASY, 4, null);

        assertEquals(Difficulty.EASY, result.getDifficulty());
        assertEquals(4, result.getRegularValue());
        assertNull(result.getMultiplierValue());
        assertEquals(4, result.getCommonPathSteps());
    }

    @Test
    void mediumModeCalculatesBoostSteps() {
        DiceRollResult result =
                new DiceRollResult(Difficulty.MEDIUM, 4, 3);

        assertEquals(8, result.getCommonPathSteps());
    }

    @Test
    void hardModeCalculatesUltraBoostSteps() {
        DiceRollResult result =
                new DiceRollResult(Difficulty.HARD, 5, 6);

        assertEquals(25, result.getCommonPathSteps());
    }

    @Test
    void multiplierOneProducesZeroCommonSteps() {
        for (Difficulty difficulty :
                new Difficulty[]{Difficulty.MEDIUM, Difficulty.HARD}) {

            DiceRollResult result =
                    new DiceRollResult(difficulty, 5, 1);

            assertEquals(0, result.getCommonPathSteps());
        }
    }

    @Test
    void homePathUsesRegularDieOnly() {
        for (Difficulty difficulty : Difficulty.values()) {
            Integer multiplier =
                    difficulty == Difficulty.EASY ? null : 2;

            DiceRollResult result =
                    new DiceRollResult(difficulty, 4, multiplier);

            assertEquals(4, result.getHomePathSteps());
        }
    }

    @Test
    void sixAllowsCastleExit() {
        DiceRollResult result =
                new DiceRollResult(Difficulty.EASY, 6, null);

        assertTrue(result.isSix());
        assertTrue(result.canExitCastle());
    }

    @Test
    void nonSixDoesNotAllowCastleExit() {
        for (int value = 1; value <= 5; value++) {
            DiceRollResult result =
                    new DiceRollResult(Difficulty.EASY, value, null);

            assertFalse(result.isSix());
            assertFalse(result.canExitCastle());
        }
    }

    @Test
    void sixWithZeroStepsStillAllowsCastleExit() {
        DiceRollResult result =
                new DiceRollResult(Difficulty.MEDIUM, 6, 1);

        assertEquals(0, result.getCommonPathSteps());
        assertTrue(result.canExitCastle());
    }

    @Test
    void rejectsRegularDieOutsideRange() {
        for (int value : new int[]{0, 7, -1}) {
            assertThrows(IllegalArgumentException.class, () ->
                    new DiceRollResult(Difficulty.EASY, value, null));
        }
    }

    @Test
    void rejectsInvalidEasyMultiplier() {
        assertThrows(IllegalArgumentException.class, () ->
                new DiceRollResult(Difficulty.EASY, 4, 2));
    }

    @Test
    void rejectsInvalidBoostValues() {
        for (Integer value : new Integer[]{null, 0, 4, -1}) {
            assertThrows(IllegalArgumentException.class, () ->
                    new DiceRollResult(Difficulty.MEDIUM, 4, value));
        }
    }

    @Test
    void rejectsInvalidUltraBoostValues() {
        for (Integer value : new Integer[]{null, 0, 7, -1}) {
            assertThrows(IllegalArgumentException.class, () ->
                    new DiceRollResult(Difficulty.HARD, 4, value));
        }
    }

    @Test
    void rejectsNullDifficulty() {
        assertThrows(IllegalArgumentException.class, () ->
                new DiceRollResult(null, 4, null));

        Dice dice = new Dice();

        assertThrows(IllegalArgumentException.class, () ->
                dice.roll(null));
    }

    @Test
    void rejectsNullRandom() {
        assertThrows(IllegalArgumentException.class, () ->
                new Dice(null));
    }

    @Test
    void easyRollProducesValidValues() {
        Dice dice = new Dice(new Random(123));

        for (int i = 0; i < 100; i++) {
            DiceRollResult result = dice.roll(Difficulty.EASY);

            assertTrue(result.getRegularValue() >= 1);
            assertTrue(result.getRegularValue() <= 6);
            assertNull(result.getMultiplierValue());
        }
    }

    @Test
    void mediumRollProducesValidValues() {
        Dice dice = new Dice(new Random(123));

        for (int i = 0; i < 100; i++) {
            DiceRollResult result = dice.roll(Difficulty.MEDIUM);

            assertTrue(result.getRegularValue() >= 1);
            assertTrue(result.getRegularValue() <= 6);
            assertNotNull(result.getMultiplierValue());
            assertTrue(result.getMultiplierValue() >= 1);
            assertTrue(result.getMultiplierValue() <= 3);
        }
    }

    @Test
    void hardRollProducesValidValues() {
        Dice dice = new Dice(new Random(123));

        for (int i = 0; i < 100; i++) {
            DiceRollResult result = dice.roll(Difficulty.HARD);

            assertTrue(result.getRegularValue() >= 1);
            assertTrue(result.getRegularValue() <= 6);
            assertNotNull(result.getMultiplierValue());
            assertTrue(result.getMultiplierValue() >= 1);
            assertTrue(result.getMultiplierValue() <= 6);
        }
    }

    @Test
    void easyModeCoversAllRegularDieValues() {
        for (int regular = 1; regular <= 6; regular++) {
            DiceRollResult result = new DiceRollResult(
                Difficulty.EASY, regular, null
            );

            assertEquals(regular, result.getRegularValue());
            assertEquals(regular, result.getCommonPathSteps());
            assertEquals(regular, result.getHomePathSteps());
            assertEquals(regular == 6, result.isSix());
            assertEquals(regular == 6, result.canExitCastle());
        }
    }

    @Test
    void mediumModeCoversAllValidCombinations() {
        int combinations = 0;

        for (int regular = 1; regular <= 6; regular++) {
            for (int multiplier = 1; multiplier <= 3; multiplier++) {
                DiceRollResult result = new DiceRollResult(
                    Difficulty.MEDIUM, regular, multiplier
                );

                assertEquals(
                    regular * (multiplier - 1),
                    result.getCommonPathSteps()
                );

                assertEquals(regular, result.getHomePathSteps());
                assertEquals(regular == 6, result.canExitCastle());

                combinations++;
            }
        }

        assertEquals(18, combinations);
    }

    @Test
    void hardModeCoversAllValidCombinations() {
        int combinations = 0;

        for (int regular = 1; regular <= 6; regular++) {
            for (int multiplier = 1; multiplier <= 6; multiplier++) {
                DiceRollResult result = new DiceRollResult(
                    Difficulty.HARD, regular, multiplier
                );

                assertEquals(
                    regular * (multiplier - 1),
                    result.getCommonPathSteps()
                );

                assertEquals(regular, result.getHomePathSteps());
                assertEquals(regular == 6, result.isSix());
                assertEquals(regular == 6, result.canExitCastle());

                combinations++;
            }
        }

        assertEquals(36, combinations);
    }

    @Test
    void diceUsesInjectedRandomValues() {
        Random fixedRandom = new Random() {
            private static final long serialVersionUID = 1L;

            @Override
            public int nextInt(int bound) {
                return bound - 1;
            }
        };

        Dice dice = new Dice(fixedRandom);

        DiceRollResult easy = dice.roll(Difficulty.EASY);
        assertEquals(6, easy.getRegularValue());
        assertNull(easy.getMultiplierValue());

        DiceRollResult medium = dice.roll(Difficulty.MEDIUM);
        assertEquals(6, medium.getRegularValue());
        assertEquals(3, medium.getMultiplierValue());
        assertEquals(12, medium.getCommonPathSteps());

        DiceRollResult hard = dice.roll(Difficulty.HARD);
        assertEquals(6, hard.getRegularValue());
        assertEquals(6, hard.getMultiplierValue());
        assertEquals(30, hard.getCommonPathSteps());
    }

    @Test
    void diceUsesMinimumRandomValues() {
        Random minimumRandom = new Random() {
            private static final long serialVersionUID = 1L;

            @Override
            public int nextInt(int bound) {
                return 0;
            }
        };

        Dice dice = new Dice(minimumRandom);

        DiceRollResult easy = dice.roll(Difficulty.EASY);
        assertEquals(1, easy.getRegularValue());
        assertNull(easy.getMultiplierValue());
        assertEquals(1, easy.getCommonPathSteps());

        DiceRollResult medium = dice.roll(Difficulty.MEDIUM);
        assertEquals(1, medium.getRegularValue());
        assertEquals(1, medium.getMultiplierValue());
        assertEquals(0, medium.getCommonPathSteps());

        DiceRollResult hard = dice.roll(Difficulty.HARD);
        assertEquals(1, hard.getRegularValue());
        assertEquals(1, hard.getMultiplierValue());
        assertEquals(0, hard.getCommonPathSteps());
    }

    @Test
    void diceRequestsCorrectRandomBoundsForEachDifficulty() {
        java.util.ArrayList<Integer> requestedBounds =
            new java.util.ArrayList<>();

        Random trackingRandom = new Random() {
            private static final long serialVersionUID = 1L;

            @Override
            public int nextInt(int bound) {
                requestedBounds.add(bound);
                return 0;
            }
        };

        Dice dice = new Dice(trackingRandom);

        dice.roll(Difficulty.EASY);
        assertEquals(
            java.util.List.of(6),
            requestedBounds
        );

        requestedBounds.clear();

        dice.roll(Difficulty.MEDIUM);
        assertEquals(
            java.util.List.of(6, 3),
            requestedBounds
        );

        requestedBounds.clear();

        dice.roll(Difficulty.HARD);
        assertEquals(
            java.util.List.of(6, 6),
            requestedBounds
        );
    }

    @Test
    void eachDiceRollReturnsNewResultInstance() {

        Dice dice = new Dice(new Random(123));

        for (Difficulty difficulty : Difficulty.values()) {

            DiceRollResult first = dice.roll(difficulty);
            DiceRollResult second = dice.roll(difficulty);

            assertNotNull(first);
            assertNotNull(second);

            assertNotSame(
                first,
                second,
                "Each roll must return a new DiceRollResult instance for "
                    + difficulty
            );
        }
    }
}
