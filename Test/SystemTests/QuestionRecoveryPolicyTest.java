package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.nio.file.Files;
import java.util.EnumSet;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Roni: FR-33 recovery after valid startup; edits only the temporary bank. */
@Tag("system")
@Tag("iteration2")
class QuestionRecoveryPolicyTest {
    /**
     * Two game levels x three defects. Check the notice before Continue,
     * no substitute question, no bonus/penalty, and a single turn transition.
     */
    @ParameterizedTest
    @CsvSource({"MEDIUM,MISSING_LEVEL", "MEDIUM,MISSING_FILE", "MEDIUM,CORRUPT",
                "HARD,MISSING_LEVEL", "HARD,MISSING_FILE", "HARD,CORRUPT"})
    void missingQuestionDuringPlayEndsTheEventWithoutAnAnswerPenalty(
            Difficulty level, String defect) throws Exception {
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.HARD))) {
            f.start(); f.common(f.redToken(), 43);
            switch (defect) {
                case "MISSING_LEVEL" -> f.writeBank(30,
                    EnumSet.of(Difficulty.EASY, Difficulty.MEDIUM));
                case "MISSING_FILE" -> Files.delete(f.bank);
                case "CORRUPT" -> Files.writeString(f.bank, "invalid\trow");
                default -> throw new AssertionError(defect);
            }
            f.roll(1, 2); f.select(f.redToken());
            assertFalse(f.hasQuestion(), "Never substitute a different question level");
            String notice = f.eventText();
            assertTrue(notice.contains("No question is available at this level")
                    || notice.contains("The question bank is unavailable"), notice);
            assertTrue(notice.contains("No question bonus or penalty was applied"), notice);
            assertTrue(edt(() -> button(f.eventHost, "Continue").isEnabled()));
            f.assertPosition(f.redToken(), 44); f.assertRedTurn();
            f.acknowledge();
            f.assertPosition(f.redToken(), 44);
            assertFalse(f.hasQuestion());
            assertTrue(f.landings.getPendingEvent().isEmpty());
            assertFalse(f.landings.hasActiveChain());
            f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            f.assertHealthy();
        }
    }
}
