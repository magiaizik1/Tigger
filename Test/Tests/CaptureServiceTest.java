package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import Model.Board;
import Model.BoardPosition;
import Model.CaptureService;
import Model.Difficulty;
import Model.Game;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.Token;

/**
 * isolated capture rules, including no-op
 * scenarios and error handling. TestBoards supplies known square types.
 */

class CaptureServiceTest {

    private final CaptureService captures = new CaptureService();

    private static final class Fixture {
        final Player red = new Player("Red", PlayerColor.RED, 0);
        final Player green = new Player("Green", PlayerColor.GREEN, 4);
        final Player blue = new Player("Blue", PlayerColor.BLUE, 8);
        final Board board = TestBoards.create(Difficulty.MEDIUM);
        final Game game = new Game(List.of(red, green, blue), board,
                Difficulty.MEDIUM, new MockMoveAvailability(false));

        Token at(Player player, int index, BoardPosition position) {
            Token token = player.getTokens().get(index);
            token.enterCommonPath(position);
            return token;
        }
    }

    private static BoardPosition outer(int index) {
        return TestBoards.pos("COMMON_64", index);
    }

    @Test
    void startSafeSurpriseAndHomeSquaresAreProtected() {
        Fixture f = new Fixture();

        assertTrue(captures.isProtected(f.board, outer(0))); // START
        assertTrue(captures.isProtected(f.board, outer(3))); // SAFE
        assertTrue(captures.isProtected(f.board, outer(7))); // SURPRISE
        assertTrue(captures.isProtected(f.board,
                TestBoards.pos("HOME_RED", 0)));           // HOME
    }

    @Test
    void questionArrowAndNormalSquaresAreNotProtected() {
        Fixture f = new Fixture();

        assertFalse(captures.isProtected(f.board, outer(6))); // QUESTION
        assertFalse(captures.isProtected(f.board,
                TestBoards.pos("COMMON_52", 51)));            // ARROW
        assertFalse(captures.isProtected(f.board, outer(4))); // NORMAL
    }

    @Test
    void landingOnNormalSquareCapturesExactlyOneOpponentToken() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));
        Token target = f.at(f.green, 0, outer(4));

        List<Token> result = captures.captureAtDestination(f.game, mover);

        assertEquals(1, result.size());
        assertSame(target, result.get(0));
        assertTrue(target.isInCastle());
        assertNull(target.getPosition());
        assertEquals(outer(4), mover.getPosition());
        assertTrue(mover.isOnCommonPath());
    }

    @Test
    void captureResultIsImmutable() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));
        f.at(f.green, 0, outer(4));

        List<Token> result = captures.captureAtDestination(f.game, mover);
        assertThrows(UnsupportedOperationException.class, result::clear);
    }

    @Test
    void questionSquareAllowsCapture() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(6));
        Token target = f.at(f.green, 0, outer(6));

        assertEquals(List.of(target),
                captures.captureAtDestination(f.game, mover));
        assertTrue(target.isInCastle());
    }

    @Test
    void arrowSquareAllowsCapture() {
        Fixture f = new Fixture();
        BoardPosition arrow = TestBoards.pos("COMMON_52", 51);
        Token mover = f.at(f.red, 0, arrow);
        Token target = f.at(f.blue, 0, arrow);

        assertEquals(List.of(target),
                captures.captureAtDestination(f.game, mover));
        assertTrue(target.isInCastle());
    }

    @Test
    void protectedSquaresPreventCapturesWithoutMutatingEitherToken() {
        for (BoardPosition protectedPosition :
                List.of(outer(0), outer(3), outer(7))) {
            Fixture f = new Fixture();
            Token mover = f.at(f.red, 0, protectedPosition);
            Token target = f.at(f.green, 0, protectedPosition);

            assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
            assertEquals(protectedPosition, mover.getPosition());
            assertEquals(protectedPosition, target.getPosition());
        }
    }

    @Test
    void ownTokensAreNeverCaptured() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));
        Token friend = f.at(f.red, 1, outer(4));

        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
        assertEquals(outer(4), friend.getPosition());
    }

    @Test
    void friendlyTokenDoesNotPreventCapturingSingleOpponent() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));
        Token friend = f.at(f.red, 1, outer(4));
        Token enemy = f.at(f.blue, 0, outer(4));

        assertEquals(List.of(enemy),
                captures.captureAtDestination(f.game, mover));
        assertEquals(outer(4), friend.getPosition());
    }

    @Test
    void twoOpponentTokensFromSamePlayerAreNotCaptured() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));
        Token first = f.at(f.green, 0, outer(4));
        Token second = f.at(f.green, 1, outer(4));

        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
        assertEquals(outer(4), first.getPosition());
        assertEquals(outer(4), second.getPosition());
    }

    @Test
    void twoOpponentTokensFromDifferentPlayersAreNotCaptured() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));
        Token first = f.at(f.green, 0, outer(4));
        Token second = f.at(f.blue, 0, outer(4));

        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
        assertEquals(outer(4), first.getPosition());
        assertEquals(outer(4), second.getPosition());
    }

    @Test
    void emptyDestinationAndRepeatedCaptureAreNoOps() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0, outer(4));

        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
        Token target = f.at(f.green, 0, outer(4));
        assertEquals(List.of(target),
                captures.captureAtDestination(f.game, mover));
        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
    }

    @Test
    void movingTokenOutsideCommonPathCannotCapture() {
        Fixture f = new Fixture();
        Token mover = f.red.getTokens().get(0);
        Token target = f.at(f.green, 0, outer(4));

        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());

        mover.enterHomePath(TestBoards.pos("HOME_RED", 0));
        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());

        mover.finish();
        assertTrue(captures.captureAtDestination(f.game, mover).isEmpty());
        assertEquals(outer(4), target.getPosition());
    }

    @Test
    void invalidCommonPositionIsRejected() {
        Fixture f = new Fixture();
        Token mover = f.at(f.red, 0,
                TestBoards.pos("COMMON_999", 0));

        assertThrows(IllegalStateException.class,
                () -> captures.captureAtDestination(f.game, mover));
    }

    @Test
    void tokensNotOwnedByGamePlayersAreRejected() {
        Fixture f = new Fixture();
        Token unregistered = new Token(100, f.red);
        Token external = new Player("Outside", PlayerColor.YELLOW, 20)
                .getTokens().get(0);

        assertThrows(IllegalArgumentException.class,
                () -> captures.captureAtDestination(f.game, unregistered));
        assertThrows(IllegalArgumentException.class,
                () -> captures.captureAtDestination(f.game, external));
    }

    @Test
    void nullAndInvalidSquareInputsAreRejected() {
        Fixture f = new Fixture();

        assertThrows(NullPointerException.class,
                () -> captures.isProtected(null, outer(4)));
        assertThrows(NullPointerException.class,
                () -> captures.isProtected(f.board, null));
        assertThrows(IllegalArgumentException.class,
                () -> captures.isProtected(f.board, outer(64)));
        assertThrows(IllegalArgumentException.class,
                () -> captures.isProtected(f.board,
                        TestBoards.pos("COMMON_999", 4)));
        assertThrows(NullPointerException.class,
                () -> captures.captureAtDestination(null, f.red.getTokens().get(0)));
        assertThrows(NullPointerException.class,
                () -> captures.captureAtDestination(f.game, null));
    }
}
