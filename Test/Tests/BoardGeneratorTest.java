
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import Model.BoardPosition;
import Model.Difficulty;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;

class BoardGeneratorTest {

    // TODO Iteration 1:
    // Add BoardGenerator and BoardPath tests when implemented.
    // Verify path lengths (52/64/72), home paths,
    // start squares, fixed squares and special square counts.
    // Add Board.validateBoard() tests after implementation.

    @Test
    void squareStoresInitialValues() {
        Square square = new Square("common", 3, SquareType.NORMAL);

        assertEquals("common", square.getPathId());
        assertEquals(3, square.getIndex());
        assertEquals(SquareType.NORMAL, square.getType());
        assertNull(square.getOwnerColor());
        assertNull(square.getQuestionDifficulty());
    }

    @Test
    void rejectsBlankPathId() {
        assertThrows(IllegalArgumentException.class, () ->
            new Square("   ", 0, SquareType.NORMAL)
        );
    }

    @Test
    void rejectsNegativeIndex() {
        assertThrows(IllegalArgumentException.class, () ->
            new Square("common", -1, SquareType.NORMAL)
        );
    }

    @Test
    void rejectsNullSquareType() {
        assertThrows(IllegalArgumentException.class, () ->
            new Square("common", 0, null)
        );
    }

    @Test
    void normalSquareIsNotSpecial() {
        Square square = new Square("common", 0, SquareType.NORMAL);

        assertFalse(square.isSpecial());
    }

    @Test
    void specialSquareTypesAreRecognized() {
        SquareType[] types = {
            SquareType.START,
            SquareType.SAFE,
            SquareType.ARROW,
            SquareType.QUESTION,
            SquareType.SURPRISE
        };

        for (SquareType type : types) {
            Square square = new Square("common", 0, type);
            assertTrue(square.isSpecial());
        }
    }

    @Test
    void squarePositionMatchesPathAndIndex() {
        Square square = new Square("common", 7, SquareType.NORMAL);

        BoardPosition position = square.getPosition();

        assertEquals("common", position.pathId());
        assertEquals(7, position.squareIndex());
    }

    @Test
    void normalSquareCanChangeType() {
        Square square = new Square("common", 0, SquareType.NORMAL);

        square.setType(SquareType.SAFE);

        assertEquals(SquareType.SAFE, square.getType());
    }

    @Test
    void fixedSquareTypesCannotBeReplaced() {
        SquareType[] fixedTypes = {
            SquareType.START,
            SquareType.ARROW,
            SquareType.HOME
        };

        for (SquareType type : fixedTypes) {
            Square square = new Square("common", 0, type);

            assertThrows(IllegalStateException.class, () ->
                square.setType(SquareType.NORMAL)
            );
        }
    }

    @Test
    void ownerColorAllowedOnStartArrowAndHome() {
        SquareType[] allowedTypes = {
            SquareType.START,
            SquareType.ARROW,
            SquareType.HOME
        };

        for (SquareType type : allowedTypes) {
            Square square = new Square("common", 0, type);

            square.setOwnerColor(PlayerColor.RED);

            assertEquals(PlayerColor.RED, square.getOwnerColor());
        }
    }

    @Test
    void ownerColorRejectedOnNormalSquare() {
        Square square = new Square("common", 0, SquareType.NORMAL);

        assertThrows(IllegalStateException.class, () ->
            square.setOwnerColor(PlayerColor.RED)
        );
    }

    @Test
    void questionDifficultyAllowedOnlyOnQuestionSquare() {
        Square question = new Square("common", 0, SquareType.QUESTION);

        question.setQuestionDifficulty(Difficulty.EASY);

        assertEquals(Difficulty.EASY, question.getQuestionDifficulty());

        Square normal = new Square("common", 1, SquareType.NORMAL);

        assertThrows(IllegalStateException.class, () ->
            normal.setQuestionDifficulty(Difficulty.EASY)
        );
    }

    @Test
    void changingQuestionTypeClearsDifficulty() {
        Square square = new Square("common", 0, SquareType.QUESTION);

        square.setQuestionDifficulty(Difficulty.HARD);
        square.setType(SquareType.NORMAL);

        assertNull(square.getQuestionDifficulty());
    }

    @Test
    void changingFixedTypeIsRejected() {
        Square square = new Square("common", 0, SquareType.START);

        square.setOwnerColor(PlayerColor.BLUE);

        assertThrows(IllegalStateException.class, () ->
            square.setType(SquareType.SURPRISE)
        );

        assertEquals(SquareType.START, square.getType());
        assertEquals(PlayerColor.BLUE, square.getOwnerColor());
    }
}
