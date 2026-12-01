package SystemTests;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import Model.*;

/**
 * Deterministic board input for the system test fixture. Copied from the uploaded TestBoards snapshot.
 * Expected routes are not calculated by production movement services.
 */
final class SystemTestBoards {

    private SystemTestBoards() {
    }

    static String outer(Difficulty level) {
        return switch (level) {
            case EASY -> BoardPath.COMMON_52;
            case MEDIUM -> BoardPath.COMMON_64;
            case HARD -> BoardPath.COMMON_72;
        };
    }

    static Map<PlayerColor, BoardPosition> starts(Difficulty level) {
        Map<PlayerColor, BoardPosition> result =
                new EnumMap<>(PlayerColor.class);

        if (level == Difficulty.EASY) {
            result.put(PlayerColor.GREEN, pos(BoardPath.COMMON_52, 1));
            result.put(PlayerColor.YELLOW, pos(BoardPath.COMMON_52, 14));
            result.put(PlayerColor.BLUE, pos(BoardPath.COMMON_52, 27));
            result.put(PlayerColor.RED, pos(BoardPath.COMMON_52, 40));
        } else {
            int[] indexes = level == Difficulty.MEDIUM
                    ? new int[] {0, 16, 32, 48}
                    : new int[] {0, 18, 36, 54};

            PlayerColor[] colors = {
                PlayerColor.RED,
                PlayerColor.GREEN,
                PlayerColor.YELLOW,
                PlayerColor.BLUE
            };

            for (int i = 0; i < colors.length; i++) {
                result.put(colors[i], pos(outer(level), indexes[i]));
            }
        }

        return result;
    }

    static Map<BoardPosition, PlayerColor> arrows(Difficulty level) {
        Map<BoardPosition, PlayerColor> result = new LinkedHashMap<>();

        PlayerColor[] colors = level == Difficulty.EASY
                ? new PlayerColor[] {
                    PlayerColor.GREEN, PlayerColor.YELLOW,
                    PlayerColor.BLUE, PlayerColor.RED
                }
                : new PlayerColor[] {
                    PlayerColor.RED, PlayerColor.GREEN,
                    PlayerColor.YELLOW, PlayerColor.BLUE
                };

        int[] inner = {51, 12, 25, 38};

        for (int i = 0; i < colors.length; i++) {
            result.put(pos(BoardPath.COMMON_52, inner[i]), colors[i]);
        }

        if (level != Difficulty.EASY) {
            PlayerColor[] outerColors = {
                PlayerColor.GREEN, PlayerColor.YELLOW,
                PlayerColor.BLUE, PlayerColor.RED
            };

            // Match the board rules used by the system scenarios on the middle ring.
            int[] middle = level == Difficulty.MEDIUM
                    ? new int[] {9, 25, 41, 57}
                    : new int[] {9, 25, 41, 57};

            for (int i = 0; i < outerColors.length; i++) {
                result.put(
                        pos(BoardPath.COMMON_64, middle[i]),
                        outerColors[i]);
            }

            if (level == Difficulty.HARD) {
                // The outer ring is present only in HARD.
                int[] outer = {11, 29, 47, 65};

                for (int i = 0; i < outerColors.length; i++) {
                    result.put(
                            pos(BoardPath.COMMON_72, outer[i]),
                            outerColors[i]);
                }
            }
        }

        return result;
    }

    static BoardPosition pos(String path, int index) {
        return new BoardPosition(path, index);
    }

    static Board create(Difficulty level) {
        return create(level, false);
    }

    /**
     * Rotates question difficulties while preserving geometry and all
     * non-question features, allowing question colors to be isolated.
     */
    static Board create(Difficulty level, boolean rotateQuestions) {
        List<BoardPath> paths = new ArrayList<>();
        paths.add(path(BoardPath.COMMON_52, 52, null));

        if (level != Difficulty.EASY) {
            paths.add(path(BoardPath.COMMON_64, 64, null));
        }

        if (level == Difficulty.HARD) {
            paths.add(path(BoardPath.COMMON_72, 72, null));
        }

        Map<String, BoardPath> byId = new LinkedHashMap<>();

        for (BoardPath boardPath : paths) {
            byId.put(boardPath.getId(), boardPath);
        }

        Map<PlayerColor, BoardPosition> starts = starts(level);

        starts.forEach((color, position) ->
                mark(byId, position, SquareType.START, color, null));

        arrows(level).forEach((position, color) ->
                mark(byId, position, SquareType.ARROW, color, null));

        // Known fixture locations used by movement and landing scenarios.
        mark(byId, pos(outer(level), 3), SquareType.SAFE, null, null);

        if (level != Difficulty.EASY) {
            mark(
                    byId,
                    pos(outer(level), 6),
                    SquareType.QUESTION,
                    null,
                    Difficulty.EASY);

            mark(
                    byId,
                    pos(outer(level), 7),
                    SquareType.SURPRISE,
                    null,
                    null);
        }

        int safe = switch (level) {
            case EASY -> 4;
            case MEDIUM -> 8;
            case HARD -> 12;
        };

        int eachQuestion = switch (level) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        int surprises = switch (level) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        for (Difficulty questionLevel : Difficulty.values()) {
            long already = paths.stream()
                    .flatMap(boardPath -> boardPath.getSquares().stream())
                    .filter(square ->
                            square.getType() == SquareType.QUESTION
                                    && square.getQuestionDifficulty()
                                            == questionLevel)
                    .count();

            fill(
                    paths,
                    eachQuestion - (int) already,
                    SquareType.QUESTION,
                    questionLevel);
        }

        fill(paths, safe - 1, SquareType.SAFE, null);
        fill(paths, Math.max(0, surprises - 1), SquareType.SURPRISE, null);

        Map<PlayerColor, BoardPath> homes =
                new EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            homes.put(color, path(BoardPath.homeId(color), 6, color));
        }

        if (rotateQuestions) {
            for (BoardPath boardPath : paths) {
                for (Square square : boardPath.getSquares()) {
                    if (square.getType() == SquareType.QUESTION) {
                        square.setQuestionDifficulty(
                                switch (square.getQuestionDifficulty()) {
                                    case EASY -> Difficulty.MEDIUM;
                                    case MEDIUM -> Difficulty.HARD;
                                    case HARD -> Difficulty.EASY;
                                });
                    }
                }
            }
        }

        return new Board(level, paths, homes, starts);
    }

    private static BoardPath path(
            String id, int length, PlayerColor home) {

        List<Square> squares = new ArrayList<>();

        for (int i = 0; i < length; i++) {
            Square square = new Square(
                    id,
                    i,
                    home == null ? SquareType.NORMAL : SquareType.HOME);

            if (home != null) {
                square.setOwnerColor(home);
            }

            squares.add(square);
        }

        return new BoardPath(id, squares, home);
    }

    private static void mark(
            Map<String, BoardPath> paths,
            BoardPosition position,
            SquareType type,
            PlayerColor owner,
            Difficulty question) {

        Square square = paths.get(position.pathId())
                .getSquare(position.squareIndex());

        if (square.getType() != SquareType.NORMAL) {
            throw new AssertionError(
                    "Overlapping fixture squares: " + position);
        }

        square.setType(type);

        if (owner != null) {
            square.setOwnerColor(owner);
        }

        if (question != null) {
            square.setQuestionDifficulty(question);
        }
    }

    private static void fill(
            List<BoardPath> paths,
            int count,
            SquareType type,
            Difficulty question) {

        for (BoardPath boardPath : paths) {
            for (Square square : boardPath.getSquares()) {
                if (count == 0) {
                    return;
                }

                int index = square.getIndex();

                // Preserve movement intervals and designated normal squares.
                if (square.getType() != SquareType.NORMAL
                        || index == 4
                        || (index >= 40 && index <= 49)
                        || index == 6
                        || index == 7) {
                    continue;
                }

                square.setType(type);

                if (question != null) {
                    square.setQuestionDifficulty(question);
                }

                count--;
            }
        }

        if (count != 0) {
            throw new AssertionError(
                    "Not enough fixture squares for " + type);
        }
    }
}