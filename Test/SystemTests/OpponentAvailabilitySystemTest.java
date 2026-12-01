package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import java.util.LinkedHashMap;
import java.util.Map;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**: FR-27, no eligible opponent must not strand the event UI. */
@Tag("system")
@Tag("iteration2")
class OpponentAvailabilitySystemTest {
    private static Map<Integer, String> opponents(Game game) {
        Map<Integer, String> states = new LinkedHashMap<>();
        game.getPlayers().subList(1, game.getPlayers().size()).stream()
            .flatMap(p -> p.getTokens().stream()).forEach(t -> states.put(t.getId(),
                t.getState() + ":" + t.getPosition()));
        return states;
    }

    /**
     * Four eligibility partitions. In BLOCKED, BLUE at 40 is blocked by GREEN
     * at 39, and GREEN at 39 by RED at 38. All placements follow valid routes;
     * RED's ordinary 48 -> 49 path remains clear.
     */
    @ParameterizedTest
    @ValueSource(strings = {"CASTLE", "FINISHED", "START", "BLOCKED"})
    void noBackwardCandidateEndsSurpriseWithoutOfferingImpossibleInput(String mode) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM,
                eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3); f.common(f.redToken(), 48);
            switch (mode) {
                case "CASTLE" -> { }
                case "FINISHED" -> f.arrange(() -> f.blueToken().finish());
                case "START" -> f.arrange(() -> f.blueToken().enterCommonPath(
                    f.game().getBoard().getStartPosition(PlayerColor.BLUE)));
                case "BLOCKED" -> {
                    f.common(f.blueToken(), 40);
                    Player green = f.game().getPlayers().get(2);
                    f.common(green.getTokens().get(0), 39);
                    f.common(green.getTokens().get(1), 39);
                    f.common(f.red().getTokens().get(1), 38);
                    f.common(f.red().getTokens().get(2), 38);
                }
                default -> throw new AssertionError(mode);
            }
            Map<Integer, String> before = opponents(f.game());
            f.surprise(10); f.roll(1, 2); f.select(f.redToken());
            assertTrue(f.eventText().contains("Surprise:"), f.eventText());
            f.click("Continue");
            assertTrue(f.eventText().contains("No opponent has a backward candidate"), f.eventText());
            assertTrue(f.landings.getPendingEvent().isEmpty());
            f.assertPosition(f.redToken(), 49); f.assertRedTurn();
            f.acknowledge();
            assertEquals(before, opponents(f.game()), "No opponent may move");
            assertFalse(f.landings.hasActiveChain());
            assertTrue(f.landings.getPendingEvent().isEmpty()); f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase()); f.assertHealthy();
        }
    }
}
