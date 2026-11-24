package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import Model.*;
import java.util.List;
import javax.swing.JButton;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

/** עפרי: קוביות, תורות, תורים מיוחדים ובידוד משחק חדש מאירועים קודמים. */
@Tag("system")
@Tag("iteration2")
class TurnFlowSystemTest {
    /** ST-I2-02: בלי שש אין יציאה, וכל המערכת עוברת לתור הכחול. */
    @ParameterizedTest @ValueSource(ints = {1, 5})
    void castleWithoutSixPassesTurnWithoutMoving(int regular) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.roll(regular, null);
            assertTrue(f.red().getTokens().stream().allMatch(Token::isInCastle));
            f.assertBlueTurn(); assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            f.assertHealthy();
        }
    }

    /** ST-I2-03: שש מוציא כלי גם במכפיל 1 ומעניק הטלה נוספת. */
    @ParameterizedTest @EnumSource(value = Difficulty.class, names = {"MEDIUM", "HARD"})
    void sixWithZeroMultiplierStillExitsCastleAndKeepsTurn(Difficulty level) {
        try (Fixture f = new Fixture(level)) {
            f.start(); f.roll(6, 1); f.select(f.redToken());
            assertEquals(f.game().getBoard().getStartPosition(PlayerColor.RED), f.redToken().getPosition());
            f.assertRedTurn(); assertTrue(f.game().getTurnManager().canRoll()); f.assertHealthy();
        }
    }

    /** ST-I2-04: ערכי צעדים ידועים נבדקים מול יעד קבוע, לא מול מחשבון המסלול הנבדק. */
    @ParameterizedTest
    @CsvSource({"EASY,4,,45", "MEDIUM,4,3,49", "HARD,1,6,46"})
    void rolledStepsMoveExactlyOneTokenAndRefreshTurn(Difficulty level, int regular, Integer multiplier, int target) {
        try (Fixture f = new Fixture(level)) {
            f.start(); f.common(f.redToken(), 41); f.roll(regular, multiplier); f.select(f.redToken());
            f.assertPosition(f.redToken(), target);
            assertTrue(f.red().getTokens().subList(1, 4).stream().allMatch(Token::isInCastle));
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-05: אפס צעדים ללא שש אינו מייצר תנועה או זכאות להטלה נוספת. */
    @ParameterizedTest @EnumSource(value = Difficulty.class, names = {"MEDIUM", "HARD"})
    void zeroMultiplierWithoutSixPassesTurn(Difficulty level) {
        try (Fixture f = new Fixture(level)) {
            f.start(); f.common(f.redToken(), 41); f.roll(4, 1);
            f.assertPosition(f.redToken(), 41); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-07: כשכל הכלים קרובים מדי לסיום, שש עדיין מאפשר הטלה נוספת. */
    @Test
    void sixWithoutLegalMoveStillKeepsTheCurrentPlayer() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start();
            for (Token t : f.red().getTokens()) f.home(t, 4);
            f.roll(6, null); f.assertRedTurn();
            assertTrue(f.game().getTurnManager().canRoll());
            assertEquals(1, f.game().getTurnManager().getConsecutiveSixes()); f.assertHealthy();
        }
    }

    /** ST-I2-08: ההטלה השלישית מתבטלת בלי למחוק את שני המהלכים הראשונים. */
    @Test
    void thirdConsecutiveSixCancelsOnlyTheThirdMove() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41);
            f.roll(6, null); f.select(f.redToken()); f.assertPosition(f.redToken(), 47);
            f.roll(6, null); f.select(f.redToken());
            BoardPosition beforeThird = f.redToken().getPosition();
            f.roll(6, null);
            assertEquals(beforeThird, f.redToken().getPosition()); f.assertBlueTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase()); f.assertHealthy();
        }
    }

    /** ST-I2-09: בחירת יריב ודאבל קליק אינם משנים משחק מעבר לפעולה החוקית היחידה. */
    @Test
    void opponentSelectionAndRepeatedClicksCannotMoveAnExtraToken() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41); f.common(f.blueToken(), 30);
            f.roll(4, null); String beforeRejectedSelection = f.messages(); f.select(f.blueToken());
            assertNotEquals(beforeRejectedSelection, f.messages(), "FR-23 requires feedback for rejected selection");
            assertFalse(f.messages().isBlank());
            f.assertPosition(f.blueToken(), 30); f.assertPosition(f.redToken(), 41);
            f.assertRedTurn();
            f.select(f.redToken()); f.select(f.redToken());
            f.assertPosition(f.redToken(), 45); f.assertPosition(f.blueToken(), 30);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-09: בקשת הטלה בזמן בחירת כלי אינה צורכת אקראיות נוספת ואינה מחליפה תוצאה. */
    @Test
    void repeatedRollRequestDuringSelectionPreservesTheFirstRoll() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41); f.roll(4, null);
            DiceRollResult first = f.game().getCurrentRoll();
            edt(() -> { f.controller.handleDiceRoll(); return null; });
            assertSame(first, f.game().getCurrentRoll());
            f.select(f.redToken()); f.assertPosition(f.redToken(), 45); f.assertHealthy();
        }
    }

    /** ST-I2-23: ההפתעה מבטלת זכאות שש ומדלגת פעם אחת על התור הבא. */
    @Test
    void skipNextTurnCancelsTheSixBonusAndIsConsumedOnlyOnce() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3); f.common(f.redToken(), 43); f.surprise(60);
            f.roll(6, 2); f.select(f.redToken()); f.acknowledge(); f.assertBlueTurn();
            f.roll(1, 2); // BLUE cannot exit castle: GREEN next.
            assertEquals(PlayerColor.GREEN, f.game().getCurrentPlayer().getColor());
            f.roll(1, 2); f.assertBlueTurn(); // RED's one scheduled turn is skipped.
            f.roll(1, 2); f.roll(1, 2); f.assertRedTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-25: השש המיוחד לא נספר ולא מאפס את שתי השישיות הרגילות. */
    @Test
    void specialSixDoesNotResetOrIncrementTheNormalSixCounter() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(); f.common(f.redToken(), 37); f.roll(6, 2); f.select(f.redToken());
            f.surprise(90); f.roll(6, 2); f.select(f.redToken()); f.acknowledge();
            assertEquals(2, f.game().getTurnManager().getConsecutiveSixes());
            f.roll(6, 2); f.acknowledge(); f.select(f.redToken()); f.acknowledge();
            assertEquals(2, f.game().getTurnManager().getConsecutiveSixes()); f.assertRedTurn();
            BoardPosition afterSpecial = f.redToken().getPosition();
            f.roll(6, 2); assertEquals(afterSpecial, f.redToken().getPosition());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-26: תור מיוחד עם מכפיל אפס מסתיים בלי המתנה לבחירה בלתי אפשרית. */
    @Test
    void specialTurnWithNoLegalMoveCompletesWithoutGettingStuck() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(); f.common(f.redToken(), 48); f.surprise(90);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            f.roll(4, 1); f.acknowledge();
            f.assertPosition(f.redToken(), 49); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-31: כפתור תשובה שנשמר ממשחק קודם לא יכול לשנות משחק חדש. */
    @Test
    void oldQuestionButtonCannotChangeANewGame() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(); f.common(f.redToken(), 43); f.roll(1, 2); f.select(f.redToken());
            JButton oldAnswer = f.answerButton("B"); Game previous = f.game();
            f.start(); Game replacement = f.game(); assertNotSame(previous, replacement);
            edt(() -> { oldAnswer.doClick(0); return null; }); flushEdt();
            assertSame(replacement, f.game());
            assertTrue(f.red().getTokens().stream().allMatch(Token::isInCastle));
            assertFalse(f.hasQuestion()); f.assertRedTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase()); f.assertHealthy();
        }
    }

    /** ST-I2-31: איפוס באותו EDT מבטל callback ישן שעדיין נמצא בתור invokeLater. */
    @Test
    void queuedChainCallbackIsIgnoredAfterANewGameStarts() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        board = swap(board, pos(Difficulty.MEDIUM, 49), pos(Difficulty.MEDIUM, 45));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 43); f.roll(1, 2); f.select(f.redToken()); f.click("B");
            edt(() -> {
                button(f.eventHost, "Continue").doClick(0); // queues continuation
                f.controller.startGame(new GameSettings(List.of(
                    new PlayerConfig("RED", PlayerColor.RED), new PlayerConfig("BLUE", PlayerColor.BLUE)), f.level));
                return null; // queued callback now runs against an invalidated generation
            }); flushEdt();
            assertTrue(f.red().getTokens().stream().allMatch(Token::isInCastle));
            assertFalse(f.hasQuestion()); f.assertRedTurn();
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase()); f.assertHealthy();
        }
    }

}
