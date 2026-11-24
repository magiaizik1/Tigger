package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Roni: FR-28/32, question input, start boundary and fresh-input revisits. */
@Tag("system")
@Tag("iteration2")
class LandingEventsEdgeSystemTest {
    /** Three question levels request -1/-2/-3 from one step past RED's start. */
    @ParameterizedTest @EnumSource(Difficulty.class)
    void incorrectAnswerStopsAtStartWithoutEnteringCastle(Difficulty questionLevel) {
        Board board = eventBoard(Difficulty.MEDIUM, questionLevel);
        board = swap(board, pos(Difficulty.MEDIUM, 44), pos(Difficulty.MEDIUM, 1));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 0);
            f.roll(1, 2); f.select(f.redToken());
            assertTrue(f.hasQuestion()); f.assertPosition(f.redToken(), 1);
            f.click("A"); // The fixture's correct answer is B.
            assertTrue(f.eventText().contains("Incorrect answer"));
            f.assertPosition(f.redToken(), 0);
            assertTrue(f.redToken().isOnCommonPath());
            assertFalse(f.redToken().isInCastle());
            f.acknowledge(); f.assertPosition(f.redToken(), 0); f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase()); f.assertHealthy();
        }
    }

    /**
     * A -> B -> A with new user answers is a legal chain, not a deterministic
     * cycle. Finish via B -> ordinary square; advance to BLUE only once.
     */
    @Test
    void returningToAQuestionAfterFreshInputOpensANewQuestionEvent() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        Square second = board.getCommonPaths().stream()
            .flatMap(p -> p.getSquares().stream())
            .filter(s -> s.getType() == SquareType.QUESTION
                && s.getQuestionDifficulty() == Difficulty.EASY
                && !s.getPosition().equals(pos(Difficulty.MEDIUM, 44)))
            .findFirst().orElseThrow();
        board = swap(board, second.getPosition(), pos(Difficulty.MEDIUM, 45));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 43);
            f.roll(1, 2); f.select(f.redToken());
            PendingEvent first = f.landings.getPendingEvent().orElseThrow();
            f.click("B"); f.acknowledge(); // 44 -> 45.
            f.assertPosition(f.redToken(), 45); f.assertRedTurn();
            f.click("A"); f.acknowledge(); // 45 -> 44, following new input.
            f.assertPosition(f.redToken(), 44); assertTrue(f.hasQuestion());
            PendingEvent revisited = f.landings.getPendingEvent().orElseThrow();
            assertNotSame(first, revisited);
            assertEquals(PendingEventType.QUESTION, revisited.getEventType());
            f.assertRedTurn();
            f.click("B"); f.acknowledge(); // 44 -> 45.
            assertTrue(f.hasQuestion()); f.assertRedTurn();
            f.click("B"); f.acknowledge(); // 45 -> ordinary square 46.
            f.assertPosition(f.redToken(), 46); assertFalse(f.hasQuestion());
            assertTrue(f.landings.getPendingEvent().isEmpty()); f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase()); f.assertHealthy();
        }
    }
}
