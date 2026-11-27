package Tests;

import Model.*;
import java.util.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MoveResultTest {

    @Test
    void acceptsConsistentResultForEveryState() {
        for (TokenState state : TokenState.values()) {
            Move move = move(state);

            MoveResult result = new MoveResult(
                    move,
                    List.of(),
                    state,
                    destination(state));

            assertAll(
                    () -> assertSame(move, result.getMove()),
                    () -> assertEquals(
                            state, result.getResultingState()),
                    () -> assertEquals(
                            destination(state),
                            result.getResultingPosition()),
                    () -> assertTrue(
                            result.getCapturedTokens().isEmpty()));
        }
    }

    @Test
    void rejectsInconsistentPositionPresence() {
        for (TokenState state : TokenState.values()) {
            Move move = move(state);

            BoardPosition invalid =
                    destination(state) == null ? position(1) : null;

            assertThrows(
                    IllegalArgumentException.class,
                    () -> new MoveResult(
                            move,
                            List.of(),
                            state,
                            invalid));
        }
    }

    @Test
    void rejectsNullMove() {
        assertThrows(
                NullPointerException.class,
                () -> new MoveResult(
                        null,
                        List.of(),
                        TokenState.CASTLE,
                        null));
    }

    @Test
    void rejectsNullCapturedList() {
        Move move = move(TokenState.CASTLE);

        assertThrows(
                NullPointerException.class,
                () -> new MoveResult(
                        move,
                        null,
                        TokenState.CASTLE,
                        null));
    }

    @Test
    void rejectsNullResultingState() {
        Move move = move(TokenState.CASTLE);

        assertThrows(
                NullPointerException.class,
                () -> new MoveResult(
                        move,
                        List.of(),
                        null,
                        null));
    }

    @Test
    void rejectsNullCapturedTokenAtAnyPosition() {
        for (int index : new int[] {0, 1, 2}) {
            List<Token> captured =
                    new ArrayList<>(opponents().subList(0, 3));

            captured.set(index, null);

            Move move = move(TokenState.COMMON_PATH);
            BoardPosition target =
                    destination(TokenState.COMMON_PATH);

            assertThrows(
                    NullPointerException.class,
                    () -> new MoveResult(
                            move,
                            captured,
                            TokenState.COMMON_PATH,
                            target));
        }
    }

    @Test
    void copiesCapturedListAndPreservesTokenReferencesAndOrder() {
        List<Token> expected =
                new ArrayList<>(opponents().subList(0, 2));

        List<Token> input = new ArrayList<>(expected);

        MoveResult result = new MoveResult(
                move(TokenState.COMMON_PATH),
                input,
                TokenState.COMMON_PATH,
                destination(TokenState.COMMON_PATH));

        input.clear();
        input.add(token());

        assertEquals(expected, result.getCapturedTokens());

        assertSame(
                expected.get(0),
                result.getCapturedTokens().get(0));

        assertSame(
                expected.get(1),
                result.getCapturedTokens().get(1));
    }

    @Test
    void capturedListCannotBeModifiedThroughGetter() {
        Move move = move(TokenState.COMMON_PATH);
        BoardPosition target =
                destination(TokenState.COMMON_PATH);

        Token capturedToken = opponents().get(0);

        move.getToken().enterCommonPath(target);

        MoveResult result = new MoveResult(
                move,
                List.of(capturedToken),
                TokenState.COMMON_PATH,
                target);

        List<Token> output = result.getCapturedTokens();
        Token replacement = token();

        assertAll(
                () -> assertThrows(
                        UnsupportedOperationException.class,
                        () -> output.add(replacement)),
                () -> assertThrows(
                        UnsupportedOperationException.class,
                        () -> output.set(0, replacement)),
                () -> assertThrows(
                        UnsupportedOperationException.class,
                        () -> output.remove(0)),
                () -> assertThrows(
                        UnsupportedOperationException.class,
                        output::clear));

        assertEquals(
                List.of(capturedToken),
                result.getCapturedTokens());
    }

    @Test
    void constructingResultDoesNotExecuteMovementOrCapture() {
        Move move = move(TokenState.COMMON_PATH);
        Token opponent = opponents().get(0);

        opponent.enterCommonPath(position(3));

        new MoveResult(
                move,
                List.of(opponent),
                TokenState.COMMON_PATH,
                position(3));

        assertEquals(
                TokenState.CASTLE,
                move.getToken().getState());

        assertNull(move.getToken().getPosition());

        assertEquals(
                TokenState.COMMON_PATH,
                opponent.getState());

        assertEquals(position(3), opponent.getPosition());
    }

    @Test
    void rejectsResultStateDifferentFromMoveDestinationState() {
        Move move = move(TokenState.COMMON_PATH);
        assertThrows(IllegalArgumentException.class,
                () -> new MoveResult(move, List.of(), TokenState.CASTLE, null));
    }

    @Test
    void rejectsResultPositionDifferentFromMoveDestinationPosition() {
        Move move = move(TokenState.COMMON_PATH);
        assertThrows(IllegalArgumentException.class,
                () -> new MoveResult(move, List.of(), TokenState.COMMON_PATH,
                        position(4)));
    }

    private static BoardPosition position(int index) {
        return new BoardPosition(BoardPath.COMMON_52, index);
    }

    private static BoardPosition destination(TokenState state) {
        return switch (state) {
            case COMMON_PATH -> position(3);
            case HOME_PATH ->
                new BoardPosition(
                        BoardPath.homeId(PlayerColor.GREEN), 2);
            case CASTLE, FINISHED -> null;
        };
    }

    private static Token token() {
        return new Player("Player 1", PlayerColor.GREEN, 0)
                .getTokens().get(0);
    }

    private static List<Token> opponents() {
        return new Player("Player 2", PlayerColor.RED, 4)
                .getTokens();
    }

    private static Move move(TokenState state) {
        BoardPosition target = destination(state);

        return new Move(
                token(),
                new MovePath(
                        target == null ? List.of() : List.of(target),
                        target,
                        state),
                MoveKind.NORMAL);
    }
}