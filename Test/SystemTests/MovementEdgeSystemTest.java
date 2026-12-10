package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Maggie: FR-25, zero common movement must not hide a legal home move. */
@Tag("system")
@Tag("iteration2")
class MovementEdgeSystemTest {

    /** Reject the common token, preserve the roll, then accept three home steps. */
    @ParameterizedTest
    @EnumSource(value = Difficulty.class, names = {"MEDIUM", "HARD"})
    void zeroMultiplierStillAllowsHomeMovement(Difficulty level) {
        try (Fixture f = new Fixture(level)) {
            f.start();

            Token home = f.redToken();
            Token common = f.red().getTokens().get(1);
            f.home(home, 1);
            f.common(common, 41);
            f.roll(3, 1);

            DiceRollResult original = f.game().getCurrentRoll();
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());

            f.select(common);
            f.assertPosition(common, 41);
            assertSame(original, f.game().getCurrentRoll());
            f.assertRedTurn();
            assertTrue(
                    f.messages().contains("This dice result does not allow this token to move."),
                    f.messages());

            f.select(home);
            assertEquals(
                    new BoardPosition(BoardPath.homeId(PlayerColor.RED), 4),
                    home.getPosition());
            f.assertPosition(common, 41);
            assertFalse(home.isFinished());
            f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            f.assertHealthy();
        }
    }
}