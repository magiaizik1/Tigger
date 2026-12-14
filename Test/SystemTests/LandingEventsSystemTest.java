package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;
import Model.*;
import View.GameSetupView;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

/** שאלות, הפתעות, שרשראות אירועים וטעינת מאגר השאלות. */
@Tag("system")
@Tag("iteration2")
class LandingEventsSystemTest {
    private static boolean isAnswerButton(JButton button) {
        return button.getName() != null && button.getName().startsWith("question.answer.");
    }

    /** ST-I2-17: שש אפשרויות רמה/נכונות עם משוב ותנועה ידועים מראש. */
    @ParameterizedTest
    @CsvSource({"EASY,B,45", "EASY,A,43", "MEDIUM,B,46", "MEDIUM,A,42", "HARD,B,47", "HARD,A,41"})
    void questionAnswerMovesByTheSquareDifficulty(Difficulty questionLevel, String answer, int destination) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, questionLevel))) {
            f.start(); f.common(f.redToken(), 43); f.roll(1, 2); f.select(f.redToken());
            assertTrue(f.hasQuestion()); f.assertPosition(f.redToken(), 44); f.assertRedTurn();
            edt(() -> {
                Question selected = f.landings.getPendingEvent().orElseThrow().getQuestion();
                assertEquals(questionLevel, selected.getDifficulty(), "Square level must select the correct bank partition");
                var questionView = components(f.eventHost, View.QuestionView.class).get(0);
                assertTrue(components(questionView, javax.swing.JTextArea.class).stream()
                    .anyMatch(area -> selected.getText().equals(area.getText())));
                var visibleAnswers = components(questionView, JButton.class).stream()
                    .filter(b -> b.isVisible() && isAnswerButton(b)).toList();
                assertEquals(java.util.List.of("A", "B", "C", "D"),
                    visibleAnswers.stream().map(JButton::getText).toList());
                assertTrue(visibleAnswers.stream().allMatch(JButton::isEnabled));
                return null;
            });
            f.click(answer);
            edt(() -> {
                assertTrue(components(f.eventHost, javax.swing.JLabel.class).stream()
                    .anyMatch(label -> ("B".equals(answer) ? "Correct answer" : "Incorrect answer")
                        .equals(label.getText())));
                JButton correct = button(f.eventHost, "B");
                assertEquals("Correct option", correct.getAccessibleContext().getAccessibleDescription());
                JButton other = button(f.eventHost, "A");
                assertNotEquals(correct.getBackground(), other.getBackground());
                if ("A".equals(answer)) {
                    assertEquals("Your selection, incorrect",
                        other.getAccessibleContext().getAccessibleDescription());
                }
                assertTrue(components(f.eventHost, JButton.class).stream()
                    .filter(b -> java.util.List.of("A", "B", "C", "D").contains(b.getText()))
                    .noneMatch(JButton::isEnabled));
                return null;
            }); f.assertPosition(f.redToken(), destination);
            f.acknowledge(); assertFalse(f.hasQuestion()); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-12: בשאלה לא מוגנת האכילה מתבצעת עוד לפני שהמשתמש עונה. */
    @Test
    void captureOnQuestionHappensBeforeAnswerInput() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3); Token victim = f.game().getPlayers().get(2).getTokens().get(0);
            f.common(f.redToken(), 43); f.common(victim, 44);
            f.roll(1, 2); f.select(f.redToken());
            assertTrue(f.hasQuestion()); assertTrue(victim.isInCastle());
            f.assertPosition(f.redToken(), 44);
            f.click("B"); f.acknowledge(); f.assertPosition(f.redToken(), 45);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-18: בזמן שאלה אין הטלה/תנועה רגילה ותשובה נוספת אינה מפעילה השפעה פעמיים. */
    @Test
    void questionBlocksOtherActionsAndAcceptsOnlyOneAnswer() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(); f.common(f.redToken(), 43); f.roll(1, 2); f.select(f.redToken());
            DiceRollResult original = f.game().getCurrentRoll();
            edt(() -> { f.controller.handleDiceRoll(); f.controller.handleTokenSelection(f.red().getTokens().get(1).getId()); return null; });
            assertSame(original, f.game().getCurrentRoll()); f.assertPosition(f.redToken(), 44);
            JButton answer = f.answerButton("B"); f.click("B");
            edt(() -> { answer.doClick(0); return null; }); flushEdt();
            f.assertPosition(f.redToken(), 45); f.assertRedTurn();
            f.acknowledge(); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-19/20/21: FR-27 shows each movement surprise before applying it once. */
    @ParameterizedTest @CsvSource({"0,FINISHED,-1", "20,CASTLE,-1", "30,COMMON_PATH,46"})
    void movementSurpriseAppliesExactlyOneEffect(int randomValue, TokenState state, int destination) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start();
            f.common(f.redToken(), 48);
            f.surprise(randomValue);
            f.roll(1, 2);
            f.select(f.redToken());

            assertTrue(f.eventText().contains("Surprise:"), f.eventText());
            f.assertPosition(f.redToken(), 49);
            f.assertRedTurn();

            edt(() -> {
                JButton proceed = button(f.eventHost, "Continue");
                proceed.doClick(0);
                proceed.doClick(0);
                return null;
            });
            f.acknowledge();

            assertEquals(state, f.redToken().getState());
            if (destination < 0) assertNull(f.redToken().getPosition()); else f.assertPosition(f.redToken(), destination);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-13: הפתעה מוגנת מאכילה גם כשהאירוע מופעל עבור הנוחת. */
    @Test
    void surpriseSquareProtectsTheExistingOpponent() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(); f.common(f.redToken(), 48); f.common(f.blueToken(), 49); f.surprise(60);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            f.assertPosition(f.blueToken(), 49); f.assertPosition(f.redToken(), 49);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-21: נסיגת הפתעה מאינדקס 1 נעצרת ב־START ולא נכנסת לטירה. */
    @Test
    void backwardSurpriseStopsAtStartInsteadOfEnteringCastle() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        board = swap(board, pos(Difficulty.MEDIUM, 49), pos(Difficulty.MEDIUM, 1));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 0); f.surprise(30);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            f.assertPosition(f.redToken(), 0); assertTrue(f.redToken().isOnCommonPath());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-21: אכילה חוקית מתבצעת גם בנסיגה בעקבות הפתעה. */
    @Test
    void backwardSurpriseCapturesOnAnUnprotectedDestination() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3); Token victim = f.game().getPlayers().get(2).getTokens().get(0);
            f.common(f.redToken(), 48); f.common(victim, 46); f.surprise(30);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            f.assertPosition(f.redToken(), 46); assertTrue(victim.isInCastle());
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-22: בחירת יריב, הטלה ובחירת כלי; עיגול כלפי מעלה בשש תוצאות אפשריות. */
    @ParameterizedTest @CsvSource({"1,59", "2,59", "3,58", "4,58", "5,57", "6,57"})
    void opponentSurpriseMovesOnlyTheChosenOpponentsToken(int roll, int destination) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3); f.opponentRoll = roll;
            f.common(f.redToken(), 48); f.common(f.blueToken(), 60); f.surprise(10);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            f.click("BLUE (BLUE)"); f.acknowledge(); f.click("Roll"); f.acknowledge();
            f.click("Token 1 (BLUE)"); f.acknowledge();
            f.assertPosition(f.blueToken(), destination); f.assertPosition(f.redToken(), 49);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** FR-25, FR-27: במשותף UltraBoost 6 נותן 5 צעדים; בבית נעים רק לפי רגילה 1. */
    @ParameterizedTest @CsvSource({"MEDIUM,false", "MEDIUM,true", "HARD,false", "HARD,true"})
    void specialUltraBoostMoveRunsThroughTheEventController(Difficulty level, boolean chooseHome) {
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            f.start(); Token home = f.red().getTokens().get(1);
            if (chooseHome) f.home(home, 1);
            f.common(f.redToken(), 48); f.surprise(90);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            assertTrue(f.game().getTurnManager().isSpecialTurnActive()); f.assertRedTurn();
            f.roll(1, 6); f.acknowledge();
            assertTrue(f.game().getCurrentRoll().isSpecialRoll());
            assertEquals(6, f.game().getCurrentRoll().getMultiplierValue());
            assertTrue(edt(() -> f.view.getBoardView().isEnabled()), "Special selection must be enabled: " + f.messages());
            f.select(chooseHome ? home : f.redToken()); f.acknowledge();
            if (chooseHome) {
                assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.RED), 2), home.getPosition());
                f.assertPosition(f.redToken(), 49);
            } else f.assertPosition(f.redToken(), 54);
            f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-27: שאלה מובילה להפתעה; התור אינו עובר בין שני האירועים. */
    @Test
    void questionThenSurpriseCompletesBeforeTheTurnChanges() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        board = swap(board, pos(Difficulty.MEDIUM, 49), pos(Difficulty.MEDIUM, 45));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 43); f.surprise(20);
            f.roll(1, 2); f.select(f.redToken()); f.click("B");
            f.assertRedTurn(); f.acknowledge();
            assertTrue(f.redToken().isInCastle()); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-28: שתי הפתעות רצופות דורשות עיבוד invokeLater ולא נתקעות בשרשרת. */
    @Test
    void consecutiveSurprisesContinueWithoutAnotherNormalRoll() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        // Relocate the other surprise to 46, three squares behind 49.
        Square other = board.getCommonPaths().stream().flatMap(p -> p.getSquares().stream())
            .filter(s -> s.getType() == SquareType.SURPRISE && !s.getPosition().equals(pos(Difficulty.MEDIUM, 49)))
            .findFirst().orElseThrow();
        board = swap(board, other.getPosition(), pos(Difficulty.MEDIUM, 46));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 48); f.surprise(30); f.surprise(20);
            f.roll(1, 2); f.select(f.redToken()); f.acknowledge();
            assertTrue(f.redToken().isInCastle()); f.assertBlueTurn(); f.assertHealthy();
        }
    }

    /** ST-I2-29: מאגר חסר/פגום/קטן/ללא רמה חוסם פתיחה; תיקונו מאפשר ניסיון חוזר. */
    @ParameterizedTest
    @CsvSource({"MEDIUM,MISSING", "MEDIUM,CORRUPT", "MEDIUM,TOO_FEW", "MEDIUM,MISSING_LEVEL",
        "HARD,MISSING", "HARD,CORRUPT", "HARD,TOO_FEW", "HARD,MISSING_LEVEL"})
    void invalidBankBlocksSetupAndARepairedBankAllowsRetry(Difficulty level, String defect) throws Exception {
        try (Fixture f = new Fixture(level)) {
            switch (defect) {
                case "MISSING" -> Files.delete(f.bank);
                case "CORRUPT" -> Files.writeString(f.bank, "bad\trow", StandardCharsets.UTF_8);
                case "TOO_FEW" -> f.writeBank(29, EnumSet.allOf(Difficulty.class));
                case "MISSING_LEVEL" -> f.writeBank(30, EnumSet.of(Difficulty.EASY, Difficulty.MEDIUM));
                default -> throw new AssertionError(defect);
            }
            AtomicInteger navigation = new AtomicInteger(); GameSetupView setup = setup(f, 2, navigation);
            startButton(setup); assertNull(f.game()); assertEquals(0, navigation.get());
            assertTrue(hasVisibleError(setup), "Storage failure must be displayed by real setup UI");
            f.writeBank(30, EnumSet.allOf(Difficulty.class)); startButton(setup);
            assertNotNull(f.game()); assertEquals(1, navigation.get()); f.assertHealthy();
        }
    }


    /** FR-29, FR-30, FR-31, FR-49: משתמשים במאגר המצורף האמיתי, ולא רק בנתוני הבדיקה. */
    @ParameterizedTest @EnumSource(value = Difficulty.class, names = {"MEDIUM", "HARD"})
    void bundledQuestionBankStartsGameAndPresentsAValidQuestion(Difficulty level) throws Exception {
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            try (var resource = FileQuestionRepository.class.getResourceAsStream("questions.tsv")) {
                assertNotNull(resource, "The production questions.tsv resource must be on the runtime classpath");
                Files.write(f.bank, resource.readAllBytes());
            }
            AtomicInteger navigation = new AtomicInteger();
            GameSetupView setup = setup(f, 2, navigation); startButton(setup);
            assertNotNull(f.game()); assertEquals(1, navigation.get());
            f.common(f.redToken(), 43); f.roll(1, 2); f.select(f.redToken());
            assertTrue(f.hasQuestion());
            edt(() -> {
                Question selected = f.landings.getPendingEvent().orElseThrow().getQuestion();
                assertEquals(Difficulty.EASY, selected.getDifficulty());
                assertFalse(selected.getText().isBlank());
                assertEquals(4, selected.getOptions().size());
                var questionView = components(f.eventHost, View.QuestionView.class).get(0);
                assertTrue(components(questionView, javax.swing.JTextArea.class).stream()
                    .anyMatch(area -> selected.getText().equals(area.getText())));
                assertEquals(selected.getOptions(), components(questionView, JButton.class).stream()
                    .filter(b -> isAnswerButton(b)).map(JButton::getText).toList());
                return null;
            });
            f.assertHealthy();
        }
    }

}
