package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import Model.*;

/**
 * Section 4.4.1: factory products.
 * Complements the existing BoardGeneratorTest without duplicating it.
 */
class BoardLayoutCreatorFunctionalTest {

    @Test
    void easyCreatorSuppliesTheEasyLayoutContract() {
        verify(
                new EasyBoardLayoutCreator(),
                Difficulty.EASY,
                List.of(52),
                4, 0, 0);
    }

    @Test
    void mediumCreatorSuppliesTheMediumLayoutContract() {
        verify(
                new MediumBoardLayoutCreator(),
                Difficulty.MEDIUM,
                List.of(52, 64),
                8, 2, 2);
    }

    @Test
    void hardCreatorSuppliesTheHardLayoutContract() {
        verify(
                new HardBoardLayoutCreator(),
                Difficulty.HARD,
                List.of(52, 64, 72),
                12, 3, 3);
    }

    private static void verify(
            BoardLayoutCreator creator,
            Difficulty difficulty,
            List<Integer> lengths,
            int safe,
            int questions,
            int surprises) {

        BoardLayout first = creator.createLayout();
        BoardLayout second = creator.createLayout();

        // Verify public configuration values, not implementation identity.
        for (BoardLayout layout : List.of(first, second)) {
            assertEquals(lengths, layout.getCommonPathLengths());
            assertEquals(safe, layout.getSafeSquareCount());
            assertEquals(questions, layout.getQuestionsPerDifficulty());
            assertEquals(surprises, layout.getSurpriseSquareCount());

            assertEquals(
                    TestBoards.starts(difficulty),
                    layout.getStartPositions());

            assertEquals(
                    TestBoards.arrows(difficulty),
                    layout.getArrowPositions());
        }
    }
}