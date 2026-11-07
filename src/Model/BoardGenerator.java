
package Model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Creates and validates the Ludo board for Iteration 1.
 */
public class BoardGenerator {

    private final Random random;

    public BoardGenerator() {
        this(new Random());
    }

    public BoardGenerator(Random random) {
        this.random = Objects.requireNonNull(
                random, "Random is required");
    }

    public Board createBoard(Difficulty difficulty) {
        Objects.requireNonNull(
                difficulty, "Difficulty is required");

        List<BoardPath> paths =
                createCommonPaths(difficulty);

        Map<PlayerColor, BoardPath> homes =
                createHomePaths();

        Map<PlayerColor, BoardPosition> starts =
                createStartPositions(difficulty);

        placeFixedSquares(paths);
        placeRandomSpecialSquares(paths, difficulty);

        Board board = new Board(
                difficulty,
                paths,
                homes,
                starts
        );

        board.validateBoard();

        return board;
    }

    private List<BoardPath> createCommonPaths(
            Difficulty difficulty) {

        List<BoardPath> result = new ArrayList<>();

        result.add(createPath(BoardPath.COMMON_52, 52));

        if (difficulty == Difficulty.MEDIUM
                || difficulty == Difficulty.HARD) {

            result.add(
                    createPath(BoardPath.COMMON_64, 64)
            );
        }

        if (difficulty == Difficulty.HARD) {
            result.add(
                    createPath(BoardPath.COMMON_72, 72)
            );
        }

        return result;
    }

    private BoardPath createPath(
            String id,
            int length) {

        List<Square> squares = new ArrayList<>();

        for (int index = 0; index < length; index++) {
            squares.add(
                    new Square(
                            id,
                            index,
                            SquareType.NORMAL
                    )
            );
        }

        return new BoardPath(id, squares, null);
    }

    private Map<PlayerColor, BoardPath> createHomePaths() {

        Map<PlayerColor, BoardPath> result =
                new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {

            String id = BoardPath.homeId(color);

            List<Square> squares = new ArrayList<>();

            for (int index = 0; index < 6; index++) {

                Square square = new Square(
                        id,
                        index,
                        SquareType.HOME
                );

                square.setOwnerColor(color);
                squares.add(square);
            }

            result.put(
                    color,
                    new BoardPath(id, squares, color)
            );
        }

        return result;
    }

    private Map<PlayerColor, BoardPosition> createStartPositions(
            Difficulty difficulty) {

        Map<PlayerColor, BoardPosition> starts =
                new EnumMap<>(PlayerColor.class);

        if (difficulty == Difficulty.EASY) {

            // Corrected EASY start positions.

            starts.put(
                    PlayerColor.GREEN,
                    new BoardPosition(
                            BoardPath.COMMON_52, 1)
            );

            starts.put(
                    PlayerColor.YELLOW,
                    new BoardPosition(
                            BoardPath.COMMON_52, 14)
            );

            starts.put(
                    PlayerColor.BLUE,
                    new BoardPosition(
                            BoardPath.COMMON_52, 27)
            );

            starts.put(
                    PlayerColor.RED,
                    new BoardPosition(
                            BoardPath.COMMON_52, 40)
            );

        } else {

            String id =
                    difficulty == Difficulty.MEDIUM
                            ? BoardPath.COMMON_64
                            : BoardPath.COMMON_72;

            int quarter =
                    difficulty == Difficulty.MEDIUM
                            ? 16
                            : 18;

            starts.put(
                    PlayerColor.RED,
                    new BoardPosition(id, 0)
            );

            starts.put(
                    PlayerColor.GREEN,
                    new BoardPosition(id, quarter)
            );

            starts.put(
                    PlayerColor.YELLOW,
                    new BoardPosition(id, quarter * 2)
            );

            starts.put(
                    PlayerColor.BLUE,
                    new BoardPosition(id, quarter * 3)
            );
        }

        return starts;
    }

    private void placeFixedSquares(
            List<BoardPath> paths) {

        Difficulty difficulty = switch (paths.size()) {
            case 1 -> Difficulty.EASY;
            case 2 -> Difficulty.MEDIUM;
            case 3 -> Difficulty.HARD;
            default -> throw new IllegalStateException(
                    "Invalid number of paths");
        };

        // Place fixed START squares.

        for (Map.Entry<PlayerColor, BoardPosition> entry
                : createStartPositions(difficulty).entrySet()) {

            BoardPosition position = entry.getValue();

            markFixed(
                    paths,
                    position.pathId(),
                    position.squareIndex(),
                    SquareType.START,
                    entry.getKey()
            );
        }

        // Fixed arrows on COMMON_52.

        if (difficulty == Difficulty.EASY) {

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    51,
                    SquareType.ARROW,
                    PlayerColor.GREEN
            );

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    12,
                    SquareType.ARROW,
                    PlayerColor.YELLOW
            );

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    25,
                    SquareType.ARROW,
                    PlayerColor.BLUE
            );

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    38,
                    SquareType.ARROW,
                    PlayerColor.RED
            );

        } else {

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    51,
                    SquareType.ARROW,
                    PlayerColor.RED
            );

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    12,
                    SquareType.ARROW,
                    PlayerColor.GREEN
            );

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    25,
                    SquareType.ARROW,
                    PlayerColor.YELLOW
            );

            markFixed(
                    paths,
                    BoardPath.COMMON_52,
                    38,
                    SquareType.ARROW,
                    PlayerColor.BLUE
            );
        }

        // Corrected MEDIUM arrows on COMMON_64.
        // HARD keeps its original arrow positions.

        if (difficulty == Difficulty.MEDIUM) {

            placeOuterArrows(
                    paths,
                    BoardPath.COMMON_64,
                    16,
                    1
            );

        } else if (difficulty == Difficulty.HARD) {

            placeOuterArrows(
                    paths,
                    BoardPath.COMMON_64,
                    16,
                    0
            );

            placeOuterArrows(
                    paths,
                    BoardPath.COMMON_72,
                    18,
                    0
            );
        }
    }

    private void placeOuterArrows(
            List<BoardPath> paths,
            String id,
            int quarter,
            int offset) {

        markFixed(
                paths,
                id,
                quarter / 2 + offset,
                SquareType.ARROW,
                PlayerColor.GREEN
        );

        markFixed(
                paths,
                id,
                quarter + quarter / 2 + offset,
                SquareType.ARROW,
                PlayerColor.YELLOW
        );

        markFixed(
                paths,
                id,
                quarter * 2 + quarter / 2 + offset,
                SquareType.ARROW,
                PlayerColor.BLUE
        );

        markFixed(
                paths,
                id,
                quarter * 3 + quarter / 2 + offset,
                SquareType.ARROW,
                PlayerColor.RED
        );
    }

    private void markFixed(
            List<BoardPath> paths,
            String id,
            int index,
            SquareType type,
            PlayerColor owner) {

        for (BoardPath path : paths) {

            if (path.getId().equals(id)) {

                Square square = path.getSquare(index);

                if (square.getType() != SquareType.NORMAL) {
                    throw new IllegalStateException(
                            "Fixed square collision: "
                                    + id + ":" + index
                    );
                }

                square.setType(type);
                square.setOwnerColor(owner);

                return;
            }
        }

        throw new IllegalStateException(
                "Missing path: " + id
        );
    }

    private void placeRandomSpecialSquares(
            List<BoardPath> paths,
            Difficulty difficulty) {

        placeSafeSquares(paths, difficulty);
        placeQuestionSquares(paths, difficulty);
        placeSurpriseSquares(paths, difficulty);
    }

    private void placeSafeSquares(
            List<BoardPath> paths,
            Difficulty difficulty) {

        int number = switch (difficulty) {
            case EASY -> 4;
            case MEDIUM -> 8;
            case HARD -> 12;
        };

        for (Square square : chooseFreeSquares(paths, number)) {
            square.setType(SquareType.SAFE);
        }
    }

    private void placeQuestionSquares(
            List<BoardPath> paths,
            Difficulty difficulty) {

        int each = switch (difficulty) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        if (each == 0) {
            return;
        }

        List<Square> chosen =
                chooseFreeSquares(paths, each * 3);

        List<Difficulty> questionLevels =
                new ArrayList<>();

        for (Difficulty level : Difficulty.values()) {

            for (int index = 0; index < each; index++) {
                questionLevels.add(level);
            }
        }

        Collections.shuffle(questionLevels, random);

        for (int index = 0; index < chosen.size(); index++) {

            Square square = chosen.get(index);

            square.setType(SquareType.QUESTION);

            square.setQuestionDifficulty(
                    questionLevels.get(index)
            );
        }
    }

    private void placeSurpriseSquares(
            List<BoardPath> paths,
            Difficulty difficulty) {

        int number = switch (difficulty) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        for (Square square : chooseFreeSquares(paths, number)) {
            square.setType(SquareType.SURPRISE);
        }
    }

    private List<Square> chooseFreeSquares(
            List<BoardPath> paths,
            int count) {

        List<Square> available = new ArrayList<>();

        for (BoardPath path : paths) {

            for (Square square : path.getSquares()) {

                if (square.getType() == SquareType.NORMAL) {
                    available.add(square);
                }
            }
        }

        if (available.size() < count) {
            throw new IllegalStateException(
                    "Not enough empty squares"
            );
        }

        Collections.shuffle(available, random);

        return available.subList(0, count);
    }
}
