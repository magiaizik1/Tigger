package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Ofri: FR-15, zero movement cannot consume an ordinary six's bonus roll. */
@Tag("system")
@Tag("iteration2")
class TurnFlowEdgeSystemTest {
    /** No castle token can exit; all four common tokens have zero movement. */
    @ParameterizedTest
    @EnumSource(value = Difficulty.class, names = {"MEDIUM", "HARD"})
    void sixWithZeroStepsAndNoCastleTokensStillGrantsAnotherRoll(Difficulty level) {
        try (Fixture f = new Fixture(level)) {
            f.start();
            for (Token token : f.red().getTokens()) f.common(token, 41);
            f.roll(6, 1);
            for (Token token : f.red().getTokens()) f.assertPosition(token, 41);
            f.assertRedTurn();
            assertEquals(1, f.game().getTurnManager().getConsecutiveSixes());
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            assertTrue(f.game().getTurnManager().canRoll());
            assertNull(f.game().getCurrentRoll()); f.assertHealthy();
        }
    }
}
