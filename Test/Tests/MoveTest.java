package Tests;

import Model.*;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MoveTest {

    @Test
    void retainsRequiredFieldsForEveryKindWithoutMovingToken() {
        for (MoveKind kind : MoveKind.values()) {
            Token token = token();
            MovePath path = path();
            Move move = new Move(token, path, kind);

            assertAll(
                    () -> assertSame(token, move.getToken()),
                    () -> assertSame(path, move.getPath()),
                    () -> assertEquals(kind, move.getMoveKind()),
                    () -> assertEquals(
                            TokenState.CASTLE, token.getState()),
                    () -> assertNull(token.getPosition()));
        }
    }

    @Test
    void rejectsNullToken() {
        MovePath path = path();

        assertThrows(
                NullPointerException.class,
                () -> new Move(null, path, MoveKind.NORMAL));
    }

    @Test
    void rejectsNullPath() {
        Token token = token();

        assertThrows(
                NullPointerException.class,
                () -> new Move(token, null, MoveKind.NORMAL));
    }

    @Test
    void rejectsNullKind() {
        Token token = token();
        MovePath path = path();

        assertThrows(
                NullPointerException.class,
                () -> new Move(token, path, null));
    }

    private static BoardPosition position(int index) {
        return new BoardPosition(BoardPath.COMMON_52, index);
    }

    private static Token token() {
        return new Player("Player 1", PlayerColor.GREEN, 0)
                .getTokens().get(0);
    }

    private static MovePath path() {
        return new MovePath(
                List.of(position(1), position(2), position(3)),
                position(3),
                TokenState.COMMON_PATH);
    }
}