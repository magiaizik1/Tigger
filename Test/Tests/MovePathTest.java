package Tests;

import Model.*;
import java.util.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MovePathTest {

    @Test
    void acceptsConsistentDestinationForEveryState() {
        for (TokenState state : TokenState.values()) {
            BoardPosition target = destination(state);

            List<BoardPosition> traversed =
                    target == null ? List.of() : List.of(target);

            MovePath path = new MovePath(traversed, target, state);

            assertAll(
                    () -> assertEquals(
                            state, path.getDestinationState()),
                    () -> assertEquals(
                            target, path.getDestinationPosition()),
                    () -> assertEquals(
                            traversed, path.getTraversedPositions()));
        }
    }

    @Test
    void rejectsInconsistentPositionPresence() {
        for (TokenState state : TokenState.values()) {
            BoardPosition invalid =
                    destination(state) == null ? position(1) : null;

            assertThrows(
                    IllegalArgumentException.class,
                    () -> new MovePath(List.of(), invalid, state));
        }
    }

    @Test
    void rejectsNullList() {
        BoardPosition target = position(1);

        assertThrows(
                IllegalArgumentException.class,
                () -> new MovePath(
                        null,
                        target,
                        TokenState.COMMON_PATH));
    }

    @Test
    void rejectsNullState() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MovePath(List.of(), null, null));
    }

    @Test
    void rejectsNullAtAnyListPosition() {
        for (int index : new int[] {0, 1, 2}) {
            List<BoardPosition> input = new ArrayList<>(
                    List.of(position(1), position(2), position(3)));

            input.set(index, null);
            BoardPosition target = position(3);

            assertThrows(
                    IllegalArgumentException.class,
                    () -> new MovePath(
                            input,
                            target,
                            TokenState.COMMON_PATH));
        }
    }

    @Test
    void supportsAnEmptyPathForNoMovement() {
        MovePath path = new MovePath(
                List.of(),
                position(1),
                TokenState.COMMON_PATH);

        assertTrue(path.getTraversedPositions().isEmpty());
        assertEquals(position(1), path.getDestinationPosition());
    }

    @Test
    void preservesTraversalOrderAndCopiesInput() {
        List<BoardPosition> expected =
                List.of(position(3), position(2), position(1));

        List<BoardPosition> input = new ArrayList<>(expected);

        MovePath path = new MovePath(
                input,
                position(1),
                TokenState.COMMON_PATH);

        input.set(0, position(9));
        input.clear();
        input.add(position(8));

        assertEquals(expected, path.getTraversedPositions());
        assertEquals(position(1), path.getDestinationPosition());
    }

    @Test
    void returnedTraversalCannotBeModified() {
        MovePath path = path();
        List<BoardPosition> output = path.getTraversedPositions();
        BoardPosition replacement = position(4);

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
                List.of(position(1), position(2), position(3)),
                path.getTraversedPositions());
    }

    @Test
    void rejectsCommonDestinationDifferentFromLastTraversedPosition() {
        assertThrows(IllegalArgumentException.class,
                () -> new MovePath(List.of(position(1)), position(2),
                        TokenState.COMMON_PATH));
    }

    @Test
    void rejectsHomeDestinationDifferentFromLastTraversedPosition() {
        String home = BoardPath.homeId(PlayerColor.GREEN);
        BoardPosition traversed = new BoardPosition(home, 1);
        BoardPosition destination = new BoardPosition(home, 2);
        assertThrows(IllegalArgumentException.class,
                () -> new MovePath(List.of(traversed), destination,
                        TokenState.HOME_PATH));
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

    private static MovePath path() {
        return new MovePath(
                List.of(position(1), position(2), position(3)),
                position(3),
                TokenState.COMMON_PATH);
    }
}