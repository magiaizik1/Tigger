package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.nio.file.Files;
import java.util.EnumSet;

import Model.Difficulty;
import Model.TurnPhase;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Verifies that Iteration 3 keeps the validated questions for the active game. */
@Tag("system")
@Tag("iteration3")
class QuestionRecoveryPolicyTest {

    @ParameterizedTest
    @CsvSource({"MEDIUM,MISSING_LEVEL", "MEDIUM,MISSING_FILE", "MEDIUM,CORRUPT",
                "HARD,MISSING_LEVEL", "HARD,MISSING_FILE", "HARD,CORRUPT"})
    void changingStoredQuestionsDoesNotChangeTheActiveGame(Difficulty level, String defect)
            throws Exception {
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.HARD))) {
            f.start();
            f.common(f.redToken(), 43);
            switch (defect) {
                case "MISSING_LEVEL" -> f.writeBank(30, EnumSet.of(Difficulty.EASY, Difficulty.MEDIUM));
                case "MISSING_FILE" -> Files.delete(f.bank);
                case "CORRUPT" -> Files.writeString(f.bank, "invalid\trow");
                default -> throw new AssertionError(defect);
            }

            f.roll(1, 2);
            f.select(f.redToken());

            assertTrue(f.hasQuestion());
            assertEquals(Difficulty.HARD,
                    edt(() -> f.landings.getPendingEvent().orElseThrow().getQuestion().getDifficulty()));
            f.assertPosition(f.redToken(), 44);
            f.assertRedTurn();
            f.click("B");
            f.acknowledge();

            f.assertPosition(f.redToken(), 47);
            assertTrue(edt(() -> f.landings.getPendingEvent().isEmpty()));
            f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            f.assertHealthy();
        }
    }
}
