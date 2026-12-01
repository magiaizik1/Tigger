
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import Model.Move;
import Model.MoveKind;
import Model.MovePath;
import Model.MoveResult;
import Model.RollKind;
import Model.TokenState;


import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.BoardGenerator;
import Model.BlockService;
import Model.CaptureService;
import Model.MovementService;
import Model.RouteResolver;
import Model.BoardPath;
import Model.BoardPosition;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Game;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.Token;
import Model.TurnManager;
import Model.TurnOutcome;
import Model.TurnPhase;

class TurnManagerTest {


    private Game game(boolean legal) {
        return game(legal, Difficulty.EASY);
    }

    private Game game(boolean legal, Difficulty difficulty) {
        return new Game(
            List.of(
                new Player("Adi", PlayerColor.RED, 0),
                new Player("Roni", PlayerColor.BLUE, 4)
            ),
            new BoardGenerator(new Random(10))
                .createBoard(difficulty),
            difficulty,
            new MockMoveAvailability(legal)
        );
    }

    private DiceRollResult roll(int value) {
        return new DiceRollResult(Difficulty.EASY, value, null);
    }


    @Test
    void sixWithMultiplierOnePreservesExtraRollInMediumAndHard() {

        for (Difficulty difficulty :
                List.of(Difficulty.MEDIUM, Difficulty.HARD)) {

            Game game = game(false, difficulty);
            TurnManager manager = game.getTurnManager();
            Player firstPlayer = game.getCurrentPlayer();

            DiceRollResult result =
                new DiceRollResult(difficulty, 6, 1);

            assertEquals(
                0,
                result.getCommonPathSteps()
            );

            assertEquals(
                TurnOutcome.EXTRA_ROLL,
                manager.registerRoll(game, result)
            );

            assertSame(firstPlayer, manager.getCurrentPlayer());
            assertEquals(1, manager.getConsecutiveSixes());
            assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
            assertTrue(manager.canRoll());
            assertNull(game.getCurrentRoll());
        }
    }

    @Test
    void initialStateAndPlayerRotation() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();

        assertSame(game.getPlayers().get(0), manager.getCurrentPlayer());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
        assertTrue(manager.canRoll());
        assertEquals(0, manager.getConsecutiveSixes());
        assertFalse(manager.hasExtraRoll());

        manager.advanceToNextPlayer();

        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());

        manager.advanceToNextPlayer();

        assertSame(game.getPlayers().get(0), manager.getCurrentPlayer());
    }

    @Test
    void rejectsInvalidPlayerCountsAndNullArguments() {
        Player a = new Player("A", PlayerColor.RED, 0);
        Player b = new Player("B", PlayerColor.BLUE, 4);

        MockMoveAvailability availability =
            new MockMoveAvailability(false);

        assertThrows(NullPointerException.class, () ->
            new TurnManager(null, availability)
        );

        assertThrows(NullPointerException.class, () ->
            new TurnManager(List.of(a, b), null)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new TurnManager(List.of(a), availability)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new TurnManager(
                List.of(a, b, a, b, a),
                availability
            )
        );
    }

    @Test
    void nonSixWithoutMoveAdvancesPlayerAndClearsRoll() {
        Game game = game(false);

        assertEquals(
            TurnOutcome.NEXT_PLAYER,
            game.getTurnManager().registerRoll(game, roll(2))
        );

        assertSame(
            game.getPlayers().get(1),
            game.getCurrentPlayer()
        );

        assertNull(game.getCurrentRoll());
    }

    @Test
    void sixWithoutMoveAllowsExtraRoll() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();

        assertEquals(
            TurnOutcome.EXTRA_ROLL,
            manager.registerRoll(game, roll(6))
        );

        assertSame(
            game.getPlayers().get(0),
            game.getCurrentPlayer()
        );

        assertEquals(1, manager.getConsecutiveSixes());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
        assertFalse(manager.hasExtraRoll());
        assertNull(game.getCurrentRoll());
    }

    @Test
    void thirdConsecutiveSixCancelsAndAdvancesOnce() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();

        assertEquals(
            TurnOutcome.EXTRA_ROLL,
            manager.registerRoll(game, roll(6))
        );

        assertEquals(
            TurnOutcome.EXTRA_ROLL,
            manager.registerRoll(game, roll(6))
        );

        assertEquals(2, manager.getConsecutiveSixes());

        assertEquals(
            TurnOutcome.THIRD_SIX_CANCELLED,
            manager.registerRoll(game, roll(6))
        );

        assertSame(
            game.getPlayers().get(1),
            game.getCurrentPlayer()
        );

        assertEquals(0, manager.getConsecutiveSixes());
        assertNull(game.getCurrentRoll());
    }

    @Test
    void sixWithLegalMoveWaitsForSelectionAndCompletesMock() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Token token = game.getCurrentPlayer().getTokens().get(0);

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(6))
        );

        assertEquals(
            TurnPhase.WAITING_FOR_SELECTION,
            manager.getPhase()
        );

        assertFalse(manager.canRoll());
        assertTrue(manager.canSelectToken(game, token));

        assertFalse(
            manager.canSelectToken(
                game,
                game.getPlayers().get(1).getTokens().get(0)
            )
        );

        assertFalse(manager.canSelectToken(game, null));

        assertThrows(IllegalStateException.class, () ->
            manager.registerRoll(game, roll(2))
        );

        assertEquals(
            TurnOutcome.EXTRA_ROLL,
            manager.completeMockMove(game)
        );

        // A mock move must not change the token's position.
        assertTrue(token.isInCastle());
        assertNull(game.getCurrentRoll());
        assertTrue(manager.canRoll());

        assertSame(
            game.getPlayers().get(0),
            game.getCurrentPlayer()
        );
    }

    @Test
    void nonSixCanSelectOnlyTokenOutsideCastle() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Token outside =
            game.getCurrentPlayer().getTokens().get(0);

        outside.enterCommonPath(
            new BoardPosition(BoardPath.COMMON_52, 0)
        );

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(3))
        );

        assertTrue(manager.canSelectToken(game, outside));

        assertFalse(
            manager.canSelectToken(
                game,
                game.getCurrentPlayer().getTokens().get(1)
            )
        );

        assertEquals(
            TurnOutcome.MOCK_MOVE_COMPLETED,
            manager.completeMockMove(game)
        );

        assertTrue(outside.isOnCommonPath());

        assertSame(
            game.getPlayers().get(1),
            game.getCurrentPlayer()
        );

        assertEquals(0, manager.getConsecutiveSixes());
    }

    @Test
    void legalMoveMockWithoutSelectableTokenStillAdvances() {
        Game game = game(true);

        assertEquals(
            TurnOutcome.NEXT_PLAYER,
            game.getTurnManager().registerRoll(game, roll(2))
        );
    }

    @Test
    void rejectsCompletingMoveWithoutSelection() {
        Game game = game(true);

        assertThrows(IllegalStateException.class, () ->
            game.getTurnManager().completeMockMove(game)
        );

        assertFalse(
            game.getTurnManager().canSelectToken(
                game,
                game.getCurrentPlayer().getTokens().get(0)
            )
        );
    }
    

    @Test
    void completingSameMockMoveTwiceDoesNotAdvanceTurnTwice() {

        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Token token = game.getCurrentPlayer().getTokens().get(0);

        token.enterCommonPath(
            new BoardPosition(BoardPath.COMMON_52, 0)
        );

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(3))
        );

        assertEquals(
            TurnOutcome.MOCK_MOVE_COMPLETED,
            manager.completeMockMove(game)
        );

        Player playerAfterCompletion = manager.getCurrentPlayer();
        TurnPhase phaseAfterCompletion = manager.getPhase();
        int sixesAfterCompletion = manager.getConsecutiveSixes();

        assertSame(game.getPlayers().get(1), playerAfterCompletion);
        assertNull(game.getCurrentRoll());

        assertThrows(
            IllegalStateException.class,
            () -> manager.completeMockMove(game)
        );

        assertSame(playerAfterCompletion, manager.getCurrentPlayer());
        assertEquals(phaseAfterCompletion, manager.getPhase());
        assertEquals(sixesAfterCompletion, manager.getConsecutiveSixes());
        assertNull(game.getCurrentRoll());

        assertTrue(token.isOnCommonPath());
        assertEquals(
            new BoardPosition(BoardPath.COMMON_52, 0),
            token.getPosition()
        );
    }

    @Test
    void rejectsNullGameAndRoll() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        assertThrows(NullPointerException.class, () ->
            manager.registerRoll(null, roll(6))
        );

        assertThrows(NullPointerException.class, () ->
            manager.registerRoll(game, null)
        );

        assertThrows(NullPointerException.class, () ->
            manager.canSelectToken(null, null)
        );

        assertThrows(NullPointerException.class, () ->
            manager.completeMockMove(null)
        );
    }

    @Test
    void skipsFinishedPlayers() {
        Game game = game(false);

        for (Token token : game.getPlayers().get(1).getTokens()) {
            token.finish();
        }

        game.getTurnManager().advanceToNextPlayer();

        assertSame(
            game.getPlayers().get(0),
            game.getCurrentPlayer()
        );
    }

    @Test
    void noUnfinishedPlayersCausesException() {
        Game game = game(false);

        for (Player player : game.getPlayers()) {
            for (Token token : player.getTokens()) {
                token.finish();
            }
        }

        assertFalse(game.getTurnManager().canRoll());

        assertThrows(IllegalStateException.class, () ->
            game.getTurnManager().advanceToNextPlayer()
        );
    }


@Test
void resetRestoresTurnState() {
    Game game = game(true);
    TurnManager manager = game.getTurnManager();

    assertEquals(
        TurnOutcome.WAIT_FOR_SELECTION,
        manager.registerRoll(game, roll(6))
    );

    // Verify the state before reset.
    assertEquals(
        TurnPhase.WAITING_FOR_SELECTION,
        manager.getPhase()
    );
    assertEquals(1, manager.getConsecutiveSixes());
    assertTrue(manager.hasExtraRoll());
    assertFalse(manager.canRoll());

    // Reset the turn state.
    manager.resetTurnState();

    // Verify the state after reset.
    assertEquals(
        TurnPhase.WAITING_FOR_ROLL,
        manager.getPhase()
    );
    assertEquals(0, manager.getConsecutiveSixes());
    assertFalse(manager.hasExtraRoll());
    assertTrue(manager.canRoll());
}


    @Test
    void mockAvailabilityReturnsConfiguredValueAndValidatesArguments() {
        Game game = game(true);

        assertTrue(
            new MockMoveAvailability(true)
                .hasLegalMove(game, roll(6))
        );

        assertFalse(
            new MockMoveAvailability(false)
                .hasLegalMove(game, roll(6))
        );

        assertThrows(NullPointerException.class, () ->
            new MockMoveAvailability(true)
                .hasLegalMove(null, roll(6))
        );

        assertThrows(NullPointerException.class, () ->
            new MockMoveAvailability(true)
                .hasLegalMove(game, null)
        );
    }

    @Test
    void nonSixResetsConsecutiveSixes() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();

        assertEquals(
            TurnOutcome.EXTRA_ROLL,
            manager.registerRoll(game, roll(6))
        );

        assertEquals(1, manager.getConsecutiveSixes());

        assertEquals(
            TurnOutcome.NEXT_PLAYER,
            manager.registerRoll(game, roll(3))
        );

        assertEquals(0, manager.getConsecutiveSixes());
        assertFalse(manager.hasExtraRoll());
        assertNull(game.getCurrentRoll());

        assertSame(
            game.getPlayers().get(1),
            manager.getCurrentPlayer()
        );
    }

    @Test
    void mockMovePreservesSixesCountForExtraRoll() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(6))
        );

        assertEquals(1, manager.getConsecutiveSixes());
        assertTrue(manager.hasExtraRoll());

        assertEquals(
            TurnOutcome.EXTRA_ROLL,
            manager.completeMockMove(game)
        );

        assertEquals(1, manager.getConsecutiveSixes());
        assertFalse(manager.hasExtraRoll());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            manager.getPhase()
        );
        assertNull(game.getCurrentRoll());

        assertSame(
            game.getPlayers().get(0),
            manager.getCurrentPlayer()
        );
    }

    @Test
    void finishedTokenCannotBeSelected() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Token finishedToken =
            game.getCurrentPlayer().getTokens().get(0);

        finishedToken.finish();

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(6))
        );

        assertFalse(
            manager.canSelectToken(game, finishedToken)
        );

        assertTrue(
            manager.canSelectToken(
                game,
                game.getCurrentPlayer().getTokens().get(1)
            )
        );
    }

    @Test
    void tokenCannotBeSelectedWithoutActiveRoll() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Token token =
            game.getCurrentPlayer().getTokens().get(0);

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(6))
        );

        assertTrue(manager.canSelectToken(game, token));

        game.clearCurrentRoll();

        assertFalse(manager.canSelectToken(game, token));

        assertThrows(IllegalStateException.class, () ->
            manager.completeMockMove(game)
        );
    }

    @Test
    void thirdSixAfterTwoMockMovesCancelsTurn() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Player firstPlayer = game.getPlayers().get(0);

        for (int expectedCount = 1; expectedCount <= 2;
                expectedCount++) {

            assertEquals(
                TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, roll(6))
            );

            assertEquals(
                expectedCount,
                manager.getConsecutiveSixes()
            );

            assertEquals(
                TurnOutcome.EXTRA_ROLL,
                manager.completeMockMove(game)
            );

            assertSame(firstPlayer, manager.getCurrentPlayer());
            assertEquals(
                expectedCount,
                manager.getConsecutiveSixes()
            );
            assertTrue(manager.canRoll());
        }

        assertEquals(
            TurnOutcome.THIRD_SIX_CANCELLED,
            manager.registerRoll(game, roll(6))
        );

        assertSame(
            game.getPlayers().get(1),
            manager.getCurrentPlayer()
        );

        assertEquals(0, manager.getConsecutiveSixes());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            manager.getPhase()
        );
        assertNull(game.getCurrentRoll());
    }

    @Test
    void nonSixAfterTwoMockMovesResetsCounterAndAdvances() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        Token token = game.getCurrentPlayer().getTokens().get(0);

        token.enterCommonPath(
            new BoardPosition(BoardPath.COMMON_52, 0)
        );

        for (int i = 0; i < 2; i++) {
            assertEquals(
                TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, roll(6))
            );

            assertEquals(
                TurnOutcome.EXTRA_ROLL,
                manager.completeMockMove(game)
            );
        }

        assertEquals(2, manager.getConsecutiveSixes());

        assertEquals(
            TurnOutcome.WAIT_FOR_SELECTION,
            manager.registerRoll(game, roll(4))
        );

        assertEquals(0, manager.getConsecutiveSixes());
        assertFalse(manager.hasExtraRoll());
        assertTrue(manager.canSelectToken(game, token));

        assertEquals(
            TurnOutcome.MOCK_MOVE_COMPLETED,
            manager.completeMockMove(game)
        );

        assertSame(
            game.getPlayers().get(1),
            manager.getCurrentPlayer()
        );

        assertTrue(manager.canRoll());
        assertNull(game.getCurrentRoll());
    }

    @Test
    void skipsMultipleFinishedPlayersInFourPlayerGame() {
        List<Player> players = List.of(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4),
            new Player("Magi", PlayerColor.GREEN, 8),
            new Player("Ofri", PlayerColor.YELLOW, 12)
        );

        Game game = new Game(
            players,
            new BoardGenerator(new Random(10))
                .createBoard(Difficulty.EASY),
            Difficulty.EASY,
            new MockMoveAvailability(false)
        );

        TurnManager manager = game.getTurnManager();

        for (int index = 1; index <= 2; index++) {
            for (Token token : players.get(index).getTokens()) {
                token.finish();
            }
        }

        manager.advanceToNextPlayer();

        assertSame(players.get(3), manager.getCurrentPlayer());
        assertTrue(manager.canRoll());

        manager.advanceToNextPlayer();

        assertSame(players.get(0), manager.getCurrentPlayer());
    }

    @Test
    void sixWithMultiplierOneAllowsMockSelectionAndExtraRollInMediumAndHard() {
        for (Difficulty difficulty : List.of(Difficulty.MEDIUM, Difficulty.HARD)) {
            Game game = game(true, difficulty);
            TurnManager manager = game.getTurnManager();
            Player currentPlayer = game.getCurrentPlayer();
            Token token = currentPlayer.getTokens().get(0);
            DiceRollResult result = new DiceRollResult(difficulty, 6, 1);

            assertEquals(0, result.getCommonPathSteps());
            assertTrue(result.canExitCastle());
            assertEquals(TurnOutcome.WAIT_FOR_SELECTION, manager.registerRoll(game, result));
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, manager.getPhase());
            assertFalse(manager.canRoll());
            assertTrue(manager.canSelectToken(game, token));
            assertEquals(1, manager.getConsecutiveSixes());

            assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeMockMove(game));
            assertSame(currentPlayer, manager.getCurrentPlayer());
            assertTrue(token.isInCastle(), "Mock selection must not move the token");
            assertNull(token.getPosition());
            assertNull(game.getCurrentRoll());
            assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
            assertTrue(manager.canRoll());
            assertEquals(1, manager.getConsecutiveSixes());
        }
    }

    @Test
    void thirdSixWithMultiplierOneCancelsAfterTwoMockMovesInMediumAndHard() {
        for (Difficulty difficulty : List.of(Difficulty.MEDIUM, Difficulty.HARD)) {
            Game game = game(true, difficulty);
            TurnManager manager = game.getTurnManager();
            Player first = game.getPlayers().get(0);
            Player second = game.getPlayers().get(1);
            DiceRollResult sixWithMultiplierOne = new DiceRollResult(difficulty, 6, 1);

            for (int sixCount = 1; sixCount <= 2; sixCount++) {
                assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                    manager.registerRoll(game, sixWithMultiplierOne));
                assertEquals(sixCount, manager.getConsecutiveSixes());
                assertTrue(manager.canSelectToken(game, first.getTokens().get(0)));
                assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeMockMove(game));
                assertSame(first, manager.getCurrentPlayer());
            }

            assertEquals(TurnOutcome.THIRD_SIX_CANCELLED,
                manager.registerRoll(game, sixWithMultiplierOne));
            assertSame(second, manager.getCurrentPlayer());
            assertEquals(0, manager.getConsecutiveSixes());
            assertNull(game.getCurrentRoll());
            assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
            assertTrue(manager.canRoll());
        }
    }

    @Test
    void rotatesThroughThreeAndFourPlayersInOrder() {
        List<Player> allPlayers = List.of(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4),
            new Player("Magi", PlayerColor.GREEN, 8),
            new Player("Ofri", PlayerColor.YELLOW, 12)
        );

        for (int count : List.of(3, 4)) {
            List<Player> players = allPlayers.subList(0, count);
            Game game = new Game(
                players,
                new BoardGenerator(new Random(107)).createBoard(Difficulty.EASY),
                Difficulty.EASY,
                new MockMoveAvailability(false)
            );
            TurnManager manager = game.getTurnManager();

            assertSame(players.get(0), manager.getCurrentPlayer());
            // No legal move: each non-six must pass to the next player.
            for (int turn = 1; turn <= count * 2; turn++) {
                assertEquals(TurnOutcome.NEXT_PLAYER,
                    manager.registerRoll(game, roll(2)));
                assertSame(players.get(turn % count), manager.getCurrentPlayer());
                assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
                assertEquals(0, manager.getConsecutiveSixes());
                assertNull(game.getCurrentRoll());
            }
            assertSame(players.get(0), manager.getCurrentPlayer());
        }
    }

    // ==== Iteration 2 additions: Adi testing Ofri ====

    private DiceRollResult special(int value) {
        return new DiceRollResult(Difficulty.EASY, value, 2, RollKind.SPECIAL);
    }

    // Simulates a completed, already-validated move to isolate TurnManager.
    private void registerCompletedMove(Game game) {
        TurnManager manager = game.getTurnManager();
        Token token = game.getCurrentPlayer().getTokens().get(0);
        BoardPosition destination = new BoardPosition("COMMON_52", 40);

        token.enterCommonPath(destination);

        Move move = new Move(token,
                new MovePath(List.of(destination), destination,
                        TokenState.COMMON_PATH), MoveKind.NORMAL);

        manager.registerCompletedMovement(game,
                new MoveResult(move, List.of(), TokenState.COMMON_PATH, destination));
    }

    @Test
    void incompatibleDifficultyRollIsRejectedWithoutChangingTurnState() {
        Game game = realMediumGame();
        Player activePlayer = game.getCurrentPlayer();

        assertThrows(IllegalArgumentException.class,
                () -> game.getTurnManager().registerRoll(game, roll(6)));

        assertUntouchedTurn(game, activePlayer);
    }

    @Test
    void foreignGameRollIsRejectedWithoutMutatingEitherGame() {
        Game first = realMediumGame();
        Game second = realMediumGame();
        Player firstPlayer = first.getCurrentPlayer();
        Player secondPlayer = second.getCurrentPlayer();
        DiceRollResult result = new DiceRollResult(Difficulty.MEDIUM, 6, 1);

        assertThrows(IllegalArgumentException.class,
                () -> first.getTurnManager().registerRoll(second, result));

        assertUntouchedTurn(first, firstPlayer);
        assertUntouchedTurn(second, secondPlayer);
    }

    private static Game realMediumGame() {
        Difficulty level = Difficulty.MEDIUM;
        return new Game(
                List.of(new Player("Red", PlayerColor.RED, 0),
                        new Player("Blue", PlayerColor.BLUE, 4)),
                new BoardGenerator(new Random(10)).createBoard(level),
                level,
                new MovementService(new RouteResolver(), new BlockService(), new CaptureService()));
    }

    private static void assertUntouchedTurn(Game game, Player expectedPlayer) {
        TurnManager turn = game.getTurnManager();
        assertAll(
                () -> assertSame(expectedPlayer, game.getCurrentPlayer()),
                () -> assertEquals(TurnPhase.WAITING_FOR_ROLL, turn.getPhase()),
                () -> assertTrue(turn.canRoll()),
                () -> assertNull(game.getCurrentRoll()),
                () -> assertEquals(0, turn.getConsecutiveSixes()),
                () -> assertFalse(turn.hasExtraRoll()),
                () -> assertFalse(turn.isSpecialTurnActive()),
                () -> assertFalse(turn.isSpecialTurnPending()));
    }

    @Test
    void specialRollTypeIsRejectedBeforeSpecialTurnStarts() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();

        assertThrows(IllegalStateException.class, () ->
                manager.registerRoll(game, special(6)));
        assertEquals(0, manager.getConsecutiveSixes());
        assertNull(game.getCurrentRoll());
        assertTrue(manager.canRoll());
        assertFalse(manager.isSpecialTurnActive());
    }

    @Test
    void specialEventActionsRejectWrongPhases() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        assertThrows(IllegalStateException.class, manager::beginSpecialEvent);
        assertThrows(IllegalStateException.class, manager::scheduleSpecialTurn);
        assertThrows(IllegalStateException.class, manager::beginSpecialTurn);
        assertThrows(IllegalStateException.class, () -> manager.completeSpecialEvents(game));
        assertThrows(IllegalStateException.class, () -> manager.completeSpecialTurn(game));
        assertTrue(manager.canRoll());
        assertFalse(manager.isSpecialTurnPending());
    }

    @Test
    void specialTurnWithLegalMoveWaitsForMovementResolution() {
        Game legalGame = game(true);
        TurnManager m = legalGame.getTurnManager();

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, m.registerRoll(legalGame, roll(6)));

        registerCompletedMove(legalGame);
        m.beginSpecialEvent();
        m.scheduleSpecialTurn();

        assertEquals(TurnOutcome.EXTRA_ROLL, m.completeSpecialEvents(legalGame));
        assertTrue(m.isSpecialTurnActive());
        assertThrows(IllegalStateException.class, () -> m.registerRoll(legalGame, roll(2)));
        assertEquals(TurnPhase.WAITING_FOR_ROLL, m.getPhase());

        // The existing token is on the board, so a legal selection is available.
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                m.registerRoll(legalGame, special(2)));
        assertEquals(1, m.getConsecutiveSixes());
        assertThrows(IllegalStateException.class, () -> m.completeMockMove(legalGame));
        assertThrows(IllegalStateException.class, () -> m.completeSpecialTurn(legalGame));

        registerCompletedMove(legalGame);
        m.beginSpecialEvent();

        assertThrows(IllegalStateException.class, () -> m.completeSpecialEvents(legalGame));

        m.completeSpecialTurn(legalGame);
        assertFalse(m.isSpecialTurnActive());

        // The normal six earned before the special roll still permits another roll.
        assertEquals(TurnOutcome.EXTRA_ROLL, m.completeSpecialEvents(legalGame));
        assertSame(legalGame.getPlayers().get(0), m.getCurrentPlayer());
        assertTrue(m.canRoll());
    }

    @Test
    void specialRollWithoutLegalMoveKeepsResultUntilEventIsClosed() {
        Player first = new Player("First", PlayerColor.RED, 0);
        Player second = new Player("Second", PlayerColor.BLUE, 4);

        Game game = new Game(List.of(first, second),
                TestBoards.create(Difficulty.EASY), Difficulty.EASY,
                (current, diceRoll) -> !diceRoll.isSpecialRoll());

        TurnManager manager = game.getTurnManager();

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, roll(6)));

        registerCompletedMove(game);
        manager.scheduleSpecialTurn();

        assertEquals(TurnOutcome.EXTRA_ROLL,
                manager.completeSpecialEvents(game));
        assertEquals(TurnOutcome.WAIT_FOR_EVENT,
                manager.registerRoll(game, special(4)));
        assertEquals(TurnPhase.WAITING_FOR_EVENT, manager.getPhase());
        assertTrue(manager.isSpecialTurnActive());
        assertNotNull(game.getCurrentRoll());
        assertTrue(game.getCurrentRoll().isSpecialRoll());
        assertFalse(manager.canRoll());

        assertThrows(IllegalStateException.class, () ->
                manager.completeSpecialEvents(game));

        manager.completeSpecialTurn(game);

        assertNull(game.getCurrentRoll());
        assertEquals(TurnOutcome.EXTRA_ROLL,
                manager.completeSpecialEvents(game));
        assertEquals(1, manager.getConsecutiveSixes());
        assertSame(first, manager.getCurrentPlayer());
        assertTrue(manager.canRoll());
    }

    @Test
    void queuedSpecialTurnsAreConsumedOneAtATimeBeforeNormalExtraRoll() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();
        Player first = game.getCurrentPlayer();

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, manager.registerRoll(game, roll(6)));

        registerCompletedMove(game);
        manager.scheduleSpecialTurn();
        manager.scheduleSpecialTurn();

        assertTrue(manager.isSpecialTurnPending());
        assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeSpecialEvents(game));
        assertTrue(manager.isSpecialTurnActive());
        assertTrue(manager.isSpecialTurnPending());

        for (int i = 0; i < 2; i++) {
            assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                    manager.registerRoll(game, special(2)));
            assertEquals(1, manager.getConsecutiveSixes());

            registerCompletedMove(game);
            manager.completeSpecialTurn(game);

            assertEquals(TurnOutcome.EXTRA_ROLL,
                    manager.completeSpecialEvents(game));
            assertSame(first, manager.getCurrentPlayer());
            assertEquals(i == 0, manager.isSpecialTurnActive());
        }

        assertFalse(manager.isSpecialTurnPending());
        assertTrue(manager.canRoll());
        assertEquals(1, manager.getConsecutiveSixes());
    }

    @Test
    void aSpecialSixDoesNotIncrementNormalSixCount() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, roll(6)));

        registerCompletedMove(game);
        manager.scheduleSpecialTurn();

        assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeSpecialEvents(game));
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, special(6)));
        assertEquals(1, manager.getConsecutiveSixes());
        assertTrue(manager.isSpecialTurnActive());
        assertFalse(manager.canRoll());
    }

    @Test
    void skipTargetMustBelongToTurnManagerAndBeNonNull() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();
        Player outsider = new Player("Outsider", PlayerColor.GREEN, 8);

        assertThrows(NullPointerException.class, () -> manager.scheduleSkipNextTurn(null));
        assertThrows(IllegalArgumentException.class, () ->
                manager.scheduleSkipNextTurn(outsider));
        assertSame(game.getPlayers().get(0), manager.getCurrentPlayer());
    }

    @Test
    void skippingNextPlayerConsumesOnlyOnePendingSkipEachPass() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();
        Player second = game.getPlayers().get(1);

        manager.scheduleSkipNextTurn(second);
        manager.scheduleSkipNextTurn(second);
        manager.advanceToNextPlayer();

        assertSame(game.getPlayers().get(0), manager.getCurrentPlayer());
        assertTrue(second.consumeSkippedTurn());
        assertFalse(second.consumeSkippedTurn());
    }

    @Test
    void allPlayersOwingSkipsEventuallyGetsAnEligibleTurn() {
        Game game = game(false);
        TurnManager manager = game.getTurnManager();
        Player first = game.getPlayers().get(0);
        Player second = game.getPlayers().get(1);

        manager.scheduleSkipNextTurn(first);
        manager.scheduleSkipNextTurn(second);
        manager.advanceToNextPlayer();

        assertSame(second, manager.getCurrentPlayer());
        assertFalse(first.consumeSkippedTurn());
        assertFalse(second.consumeSkippedTurn());
        assertTrue(manager.canRoll());
    }

    @Test
    void schedulingSkipForCurrentPlayerCancelsPendingNormalExtraRoll() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();
        Player first = game.getCurrentPlayer();

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, roll(6)));
        assertTrue(manager.hasExtraRoll());

        manager.scheduleSkipNextTurn(first);
        assertFalse(manager.hasExtraRoll());

        registerCompletedMove(game);

        assertEquals(TurnOutcome.NEXT_PLAYER,
                manager.completeSpecialEvents(game));
        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());

        manager.advanceToNextPlayer();

        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());
        assertFalse(first.consumeSkippedTurn());
    }

    @Test
    void resettingTurnStateClearsSpecialQueueButPreservesPlayerSkips() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, roll(6)));

        registerCompletedMove(game);
        manager.scheduleSpecialTurn();
        manager.scheduleSkipNextTurn(game.getPlayers().get(1));

        assertTrue(manager.isSpecialTurnPending());

        manager.resetTurnState();

        assertFalse(manager.isSpecialTurnPending());
        assertFalse(manager.isSpecialTurnActive());
        assertEquals(0, manager.getConsecutiveSixes());
        assertTrue(manager.canRoll());
        assertTrue(game.getPlayers().get(1).consumeSkippedTurn());
    }

    @Test
    void completedMovementRejectsForeignTokenAndWrongPhaseWithoutMutation() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();
        Token own = game.getPlayers().get(0).getTokens().get(0);
        Token other = game.getPlayers().get(1).getTokens().get(0);

        BoardPosition pos = new BoardPosition("COMMON_52", 40);
        MovePath path = new MovePath(List.of(pos), pos, TokenState.COMMON_PATH);
        MoveResult wrong = new MoveResult(new Move(other, path, MoveKind.NORMAL),
                List.of(), TokenState.COMMON_PATH, pos);

        assertThrows(IllegalStateException.class, () ->
                manager.registerCompletedMovement(game, wrong));

        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, manager.registerRoll(game, roll(6)));

        assertThrows(IllegalArgumentException.class, () ->
                manager.registerCompletedMovement(game, wrong));

        assertEquals(TurnPhase.WAITING_FOR_SELECTION, manager.getPhase());
        assertNotNull(game.getCurrentRoll());
        assertTrue(manager.canSelectToken(game, own));
    }

    @Test
    void nullEventInputsAreRejectedBeforeMutatingState() {
        Game game = game(true);
        TurnManager manager = game.getTurnManager();

        assertThrows(NullPointerException.class, () ->
                manager.registerCompletedMovement(null, null));
        assertThrows(NullPointerException.class, () ->
                manager.registerCompletedMovement(game, null));
        assertThrows(NullPointerException.class, () -> manager.completeSpecialEvents(null));
        assertThrows(NullPointerException.class, () -> manager.completeSpecialTurn(null));
        assertTrue(manager.canRoll());
    }
}
