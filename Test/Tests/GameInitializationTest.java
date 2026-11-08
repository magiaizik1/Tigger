
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

import Model.Board;
import Model.BoardGenerator;
import Model.BoardPath;
import Model.BoardPosition;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Game;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.Token;
import Model.TokenState;

class GameInitializationTest {

    private Game createGame() {
        Player adi = new Player("Adi", PlayerColor.RED, 0);
        Player roni = new Player("Roni", PlayerColor.BLUE, 4);

        Board board = new BoardGenerator(
            new Random(11)
        ).createBoard(Difficulty.EASY);

        return new Game(
            List.of(adi, roni),
            board,
            Difficulty.EASY,
            new MockMoveAvailability(true)
        );
    }

    @Test
    void playerStartsWithFourTokens() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        assertEquals(4, player.getTokens().size());
    }

    @Test
    void allTokensStartInCastle() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        for (Token token : player.getTokens()) {
            assertEquals(TokenState.CASTLE, token.getState());
            assertTrue(token.isInCastle());
            assertNull(token.getPosition());
        }
    }

    @Test
    void allTokensBelongToTheirPlayer() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        for (Token token : player.getTokens()) {
            assertSame(player, token.getOwner());
            assertTrue(player.ownsToken(token));
        }
    }

    @Test
    void tokenIdsAreUniqueWithinPlayer() {
        Player player = new Player("Adi", PlayerColor.RED, 10);

        Set<Integer> ids = new HashSet<>();

        for (Token token : player.getTokens()) {
            assertTrue(ids.add(token.getId()));
        }

        assertEquals(4, ids.size());
    }

    @Test
    void playersCanHaveDistinctTokenIds() {
        Player first = new Player("Adi", PlayerColor.RED, 0);
        Player second = new Player("Roni", PlayerColor.BLUE, 4);

        Set<Integer> ids = new HashSet<>();

        for (Token token : first.getTokens()) {
            assertTrue(ids.add(token.getId()));
        }

        for (Token token : second.getTokens()) {
            assertTrue(ids.add(token.getId()));
        }

        assertEquals(8, ids.size());
    }

    @Test
    void playerStartsWithNoTokensOutsideCastle() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        assertFalse(player.hasTokenOutsideCastle());
    }

    @Test
    void playerIsNotFinishedInitially() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        assertFalse(player.isFinished());
    }

    @Test
    void playerDetailsAreStoredCorrectly() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        assertEquals("Adi", player.getName());
        assertEquals(PlayerColor.RED, player.getColor());
    }

    @Test
    void tokenCanBeFoundById() {
        Player player = new Player("Adi", PlayerColor.RED, 10);

        Token token = player.getTokenById(12);

        assertNotNull(token);
        assertEquals(12, token.getId());
        assertSame(player, token.getOwner());
    }

    @Test
    void unknownTokenIdReturnsNull() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        assertNull(player.getTokenById(99));
    }

    @Test
    void playerDoesNotOwnAnotherPlayersToken() {
        Player first = new Player("Adi", PlayerColor.RED, 0);
        Player second = new Player("Roni", PlayerColor.BLUE, 4);

        Token otherToken = second.getTokens().get(0);

        assertFalse(first.ownsToken(otherToken));
    }

    @Test
    void rejectsBlankPlayerName() {
        assertThrows(IllegalArgumentException.class, () ->
            new Player("   ", PlayerColor.RED, 0)
        );
    }

    @Test
    void rejectsNegativeFirstTokenId() {
        assertThrows(IllegalArgumentException.class, () ->
            new Player("Adi", PlayerColor.RED, -1)
        );
    }

    @Test
    void gameStoresInitialState() {
        Game game = createGame();

        assertEquals(2, game.getPlayers().size());
        assertEquals(Difficulty.EASY, game.getDifficulty());
        assertNotNull(game.getBoard());
        assertNotNull(game.getTurnManager());

        assertSame(
            game.getPlayers().get(0),
            game.getCurrentPlayer()
        );

        assertNull(game.getCurrentRoll());
        assertTrue(game.getElapsedSeconds() >= 0);
    }

    @Test
    void gameRollCanBeSetAndCleared() {
        Game game = createGame();

        DiceRollResult roll =
            new DiceRollResult(Difficulty.EASY, 6, null);

        game.setCurrentRoll(roll);

        assertSame(roll, game.getCurrentRoll());

        game.clearCurrentRoll();

        assertNull(game.getCurrentRoll());

        assertThrows(NullPointerException.class, () ->
            game.setCurrentRoll(null)
        );
    }

    @Test
    void gameFindsTokensAcrossPlayers() {
        Game game = createGame();

        for (Player player : game.getPlayers()) {
            for (Token token : player.getTokens()) {
                assertSame(
                    token,
                    game.findTokenById(token.getId())
                );
            }
        }

        assertNull(game.findTokenById(999));
    }

    @Test
    void gameRejectsInvalidConstruction() {
        Board board = new BoardGenerator(
            new Random(1)
        ).createBoard(Difficulty.EASY);

        Player a = new Player("A", PlayerColor.RED, 0);
        Player b = new Player("B", PlayerColor.BLUE, 4);

        MockMoveAvailability mock =
            new MockMoveAvailability(true);

        assertThrows(NullPointerException.class, () ->
            new Game(null, board, Difficulty.EASY, mock)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new Game(List.of(a), board, Difficulty.EASY, mock)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new Game(
                Arrays.asList(a, null),
                board,
                Difficulty.EASY,
                mock
            )
        );

        assertThrows(NullPointerException.class, () ->
            new Game(List.of(a, b), null, Difficulty.EASY, mock)
        );

        assertThrows(NullPointerException.class, () ->
            new Game(List.of(a, b), board, null, mock)
        );

        assertThrows(NullPointerException.class, () ->
            new Game(List.of(a, b), board, Difficulty.EASY, null)
        );
    }

    @Test
    void tokenStateTransitionsAreConsistent() {
        Player player = new Player("Adi", PlayerColor.RED, 0);
        Token token = player.getTokens().get(0);

        BoardPosition common = new BoardPosition(
            BoardPath.COMMON_52, 3
        );

        token.enterCommonPath(common);

        assertTrue(token.isOnCommonPath());
        assertEquals(common, token.getPosition());
        assertTrue(player.hasTokenOutsideCastle());

        BoardPosition home = new BoardPosition(
            BoardPath.homeId(PlayerColor.RED), 2
        );

        token.enterHomePath(home);

        assertTrue(token.isOnHomePath());
        assertEquals(home, token.getPosition());

        token.returnToCastle();

        assertTrue(token.isInCastle());
        assertNull(token.getPosition());

        token.finish();

        assertTrue(token.isFinished());
        assertNull(token.getPosition());
    }

    @Test
    void tokenRejectsWrongPathAndNullPosition() {
        Token token = new Player(
            "Adi", PlayerColor.RED, 0
        ).getTokens().get(0);

        assertThrows(NullPointerException.class, () ->
            token.enterCommonPath(null)
        );

        assertThrows(IllegalArgumentException.class, () ->
            token.enterCommonPath(
                new BoardPosition("HOME_RED", 0)
            )
        );

        assertThrows(IllegalArgumentException.class, () ->
            token.enterHomePath(
                new BoardPosition("HOME_BLUE", 0)
            )
        );
    }

    @Test
    void playerFinishesOnlyAfterAllTokensFinish() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        for (int i = 0; i < 3; i++) {
            player.getTokens().get(i).finish();
        }

        assertFalse(player.isFinished());

        player.getTokens().get(3).finish();

        assertTrue(player.isFinished());
    }
}
