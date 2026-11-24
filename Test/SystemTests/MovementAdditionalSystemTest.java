package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.util.List;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Maggie - supplementary end-to-end gameplay scenarios for FR-19, FR-24 and FR-26.
 * The five original test/support files are deliberately unchanged.
 */
@Tag("system")
@Tag("iteration2")
class MovementAdditionalSystemTest {

    /**
     * FR-24: an excessive home roll must not consume the move while another token
     * can legally use the same result. All actions pass through BoardView clicks.
     */
    @Test
    void overshootingTheFinishStillAllowsChoosingASecondLegalToken() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start();
            Token nearFinish = f.redToken();
            Token alternative = f.red().getTokens().get(1);
            f.home(nearFinish, 2); // 3 steps remain to the finished state.
            f.common(alternative, 41);

            f.roll(4, null);
            f.select(nearFinish); // invalid: four steps cannot complete a three-step route.
            assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), 2), nearFinish.getPosition());
            f.assertPosition(alternative, 41);
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());
            f.assertRedTurn();

            f.select(alternative);
            f.assertPosition(alternative, 45);
            assertFalse(nearFinish.isFinished());
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    /**
     * FR-26: all FOUR player colours enter their OWN home path upon crossing
     * their fixed arrow on the EASY board. This complements the old RED-only case.
     */
    @ParameterizedTest
    @CsvSource({
        "RED,37,0",
        "BLUE,24,1",
        "GREEN,50,2",
        "YELLOW,11,3"
    })
    void crossingEachPlayersOwnArrowEntersThatPlayersHome(
            PlayerColor color, int justBeforeArrow, int playerIndex) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(4);
            List<Player> players = f.game().getPlayers();
            assertEquals(color, players.get(playerIndex).getColor());
            Token mover = players.get(playerIndex).getTokens().get(0);
            f.common(mover, justBeforeArrow);

            // Prior players cannot exit the castle without a six.
            for (int previous = 0; previous < playerIndex; previous++) {
                f.roll(1, null);
            }
            assertSame(players.get(playerIndex), f.game().getCurrentPlayer());

            f.roll(2, null);
            f.select(mover);
            assertEquals(new BoardPosition(BoardPath.homeId(color), 0), mover.getPosition(),
                "Crossing an arrow of the same colour must turn into its own home path");
            assertSame(players.get((playerIndex + 1) % 4), f.game().getCurrentPlayer());
            f.assertHealthy();
        }
    }

    /**
     * FR-19 and FR-13: capturing does not eliminate a token permanently.
     * That token must wait in the castle until its owner gets an ordinary six.
     */
    @Test
    void capturedTokenCannotReenterWithoutSixButCanReenterWithSix() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start();
            f.common(f.redToken(), 41);
            f.common(f.blueToken(), 45);
            f.roll(4, null);
            f.select(f.redToken());
            assertTrue(f.blueToken().isInCastle());
            assertNull(f.blueToken().getPosition());
            f.assertBlueTurn();

            f.roll(5, null); // BLUE cannot reenter yet.
            assertTrue(f.blueToken().isInCastle());
            f.assertRedTurn();
            f.roll(1, null);
            f.select(f.redToken());
            f.assertPosition(f.redToken(), 46);
            f.assertBlueTurn();

            f.roll(6, null);
            f.select(f.blueToken());
            assertEquals(f.game().getBoard().getStartPosition(PlayerColor.BLUE), f.blueToken().getPosition());
            f.assertBlueTurn(); // six grants BLUE the extra ordinary roll.
            f.assertHealthy();
        }
    }
}
