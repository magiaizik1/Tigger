package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import Model.*;
import View.GameSetupView;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

/** מגי: תנועה, חצים, חסימות, אכילה ובדיקת FR-49 בפתיחת משחק קל. */
@Tag("system")
@Tag("iteration2")
class MovementRulesSystemTest {
    /** ST-I2-06: אותה הטלה נותנת 3 בבית או 6 במשותף, בלי להזיז את הכלי שלא נבחר. */
    @ParameterizedTest @CsvSource({"MEDIUM,true", "MEDIUM,false", "HARD,true", "HARD,false"})
    void homeAndCommonTokensUseDifferentStepCounts(Difficulty level, boolean chooseHome) {
        try (Fixture f = new Fixture(level)) {
            f.start(); Token home = f.redToken(); Token common = f.red().getTokens().get(1);
            f.home(home, 1); f.common(common, 41); f.roll(3, 3);
            f.select(chooseHome ? home : common);
            assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), chooseHome ? 4 : 1), home.getPosition());
            f.assertPosition(common, chooseHome ? 41 : 47); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-10: שלושה צעדים עד הסיום, ובדיקת גבולות 2, 3, 4. */
    @ParameterizedTest @ValueSource(ints = {2, 3, 4})
    void finishRequiresAnExactRoll(int regular) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.home(f.redToken(), 2); f.roll(regular, null);
            if (regular <= 3) f.select(f.redToken());
            if (regular == 3) { assertTrue(f.redToken().isFinished()); assertNull(f.redToken().getPosition()); }
            else assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), regular == 2 ? 4 : 2), f.redToken().getPosition());
            f.assertBlueTurn();
            if (regular == 3) {
                // On RED's next turn other castle tokens can exit, but this finished token cannot move.
                f.roll(1, null); f.roll(6, null);
                edt(() -> { f.controller.handleTokenSelection(f.redToken().getId()); return null; });
                assertTrue(f.redToken().isFinished()); assertNull(f.redToken().getPosition());
                assertTrue(f.red().getTokens().subList(1, 4).stream().allMatch(Token::isInCastle));
                assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase()); f.assertRedTurn();
            }
            f.assertHealthy();
        }
    }

    /** ST-I2-11: נחיתה על חץ אדום והמשך ממנו, לעומת חץ של צבע אחר. */
    @Test
    void ownArrowRedirectsTheFollowingStepIntoHome() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 37); f.roll(1, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 38);
            f.roll(1, null); // Blue has only castle tokens, so RED is next.
            f.roll(1, null); f.select(f.redToken());
            assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), 0), f.redToken().getPosition());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** FR-26: חץ בצבע הכלי משנה מסלול לפי הלוח; היעד נקבע מראש לכל רמה. */
    @ParameterizedTest
    @CsvSource({"EASY,37,2,,HOME_RED,0", "MEDIUM,56,2,2,COMMON_52,0", "HARD,62,3,2,COMMON_52,51"})
    void passingThroughOwnArrowFollowsTheDifficultySpecificRoute(
            Difficulty level, int source, int regular, Integer multiplier, String targetPath, int targetIndex) {
        Board board = SystemTestBoards.create(level);
        BoardPosition expected = new BoardPosition(targetPath, targetIndex);
        SquareType destinationType = board.getSquare(expected).getType();
        if (destinationType == SquareType.QUESTION || destinationType == SquareType.SURPRISE) {
            // Keep this route scenario free of a separate landing event; preserve feature counts.
            board = swap(board, expected, pos(level, 49));
        }
        try (Fixture f = new Fixture(level, board)) {
            f.start(); f.common(f.redToken(), source); f.roll(regular, multiplier); f.select(f.redToken());
            assertEquals(new BoardPosition(targetPath, targetIndex), f.redToken().getPosition());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-11: החץ הכחול באינדקס 25 אינו משנה מסלול לאדום. */
    @Test
    void passingThroughAnotherColorsArrowKeepsTheCommonPath() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 24); f.roll(2, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 26); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-12: אכילה מחזירה את היריב לטירה וממשיכה לתורו בדיוק פעם אחת. */
    @Test
    void captureReturnsTheVictimToCastleAndUpdatesTheTurn() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41); f.common(f.blueToken(), 45);
            f.roll(4, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 45); assertTrue(f.blueToken().isInCastle());
            assertNull(f.blueToken().getPosition()); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-13: אין אכילה ב־SAFE או ב־START גם אם מתבצעת נחיתה חוקית. */
    @ParameterizedTest @ValueSource(ints = {3, 27})
    void protectedDestinationPreservesTheOpponent(int destination) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), destination - 1); f.common(f.blueToken(), destination);
            f.roll(1, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), destination); f.assertPosition(f.blueToken(), destination);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-14: פירוק זוג מבטל חסימה ומאפשר ליריב לעבור. */
    @Test
    void movingOneOfTwoStackedTokensRemovesTheBlock() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); Token second = f.red().getTokens().get(1);
            f.common(f.redToken(), 44); f.common(second, 44); f.common(f.blueToken(), 42);
            f.roll(1, null); f.select(second); f.assertPosition(second, 45);
            f.roll(2, null); f.select(f.blueToken());
            f.assertPosition(f.blueToken(), 44); assertTrue(f.redToken().isInCastle()); f.assertHealthy();
        }
    }

    /** ST-I2-14: מעבר משלישייה לזוג משמר חסימה; היריב נעצר לפניה. */
    @Test
    void movingOneOfThreeStackedTokensPreservesTheBlock() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 44); f.common(f.red().getTokens().get(1), 44);
            Token third = f.red().getTokens().get(2); f.common(third, 44); f.common(f.blueToken(), 42);
            f.roll(1, null); f.select(third);
            f.roll(4, null); f.select(f.blueToken()); f.assertPosition(f.blueToken(), 43);
            f.assertPosition(f.redToken(), 44); f.assertHealthy();
        }
    }

    /** ST-I2-15: כשיש חלופה מלאה, אין לעצור חלקית לפני החסימה. */
    @Test
    void blockedTokenIsRejectedWhenAnotherFullMoveExists() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); Token alternative = f.red().getTokens().get(1);
            f.common(f.redToken(), 41); f.common(alternative, 46);
            f.common(f.blueToken(), 44); f.common(f.blue().getTokens().get(1), 44);
            f.roll(3, null); f.select(f.redToken()); f.assertPosition(f.redToken(), 41); f.assertRedTurn();
            f.select(alternative); f.assertPosition(alternative, 49); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-16: בלי חלופה נעצרים לפני החסימה, כולל חסימה צמודה. */
    @ParameterizedTest @ValueSource(ints = {42, 44})
    void blockedMoveStopsBeforeBlockWhenNoFullAlternativeExists(int blockIndex) {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41);
            f.common(f.blueToken(), blockIndex); f.common(f.blue().getTokens().get(1), blockIndex);
            f.roll(5, null);
            if (f.phase() == TurnPhase.WAITING_FOR_SELECTION) f.select(f.redToken());
            f.assertPosition(f.redToken(), blockIndex - 1); f.assertBlueTurn(); f.assertHealthy();
        }
    }


    /** ST-I2-29: הרמה הקלה שאינה כוללת שאלות אינה נחסמת בגלל קובץ חסר. */
    @Test
    void easyGameCanStartWithoutAQuestionBank() throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY, null)) {
            Files.delete(f.bank); AtomicInteger navigation = new AtomicInteger();
            GameSetupView setup = setup(f, 2, navigation); startButton(setup);
            assertNotNull(f.game()); assertEquals(1, navigation.get()); f.assertHealthy();
        }
    }

    /** FR-21: חסימה של אותו שחקן אינה חוסמת כלי אחר שלו במהלך חוקי. */
    @Test
    void ownColorBlockDoesNotPreventAFullLegalMove() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(); f.common(f.redToken(), 41);
            f.common(f.red().getTokens().get(1), 44);
            f.common(f.red().getTokens().get(2), 44);
            f.roll(5, null); f.select(f.redToken());
            f.assertPosition(f.redToken(), 46);
            f.assertPosition(f.red().getTokens().get(1), 44);
            f.assertPosition(f.red().getTokens().get(2), 44);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

}
