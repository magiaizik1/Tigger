
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import Model.MockMoveAvailability;
import Model.MoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.TurnManager;
import Model.TurnPhase;

class TurnManagerTest {

    // TODO Iteration 1:
    // Add tests for registerRoll(), canSelectToken(),
    // completeMockMove(), and consecutive sixes.
    // These tests depend on Game.java implementation,
    // including getCurrentRoll(), setCurrentRoll(),
    // and clearCurrentRoll().
    // Do not modify production code as part of this task.

    private TurnManager createManager(Player... players) {
        return new TurnManager(
            List.of(players),
            new MockMoveAvailability(false)
        );
    }

    @Test
    void startsWithFirstPlayer() {
        Player adi = new Player("Adi", PlayerColor.RED, 0);
        Player roni = new Player("Roni", PlayerColor.BLUE, 4);

        TurnManager manager = createManager(adi, roni);

        assertSame(adi, manager.getCurrentPlayer());
    }

    @Test
    void startsWaitingForRoll() {
        TurnManager manager = createManager(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4)
        );

        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            manager.getPhase()
        );

        assertTrue(manager.canRoll());
    }

    @Test
    void startsWithZeroConsecutiveSixes() {
        TurnManager manager = createManager(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4)
        );

        assertEquals(0, manager.getConsecutiveSixes());
        assertFalse(manager.hasExtraRoll());
    }

    @Test
    void advancesToNextPlayer() {
        Player adi = new Player("Adi", PlayerColor.RED, 0);
        Player roni = new Player("Roni", PlayerColor.BLUE, 4);

        TurnManager manager = createManager(adi, roni);

        manager.advanceToNextPlayer();

        assertSame(roni, manager.getCurrentPlayer());
    }

    @Test
    void wrapsAroundToFirstPlayer() {
        Player adi = new Player("Adi", PlayerColor.RED, 0);
        Player roni = new Player("Roni", PlayerColor.BLUE, 4);

        TurnManager manager = createManager(adi, roni);

        manager.advanceToNextPlayer();
        manager.advanceToNextPlayer();

        assertSame(adi, manager.getCurrentPlayer());
    }

    @Test
    void resetRestoresInitialTurnState() {
        TurnManager manager = createManager(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4)
        );

        manager.resetTurnState();

        assertEquals(0, manager.getConsecutiveSixes());
        assertFalse(manager.hasExtraRoll());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            manager.getPhase()
        );
    }

    @Test
    void rejectsSinglePlayer() {
        assertThrows(IllegalArgumentException.class, () ->
            createManager(
                new Player("Adi", PlayerColor.RED, 0)
            )
        );
    }

    @Test
    void rejectsFivePlayers() {
        assertThrows(IllegalArgumentException.class, () ->
            createManager(
                new Player("A", PlayerColor.RED, 0),
                new Player("B", PlayerColor.BLUE, 4),
                new Player("C", PlayerColor.GREEN, 8),
                new Player("D", PlayerColor.YELLOW, 12),
                new Player("E", PlayerColor.RED, 16)
            )
        );
    }

    @Test
    void rejectsNullPlayerList() {
        MoveAvailability availability =
            new MockMoveAvailability(false);

        assertThrows(NullPointerException.class, () ->
            new TurnManager(null, availability)
        );
    }

    @Test
    void rejectsNullMoveAvailability() {
        List<Player> players = List.of(
            new Player("Adi", PlayerColor.RED, 0),
            new Player("Roni", PlayerColor.BLUE, 4)
        );

        assertThrows(NullPointerException.class, () ->
            new TurnManager(players, null)
        );
    }

    @Test
    void mockAvailabilityRejectsNullGame() {
        MockMoveAvailability mock =
            new MockMoveAvailability(true);

        assertThrows(NullPointerException.class, () ->
            mock.hasLegalMove(null, null)
        );
    }

    @Test
    void mockAvailabilityRejectsNullRoll() {
        MockMoveAvailability mock =
            new MockMoveAvailability(true);

        assertThrows(NullPointerException.class, () ->
            mock.hasLegalMove(new Model.Game(), null)
        );
    }
}
