package Model.Bonus;

import Model.Board;
import Model.BoardPath;
import Model.BoardPosition;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.Square;
import Model.Token;
import Model.TokenState;
import Model.Bonus.BonusContracts.CellDto;
import Model.Bonus.BonusContracts.TokenDto;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure board-to-presentation mapping shared by the bonus snapshot and web views.
 *
 * Coordinates are relative to the square playable board, excluding the desktop
 * view's pixel padding. The origin is the top-left, x increases to the right,
 * and y increases downwards. A cell's x/y identify its top-left corner; a
 * token's x/y identify its center. The renderer should preserve a square aspect
 * ratio and add its own padding around this normalized geometry.
 *
 * Logical positions and square metadata come exclusively from Board. The grid
 * below mirrors BoardView's established route-index orientation, not another
 * movement algorithm. Castles and finish slots are presentation only: they
 * never acquire artificial path IDs or become legal movement destinations.
 */
public final class BoardLayoutMapper {

    private static final int CENTER = 7;
    private static final int HOME_LENGTH = 6;

    private static final List<GridPoint> CLASSIC = classicRoute();
    private static final List<GridPoint> OUTER_64 = outerRoute(-1);
    private static final List<GridPoint> OUTER_72 = outerRoute(-2);

    /**
     * Maps each real model square once, preserving path/index and tile metadata.
     * The last HARD home cell is retained logically even though the desktop
     * paints it as part of a larger finish triangle. A renderer may use the
     * HOME owner and last index to draw the triangle instead of its nominal box.
     */
    public List<CellDto> cells(Board board) {
        Objects.requireNonNull(board, "Board is required");
        int gridWidth = gridWidth(board.getDifficulty());
        double size = 1.0 / gridWidth;
        List<CellDto> result = new ArrayList<>();

        for (BoardPath path : board.getCommonPaths()) {
            appendCells(result, path, board, gridWidth, size);
        }

        for (PlayerColor color : PlayerColor.values()) {
            appendCells(result, board.getHomePath(color), board, gridWidth, size);
        }

        return List.copyOf(result);
    }

    /**
     * Maps the current tokens without mutating the players or their positions.
     * Tokens occupying the same logical square receive small visual offsets;
     * the DTOs still identify the exact same logical square and original ID.
     * Castle and finish slots are allocated in player/token order, as BoardView
     * does. Callers should capture state while the game is not being mutated.
     */
    public List<TokenDto> tokens(Board board, List<Player> players) {
        Objects.requireNonNull(board, "Board is required");
        Objects.requireNonNull(players, "Players are required");

        Difficulty difficulty = board.getDifficulty();
        int gridWidth = gridWidth(difficulty);
        List<TokenPlacement> placements = capturePlacements(board, players);

        Map<BoardPosition, Integer> occupancy = new HashMap<>();
        for (TokenPlacement token : placements) {
            if (usesSharedCell(token, difficulty)) {
                occupancy.merge(token.displayPosition(), 1, Integer::sum);
            }
        }

        Map<BoardPosition, Integer> occupiedSlots = new HashMap<>();
        Map<PlayerColor, Integer> castleSlots = new EnumMap<>(PlayerColor.class);
        Map<PlayerColor, Integer> finishSlots = new EnumMap<>(PlayerColor.class);
        List<TokenDto> result = new ArrayList<>(placements.size());

        for (TokenPlacement token : placements) {
            GridPoint point;
            if (token.state() == TokenState.CASTLE) {
                int slot = takeSlot(castleSlots, token.owner());
                point = castleSlot(difficulty, token.owner(), slot);
            } else if (difficulty == Difficulty.HARD && token.state() == TokenState.FINISHED) {
                int slot = takeSlot(finishSlots, token.owner());
                point = hardFinishSlot(token.owner(), slot);
            } else {
                BoardPosition display = token.displayPosition();
                int slot = takeSlot(occupiedSlots, display);
                point = groupSlot(squareCenter(board, display), occupancy.get(display), slot);
            }

            BoardPosition logical = token.logicalPosition();
            result.add(new TokenDto(token.id(), token.owner(), token.state(),
                    logical == null ? null : logical.pathId(),
                    logical == null ? null : logical.squareIndex(),
                    normalize(point.x(), gridWidth),
                    normalize(point.y(), gridWidth)));
        }

        return List.copyOf(result);
    }

    private static void appendCells(List<CellDto> result, BoardPath path,
                                    Board board, int gridWidth, double size) {
        for (Square square : path.getSquares()) {
            GridPoint center = squareCenter(board, square.getPosition());
            result.add(new CellDto(square.getPathId(), square.getIndex(),
                    square.getType(), square.getOwnerColor(), square.getQuestionDifficulty(),
                    normalize(center.x() - 0.5, gridWidth),
                    normalize(center.y() - 0.5, gridWidth), size, size));
        }
    }

    private static List<TokenPlacement> capturePlacements(Board board, List<Player> players) {
        Set<PlayerColor> colors = EnumSet.noneOf(PlayerColor.class);
        Set<Integer> ids = new HashSet<>();
        List<TokenPlacement> placements = new ArrayList<>();

        for (Player player : players) {
            Objects.requireNonNull(player, "Player is required");
            PlayerColor owner = player.getColor();
            if (!colors.add(owner)) {
                throw new IllegalArgumentException("Duplicate player color: " + owner);
            }

            for (Token token : player.getTokens()) {
                if (token.getOwner() != player || !ids.add(token.getId())) {
                    throw new IllegalArgumentException("Invalid or duplicate token ID: " + token.getId());
                }

                TokenState state = token.getState();
                BoardPosition logical = token.getPosition();
                boolean onPath = state == TokenState.COMMON_PATH || state == TokenState.HOME_PATH;
                if (onPath != (logical != null)) {
                    throw new IllegalArgumentException("Token state does not match its position: " + token.getId());
                }
                if (onPath) {
                    if (!board.containsPosition(logical)) {
                        throw new IllegalArgumentException("Token position is not on the supplied board: " + logical);
                    }
                    BoardPath path = board.getPath(logical.pathId());
                    boolean validPath = state == TokenState.HOME_PATH
                            ? path.isHomePath() && path.getId().equals(BoardPath.homeId(owner))
                            : !path.isHomePath();
                    if (!validPath) {
                        throw new IllegalArgumentException("Token state does not match its path: " + token.getId());
                    }
                }

                BoardPosition display = logical;
                if (state == TokenState.FINISHED) {
                    BoardPath home = board.getHomePath(owner);
                    display = home.getSquare(home.size() - 1).getPosition();
                }
                placements.add(new TokenPlacement(token.getId(), owner, state, logical, display));
            }
        }

        return List.copyOf(placements);
    }

    private static boolean usesSharedCell(TokenPlacement token, Difficulty difficulty) {
        return token.displayPosition() != null
                && !(difficulty == Difficulty.HARD && token.state() == TokenState.FINISHED);
    }

    private static <K> int takeSlot(Map<K, Integer> usedSlots, K key) {
        return usedSlots.merge(key, 1, Integer::sum) - 1;
    }

    private static GridPoint groupSlot(GridPoint center, int count, int slot) {
        if (count == 1) return center;
        int columns = (int) Math.ceil(Math.sqrt(count));
        int rows = (count + columns - 1) / columns;
        double spacing = 0.88 / columns;
        return center.offset(
                (slot % columns - (columns - 1) / 2.0) * spacing,
                (slot / columns - (rows - 1) / 2.0) * spacing);
    }

    private static GridPoint castleSlot(Difficulty difficulty, PlayerColor owner, int slot) {
        GridPoint center = castleCenter(difficulty, owner);
        return center.offset(slot % 2 == 0 ? -0.80 : 0.80,
                slot / 2 == 0 ? -0.80 : 0.80);
    }

    /** The HARD center has four 3x3 triangular finish regions. */
    private static GridPoint hardFinishSlot(PlayerColor color, int slot) {
        double depth = slot < 3 ? 1.14 : 0.66;
        double lateral = slot < 3 ? (slot - 1) * 0.58 : 0.0;
        return switch (color) {
            case GREEN -> new GridPoint(CENTER + lateral, CENTER - depth);
            case YELLOW -> new GridPoint(CENTER + depth, CENTER + lateral);
            case BLUE -> new GridPoint(CENTER - lateral, CENTER + depth);
            case RED -> new GridPoint(CENTER - depth, CENTER - lateral);
        };
    }

    private static GridPoint squareCenter(Board board, BoardPosition position) {
        if (!board.containsPosition(position)) {
            throw new IllegalArgumentException("Position is not on the supplied board: " + position);
        }

        int index = position.squareIndex();
        return switch (position.pathId()) {
            case BoardPath.COMMON_52 -> CLASSIC.get(index);
            case BoardPath.COMMON_64 -> OUTER_64.get(index);
            case BoardPath.COMMON_72 -> OUTER_72.get(index);
            default -> {
                Square square = board.getSquare(position);
                yield homeCenter(board.getDifficulty(), square.getOwnerColor(), index);
            }
        };
    }

    private static GridPoint homeCenter(Difficulty difficulty, PlayerColor owner, int index) {
        if (index < 0 || index >= HOME_LENGTH) {
            throw new IllegalArgumentException("Invalid home index: " + index);
        }
        if (difficulty == Difficulty.EASY) {
            return switch (owner) {
                case RED -> new GridPoint(CENTER, 13 - index);
                case GREEN -> new GridPoint(1 + index, CENTER);
                case YELLOW -> new GridPoint(CENTER, 1 + index);
                case BLUE -> new GridPoint(13 - index, CENTER);
            };
        }
        return switch (owner) {
            case RED -> new GridPoint(1 + index, CENTER);
            case GREEN -> new GridPoint(CENTER, 1 + index);
            case YELLOW -> new GridPoint(13 - index, CENTER);
            case BLUE -> new GridPoint(CENTER, 13 - index);
        };
    }

    private static GridPoint castleCenter(Difficulty difficulty, PlayerColor color) {
        if (difficulty == Difficulty.EASY) {
            return switch (color) {
                case RED -> new GridPoint(2, 12);
                case GREEN -> new GridPoint(2, 2);
                case YELLOW -> new GridPoint(12, 2);
                case BLUE -> new GridPoint(12, 12);
            };
        }
        return switch (color) {
            case RED -> new GridPoint(2, 2);
            case GREEN -> new GridPoint(12, 2);
            case YELLOW -> new GridPoint(12, 12);
            case BLUE -> new GridPoint(2, 12);
        };
    }

    /** Route-index geometry of the original 52-cell cross. */
    private static List<GridPoint> classicRoute() {
        List<GridPoint> route = new ArrayList<>(52);
        appendLine(route, 0, 6, 5, 6);
        appendLine(route, 6, 5, 6, 0);
        appendLine(route, 7, 0, 8, 0);
        appendLine(route, 8, 1, 8, 5);
        appendLine(route, 9, 6, 14, 6);
        appendLine(route, 14, 7, 14, 8);
        appendLine(route, 13, 8, 9, 8);
        appendLine(route, 8, 9, 8, 14);
        appendLine(route, 7, 14, 6, 14);
        appendLine(route, 6, 13, 6, 9);
        appendLine(route, 5, 8, 0, 8);
        route.add(new GridPoint(0, 7));
        return List.copyOf(route);
    }

    /** Clockwise perimeter used by the 64- and 72-cell BoardView rings. */
    private static List<GridPoint> outerRoute(int min) {
        int max = 14 - min;
        List<GridPoint> route = new ArrayList<>(4 * (max - min));
        appendLine(route, min, min, max, min);
        appendLine(route, max, min + 1, max, max);
        appendLine(route, max - 1, max, min, max);
        appendLine(route, min, max - 1, min, min + 1);
        return List.copyOf(route);
    }

    private static void appendLine(List<GridPoint> route, int startX, int startY,
                                   int endX, int endY) {
        int stepX = Integer.compare(endX, startX);
        int stepY = Integer.compare(endY, startY);
        int length = Math.max(Math.abs(endX - startX), Math.abs(endY - startY));
        for (int step = 0; step <= length; step++) {
            route.add(new GridPoint(startX + step * stepX, startY + step * stepY));
        }
    }

    private static int gridWidth(Difficulty difficulty) {
        return switch (difficulty) {
            case EASY -> 15;
            case MEDIUM -> 17;
            case HARD -> 19;
        };
    }

    private static double normalize(double coordinate, int gridWidth) {
        return 0.5 + (coordinate - CENTER) / gridWidth;
    }

    private record GridPoint(double x, double y) {
        private GridPoint offset(double dx, double dy) {
            return new GridPoint(x + dx, y + dy);
        }
    }

    private record TokenPlacement(int id, PlayerColor owner, TokenState state,
                                  BoardPosition logicalPosition, BoardPosition displayPosition) {}
}
