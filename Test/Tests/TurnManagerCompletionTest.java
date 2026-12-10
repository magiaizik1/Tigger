package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import Model.*;

/**
 * Verifies Iteration 3 terminal turn handling and the affected dice rules.
 * The move-availability stub isolates TurnManager from route computation.
 */
class TurnManagerCompletionTest {

    private Game game(int playerCount, boolean legal) {
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < playerCount; i++) {
            players.add(new Player("Player " + i, PlayerColor.values()[i], i * 4));
        }
        return new Game(players,
                new BoardGenerator(new Random(10)).createBoard(Difficulty.EASY),
                Difficulty.EASY, new MockMoveAvailability(legal));
    }

    private DiceRollResult normal(int value) {
        return new DiceRollResult(Difficulty.EASY, value, null);
    }

    private DiceRollResult special(int value) {
        return new DiceRollResult(Difficulty.EASY, value, 2, RollKind.SPECIAL);
    }

    /** Simulates a successful move already applied by MovementService. */
    private void completeMove(Game game, Token token, boolean finish) {
        TurnManager manager = game.getTurnManager();
        MoveKind kind = manager.isSpecialTurnActive()
                ? MoveKind.SPECIAL_TURN : MoveKind.NORMAL;
        BoardPosition destination = finish ? null : game.getBoard()
                .getStartPosition(token.getOwner().getColor());
        TokenState state = finish ? TokenState.FINISHED : TokenState.COMMON_PATH;
        List<BoardPosition> path = finish ? List.of() : List.of(destination);
        if (finish) {
            token.finish();
        } else {
            token.enterCommonPath(destination);
        }
        Move move = new Move(token, new MovePath(path, destination, state), kind);
        manager.registerCompletedMovement(game,
                new MoveResult(move, List.of(), state, destination));
    }

    /** Leaves the fourth token available for the selected finishing move. */
    private Token prepareFinalToken(Player player) {
        for (int i = 0; i < 3; i++) {
            player.getTokens().get(i).finish();
        }
        Token last = player.getTokens().get(3);
        last.enterHomePath(new BoardPosition("HOME_" + player.getColor().name(), 0));
        return last;
    }

    private void finishCurrentPlayer(Game game, int roll) {
        Token last = prepareFinalToken(game.getCurrentPlayer());
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                game.getTurnManager().registerRoll(game, normal(roll)));
        completeMove(game, last, true);
    }

    @Test
    void finishedPlayerNeverRollsAgain() {
        Game game = game(3, true);
        TurnManager manager = game.getTurnManager();
        Player first = game.getCurrentPlayer();
        finishCurrentPlayer(game, 1);
        assertEquals(List.of(first), game.getFinishedPlayers());
        assertEquals(TurnOutcome.NEXT_PLAYER, manager.completeSpecialEvents(game));
        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());
        manager.advanceToNextPlayer();
        assertSame(game.getPlayers().get(2), manager.getCurrentPlayer());
        manager.advanceToNextPlayer();
        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());
        assertFalse(game.isFinished());
    }

    @Test
    void lastUnfinishedStopsEntireGame() {
        Game game = game(2, true);
        TurnManager manager = game.getTurnManager();
        Player winner = game.getCurrentPlayer();
        finishCurrentPlayer(game, 1);
        assertTrue(game.isReadyToFinish());
        assertEquals(TurnOutcome.GAME_FINISHED, manager.completeSpecialEvents(game));
        assertTrue(game.isFinished());
        assertTrue(manager.isGameFinished());
        assertEquals(TurnPhase.GAME_FINISHED, manager.getPhase());
        assertEquals(List.of(winner, game.getPlayers().get(1)), game.getFinalRanking());
        assertFalse(manager.canRoll());
        assertNull(game.getCurrentRoll());
    }

    @Test
    void noExtraRollAfterFinish() {
        Game game = game(3, true);
        TurnManager manager = game.getTurnManager();
        finishCurrentPlayer(game, 6);
        manager.scheduleSpecialTurn();
        assertTrue(manager.hasExtraRoll());
        assertTrue(manager.isSpecialTurnPending());
        assertEquals(TurnOutcome.NEXT_PLAYER, manager.completeSpecialEvents(game));
        assertFalse(manager.hasExtraRoll());
        assertFalse(manager.isSpecialTurnPending());
        assertFalse(manager.isSpecialTurnActive());
        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());
    }

    @Test
    void finishedPlayerSkipNotConsumedNeedlessly() {
        Game game = game(3, true);
        TurnManager manager = game.getTurnManager();
        Player first = game.getCurrentPlayer();
        manager.scheduleSkipNextTurn(first);
        finishCurrentPlayer(game, 1);
        manager.completeSpecialEvents(game);
        manager.advanceToNextPlayer();
        manager.advanceToNextPlayer();
        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());
        assertTrue(first.consumeSkippedTurn());
        assertFalse(first.consumeSkippedTurn());
    }

    @Test
    void allActionsAfterGameFinishedRejected() {
        Game game = game(2, true);
        TurnManager manager = game.getTurnManager();
        finishCurrentPlayer(game, 6);
        manager.scheduleSpecialTurn();
        assertEquals(TurnOutcome.GAME_FINISHED, manager.completeSpecialEvents(game));
        Player last = game.getPlayers().get(1);
        Token token = last.getTokens().get(0);
        Move move = new Move(token, new MovePath(List.of(), null, TokenState.FINISHED),
                MoveKind.NORMAL);
        MoveResult result = new MoveResult(move, List.of(), TokenState.FINISHED, null);
        var endTime = game.getEndTime();
        assertFalse(manager.canRoll());
        assertFalse(manager.canSelectToken(game, token));
        assertThrows(IllegalStateException.class, () -> manager.registerRoll(game, normal(6)));
        assertThrows(IllegalStateException.class, () -> manager.completeMockMove(game));
        assertThrows(IllegalStateException.class, () -> manager.registerCompletedMovement(game, result));
        assertThrows(IllegalStateException.class, manager::beginSpecialEvent);
        assertThrows(IllegalStateException.class, manager::scheduleSpecialTurn);
        assertThrows(IllegalStateException.class, manager::beginSpecialTurn);
        assertThrows(IllegalStateException.class, () -> manager.completeSpecialTurn(game));
        assertThrows(IllegalStateException.class, () -> manager.completeSpecialEvents(game));
        assertThrows(IllegalStateException.class, () -> manager.scheduleSkipNextTurn(last));
        assertThrows(IllegalStateException.class, manager::advanceToNextPlayer);
        assertThrows(IllegalStateException.class, manager::resetTurnState);
        manager.markGameFinished(game);
        assertEquals(endTime, game.getEndTime());
        assertFalse(last.consumeSkippedTurn());
        assertFalse(manager.hasExtraRoll());
        assertFalse(manager.isSpecialTurnPending());
        assertFalse(manager.isSpecialTurnActive());
        assertEquals(0, manager.getConsecutiveSixes());
        assertEquals(TurnPhase.GAME_FINISHED, manager.getPhase());
        assertNull(game.getCurrentRoll());
    }

    @Test
    void thirdSixDoesNotMove() {
        Game game = game(2, true);
        TurnManager manager = game.getTurnManager();
        Token token = game.getCurrentPlayer().getTokens().get(0);
        for (int i = 0; i < 2; i++) {
            assertEquals(TurnOutcome.WAIT_FOR_SELECTION, manager.registerRoll(game, normal(6)));
            completeMove(game, token, false);
            assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeSpecialEvents(game));
        }
        BoardPosition before = token.getPosition();
        assertEquals(TurnOutcome.THIRD_SIX_CANCELLED, manager.registerRoll(game, normal(6)));
        assertEquals(before, token.getPosition());
        assertSame(game.getPlayers().get(1), manager.getCurrentPlayer());
        assertNull(game.getCurrentRoll());
        assertEquals(0, manager.getConsecutiveSixes());
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 3})
    void specialRollPreservesStreak(int regularDieValue) {
        Game game = game(2, true);
        TurnManager manager = game.getTurnManager();
        Token token = game.getCurrentPlayer().getTokens().get(0);
        manager.registerRoll(game, normal(6));
        completeMove(game, token, false);
        manager.scheduleSpecialTurn();
        assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeSpecialEvents(game));
        assertTrue(manager.isSpecialTurnActive());
        assertEquals(1, manager.getConsecutiveSixes());
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                manager.registerRoll(game, special(regularDieValue)));
        assertEquals(1, manager.getConsecutiveSixes());
        completeMove(game, token, false);
        manager.completeSpecialTurn(game);
        assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeSpecialEvents(game));
        assertEquals(1, manager.getConsecutiveSixes());
        assertFalse(manager.isSpecialTurnActive());
    }

    @Test
    void prematureOrForeignCompletionDoesNotChangeTurn() {
        Game game = game(2, true);
        TurnManager manager = game.getTurnManager();
        assertThrows(IllegalStateException.class, () -> manager.markGameFinished(game));
        Game other = game(2, true);
        assertThrows(IllegalArgumentException.class, () -> manager.markGameFinished(other));
        assertFalse(game.isFinished());
        assertFalse(other.isFinished());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, manager.getPhase());
        assertTrue(manager.canRoll());
    }

    @Test
    void specialMoveCompletionCancelsRemainingRolls() {
        Game game = game(2, true);
        TurnManager manager = game.getTurnManager();
        Token token = prepareFinalToken(game.getCurrentPlayer());
        manager.registerRoll(game, normal(6));
        completeMove(game, token, false);
        manager.scheduleSpecialTurn();
        manager.scheduleSpecialTurn();
        assertEquals(TurnOutcome.EXTRA_ROLL, manager.completeSpecialEvents(game));
        manager.registerRoll(game, special(6));
        completeMove(game, token, true);
        manager.completeSpecialTurn(game);
        assertEquals(TurnOutcome.GAME_FINISHED, manager.completeSpecialEvents(game));
        assertFalse(manager.hasExtraRoll());
        assertFalse(manager.isSpecialTurnPending());
        assertFalse(manager.isSpecialTurnActive());
        assertFalse(manager.canRoll());
    }
}
