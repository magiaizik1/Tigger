package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import Model.BlockService;
import Model.BoardPosition;
import Model.Difficulty;
import Model.Game;
import Model.MockMoveAvailability;
import Model.MovePath;
import Model.Player;
import Model.PlayerColor;
import Model.Token;
import Model.TokenState;

/**
 * tests for BlockService.
 * Uses the existing deterministic TestBoards fixture, not the movement engine.
 */

class BlockServiceTest {

    private final BlockService blocks = new BlockService();

    private static final class Fixture {
        final Player red = new Player("Red", PlayerColor.RED, 0);
        final Player green = new Player("Green", PlayerColor.GREEN, 4);
        final Player blue = new Player("Blue", PlayerColor.BLUE, 8);
        final Game game;

        Fixture(Difficulty level) {
            game = new Game(List.of(red, green, blue),
                    TestBoards.create(level), level,
                    new MockMoveAvailability(false));
        }

        Token at(Player player, int tokenIndex, BoardPosition position) {
            Token token = player.getTokens().get(tokenIndex);
            token.enterCommonPath(position);
            return token;
        }
    }

    private static BoardPosition easy(int index) {
        return TestBoards.pos("COMMON_52", index);
    }

    private static MovePath path(BoardPosition destination,
                                 BoardPosition... traversed) {
        return new MovePath(List.of(traversed), destination,
                TokenState.COMMON_PATH);
    }

    @Test
    void initiallyNoDoubleBlockExists() {
        Fixture f = new Fixture(Difficulty.EASY);
        assertFalse(blocks.isDoubleBlock(f.game, easy(45)));
    }

    @Test
    void twoTokensOfSamePlayerAtPositionFormDoubleBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.green, 0, easy(45));
        f.at(f.green, 1, easy(45));

        assertTrue(blocks.isDoubleBlock(f.game, easy(45)));
        assertFalse(blocks.isDoubleBlock(f.game, easy(46)));
    }

    @Test
    void threeTokensOfSamePlayerAlsoCountAsDoubleBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        for (int i = 0; i < 3; i++) {
            f.at(f.green, i, easy(45));
        }
        assertTrue(blocks.isDoubleBlock(f.game, easy(45)));
    }

    @Test
    void singleTokenFromEachOfTwoPlayersIsNotDoubleBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.green, 0, easy(45));
        f.at(f.blue, 0, easy(45));

        assertFalse(blocks.isDoubleBlock(f.game, easy(45)));
        assertFalse(blocks.blocksOpponent(f.game, f.red, easy(45)));
    }

    @Test
    void tokensInCastleOrFinishedDoNotContributeToBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.green, 0, easy(45));
        f.at(f.green, 1, easy(45)).returnToCastle();
        f.at(f.green, 2, easy(45)).finish();

        assertFalse(blocks.isDoubleBlock(f.game, easy(45)));
    }

    @Test
    void twoTokensOnHomePathCanBeDetectedAsDoubleBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        BoardPosition home = TestBoards.pos("HOME_GREEN", 2);
        f.green.getTokens().get(0).enterHomePath(home);
        f.green.getTokens().get(1).enterHomePath(home);

        assertTrue(blocks.isDoubleBlock(f.game, home));
    }

    @Test
    void playerMayPassOwnDoubleBlockButOpponentMayNot() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.green, 0, easy(45));
        f.at(f.green, 1, easy(45));

        assertFalse(blocks.blocksOpponent(f.game, f.green, easy(45)));
        assertTrue(blocks.blocksOpponent(f.game, f.red, easy(45)));
        assertTrue(blocks.blocksOpponent(f.game, f.blue, easy(45)));
    }

    @Test
    void forwardPathStopsAtFirstEncounteredOpponentBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.green, 0, easy(45));
        f.at(f.green, 1, easy(45));
        f.at(f.blue, 0, easy(48));
        f.at(f.blue, 1, easy(48));

        MovePath proposed = path(easy(49), easy(44), easy(45),
                easy(46), easy(47), easy(48), easy(49));
        assertEquals(Optional.of(easy(45)),
                blocks.findFirstBlock(f.game, f.red, proposed));
    }

    @Test
    void backwardTraversalChecksPositionsInProvidedOrder() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.green, 0, easy(45));
        f.at(f.green, 1, easy(45));
        f.at(f.blue, 0, easy(48));
        f.at(f.blue, 1, easy(48));

        MovePath backwards = path(easy(44), easy(49), easy(48),
                easy(47), easy(46), easy(45), easy(44));
        assertEquals(Optional.of(easy(48)),
                blocks.findFirstBlock(f.game, f.red, backwards));
    }

    @Test
    void destinationIsCheckedEvenWhenTraversalIsEmpty() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.blue, 0, easy(48));
        f.at(f.blue, 1, easy(48));

        assertEquals(Optional.of(easy(48)), blocks.findFirstBlock(
                f.game, f.red, path(easy(48))));
    }

    @Test
    void ownBlockDoesNotMaskLaterOpponentBlock() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.at(f.red, 0, easy(45));
        f.at(f.red, 1, easy(45));
        f.at(f.blue, 0, easy(48));
        f.at(f.blue, 1, easy(48));

        assertEquals(Optional.of(easy(48)), blocks.findFirstBlock(
                f.game, f.red, path(easy(49), easy(45), easy(46), easy(47), easy(48), easy(49))));
    }

    @Test
    void unblockedMovementReturnsEmptyAndLeavesTokenPositionsUnchanged() {
        Fixture f = new Fixture(Difficulty.EASY);
        Token one = f.at(f.red, 0, easy(45));
        Token two = f.at(f.red, 1, easy(45));

        assertEquals(Optional.empty(), blocks.findFirstBlock(
                f.game, f.red, path(easy(47), easy(45), easy(46), easy(47))));
        assertEquals(easy(45), one.getPosition());
        assertEquals(easy(45), two.getPosition());
    }

    @Test
    void doubleBlocksAreRecognizedOnMediumAndHardOuterPaths() {
        for (Difficulty level : List.of(Difficulty.MEDIUM, Difficulty.HARD)) {
            Fixture f = new Fixture(level);
            BoardPosition position = TestBoards.pos(TestBoards.outer(level), 45);
            f.at(f.green, 0, position);
            f.at(f.green, 1, position);

            assertTrue(blocks.isDoubleBlock(f.game, position), level.name());
            assertTrue(blocks.blocksOpponent(f.game, f.red, position), level.name());
        }
    }

    @Test
    void nullInputsAreRejected() {
        Fixture f = new Fixture(Difficulty.EASY);
        MovePath valid = path(easy(45), easy(44), easy(45));

        assertThrows(NullPointerException.class,
                () -> blocks.isDoubleBlock(null, easy(45)));
        assertThrows(IllegalArgumentException.class,
                () -> blocks.isDoubleBlock(f.game, null));
        assertThrows(NullPointerException.class,
                () -> blocks.blocksOpponent(f.game, null, easy(45)));
        assertThrows(NullPointerException.class,
                () -> blocks.findFirstBlock(f.game, f.red, null));
        assertThrows(NullPointerException.class,
                () -> blocks.findFirstBlock(null, f.red, valid));
    }

    @Test
    void invalidPositionsAndNonMemberMoverAreRejected() {
        Fixture f = new Fixture(Difficulty.EASY);
        Player outsider = new Player("Outsider", PlayerColor.YELLOW, 12);

        assertThrows(IllegalArgumentException.class,
                () -> blocks.isDoubleBlock(f.game, easy(52)));
        assertThrows(IllegalArgumentException.class,
                () -> blocks.blocksOpponent(f.game, f.red,
                        TestBoards.pos("COMMON_999", 1)));
        assertThrows(IllegalArgumentException.class,
                () -> blocks.blocksOpponent(f.game, outsider, easy(45)));
        assertThrows(IllegalArgumentException.class,
                () -> blocks.findFirstBlock(f.game, outsider,
                        path(easy(45), easy(44), easy(45))));
    }
}
