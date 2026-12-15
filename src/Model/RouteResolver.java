
package Model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Pure route calculations for the existing BoardGenerator layouts. */
public final class RouteResolver {

    public MovePath resolveForward(
            Board board, Token token, int steps) {

        requireSteps(steps);

        List<BoardPosition> route = route(board, token);
        int current = currentIndex(route, token);

        if (steps > route.size() - 1 - current) {
            throw new IllegalArgumentException(
                    "Movement exceeds the finish square");
        }

        return segment(
                board, token, route, current, current + steps);
    }

    public MovePath resolveBackward(
            Board board, Token token, int steps) {

        requireSteps(steps);

        List<BoardPosition> route = route(board, token);
        int current = currentIndex(route, token);

        // A token that has entered its home path must remain there.
        // A common-path token still stops at its original start square.
        int lowerBound = token.isOnHomePath()
                ? route.indexOf(board.getHomePath(token.getOwner().getColor())
                        .getSquare(0).getPosition())
                : 0;

        return segment(
                board,
                token,
                route,
                current,
                Math.max(lowerBound, current - steps));
    }

    public MovePath resolveCastleExit(
            Board board, Token token) {

        Objects.requireNonNull(board, "board is required");
        Objects.requireNonNull(token, "token is required");

        if (!token.isInCastle()) {
            throw new IllegalStateException(
                    "Only a token in its castle can exit");
        }

        BoardPosition start = board.getStartPosition(
                token.getOwner().getColor());

        if (!board.containsPosition(start)) {
            throw new IllegalArgumentException(
                    "Missing start position");
        }

        return new MovePath(
                List.of(start),
                start,
                TokenState.COMMON_PATH);
    }

    public int stepsToFinish(Board board, Token token) {
        Objects.requireNonNull(board, "board is required");
        Objects.requireNonNull(token, "token is required");

        if (token.isFinished()) {
            return 0;
        }

        List<BoardPosition> route = route(board, token);

        return route.size() - 1 - currentIndex(route, token);
    }

    private static void requireSteps(int steps) {
        if (steps < 0) {
            throw new IllegalArgumentException(
                    "steps must not be negative");
        }
    }

    private int currentIndex(
            List<BoardPosition> route, Token token) {

        if (token.isInCastle() || token.isFinished()) {
            throw new IllegalStateException(
                    "Token must be on the board");
        }

        int index = route.indexOf(token.getPosition());

        if (index < 0) {
            throw new IllegalArgumentException(
                    "Position is not on the token's route");
        }

        boolean home = token.getPosition().pathId().equals(
                BoardPath.homeId(token.getOwner().getColor()));

        if (home != token.isOnHomePath()) {
            throw new IllegalArgumentException(
                    "Token state does not match its position");
        }

        return index;
    }

    private MovePath segment(
            Board board,
            Token token,
            List<BoardPosition> route,
            int from,
            int to) {

        List<BoardPosition> visited = new ArrayList<>();
        int direction = Integer.compare(to, from);

        for (int i = from; i != to;) {
            i += direction;
            visited.add(route.get(i));
        }

        if (from == to) {
            return new MovePath(
                    visited,
                    token.getPosition(),
                    token.getState());
        }

        BoardPosition destination = route.get(to);

        boolean home = board.getPath(
                destination.pathId()).isHomePath();

        boolean finished = to == route.size() - 1;

        return new MovePath(
                visited,
                finished ? null : destination,
                finished
                        ? TokenState.FINISHED
                        : home
                                ? TokenState.HOME_PATH
                                : TokenState.COMMON_PATH);
    }

    /**
     * Each visited square costs one step.
     *
     * An own-color arrow determines the next square, including
     * when a previous roll ended on that arrow.
     *
     * Backward movement follows the same route in reverse,
     * stopping at the start square or the first home square.
     */
    private List<BoardPosition> route(
            Board board, Token token) {

        Objects.requireNonNull(board, "board is required");
        Objects.requireNonNull(token, "token is required");

        PlayerColor color = token.getOwner().getColor();

        BoardPosition position = board.getStartPosition(color);
        BoardPath home = board.getHomePath(color);

        BoardPosition finish = home.getSquare(
                home.size() - 1).getPosition();

        List<BoardPosition> result = new ArrayList<>();
        Set<BoardPosition> seen = new HashSet<>();

        while (true) {
            if (!board.containsPosition(position)
                    || !seen.add(position)) {

                throw new IllegalArgumentException(
                        "The board has no valid route to finish");
            }

            result.add(position);

            if (position.equals(finish)) {
                return List.copyOf(result);
            }

            Square square = board.getSquare(position);
            BoardPath path = board.getPath(position.pathId());

            if (square.getType() == SquareType.ARROW
                    && square.getOwnerColor() == color) {

                position = arrowDestination(
                        board, position, color);
            } else {
                position = new BoardPosition(
                        path.getId(),
                        (position.squareIndex() + 1) % path.size());
            }
        }
    }

    /** Targets follow the coordinates used by the current BoardView. */
    private BoardPosition arrowDestination(
            Board board,
            BoardPosition arrow,
            PlayerColor color) {

        if (arrow.pathId().equals(BoardPath.COMMON_52)) {
            return new BoardPosition(
                    BoardPath.homeId(color), 0);
        }

        if (arrow.pathId().equals(BoardPath.COMMON_72)) {
            BoardPosition innerArrow = ownArrow(
                    board.getPath(BoardPath.COMMON_64),
                    color);

            return new BoardPosition(
                    BoardPath.COMMON_64,
                    (innerArrow.squareIndex() + 1) % 64);
        }

        if (arrow.pathId().equals(BoardPath.COMMON_64)) {
            BoardPosition innerArrow = ownArrow(
                    board.getPath(BoardPath.COMMON_52),
                    color);

            return new BoardPosition(
                    BoardPath.COMMON_52,
                    (innerArrow.squareIndex() + 1) % 52);
        }

        throw new IllegalArgumentException(
                "Unsupported arrow path");
    }

    private BoardPosition ownArrow(
            BoardPath path, PlayerColor color) {

        if (path == null) {
            throw new IllegalArgumentException(
                    "Missing inner path");
        }

        return path.getSquares()
                .stream()
                .filter(square ->
                        square.getType() == SquareType.ARROW
                                && square.getOwnerColor() == color)
                .map(Square::getPosition)
                .findFirst()
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Missing own-color arrow"));
    }
}
