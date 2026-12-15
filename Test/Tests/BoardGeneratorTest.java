package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.Board;
import Model.BoardGenerator;
import Model.BoardPath;
import Model.BoardPosition;
import Model.Difficulty;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;

class BoardGeneratorTest {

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

    @Test
    void generatedBoardsHaveRequiredPathsAndHomes() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = new BoardGenerator(
                new Random(42)
            ).createBoard(difficulty);

            assertEquals(difficulty, board.getDifficulty());

            int expectedPaths =
                difficulty == Difficulty.EASY ? 1 :
                difficulty == Difficulty.MEDIUM ? 2 : 3;

            assertEquals(
                expectedPaths,
                board.getCommonPaths().size()
            );

            assertEquals(
                52,
                board.getPath(BoardPath.COMMON_52).size()
            );

            assertEquals(
                difficulty == Difficulty.EASY,
                board.getPath(BoardPath.COMMON_64) == null
            );

            assertEquals(
                difficulty != Difficulty.HARD,
                board.getPath(BoardPath.COMMON_72) == null
            );

            if (difficulty != Difficulty.EASY) {
                assertEquals(
                    64,
                    board.getPath(BoardPath.COMMON_64).size()
                );
            }

            if (difficulty == Difficulty.HARD) {
                assertEquals(
                    72,
                    board.getPath(BoardPath.COMMON_72).size()
                );
            }

            for (PlayerColor color : PlayerColor.values()) {
                BoardPath home = board.getHomePath(color);

                assertNotNull(home);
                assertEquals(6, home.size());
                assertTrue(home.isHomePath());

                for (Square square : home.getSquares()) {
                    assertEquals(SquareType.HOME, square.getType());
                    assertEquals(color, square.getOwnerColor());
                }

                BoardPosition start =
                    board.getStartPosition(color);

                assertTrue(board.containsPosition(start));

                assertEquals(
                    SquareType.START,
                    board.getSquare(start).getType()
                );

                assertEquals(
                    color,
                    board.getSquare(start).getOwnerColor()
                );
            }

            assertDoesNotThrow(board::validateBoard);
        }
    }

    @Test
    void generatedBoardsHaveRequiredSpecialSquareCounts() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = new BoardGenerator(
                new Random(77)
            ).createBoard(difficulty);

            Map<SquareType, Long> counts =
                new EnumMap<>(SquareType.class);

            Map<Difficulty, Long> questionLevels =
                new EnumMap<>(Difficulty.class);

            for (BoardPath path : board.getCommonPaths()) {
                for (Square square : path.getSquares()) {
                    counts.merge(
                        square.getType(), 1L, Long::sum
                    );

                    if (square.getType() == SquareType.QUESTION) {
                        questionLevels.merge(
                            square.getQuestionDifficulty(),
                            1L,
                            Long::sum
                        );
                    }
                }
            }

            assertEquals(
                4L,
                counts.getOrDefault(SquareType.START, 0L).longValue()
            );

            long expectedSafe =
                difficulty == Difficulty.EASY ? 4L :
                difficulty == Difficulty.MEDIUM ? 8L : 12L;

            assertEquals(
                expectedSafe,
                counts.getOrDefault(SquareType.SAFE, 0L).longValue()
            );

            long each =
                difficulty == Difficulty.EASY ? 0L :
                difficulty == Difficulty.MEDIUM ? 2L : 3L;

            assertEquals(
                each * 3,
                counts.getOrDefault(
                    SquareType.QUESTION, 0L
                ).longValue()
            );

            long expectedSurprise =
                difficulty == Difficulty.EASY ? 0L :
                difficulty == Difficulty.MEDIUM ? 2L : 3L;

            assertEquals(
                expectedSurprise,
                counts.getOrDefault(
                    SquareType.SURPRISE, 0L
                ).longValue()
            );

            for (Difficulty level : Difficulty.values()) {
                assertEquals(
                    each,
                    questionLevels.getOrDefault(
                        level, 0L
                    ).longValue()
                );
            }
        }
    }

    @Test
    void generatedSquaresAreFrozen() {
        Board board = new BoardGenerator(
            new Random(5)
        ).createBoard(Difficulty.HARD);

        Square square = board.getPath(
            BoardPath.COMMON_52
        ).getSquare(0);

        assertThrows(IllegalStateException.class, () ->
            square.setType(SquareType.SURPRISE)
        );

        assertThrows(IllegalStateException.class, () ->
            square.setOwnerColor(PlayerColor.RED)
        );

        assertThrows(IllegalStateException.class, () ->
            square.setQuestionDifficulty(Difficulty.EASY)
        );
    }

    @Test
    void boardPositionLookupAndBounds() {
        Board board = new BoardGenerator(
            new Random(5)
        ).createBoard(Difficulty.EASY);

        BoardPosition position = new BoardPosition(
            BoardPath.COMMON_52, 0
        );

        assertTrue(board.containsPosition(position));

        assertSame(
            board.getPath(BoardPath.COMMON_52).getSquare(0),
            board.getSquare(position)
        );

        assertFalse(board.containsPosition(null));

        assertFalse(board.containsPosition(
            new BoardPosition("UNKNOWN", 0)
        ));

        assertFalse(board.containsPosition(
            new BoardPosition(BoardPath.COMMON_52, 52)
        ));

        assertThrows(IllegalArgumentException.class, () ->
            board.getSquare(
                new BoardPosition("UNKNOWN", 0)
            )
        );
    }

    @Test
    void generatorRejectsNullInputs() {
        assertThrows(NullPointerException.class, () ->
            new BoardGenerator(null)
        );

        assertThrows(NullPointerException.class, () ->
            new BoardGenerator().createBoard(null)
        );
    }

    @Test
    void boardPathRejectsMalformedSquares() {
        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(
                BoardPath.COMMON_52,
                List.of(),
                null
            )
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(
                "INVALID",
                List.of(
                    new Square(
                        "INVALID", 0, SquareType.NORMAL
                    )
                ),
                null
            )
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(
                BoardPath.COMMON_52,
                List.of(
                    new Square(
                        BoardPath.COMMON_52,
                        1,
                        SquareType.NORMAL
                    )
                ),
                null
            )
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(
                BoardPath.homeId(PlayerColor.RED),
                List.of(
                    new Square(
                        BoardPath.homeId(PlayerColor.RED),
                        0,
                        SquareType.HOME
                    )
                ),
                PlayerColor.BLUE
            )
        );
    }

    @Test
    void generatedPathsAreReadOnly() {
        Board board = new BoardGenerator(
            new Random(5)
        ).createBoard(Difficulty.EASY);

        assertThrows(UnsupportedOperationException.class, () ->
            board.getCommonPaths().clear()
        );

        assertThrows(UnsupportedOperationException.class, () ->
            board.getPath(
                BoardPath.COMMON_52
            ).getSquares().clear()
        );
    }

    @Test
    void easyStartPositionsMatchBoardLayout() {
        Board board = new BoardGenerator(
            new Random(7)
        ).createBoard(Difficulty.EASY);

        assertEquals(
            new BoardPosition(BoardPath.COMMON_52, 1),
            board.getStartPosition(PlayerColor.GREEN)
        );

        assertEquals(
            new BoardPosition(BoardPath.COMMON_52, 14),
            board.getStartPosition(PlayerColor.YELLOW)
        );

        assertEquals(
            new BoardPosition(BoardPath.COMMON_52, 27),
            board.getStartPosition(PlayerColor.BLUE)
        );

        assertEquals(
            new BoardPosition(BoardPath.COMMON_52, 40),
            board.getStartPosition(PlayerColor.RED)
        );
    }

    @Test
    void mediumAndHardStartsUseOuterPaths() {
        for (Difficulty difficulty : new Difficulty[] {
            Difficulty.MEDIUM,
            Difficulty.HARD
        }) {
            Board board = new BoardGenerator(
                new Random(7)
            ).createBoard(difficulty);

            String id =
                difficulty == Difficulty.MEDIUM
                    ? BoardPath.COMMON_64
                    : BoardPath.COMMON_72;

            int quarter =
                difficulty == Difficulty.MEDIUM ? 16 : 18;

            assertEquals(
                new BoardPosition(id, 0),
                board.getStartPosition(PlayerColor.RED)
            );

            assertEquals(
                new BoardPosition(id, quarter),
                board.getStartPosition(PlayerColor.GREEN)
            );

            assertEquals(
                new BoardPosition(id, 2 * quarter),
                board.getStartPosition(PlayerColor.YELLOW)
            );

            assertEquals(
                new BoardPosition(id, 3 * quarter),
                board.getStartPosition(PlayerColor.BLUE)
            );
        }
    }

    @Test
    void boardRejectsMissingHomePaths() {
        Board valid = new BoardGenerator(
            new Random(4)
        ).createBoard(Difficulty.EASY);

        // Keep the start positions valid. Only the home paths are missing.
        Map<PlayerColor, BoardPosition> validStarts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            validStarts.put(color, valid.getStartPosition(color));
        }

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                Map.of(),
                validStarts
            )
        );
    }

    @Test
    void generatedBoardsHaveCorrectArrowCountsAndOwners() {
        Map<Difficulty, Map<String, Map<PlayerColor, Integer>>> expected =
            Map.of(
                Difficulty.EASY, Map.of(
                    BoardPath.COMMON_52, Map.of(
                        PlayerColor.GREEN, 51,
                        PlayerColor.YELLOW, 12,
                        PlayerColor.BLUE, 25,
                        PlayerColor.RED, 38
                    )
                ),
                Difficulty.MEDIUM, Map.of(
                    BoardPath.COMMON_52, Map.of(
                        PlayerColor.GREEN, 12,
                        PlayerColor.YELLOW, 25,
                        PlayerColor.BLUE, 38,
                        PlayerColor.RED, 51
                    ),
                    BoardPath.COMMON_64, Map.of(
                        PlayerColor.GREEN, 9,
                        PlayerColor.YELLOW, 25,
                        PlayerColor.BLUE, 41,
                        PlayerColor.RED, 57
                    )
                ),
                // Keep the expected HARD arrow positions independent of the generator.
                Difficulty.HARD, Map.of(
                    BoardPath.COMMON_52, Map.of(
                        PlayerColor.GREEN, 12,
                        PlayerColor.YELLOW, 25,
                        PlayerColor.BLUE, 38,
                        PlayerColor.RED, 51
                    ),
                    BoardPath.COMMON_64, Map.of(
                        PlayerColor.GREEN, 9,
                        PlayerColor.YELLOW, 25,
                        PlayerColor.BLUE, 41,
                        PlayerColor.RED, 57
                    ),
                    BoardPath.COMMON_72, Map.of(
                        PlayerColor.GREEN, 11,
                        PlayerColor.YELLOW, 29,
                        PlayerColor.BLUE, 47,
                        PlayerColor.RED, 65
                    )
                )
            );

        for (Difficulty difficulty : Difficulty.values()) {
            Board board = new BoardGenerator(
                new Random(42)
            ).createBoard(difficulty);

            Map<String, Map<PlayerColor, Integer>> expectedPaths =
                expected.get(difficulty);

            for (Map.Entry<String, Map<PlayerColor, Integer>> pathEntry
                    : expectedPaths.entrySet()) {

                String pathId = pathEntry.getKey();

                for (Map.Entry<PlayerColor, Integer> arrowEntry
                        : pathEntry.getValue().entrySet()) {

                    PlayerColor color = arrowEntry.getKey();
                    int index = arrowEntry.getValue();

                    Square square = board.getSquare(
                        new BoardPosition(pathId, index)
                    );

                    assertEquals(
                        SquareType.ARROW,
                        square.getType(),
                        "Wrong square type at " + difficulty
                            + " / " + pathId + " / " + index
                    );

                    assertEquals(
                        color,
                        square.getOwnerColor(),
                        "Wrong arrow owner at " + difficulty
                            + " / " + pathId + " / " + index
                    );
                }
            }

            for (PlayerColor color : PlayerColor.values()) {
                long actualCount = board.getCommonPaths().stream()
                    .flatMap(path -> path.getSquares().stream())
                    .filter(square ->
                        square.getType() == SquareType.ARROW
                            && square.getOwnerColor() == color
                    )
                    .count();

                assertEquals(
                    expectedPaths.size(),
                    actualCount,
                    "Incorrect arrow count for " + color
                        + " in " + difficulty
                );
            }
        }
    }

    @Test
    void generatedBoardsRemainValidAcrossRandomSeeds() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (int seed = 0; seed < 20; seed++) {
                Board board = new BoardGenerator(
                    new Random(seed)
                ).createBoard(difficulty);

                assertNotNull(board);
                assertEquals(difficulty, board.getDifficulty());

                assertDoesNotThrow(
                    board::validateBoard,
                    "Invalid board for difficulty "
                        + difficulty + " and seed " + seed
                );

                // Independently verify all fixed START positions.
                for (PlayerColor color : PlayerColor.values()) {
                    BoardPosition start = board.getStartPosition(color);
                    Square square = board.getSquare(start);

                    assertEquals(
                        SquareType.START,
                        square.getType(),
                        "START was overwritten at " + start
                            + " for seed " + seed
                    );

                    assertEquals(color, square.getOwnerColor());
                }

                // Independently verify all fixed ARROW positions.
                for (BoardPath path : board.getCommonPaths()) {
                    String pathId = path.getId();
                    int[] arrowIndices;

                    if (pathId.equals(BoardPath.COMMON_52)) {
                        arrowIndices = new int[] {12, 25, 38, 51};
                    } else if (pathId.equals(BoardPath.COMMON_64)) {
                        arrowIndices = difficulty == Difficulty.MEDIUM
                            ? new int[] {9, 25, 41, 57}
                            : new int[] {9, 25, 41, 57};
                    } else if (pathId.equals(BoardPath.COMMON_72)) {
                        arrowIndices = new int[] {11, 29, 47, 65};
                    } else {
                        fail("Unexpected common path: " + pathId);
                        continue;
                    }

                    for (int index : arrowIndices) {
                        assertEquals(
                            SquareType.ARROW,
                            path.getSquare(index).getType(),
                            "ARROW was overwritten at "
                                + pathId + ":" + index
                                + " for seed " + seed
                        );
                    }

                    // Random special squares must occupy eligible positions.
                    for (Square square : path.getSquares()) {
                        SquareType type = square.getType();

                        if (type == SquareType.SAFE
                                || type == SquareType.QUESTION
                                || type == SquareType.SURPRISE) {

                            BoardPosition position = square.getPosition();

                            assertFalse(
                                position.equals(
                                    board.getStartPosition(PlayerColor.RED))
                                || position.equals(
                                    board.getStartPosition(PlayerColor.GREEN))
                                || position.equals(
                                    board.getStartPosition(PlayerColor.YELLOW))
                                || position.equals(
                                    board.getStartPosition(PlayerColor.BLUE)),
                                "Random special square overlaps START at "
                                    + position
                            );

                            for (int arrowIndex : arrowIndices) {
                                assertNotEquals(
                                    arrowIndex,
                                    square.getIndex(),
                                    "Random special square overlaps ARROW at "
                                        + pathId + ":" + arrowIndex
                                );
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void homePathSquaresAreFrozenAfterGeneration() {
        Board board = new BoardGenerator(
            new Random(17)
        ).createBoard(Difficulty.HARD);

        for (PlayerColor color : PlayerColor.values()) {
            BoardPath home = board.getHomePath(color);

            for (Square square : home.getSquares()) {
                assertThrows(IllegalStateException.class, () ->
                    square.setType(SquareType.NORMAL)
                );

                assertThrows(IllegalStateException.class, () ->
                    square.setOwnerColor(null)
                );

                assertThrows(IllegalStateException.class, () ->
                    square.setQuestionDifficulty(null)
                );
            }
        }
    }

    @Test
    void boardPathDefensivelyCopiesInputSquares() {
        ArrayList<Square> original = new ArrayList<>();

        original.add(
            new Square(
                BoardPath.COMMON_52,
                0,
                SquareType.NORMAL
            )
        );

        BoardPath path = new BoardPath(
            BoardPath.COMMON_52,
            original,
            null
        );

        original.clear();

        assertEquals(1, path.size());

        assertThrows(UnsupportedOperationException.class, () ->
            path.getSquares().clear()
        );
    }

    @Test
    void boardRejectsDuplicateCommonPaths() {
        Board valid = new BoardGenerator(
            new Random(21)
        ).createBoard(Difficulty.EASY);

        BoardPath common = valid.getPath(BoardPath.COMMON_52);

        Map<PlayerColor, BoardPath> homes =
            new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, BoardPosition> starts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, valid.getHomePath(color));
            starts.put(color, valid.getStartPosition(color));
        }

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                List.of(common, common),
                homes,
                starts
            )
        );
    }

    @Test
    void boardRejectsMissingRequiredCommonPath() {
        Board valid = new BoardGenerator(
            new Random(22)
        ).createBoard(Difficulty.MEDIUM);

        Map<PlayerColor, BoardPath> homes =
            new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, BoardPosition> starts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, valid.getHomePath(color));
            starts.put(color, valid.getStartPosition(color));
        }

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.MEDIUM,
                List.of(valid.getPath(BoardPath.COMMON_52)),
                homes,
                starts
            )
        );
    }

    @Test
    void boardRejectsDuplicateStartPositions() {
        Board valid = new BoardGenerator(
            new Random(23)
        ).createBoard(Difficulty.EASY);

        Map<PlayerColor, BoardPath> homes =
            new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, BoardPosition> starts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, valid.getHomePath(color));
            starts.put(color, valid.getStartPosition(color));
        }

        starts.put(
            PlayerColor.BLUE,
            valid.getStartPosition(PlayerColor.RED)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                homes,
                starts
            )
        );
    }

    @Test
    void boardPathRejectsNullAndBlankIds() {
        List<Square> squares = List.of(
            new Square(BoardPath.COMMON_52, 0, SquareType.NORMAL)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(null, squares, null)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath("   ", squares, null)
        );
    }

    @Test
    void boardPathRejectsNullSquareListAndEntries() {
        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(BoardPath.COMMON_52, null, null)
        );

        List<Square> squares = new ArrayList<>();
        squares.add(null);

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(BoardPath.COMMON_52, squares, null)
        );
    }

    @Test
    void boardPathRejectsSquareFromDifferentPath() {
        Square wrongSquare = new Square(
            BoardPath.COMMON_64,
            0,
            SquareType.NORMAL
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(
                BoardPath.COMMON_52,
                List.of(wrongSquare),
                null
            )
        );
    }

    @Test
    void boardPathRejectsNonSequentialSquareIndices() {
        List<Square> squares = List.of(
            new Square(BoardPath.COMMON_52, 0, SquareType.NORMAL),
            new Square(BoardPath.COMMON_52, 2, SquareType.NORMAL)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new BoardPath(
                BoardPath.COMMON_52,
                squares,
                null
            )
        );
    }

    @Test
    void boardRejectsIncorrectCommonPathLength() {
        Board valid = new BoardGenerator(
            new Random(42)
        ).createBoard(Difficulty.EASY);

        BoardPath original = valid.getPath(BoardPath.COMMON_52);

        BoardPath shortened = new BoardPath(
            BoardPath.COMMON_52,
            original.getSquares().subList(0, 51),
            null
        );

        Map<PlayerColor, BoardPath> homes =
            new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, BoardPosition> starts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, valid.getHomePath(color));
            starts.put(color, valid.getStartPosition(color));
        }

        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> new Board(
                Difficulty.EASY,
                List.of(shortened),
                homes,
                starts
            )
        );

        assertTrue(
            exception.getMessage().contains("52 squares")
        );
    }

    @Test
    void boardRejectsIncorrectHomePathLength() {
        Board valid = new BoardGenerator(
            new Random(43)
        ).createBoard(Difficulty.EASY);

        Map<PlayerColor, BoardPath> homes =
            new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, BoardPosition> starts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, valid.getHomePath(color));
            starts.put(color, valid.getStartPosition(color));
        }

        BoardPath originalRedHome =
            valid.getHomePath(PlayerColor.RED);

        BoardPath shortenedRedHome = new BoardPath(
            BoardPath.homeId(PlayerColor.RED),
            originalRedHome.getSquares().subList(0, 5),
            PlayerColor.RED
        );

        homes.put(PlayerColor.RED, shortenedRedHome);

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                homes,
                starts
            )
        );
    }

    @Test
    void boardDefensivelyCopiesInputCollections() {
        Board generated = new BoardGenerator(
            new Random(44)
        ).createBoard(Difficulty.EASY);

        ArrayList<BoardPath> commonPaths =
            new ArrayList<>(generated.getCommonPaths());

        Map<PlayerColor, BoardPath> homes =
            new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, BoardPosition> starts =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, generated.getHomePath(color));
            starts.put(color, generated.getStartPosition(color));
        }

        Board board = new Board(
            Difficulty.EASY,
            commonPaths,
            homes,
            starts
        );

        commonPaths.clear();
        homes.clear();
        starts.clear();

        assertEquals(1, board.getCommonPaths().size());

        for (PlayerColor color : PlayerColor.values()) {
            assertNotNull(board.getHomePath(color));
            assertNotNull(board.getStartPosition(color));
        }

        assertDoesNotThrow(board::validateBoard);
    }

    @Test
    void boardAcceptsValidImmutableCollections() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board generated = new BoardGenerator(
                new Random(100)
            ).createBoard(difficulty);

            Map<PlayerColor, BoardPath> homes =
                new EnumMap<>(PlayerColor.class);

            Map<PlayerColor, BoardPosition> starts =
                new EnumMap<>(PlayerColor.class);

            for (PlayerColor color : PlayerColor.values()) {
                homes.put(color, generated.getHomePath(color));
                starts.put(color, generated.getStartPosition(color));
            }

            Board reconstructed = assertDoesNotThrow(() ->
                new Board(
                    difficulty,
                    List.copyOf(generated.getCommonPaths()),
                    Map.copyOf(homes),
                    Map.copyOf(starts)
                )
            );

            assertEquals(difficulty, reconstructed.getDifficulty());
            assertDoesNotThrow(reconstructed::validateBoard);
        }
    }

    @Test
    void boardRejectsNullCommonPathEntry() {
        Board valid = new BoardGenerator(
            new Random(101)
        ).createBoard(Difficulty.EASY);

        List<BoardPath> paths =
            new ArrayList<>(valid.getCommonPaths());

        paths.add(null);

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                paths,
                validHomePaths(valid),
                validStartPositions(valid)
            )
        );
    }

    @Test
    void boardRejectsNullHomePathKey() {
        Board valid = new BoardGenerator(
            new Random(102)
        ).createBoard(Difficulty.EASY);

        Map<PlayerColor, BoardPath> homes =
            new HashMap<>(validHomePaths(valid));

        homes.put(null, valid.getHomePath(PlayerColor.RED));

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                homes,
                validStartPositions(valid)
            )
        );
    }

    @Test
    void boardRejectsNullHomePathValue() {
        Board valid = new BoardGenerator(
            new Random(103)
        ).createBoard(Difficulty.EASY);

        Map<PlayerColor, BoardPath> homes =
            new HashMap<>(validHomePaths(valid));

        homes.put(PlayerColor.RED, null);

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                homes,
                validStartPositions(valid)
            )
        );
    }

    @Test
    void boardRejectsNullStartPositionKey() {
        Board valid = new BoardGenerator(
            new Random(104)
        ).createBoard(Difficulty.EASY);

        Map<PlayerColor, BoardPosition> starts =
            new HashMap<>(validStartPositions(valid));

        starts.put(
            null,
            valid.getStartPosition(PlayerColor.RED)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                validHomePaths(valid),
                starts
            )
        );
    }

    @Test
    void boardRejectsNullStartPositionValue() {
        Board valid = new BoardGenerator(
            new Random(105)
        ).createBoard(Difficulty.EASY);

        Map<PlayerColor, BoardPosition> starts =
            new HashMap<>(validStartPositions(valid));

        starts.put(PlayerColor.RED, null);

        assertThrows(IllegalArgumentException.class, () ->
            new Board(
                Difficulty.EASY,
                valid.getCommonPaths(),
                validHomePaths(valid),
                starts
            )
        );
    }

    @Test
    void repeatedGenerationProducesIndependentBoards() {
        for (Difficulty difficulty : Difficulty.values()) {
            BoardGenerator generator =
                new BoardGenerator(new Random(106));

            Board first = generator.createBoard(difficulty);

            List<SquareType> firstBoardTypes =
                first.getCommonPaths().stream()
                    .flatMap(path -> path.getSquares().stream())
                    .map(Square::getType)
                    .toList();

            Board second = generator.createBoard(difficulty);

            // The board instances must be independent.
            assertNotSame(first, second);

            assertNotSame(
                first.getCommonPaths().get(0),
                second.getCommonPaths().get(0)
            );

            assertNotSame(
                first.getCommonPaths().get(0).getSquare(0),
                second.getCommonPaths().get(0).getSquare(0)
            );

            // Generating the second board must not mutate the first.
            assertEquals(
                firstBoardTypes,
                first.getCommonPaths().stream()
                    .flatMap(path -> path.getSquares().stream())
                    .map(Square::getType)
                    .toList(),
                "Generating a second board must not mutate the first"
            );

            // Both boards must remain valid.
            assertDoesNotThrow(first::validateBoard);
            assertDoesNotThrow(second::validateBoard);

            // Fixed start positions must remain correct.
            for (PlayerColor color : PlayerColor.values()) {
                assertEquals(
                    first.getStartPosition(color),
                    second.getStartPosition(color)
                );

                assertEquals(
                    SquareType.START,
                    second.getSquare(
                        second.getStartPosition(color)
                    ).getType()
                );
            }
        }
    }

    private Map<PlayerColor, BoardPath> validHomePaths(Board board) {
        Map<PlayerColor, BoardPath> result =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            result.put(color, board.getHomePath(color));
        }

        return result;
    }

    private Map<PlayerColor, BoardPosition> validStartPositions(Board board) {
        Map<PlayerColor, BoardPosition> result =
            new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            result.put(color, board.getStartPosition(color));
        }

        return result;
    }
    @Test
    void hardBoardPreservesRequiredStructureAcrossRandomSeeds() {
        for (int seed = 0; seed < 100; seed++) {
            Board board = new BoardGenerator(
                new Random(seed)
            ).createBoard(Difficulty.HARD);

            String context = "HARD board, seed: " + seed;

            List<Square> commonSquares = board.getCommonPaths()
                .stream()
                .flatMap(path -> path.getSquares().stream())
                .toList();

            assertEquals(3, board.getCommonPaths().size(), context);
            assertEquals(188, commonSquares.size(), context);

            Map<SquareType, Long> counts =
                new EnumMap<>(SquareType.class);

            for (Square square : commonSquares) {
                counts.merge(square.getType(), 1L, Long::sum);
            }

            assertEquals(4L,
                counts.getOrDefault(SquareType.START, 0L).longValue(),
                context);

            assertEquals(12L,
                counts.getOrDefault(SquareType.ARROW, 0L).longValue(),
                context);

            assertEquals(12L,
                counts.getOrDefault(SquareType.SAFE, 0L).longValue(),
                context);

            assertEquals(9L,
                counts.getOrDefault(SquareType.QUESTION, 0L).longValue(),
                context);

            assertEquals(3L,
                counts.getOrDefault(SquareType.SURPRISE, 0L).longValue(),
                context);

            for (Difficulty level : Difficulty.values()) {
                long questions = commonSquares.stream()
                    .filter(square ->
                        square.getType() == SquareType.QUESTION
                        && square.getQuestionDifficulty() == level)
                    .count();

                assertEquals(3L, questions,
                    context + ", question level: " + level);
            }

            for (PlayerColor color : PlayerColor.values()) {
                BoardPath home = board.getHomePath(color);

                assertEquals(6, home.size(), context);

                for (Square square : home.getSquares()) {
                    assertEquals(SquareType.HOME,
                        square.getType(), context);

                    assertEquals(color,
                        square.getOwnerColor(), context);

                    assertNull(square.getQuestionDifficulty(),
                        context);
                }
            }
        }
    }
}