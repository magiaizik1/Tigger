package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JButton;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void unavailableSelectedOpponentDiscardsOldInputAndLetsTurnComplete(
            boolean alreadyRolled, boolean anotherOpponentAvailable) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM,
                eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3);
            f.common(f.redToken(), 48);
            f.common(f.blueToken(), 55);
            Token green = f.game().getPlayers().get(2).getTokens().getFirst();
            if (anotherOpponentAvailable) {
                f.common(green, 60);
            }
            f.surprise(10);
            f.roll(1, 2);
            f.select(f.redToken());
            f.acknowledge();
            f.click("BLUE (BLUE)");
            f.acknowledge();

            f.opponentRoll = 6;
            if (alreadyRolled) {
                f.click("Roll");
                f.acknowledge();
            }
            PendingEvent oldEvent = f.landings.getPendingEvent().orElseThrow();
            assertEquals(alreadyRolled ? PendingEventType.OPPONENT_TOKEN_SELECTION
                    : PendingEventType.OPPONENT_ROLL, oldEvent.getEventType());
            if (alreadyRolled) {
                assertEquals(6, oldEvent.getOpponentRoll());
            }
            String label = alreadyRolled ? "Token 1 (BLUE)" : "Roll";
            JButton oldButton = edt(() -> button(f.eventHost, label));
            f.arrange(f.blueToken()::returnToCastle);
            Map<Integer, String> beforeRecovery = opponents(f.game());
            f.click(label);
            assertEquals(PendingEventPhase.COMPLETED, oldEvent.getPhase());
            assertEquals(beforeRecovery, opponents(f.game()), "Recovery itself must not move a token");

            if (anotherOpponentAvailable) {
                f.acknowledge();
                PendingEvent replacement = f.landings.getPendingEvent().orElseThrow();
                assertNotSame(oldEvent, replacement);
                assertEquals(PendingEventType.OPPONENT_SELECTION, replacement.getEventType());
                clickDetachedButton(oldButton);
                assertSame(replacement, f.landings.getPendingEvent().orElseThrow());
                assertEquals(beforeRecovery, opponents(f.game()));
                f.assertRedTurn();

                f.click("GREEN (GREEN)");
                f.acknowledge();
                f.opponentRoll = 1;
                f.click("Roll");
                f.acknowledge();
                f.click("Token 1 (GREEN)");
                f.acknowledge();
                f.assertPosition(green, 59);
            } else {
                assertTrue(f.eventText().contains("The surprise ends without movement"), f.eventText());
                f.acknowledge();
                assertEquals(beforeRecovery, opponents(f.game()));
            }

            Map<Integer, String> afterRecovery = opponents(f.game());
            clickDetachedButton(oldButton);
            assertEquals(afterRecovery, opponents(f.game()));
            assertTrue(f.blueToken().isInCastle());
            f.assertPosition(f.redToken(), 49);
            f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            assertFalse(f.landings.hasActiveChain());
            assertTrue(f.landings.getPendingEvent().isEmpty());
            f.assertHealthy();
        }
    }

    private static void clickDetachedButton(JButton button) {
        edt(() -> {
            // Exercise the stale callback even though the first click locked the control.
            button.setEnabled(true);
            button.doClick(0);
            return null;
        });
        flushEdt();
    }
}
