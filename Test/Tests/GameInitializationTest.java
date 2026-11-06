
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import Model.Player;
import Model.PlayerColor;
import Model.Token;
import Model.TokenState;

class GameInitializationTest {
    // TODO Iteration 1:
    // Add Game initialization tests when Game.java is implemented.
    // Verify player creation, board initialization,
    // initial active player, and initial turn state.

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
}
