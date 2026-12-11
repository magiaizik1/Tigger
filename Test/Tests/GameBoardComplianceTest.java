package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

import Model.Board;
import Model.BoardGenerator;
import Model.BoardPath;
import Model.BoardPosition;
import Model.Difficulty;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;

class GameBoardComplianceTest {

    @Test
    void threeDifficultiesMatchSrs() {
        for (Difficulty difficulty : Difficulty.values()) {

            Board board = new BoardGenerator(new Random(42))
                    .createBoard(difficulty);

            verifyBoardStructure(board, difficulty);
            verifySpecialSquares(board, difficulty);
            verifyFixedPositions(board, difficulty);
        }
    }

    @Test
    void generatedSquaresDoNotOverlap() {
        for (Difficulty difficulty : Difficulty.values()) {

            for (int seed = 0; seed < 100; seed++) {

                Board board = new BoardGenerator(new Random(seed))
                        .createBoard(difficulty);

                String context = difficulty + ", seed=" + seed;

                Set<BoardPosition> positions = new HashSet<>();

                Set<Square> instances = Collections.newSetFromMap(
                        new IdentityHashMap<>());

                for (BoardPath path : board.getCommonPaths()) {
                    verifyUniqueSquares(
                            board, path, positions, instances, context);
                }

                for (PlayerColor color : PlayerColor.values()) {
                    verifyUniqueSquares(
                            board,
                            board.getHomePath(color),
                            positions,
                            instances,
                            context);
                }

                int expectedTotal = switch (difficulty) {
                    case EASY -> 76;
                    case MEDIUM -> 140;
                    case HARD -> 212;
                };

                assertEquals(expectedTotal, positions.size(), context);
                assertEquals(expectedTotal, instances.size(), context);

                verifyBoardStructure(board, difficulty);
                verifySpecialSquares(board, difficulty);
                verifyFixedPositions(board, difficulty);

                assertDoesNotThrow(board::validateBoard, context);
            }
        }
    }

    private void verifyBoardStructure(
            Board board, Difficulty difficulty) {

        List<Integer> expectedLengths = switch (difficulty) {
            case EASY -> List.of(52);
            case MEDIUM -> List.of(52, 64);
            case HARD -> List.of(52, 64, 72);
        };

        List<Integer> actualLengths = board.getCommonPaths()
                .stream()
                .map(BoardPath::size)
                .sorted()
                .toList();

        assertEquals(difficulty, board.getDifficulty());
        assertEquals(expectedLengths, actualLengths);

        for (BoardPath path : board.getCommonPaths()) {
            assertFalse(path.isHomePath());
        }

        for (PlayerColor color : PlayerColor.values()) {

            BoardPath home = board.getHomePath(color);

            assertNotNull(home);
            assertTrue(home.isHomePath());
            assertEquals(6, home.size());

            for (Square square : home.getSquares()) {
                assertEquals(SquareType.HOME, square.getType());
                assertEquals(color, square.getOwnerColor());
                assertNull(square.getQuestionDifficulty());
            }
        }
    }

    private void verifySpecialSquares(
            Board board, Difficulty difficulty) {

        List<Square> squares = board.getCommonPaths()
                .stream()
                .flatMap(path -> path.getSquares().stream())
                .toList();

        int expectedSafe = switch (difficulty) {
            case EASY -> 4;
            case MEDIUM -> 8;
            case HARD -> 12;
        };

        int expectedQuestionsPerLevel = switch (difficulty) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        int expectedSurprises = switch (difficulty) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        int expectedArrows = switch (difficulty) {
            case EASY -> 4;
            case MEDIUM -> 8;
            case HARD -> 12;
        };

        assertEquals(4,
                countSquares(squares, SquareType.START));

        assertEquals(expectedSafe,
                countSquares(squares, SquareType.SAFE));

        assertEquals(expectedArrows,
                countSquares(squares, SquareType.ARROW));

        assertEquals(expectedQuestionsPerLevel * 3,
                countSquares(squares, SquareType.QUESTION));

        assertEquals(expectedSurprises,
                countSquares(squares, SquareType.SURPRISE));

        assertEquals(0,
                countSquares(squares, SquareType.HOME));

        for (Difficulty questionLevel : Difficulty.values()) {

            long actual = squares.stream()
                    .filter(square ->
                            square.getType() == SquareType.QUESTION)
                    .filter(square ->
                            square.getQuestionDifficulty() == questionLevel)
                    .count();

            assertEquals(expectedQuestionsPerLevel, actual);
        }

        for (Square square : squares) {

            if (square.getType() == SquareType.QUESTION) {
                assertNotNull(square.getQuestionDifficulty());
            } else {
                assertNull(square.getQuestionDifficulty());
            }

            if (square.getType() == SquareType.START
                    || square.getType() == SquareType.ARROW) {

                assertNotNull(square.getOwnerColor());

            } else {

                assertNull(square.getOwnerColor());
            }
        }
    }

    private void verifyFixedPositions(
            Board board, Difficulty difficulty) {

        Map<PlayerColor, BoardPosition> expectedStarts =
                TestBoards.starts(difficulty);

        Map<BoardPosition, PlayerColor> expectedArrows =
                TestBoards.arrows(difficulty);

        for (Map.Entry<PlayerColor, BoardPosition> entry
                : expectedStarts.entrySet()) {

            PlayerColor color = entry.getKey();
            BoardPosition position = entry.getValue();

            assertEquals(position, board.getStartPosition(color));

            Square square = board.getSquare(position);

            assertEquals(SquareType.START, square.getType());
            assertEquals(color, square.getOwnerColor());
        }

        for (Map.Entry<BoardPosition, PlayerColor> entry
                : expectedArrows.entrySet()) {

            Square square = board.getSquare(entry.getKey());

            assertEquals(SquareType.ARROW, square.getType());
            assertEquals(entry.getValue(), square.getOwnerColor());
        }
    }

    private void verifyUniqueSquares(
            Board board,
            BoardPath path,
            Set<BoardPosition> positions,
            Set<Square> instances,
            String context) {

        for (int index = 0; index < path.size(); index++) {

            Square square = path.getSquare(index);

            BoardPosition position =
                    new BoardPosition(path.getId(), index);

            assertNotNull(square, context);
            assertEquals(index, square.getIndex(), context);

            assertTrue(positions.add(position),
                    "Duplicate position: " + position + ", " + context);

            assertTrue(instances.add(square),
                    "Reused square: " + position + ", " + context);

            assertTrue(board.containsPosition(position), context);
            assertSame(square, board.getSquare(position), context);
        }
    }

    private long countSquares(
            List<Square> squares, SquareType type) {

        return squares.stream()
                .filter(square -> square.getType() == type)
                .count();
    }
    @Test
    void randomizedSpecialSquaresVaryAcrossSeeds() {

        for (Difficulty difficulty : Difficulty.values()) {

            Set<Set<BoardPosition>> safeLayouts = new HashSet<>();
            Set<Set<BoardPosition>> questionLayouts = new HashSet<>();
            Set<Set<BoardPosition>> surpriseLayouts = new HashSet<>();

            for (int seed = 0; seed < 100; seed++) {

                Board board = new BoardGenerator(new Random(seed))
                        .createBoard(difficulty);

                verifyFixedPositions(board, difficulty);

                safeLayouts.add(
                        positionsOfType(board, SquareType.SAFE));

                questionLayouts.add(
                        positionsOfType(board, SquareType.QUESTION));

                surpriseLayouts.add(
                        positionsOfType(board, SquareType.SURPRISE));
            }

            assertTrue(safeLayouts.size() > 1,
                    "Safe square positions must vary: " + difficulty);

            if (difficulty != Difficulty.EASY) {

                assertTrue(questionLayouts.size() > 1,
                        "Question square positions must vary: " + difficulty);

                assertTrue(surpriseLayouts.size() > 1,
                        "Surprise square positions must vary: " + difficulty);
            }
        }
    }

    private Set<BoardPosition> positionsOfType(
            Board board, SquareType type) {

        Set<BoardPosition> positions = new HashSet<>();

        for (BoardPath path : board.getCommonPaths()) {

            for (int index = 0; index < path.size(); index++) {

                if (path.getSquare(index).getType() == type) {

                    positions.add(
                            new BoardPosition(path.getId(), index));
                }
            }
        }

        return positions;
    }
}