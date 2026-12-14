package Model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Represents a complete, validated Ludo board.
 *
 * Owner: Ofri
 * Iteration 1 - Section 6.4 of the development plan.
 *
 * RESPONSIBILITIES IMPLEMENTED HERE:
 * 1. Store the board difficulty and all generated paths.
 * 2. Validate the required common paths for each difficulty.
 * 3. Validate four home paths with six squares per color.
 * 4. Validate the four player start positions.
 * 5. Validate square types, owners and question difficulties.
 * 6. Validate the required special-square counts.
 * 7. Reject duplicate paths, invalid positions and reused squares.
 * 8. Provide read-only access to the board structure.
 * 9. Freeze every square after successful validation.
 *
 * RESPONSIBILITIES OF BoardGenerator (Magi):
 * - Create the common and home paths.
 * - Determine the exact fixed START and ARROW positions
 *   according to the official board diagrams.
 * - Assign the correct owner color to fixed squares.
 * - Randomly place SAFE, QUESTION and SURPRISE squares.
 * - Use only eligible, unoccupied positions.
 * - Assign question difficulties in the required distribution.
 * - Pass the completed board data to this constructor.
 *
 * IMPORTANT:
 * Board validates the generated result. It does not generate
 * random positions or modify squares during validation.
 *
 * Exact graphical coordinates and the official fixed-square
 * position tables are not defined in this class. These belong
 * to the agreed board layout used by BoardGenerator and BoardView.
 *
 * OUT OF SCOPE FOR ITERATION 1:
 * Token movement, captures, double blocks, arrow execution,
 * questions, surprises and game completion.
 */
public class Board {

    private final Difficulty difficulty;
    private final List<BoardPath> commonPaths;
    private final Map<PlayerColor, BoardPath> homePaths;
    private final Map<PlayerColor, BoardPosition> startSquares;
    private final Map<String, BoardPath> pathsById;

    /**
     * Creates a board from fully prepared paths and positions.
     *
     * The generator must finish all square modifications before
     * calling this constructor.
     *
     * If validation fails, the constructor throws an exception.
     * If validation succeeds, all squares are frozen.
     */
    public Board(
            Difficulty difficulty,
            List<BoardPath> commonPaths,
            Map<PlayerColor, BoardPath> homePaths,
            Map<PlayerColor, BoardPosition> startSquares) {

        this.difficulty = Objects.requireNonNull(
                difficulty, "Difficulty is required");

        Objects.requireNonNull(
                commonPaths, "Common paths are required");

        Objects.requireNonNull(
                homePaths, "Home paths are required");

        Objects.requireNonNull(
                startSquares, "Start positions are required");

        // Fixed a NullPointerException caused by using contains(null)
        // on immutable collections that do not support null lookups.
        // Replaced it with stream checks to safely detect null paths,
        // map keys, and values, and throw an IllegalArgumentException.
        boolean hasNullCommonPath = commonPaths.stream()
                .anyMatch(path -> path == null);

        boolean hasNullHomeEntry = homePaths.entrySet().stream()
                .anyMatch(entry ->
                        entry.getKey() == null
                        || entry.getValue() == null);

        boolean hasNullStartEntry = startSquares.entrySet().stream()
                .anyMatch(entry ->
                        entry.getKey() == null
                        || entry.getValue() == null);

        if (hasNullCommonPath
                || hasNullHomeEntry
                || hasNullStartEntry) {
            throw new IllegalArgumentException(
                    "Board collections cannot contain null entries");
        }

        // Defensive copies prevent structural changes from outside.
        this.commonPaths = List.copyOf(commonPaths);

        EnumMap<PlayerColor, BoardPath> homes =
                new EnumMap<>(PlayerColor.class);
        homes.putAll(homePaths);
        this.homePaths = Collections.unmodifiableMap(homes);

        EnumMap<PlayerColor, BoardPosition> starts =
                new EnumMap<>(PlayerColor.class);
        starts.putAll(startSquares);
        this.startSquares = Collections.unmodifiableMap(starts);

        Map<String, BoardPath> paths = new HashMap<>();

        for (BoardPath path : this.commonPaths) {
            addUniquePath(paths, path);
        }

        for (BoardPath path : this.homePaths.values()) {
            addUniquePath(paths, path);
        }

        this.pathsById = Map.copyOf(paths);

        // Validate before freezing: invalid boards are rejected.
        validateBoard();

        // BoardGenerator must not modify these squares afterwards.
        for (BoardPath path : pathsById.values()) {
            for (Square square : path.getSquares()) {
                square.freeze();
            }
        }
    }

    private static void addUniquePath(
            Map<String, BoardPath> paths,
            BoardPath path) {

        Objects.requireNonNull(path, "Board path is required");

        if (paths.putIfAbsent(path.getId(), path) != null) {
            throw new IllegalArgumentException(
                    "Duplicate path ID: " + path.getId());
        }
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public List<BoardPath> getCommonPaths() {
        return commonPaths;
    }

    /**
     * Returns the path with the given ID, or null if absent.
     */
    public BoardPath getPath(String pathId) {
        return pathsById.get(pathId);
    }

    public BoardPath getHomePath(PlayerColor color) {
        return homePaths.get(color);
    }

    public BoardPosition getStartPosition(PlayerColor color) {
        return startSquares.get(color);
    }

    /**
     * Returns the square at a valid logical board position.
     *
     * This method does not calculate graphical coordinates.
     */
    public Square getSquare(BoardPosition position) {
        if (!containsPosition(position)) {
            throw new IllegalArgumentException(
                    "Position does not exist on this board: " + position);
        }

        return pathsById.get(position.pathId())
                .getSquare(position.squareIndex());
    }

    /**
     * Checks whether a logical position exists on this board.
     */
    public boolean containsPosition(BoardPosition position) {
        if (position == null) {
            return false;
        }

        BoardPath path = pathsById.get(position.pathId());

        return path != null
                && position.squareIndex() >= 0
                && position.squareIndex() < path.size();
    }

    /**
     * Validates the complete board structure.
     *
     * Validation checks the structure and metadata of all squares.
     * It does not randomize squares or change their properties.
     *
     * The exact START and ARROW indexes must also be checked
     * against the official layout by the generator or by shared
     * layout-specific tests.
     */
    public void validateBoard() {
        validateCommonPaths();
        validateHomePaths();
        validateStartPositions();
        validateSquaresAndCounts();
        validateArrowsPerPath();
    }

    /**
     * Requires one arrow for each player color on every common path.
     * The layout-specific coordinates remain the generator's responsibility.
     */
    private void validateArrowsPerPath() {
        for (BoardPath path : commonPaths) {
            Set<PlayerColor> colors = EnumSet.noneOf(PlayerColor.class);
            for (Square square : path.getSquares()) {
                if (square.getType() == SquareType.ARROW
                        && !colors.add(square.getOwnerColor())) {
                    throw new IllegalArgumentException(
                            "Duplicate ARROW color on " + path.getId());
                }
            }
            if (colors.size() != PlayerColor.values().length) {
                throw new IllegalArgumentException(
                        "Missing ARROW color on " + path.getId());
            }
        }
    }

    /**
     * EASY   -> COMMON_52
     * MEDIUM -> COMMON_52, COMMON_64
     * HARD   -> COMMON_52, COMMON_64, COMMON_72
     *
     * These are the paths required by the team's Iteration 1 plan.
     */
    private void validateCommonPaths() {

        Map<String, Integer> expected = new HashMap<>();
        expected.put(BoardPath.COMMON_52, 52);

        if (difficulty == Difficulty.MEDIUM
                || difficulty == Difficulty.HARD) {
            expected.put(BoardPath.COMMON_64, 64);
        }

        if (difficulty == Difficulty.HARD) {
            expected.put(BoardPath.COMMON_72, 72);
        }

        if (commonPaths.size() != expected.size()) {
            throw new IllegalArgumentException(
                    "Incorrect number of common paths for "
                            + difficulty);
        }

        Set<String> found = new HashSet<>();

        for (BoardPath path : commonPaths) {
            Integer requiredLength = expected.get(path.getId());

            if (path.isHomePath()
                    || requiredLength == null
                    || !found.add(path.getId())) {
                throw new IllegalArgumentException(
                        "Invalid common path: " + path.getId());
            }

            if (path.size() != requiredLength) {
                throw new IllegalArgumentException(
                        "Path " + path.getId()
                                + " must contain "
                                + requiredLength + " squares");
            }
        }

        if (!found.equals(expected.keySet())) {
            throw new IllegalArgumentException(
                    "Required common paths are missing");
        }
    }

    /**
     * Validates one six-square home path for each player color.
     *
     * All home squares must be HOME squares owned by the
     * corresponding player color.
     */
    private void validateHomePaths() {

        Set<PlayerColor> colors =
                EnumSet.allOf(PlayerColor.class);

        if (!homePaths.keySet().equals(colors)) {
            throw new IllegalArgumentException(
                    "Exactly four home paths are required");
        }

        for (PlayerColor color : colors) {
            BoardPath path = homePaths.get(color);

            if (path == null
                    || !path.isHomePath()
                    || !path.getId().equals(BoardPath.homeId(color))
                    || path.size() != 6) {
                throw new IllegalArgumentException(
                        "Invalid home path for " + color);
            }

            for (Square square : path.getSquares()) {
                if (square.getType() != SquareType.HOME
                        || square.getOwnerColor() != color) {
                    throw new IllegalArgumentException(
                            "Invalid HOME square for " + color);
                }

                if (square.getQuestionDifficulty() != null) {
                    throw new IllegalArgumentException(
                            "HOME squares cannot have question difficulty");
                }
            }
        }
    }

    /**
     * Validates one unique START position per player color.
     *
     * START squares must be on common paths and must belong
     * to the color assigned in the start-position map.
     */
    private void validateStartPositions() {

        Set<PlayerColor> colors =
                EnumSet.allOf(PlayerColor.class);

        if (!startSquares.keySet().equals(colors)) {
            throw new IllegalArgumentException(
                    "Exactly four start positions are required");
        }

        Set<BoardPosition> usedPositions = new HashSet<>();

        for (PlayerColor color : colors) {
            BoardPosition position = startSquares.get(color);

            if (position == null
                    || !containsPosition(position)
                    || !isCommonPath(position.pathId())
                    || !usedPositions.add(position)) {
                throw new IllegalArgumentException(
                        "Invalid or duplicate START position for "
                                + color);
            }

            Square square = getSquare(position);

            if (square.getType() != SquareType.START
                    || square.getOwnerColor() != color) {
                throw new IllegalArgumentException(
                        "START square does not match " + color);
            }
        }
    }

    private boolean isCommonPath(String pathId) {
        for (BoardPath path : commonPaths) {
            if (path.getId().equals(pathId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Validates all square positions, types and metadata.
     *
     * Each Square object must appear exactly once.
     * Each logical position must belong to its containing path.
     *
     * SURPRISE squares are counted separately from SAFE squares,
     * as specified in the Iteration 1 count table.
     * Their protective gameplay behavior belongs to a later
     * iteration and must not be implemented here.
     */
    private void validateSquaresAndCounts() {

        Map<SquareType, Integer> counts =
                new EnumMap<>(SquareType.class);

        Map<Difficulty, Integer> questionCounts =
                new EnumMap<>(Difficulty.class);

        Map<PlayerColor, Integer> arrowCounts =
                new EnumMap<>(PlayerColor.class);

        Set<Square> usedObjects =
                Collections.newSetFromMap(
                        new IdentityHashMap<Square, Boolean>());

        for (BoardPath path : pathsById.values()) {
            for (int index = 0; index < path.size(); index++) {

                Square square = path.getSquare(index);

                if (square == null) {
                    throw new IllegalArgumentException(
                            "Null square in " + path.getId());
                }

                if (!usedObjects.add(square)) {
                    throw new IllegalArgumentException(
                            "The same Square object is used twice");
                }

                if (!path.getId().equals(square.getPathId())
                        || square.getIndex() != index) {
                    throw new IllegalArgumentException(
                            "Square position does not match its path");
                }

                SquareType type = Objects.requireNonNull(
                        square.getType(), "Square type is required");

                if (path.isHomePath()) {
                    // HOME-specific rules are checked separately.
                    continue;
                }

                if (type == SquareType.HOME) {
                    throw new IllegalArgumentException(
                            "HOME square found on a common path");
                }

                counts.merge(type, 1, Integer::sum);

                validateSquareMetadata(
                        square, questionCounts, arrowCounts);
            }
        }

        // Required special-square counts from Section 6.5.
        int expectedSafe = switch (difficulty) {
            case EASY -> 4;
            case MEDIUM -> 8;
            case HARD -> 12;
        };

        int expectedArrows = switch (difficulty) {
            case EASY -> 4;
            case MEDIUM -> 8;
            case HARD -> 12;
        };

        int expectedQuestions = switch (difficulty) {
            case EASY -> 0;
            case MEDIUM -> 6;
            case HARD -> 9;
        };

        int expectedSurprises = switch (difficulty) {
            case EASY -> 0;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        requireCount(counts, SquareType.START, 4);
        requireCount(counts, SquareType.SAFE, expectedSafe);
        requireCount(counts, SquareType.ARROW, expectedArrows);
        requireCount(
                counts, SquareType.QUESTION, expectedQuestions);
        requireCount(
                counts, SquareType.SURPRISE, expectedSurprises);

        // Each question difficulty must appear equally often.
        int questionsPerLevel = expectedQuestions / 3;

        for (Difficulty level : Difficulty.values()) {
            if (questionCounts.getOrDefault(level, 0)
                    != questionsPerLevel) {
                throw new IllegalArgumentException(
                        "Incorrect question distribution for "
                                + level);
            }
        }

        // Every color must have at least one ARROW.
        // The exact fixed positions are defined by the diagrams.
        for (PlayerColor color : PlayerColor.values()) {
            if (arrowCounts.getOrDefault(color, 0) == 0) {
                throw new IllegalArgumentException(
                        "Missing ARROW for " + color);
            }
        }
    }

    /**
     * Validates metadata according to the Square class contract.
     *
     * START and ARROW require an owner color.
     * Other common-path squares must not have an owner.
     * QUESTION requires a question difficulty.
     */
    private void validateSquareMetadata(
            Square square,
            Map<Difficulty, Integer> questionCounts,
            Map<PlayerColor, Integer> arrowCounts) {

        SquareType type = square.getType();
        PlayerColor owner = square.getOwnerColor();
        Difficulty questionLevel =
                square.getQuestionDifficulty();

        if (type == SquareType.START) {
            if (owner == null
                    || !square.getPosition().equals(
                            startSquares.get(owner))) {
                throw new IllegalArgumentException(
                        "START square has an invalid owner or position");
            }

        } else if (type == SquareType.ARROW) {
            if (owner == null) {
                throw new IllegalArgumentException(
                        "ARROW square must have an owner color");
            }

            arrowCounts.merge(owner, 1, Integer::sum);

        } else if (owner != null) {
            throw new IllegalArgumentException(
                    "Unexpected owner color on " + type);
        }

        if (type == SquareType.QUESTION) {
            if (questionLevel == null) {
                throw new IllegalArgumentException(
                        "QUESTION square must have a difficulty");
            }

            questionCounts.merge(questionLevel, 1, Integer::sum);

        } else if (questionLevel != null) {
            throw new IllegalArgumentException(
                    "Only QUESTION squares may have difficulty");
        }
    }

    private static void requireCount(
            Map<SquareType, Integer> counts,
            SquareType type,
            int expected) {

        int actual = counts.getOrDefault(type, 0);

        if (actual != expected) {
            throw new IllegalArgumentException(
                    "Expected " + expected + " " + type
                            + " squares, but found " + actual);
        }
    }
}
