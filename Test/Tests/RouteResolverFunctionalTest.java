package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import Model.*;

/**
 * Functional tests through public APIs only.
 * Expected destinations are specified independently of RouteResolver.
 */
class RouteResolverFunctionalTest {

    private final RouteResolver resolver = new RouteResolver();

    private Board board(Difficulty difficulty) {
        return new BoardGenerator(new Random(42)).createBoard(difficulty);
    }

    private Token token(PlayerColor color) {
        return new Player("Player", color, 1).getTokens().get(0);
    }

    private BoardPosition home(PlayerColor color, int index) {
        return new BoardPosition(BoardPath.homeId(color), index);
    }

    private BoardPosition ownArrow(
            Board board,
            String pathId,
            PlayerColor color) {

        // Board data prepares the input; it does not calculate the expected route.
        return board.getPath(pathId).getSquares().stream()
                .filter(square ->
                        square.getType() == SquareType.ARROW
                                && square.getOwnerColor() == color)
                .findFirst()
                .orElseThrow()
                .getPosition();
    }

    @Test
    void castleExitTargetsOwnStartWithoutMovingToken() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                castleExitTargetsOwnStartWithoutMovingToken(difficulty, color);
            }
        }
    }

    private void castleExitTargetsOwnStartWithoutMovingToken(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);
        BoardPosition start = board.getStartPosition(color);

        MovePath result = resolver.resolveCastleExit(board, token);

        assertEquals(start, result.getDestinationPosition());
        assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
        assertEquals(List.of(start), result.getTraversedPositions());

        assertTrue(token.isInCastle());
        assertNull(token.getPosition());
    }

    @Test
    void oneStepAdvancesOneSquareWithoutMutation() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                oneStepAdvancesOneSquareWithoutMutation(difficulty, color);
            }
        }
    }

    private void oneStepAdvancesOneSquareWithoutMutation(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);
        BoardPosition start = board.getStartPosition(color);

        token.enterCommonPath(start);

        BoardPosition expected =
                new BoardPosition(start.pathId(), start.squareIndex() + 1);

        MovePath result = resolver.resolveForward(board, token, 1);

        assertEquals(expected, result.getDestinationPosition());
        assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
        assertEquals(List.of(expected), result.getTraversedPositions());

        assertEquals(start, token.getPosition());
        assertEquals(TokenState.COMMON_PATH, token.getState());
    }

    @Test
    @DisplayName("Zero steps preserve location in either direction")
    void zeroStepsPreserveLocation() {
        for (Difficulty difficulty : Difficulty.values()) {
            zeroStepsPreserveLocation(difficulty);
        }
    }

    private void zeroStepsPreserveLocation(Difficulty difficulty) {
        Board board = board(difficulty);
        Token token = token(PlayerColor.RED);
        BoardPosition start = board.getStartPosition(PlayerColor.RED);

        token.enterCommonPath(start);

        for (MovePath result : List.of(
                resolver.resolveForward(board, token, 0),
                resolver.resolveBackward(board, token, 0))) {

            assertEquals(start, result.getDestinationPosition());
            assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
            assertTrue(result.getTraversedPositions().isEmpty());
        }
    }

    @Test
    void backwardMovementStopsAtOwnStart() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                backwardMovementStopsAtOwnStart(difficulty, color);
            }
        }
    }

    private void backwardMovementStopsAtOwnStart(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);

        BoardPosition start = board.getStartPosition(color);
        BoardPosition next =
                new BoardPosition(start.pathId(), start.squareIndex() + 1);

        token.enterCommonPath(next);

        for (int steps : new int[] {1, 2, Integer.MAX_VALUE}) {
            MovePath result = resolver.resolveBackward(board, token, steps);

            assertEquals(start, result.getDestinationPosition());
            assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
            assertEquals(List.of(start), result.getTraversedPositions());
            assertEquals(next, token.getPosition());
        }
    }

    @Test
    @DisplayName("FR-27/32: backward movement from start stays at start")
    void backwardAtStartDoesNotEnterCastle() {
        for (Difficulty difficulty : Difficulty.values()) {
            backwardAtStartDoesNotEnterCastle(difficulty);
        }
    }

    private void backwardAtStartDoesNotEnterCastle(Difficulty difficulty) {
        Board board = board(difficulty);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(board.getStartPosition(PlayerColor.RED));

        MovePath result = resolver.resolveBackward(board, token, 3);

        assertEquals(token.getPosition(), result.getDestinationPosition());
        assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
        assertTrue(result.getTraversedPositions().isEmpty());
    }

    @Test
    void homeMovementHasOrderedIntermediateSquares() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                homeMovementHasOrderedIntermediateSquares(difficulty, color);
            }
        }
    }

    private void homeMovementHasOrderedIntermediateSquares(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);

        token.enterHomePath(home(color, 0));

        MovePath result = resolver.resolveForward(board, token, 2);

        assertEquals(home(color, 2), result.getDestinationPosition());
        assertEquals(TokenState.HOME_PATH, result.getDestinationState());

        assertEquals(
                List.of(home(color, 1), home(color, 2)),
                result.getTraversedPositions());

        assertEquals(home(color, 0), token.getPosition());
    }

    @Test
    void oneLessExactAndOneMoreThanFinish() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                oneLessExactAndOneMoreThanFinish(difficulty, color);
            }
        }
    }

    private void oneLessExactAndOneMoreThanFinish(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);

        token.enterHomePath(home(color, 3));

        MovePath shortMove = resolver.resolveForward(board, token, 1);

        assertEquals(home(color, 4), shortMove.getDestinationPosition());
        assertEquals(TokenState.HOME_PATH, shortMove.getDestinationState());

        MovePath exactMove = resolver.resolveForward(board, token, 2);

        assertEquals(TokenState.FINISHED, exactMove.getDestinationState());
        assertNull(exactMove.getDestinationPosition());

        assertEquals(
                List.of(home(color, 4), home(color, 5)),
                exactMove.getTraversedPositions());

        assertThrows(
                IllegalArgumentException.class,
                () -> resolver.resolveForward(board, token, 3));

        assertEquals(home(color, 3), token.getPosition());
        assertEquals(TokenState.HOME_PATH, token.getState());
    }

    @Test
    void remainingStepsMatchKnownHomeDistances() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                remainingStepsMatchKnownHomeDistances(difficulty, color);
            }
        }
    }

    private void remainingStepsMatchKnownHomeDistances(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);

        for (int index = 0; index <= 4; index++) {
            token.enterHomePath(home(color, index));

            assertEquals(5 - index, resolver.stepsToFinish(board, token));
            assertEquals(home(color, index), token.getPosition());
        }

        token.finish();

        assertEquals(0, resolver.stepsToFinish(board, token));
    }

    @Test
    void movingFromOwnInnerArrowEntersOwnHome() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                movingFromOwnInnerArrowEntersOwnHome(difficulty, color);
            }
        }
    }

    private void movingFromOwnInnerArrowEntersOwnHome(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);

        token.enterCommonPath(
                ownArrow(board, BoardPath.COMMON_52, color));

        MovePath result = resolver.resolveForward(board, token, 1);

        assertEquals(home(color, 0), result.getDestinationPosition());
        assertEquals(TokenState.HOME_PATH, result.getDestinationState());
        assertEquals(List.of(home(color, 0)), result.getTraversedPositions());
    }

    @Test
    void passingOwnInnerArrowUsesRemainingStepsInHome() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                passingOwnInnerArrowUsesRemainingStepsInHome(difficulty, color);
            }
        }
    }

    private void passingOwnInnerArrowUsesRemainingStepsInHome(
            Difficulty difficulty,
            PlayerColor color) {

        Board board = board(difficulty);
        Token token = token(color);

        BoardPosition arrow =
                ownArrow(board, BoardPath.COMMON_52, color);

        /*
         * The supplied HARD layout approaches this square through
         * the middle ring's own-color arrow.
         */
        BoardPosition before = difficulty == Difficulty.HARD
                ? ownArrow(board, BoardPath.COMMON_64, color)
                : new BoardPosition(
                        arrow.pathId(),
                        arrow.squareIndex() - 1);

        token.enterCommonPath(before);

        MovePath result = resolver.resolveForward(board, token, 3);

        assertEquals(home(color, 1), result.getDestinationPosition());

        assertEquals(
                List.of(arrow, home(color, 0), home(color, 1)),
                result.getTraversedPositions());
    }

    @Test
    @DisplayName("FR-26: another color's arrow does not redirect the token")
    void passingForeignArrowKeepsCurrentPath() {
        for (Difficulty difficulty : Difficulty.values()) {
            passingForeignArrowKeepsCurrentPath(difficulty);
        }
    }

    private void passingForeignArrowKeepsCurrentPath(Difficulty difficulty) {
        Board board = board(difficulty);
        Token token = token(PlayerColor.RED);

        String path = board.getStartPosition(PlayerColor.RED).pathId();

        PlayerColor foreign = difficulty == Difficulty.EASY
                ? PlayerColor.YELLOW
                : PlayerColor.GREEN;

        BoardPosition arrow = ownArrow(board, path, foreign);

        token.enterCommonPath(
                new BoardPosition(path, arrow.squareIndex() - 1));

        MovePath result = resolver.resolveForward(board, token, 2);

        BoardPosition expected =
                new BoardPosition(path, arrow.squareIndex() + 1);

        assertEquals(expected, result.getDestinationPosition());
        assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
        assertEquals(List.of(arrow, expected), result.getTraversedPositions());
    }

    @Test
    @DisplayName("FR-26: an own outer arrow leads to the next inner path")
    void ownOuterArrowLeadsInward() {
        for (Difficulty difficulty :
                new Difficulty[] {Difficulty.MEDIUM, Difficulty.HARD}) {

            ownOuterArrowLeadsInward(difficulty);
        }
    }

    private void ownOuterArrowLeadsInward(Difficulty difficulty) {
        Board board = board(difficulty);
        Token token = token(PlayerColor.RED);

        String outer = difficulty == Difficulty.MEDIUM
                ? BoardPath.COMMON_64
                : BoardPath.COMMON_72;

        String inner = difficulty == Difficulty.MEDIUM
                ? BoardPath.COMMON_52
                : BoardPath.COMMON_64;

        token.enterCommonPath(
                ownArrow(board, outer, PlayerColor.RED));

        MovePath result = resolver.resolveForward(board, token, 1);

        assertEquals(inner, result.getDestinationPosition().pathId());
        assertEquals(TokenState.COMMON_PATH, result.getDestinationState());
        assertEquals(1, result.getTraversedPositions().size());
    }

    @Test
    @DisplayName("FR-18: forward traversal wraps at the end of a common path")
    void commonPathWrapsWithoutEnteringAnotherPlayersHome() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 51));

        MovePath result = resolver.resolveForward(board, token, 2);

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 1),
                result.getDestinationPosition());

        assertEquals(
                List.of(
                        new BoardPosition(BoardPath.COMMON_52, 0),
                        new BoardPosition(BoardPath.COMMON_52, 1)),
                result.getTraversedPositions());
    }

    @Test
    @DisplayName("FR-27/32: backward traversal is returned in movement order")
    void backwardTraversalPreservesOrderAndTokenState() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 45));

        MovePath result = resolver.resolveBackward(board, token, 3);

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 42),
                result.getDestinationPosition());

        assertEquals(
                List.of(
                        new BoardPosition(BoardPath.COMMON_52, 44),
                        new BoardPosition(BoardPath.COMMON_52, 43),
                        new BoardPosition(BoardPath.COMMON_52, 42)),
                result.getTraversedPositions());

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 45),
                token.getPosition());
    }

    @Test
    @Tag("api-contract")
    void negativeStepsAreRejectedWithoutMutation() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(board.getStartPosition(PlayerColor.RED));
        BoardPosition before = token.getPosition();

        for (int steps : new int[] {-1, Integer.MIN_VALUE}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> resolver.resolveForward(board, token, steps));

            assertThrows(
                    IllegalArgumentException.class,
                    () -> resolver.resolveBackward(board, token, steps));
        }

        assertEquals(before, token.getPosition());
    }

    @Test
    @Tag("api-contract")
    void castleAndFinishedTokensCannotUseBoardMovement() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        assertThrows(
                IllegalStateException.class,
                () -> resolver.resolveForward(board, token, 1));

        assertThrows(
                IllegalStateException.class,
                () -> resolver.resolveBackward(board, token, 1));

        assertThrows(
                IllegalStateException.class,
                () -> resolver.stepsToFinish(board, token));

        token.finish();

        assertThrows(
                IllegalStateException.class,
                () -> resolver.resolveForward(board, token, 1));

        assertThrows(
                IllegalStateException.class,
                () -> resolver.resolveBackward(board, token, 1));

        assertThrows(
                IllegalStateException.class,
                () -> resolver.resolveCastleExit(board, token));

        assertTrue(token.isFinished());
    }

    @Test
    @Tag("api-contract")
    void onBoardTokenCannotExitCastleAgain() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(board.getStartPosition(PlayerColor.RED));

        assertThrows(
                IllegalStateException.class,
                () -> resolver.resolveCastleExit(board, token));
    }

    @Test
    @Tag("api-contract")
    void positionOutsideBoardIsRejected() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 99));

        assertThrows(
                IllegalArgumentException.class,
                () -> resolver.resolveForward(board, token, 1));

        assertThrows(
                IllegalArgumentException.class,
                () -> resolver.resolveBackward(board, token, 1));

        assertThrows(
                IllegalArgumentException.class,
                () -> resolver.stepsToFinish(board, token));
    }

    @Test
    @Tag("api-contract")
    void nullInputsAreRejected() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        assertThrows(
                NullPointerException.class,
                () -> resolver.resolveForward(null, token, 1));

        assertThrows(
                NullPointerException.class,
                () -> resolver.resolveForward(board, null, 1));

        assertThrows(
                NullPointerException.class,
                () -> resolver.resolveBackward(null, token, 1));

        assertThrows(
                NullPointerException.class,
                () -> resolver.resolveBackward(board, null, 1));

        assertThrows(
                NullPointerException.class,
                () -> resolver.resolveCastleExit(null, token));

        assertThrows(
                NullPointerException.class,
                () -> resolver.resolveCastleExit(board, null));

        assertThrows(
                NullPointerException.class,
                () -> resolver.stepsToFinish(null, token));

        assertThrows(
                NullPointerException.class,
                () -> resolver.stepsToFinish(board, null));
    }
}