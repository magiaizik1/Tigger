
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
}
