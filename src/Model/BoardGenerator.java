package Model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Creates and validates the Ludo board using
 * difficulty-specific layouts through the Factory Method pattern.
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

    private BoardLayout createLayout(Difficulty difficulty) {
        BoardLayoutCreator creator = switch (difficulty) {
            case EASY -> new EasyBoardLayoutCreator();
            case MEDIUM -> new MediumBoardLayoutCreator();
            case HARD -> new HardBoardLayoutCreator();
        };

        return creator.createLayout();
    }

    private List<BoardPath> createCommonPaths(
            Difficulty difficulty) {

        List<BoardPath> result = new ArrayList<>();

        for (int length : createLayout(difficulty).getCommonPathLengths()) {
            result.add(createPath("COMMON_" + length, length));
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

        return new EnumMap<>(createLayout(difficulty).getStartPositions());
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

        for (Map.Entry<BoardPosition, PlayerColor> entry
                : createLayout(difficulty).getArrowPositions().entrySet()) {

            BoardPosition position = entry.getKey();

            markFixed(
                    paths,
                    position.pathId(),
                    position.squareIndex(),
                    SquareType.ARROW,
                    entry.getValue()
            );
        }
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

        int number = createLayout(difficulty).getSafeSquareCount();

        for (Square square : chooseFreeSquares(paths, number)) {
            square.setType(SquareType.SAFE);
        }
    }

    private void placeQuestionSquares(
            List<BoardPath> paths,
            Difficulty difficulty) {

        int each = createLayout(difficulty).getQuestionsPerDifficulty();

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

        int number = createLayout(difficulty).getSurpriseSquareCount();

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