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
    void gameElapsedTimeProgresses() {
        java.util.concurrent.atomic.AtomicReference<java.time.Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.EPOCH);
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return now.get(); }
        };
        Game game = new Game(List.of(new Player("A", PlayerColor.RED, 0),
                        new Player("B", PlayerColor.BLUE, 4)),
                new BoardGenerator(new Random(11)).createBoard(Difficulty.EASY), Difficulty.EASY,
                new MockMoveAvailability(true), clock);
        assertEquals(0, game.getElapsedSeconds());
        now.set(java.time.Instant.EPOCH.plusSeconds(1));
        assertEquals(1, game.getElapsedSeconds());
        now.set(java.time.Instant.EPOCH.plusSeconds(75));
        assertEquals(75, game.getElapsedSeconds());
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
        assertEquals(TokenState.FINISHED, token.getState());
        assertFalse(token.isInCastle());
        assertFalse(token.isOnCommonPath());
        assertFalse(token.isOnHomePath());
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

    @Test
    void gameAcceptsFourPlayers() {
        List<Player> players = List.of(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4),
            new Player("Magi", PlayerColor.GREEN, 8),
            new Player("Ofri", PlayerColor.YELLOW, 12)
        );

        Board board = new BoardGenerator(
            new Random(42)
        ).createBoard(Difficulty.EASY);

        Game game = new Game(
            players,
            board,
            Difficulty.EASY,
            new MockMoveAvailability(true)
        );

        assertEquals(4, game.getPlayers().size());
        assertSame(players.get(0), game.getCurrentPlayer());

        for (Player player : players) {
            for (Token token : player.getTokens()) {
                assertSame(
                    token,
                    game.findTokenById(token.getId())
                );
            }
        }
    }
    

@Test
void gameAcceptsThreePlayers() {
    List<Player> players = List.of(
        new Player("Adi", PlayerColor.RED, 0),
        new Player("Roni", PlayerColor.BLUE, 4),
        new Player("Magi", PlayerColor.GREEN, 8)
    );

    Board board = new BoardGenerator(
        new Random(42)
    ).createBoard(Difficulty.EASY);

    Game game = new Game(
        players,
        board,
        Difficulty.EASY,
        new MockMoveAvailability(true)
    );

    assertEquals(3, game.getPlayers().size());
    assertSame(players.get(0), game.getCurrentPlayer());

    Set<Integer> tokenIds = new HashSet<>();

    for (int i = 0; i < players.size(); i++) {
        Player player = game.getPlayers().get(i);

        assertSame(players.get(i), player);
        assertEquals(4, player.getTokens().size());

        for (Token token : player.getTokens()) {
            assertTrue(tokenIds.add(token.getId()));
            assertSame(token, game.findTokenById(token.getId()));
        }
    }

    assertEquals(12, tokenIds.size());
}

    @Test
    void gamePlayersListIsDefensivelyCopied() {
        java.util.ArrayList<Player> original =
            new java.util.ArrayList<>();

        original.add(new Player("Adi", PlayerColor.RED, 0));
        original.add(new Player("Roni", PlayerColor.BLUE, 4));

        Board board = new BoardGenerator(
            new Random(42)
        ).createBoard(Difficulty.EASY);

        Game game = new Game(
            original,
            board,
            Difficulty.EASY,
            new MockMoveAvailability(true)
        );

        original.clear();

        assertEquals(2, game.getPlayers().size());

        assertThrows(UnsupportedOperationException.class, () ->
            game.getPlayers().clear()
        );
    }

    @Test
    void playerRejectsTokenIdOverflow() {
        assertThrows(IllegalArgumentException.class, () ->
            new Player(
                "Adi",
                PlayerColor.RED,
                Integer.MAX_VALUE - 2
            )
        );

        assertDoesNotThrow(() ->
            new Player(
                "Adi",
                PlayerColor.RED,
                Integer.MAX_VALUE - 3
            )
        );
    }

    @Test
    void playerRejectsNullAndForeignTokens() {
        Player first = new Player(
            "Adi", PlayerColor.RED, 0
        );

        Player second = new Player(
            "Roni", PlayerColor.BLUE, 0
        );

        assertFalse(first.ownsToken(null));

        Token foreignToken = second.getTokens().get(0);

        assertEquals(
            first.getTokens().get(0).getId(),
            foreignToken.getId()
        );

        assertFalse(first.ownsToken(foreignToken));
        assertTrue(second.ownsToken(foreignToken));
    }

    @Test
    void tokenIdsRespectBoundaries() {
        Player player = new Player(
            "Adi", PlayerColor.RED, 0
        );

        assertEquals(0, player.getTokens().get(0).getId());
        assertEquals(3, player.getTokens().get(3).getId());

        assertNull(player.getTokenById(-1));
        assertNull(player.getTokenById(4));

        assertThrows(IllegalArgumentException.class, () ->
            new Token(-1, player)
        );

        assertThrows(NullPointerException.class, () ->
            new Token(0, null)
        );
    }

    @Test
    void gameRejectsMoreThanFourPlayers() {
        Board board = new BoardGenerator(
            new Random(42)
        ).createBoard(Difficulty.EASY);

        List<Player> players = List.of(
            new Player("A", PlayerColor.RED, 0),
            new Player("B", PlayerColor.BLUE, 4),
            new Player("C", PlayerColor.GREEN, 8),
            new Player("D", PlayerColor.YELLOW, 12),
            new Player("E", PlayerColor.RED, 16)
        );

        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> new Game(
                players,
                board,
                Difficulty.EASY,
                new MockMoveAvailability(true)
            )
        );

        assertEquals(
            "A game requires 2 to 4 players",
            exception.getMessage()
        );
    }

    @Test
    void playerRejectsNullColor() {
        assertThrows(NullPointerException.class, () ->
            new Player("Adi", null, 0)
        );
    }

    @Test
    void playerTokenListCannotBeModified() {
        Player player = new Player(
            "Adi", PlayerColor.RED, 0
        );

        Token original = player.getTokens().get(0);

        assertThrows(UnsupportedOperationException.class, () ->
            player.getTokens().clear()
        );

        assertThrows(UnsupportedOperationException.class, () ->
            player.getTokens().add(new Token(100, player))
        );

        assertEquals(4, player.getTokens().size());
        assertSame(original, player.getTokens().get(0));
    }

    @Test
    void tokenRejectsNullHomePosition() {
        Player player = new Player(
            "Adi", PlayerColor.RED, 0
        );

        Token token = player.getTokens().get(0);

        assertThrows(NullPointerException.class, () ->
            token.enterHomePath(null)
        );

        assertTrue(token.isInCastle());
        assertNull(token.getPosition());
    }

    @Test
    void invalidTokenMovementPreservesPreviousState() {
        Player player = new Player(
            "Adi", PlayerColor.RED, 0
        );

        Token token = player.getTokens().get(0);

        BoardPosition originalPosition =
            new BoardPosition(BoardPath.COMMON_52, 5);

        token.enterCommonPath(originalPosition);

        assertThrows(IllegalArgumentException.class, () ->
            token.enterHomePath(
                new BoardPosition(
                    BoardPath.homeId(PlayerColor.BLUE), 2
                )
            )
        );

        assertTrue(token.isOnCommonPath());
        assertEquals(originalPosition, token.getPosition());

        assertThrows(NullPointerException.class, () ->
            token.enterCommonPath(null)
        );

        assertTrue(token.isOnCommonPath());
        assertEquals(originalPosition, token.getPosition());
    }

    // ==== Iteration 2 additions: 

    @Test
    void playerHasNoSkippedTurnsWhenCreated() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        assertFalse(player.consumeSkippedTurn());
        assertFalse(player.consumeSkippedTurn());
    }

    @Test
    void playerConsumesExactlyOneSkipPerCall() {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        player.addSkippedTurn();
        player.addSkippedTurn();
        player.addSkippedTurn();

        assertTrue(player.consumeSkippedTurn());
        assertTrue(player.consumeSkippedTurn());
        assertTrue(player.consumeSkippedTurn());
        assertFalse(player.consumeSkippedTurn());
    }

    @Test
    void skippedTurnsBelongToSpecificPlayer() {
        Player first = new Player("First", PlayerColor.RED, 0);
        Player second = new Player("Second", PlayerColor.BLUE, 4);

        first.addSkippedTurn();

        assertFalse(second.consumeSkippedTurn());
        assertTrue(first.consumeSkippedTurn());
        assertFalse(first.consumeSkippedTurn());
    }

    @Test
    void skippingTurnsDoesNotChangeTokensOrFinishedState() {
        Player player = new Player("Adi", PlayerColor.RED, 0);
        List<Token> original = List.copyOf(player.getTokens());

        player.addSkippedTurn();

        assertTrue(player.consumeSkippedTurn());
        assertEquals(original, player.getTokens());
        assertFalse(player.isFinished());
        assertFalse(player.hasTokenOutsideCastle());
    }

    @Test
    void skippedTurnCounterRejectsOverflowWithoutChangingValue() throws Exception {
        Player player = new Player("Adi", PlayerColor.RED, 0);

        java.lang.reflect.Field count =
                Player.class.getDeclaredField("skippedTurnCount");

        count.setAccessible(true);
        count.setInt(player, Integer.MAX_VALUE);

        assertThrows(IllegalStateException.class, player::addSkippedTurn);
        assertEquals(Integer.MAX_VALUE, count.getInt(player));
    }
}
