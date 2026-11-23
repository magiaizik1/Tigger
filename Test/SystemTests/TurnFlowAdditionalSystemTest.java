package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.util.List;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Ofri - extra full turn-flow regressions that the baseline did not cover. */
@Tag("system")
@Tag("iteration2")
class TurnFlowAdditionalSystemTest {

    /** FR-17: round-robin handover must also work in a real four-player game. */
    @Test
    void noMovePassesThroughAllFourPlayersExactlyOnce() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(4);
            List<Player> players = f.game().getPlayers();
            assertEquals(List.of(PlayerColor.RED, PlayerColor.BLUE,
                PlayerColor.GREEN, PlayerColor.YELLOW),
                players.stream().map(Player::getColor).toList());
            for (int next = 1; next <= 4; next++) {
                f.roll(1, null); // all tokens remain in castle, so there is no move.
                assertSame(players.get(next % 4), f.game().getCurrentPlayer());
                assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
                assertTrue(players.stream().flatMap(p -> p.getTokens().stream())
                    .allMatch(Token::isInCastle));
            }
            f.assertRedTurn();
            f.assertHealthy();
        }
    }

    /**
     * FR-15, FR-16, FR-27 / D3: a regular six granted a future regular roll.
     * The intervening immediate UltraBoost turn must not consume that entitlement.
     */
    @Test
    void immediateSpecialMovePreservesAnEarlierNormalSixBonus() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM,
                eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start();
            f.common(f.redToken(), 43);
            f.surprise(90); // immediate special UltraBoost turn
            f.roll(6, 2); // normal six -> +6 from 43 to the surprise at 49
            f.select(f.redToken());
            f.acknowledge();
            assertEquals(1, f.game().getTurnManager().getConsecutiveSixes());
            assertTrue(f.game().getTurnManager().isSpecialTurnActive());
            f.assertRedTurn();

            f.roll(1, 2); // special UltraBoost, one step
            f.acknowledge(); // Confirm the notice before enabling board selection.
            assertTrue(f.game().getCurrentRoll().isSpecialRoll());
            f.select(f.redToken());
            f.acknowledge();
            f.assertPosition(f.redToken(), 50);
            assertEquals(1, f.game().getTurnManager().getConsecutiveSixes());
            f.assertRedTurn();
            assertTrue(f.game().getTurnManager().canRoll(),
                "The normal-six bonus still has to be playable");

            f.roll(2, 2); // that deferred normal roll is used now
            f.select(f.redToken());
            f.assertPosition(f.redToken(), 52);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }
}
