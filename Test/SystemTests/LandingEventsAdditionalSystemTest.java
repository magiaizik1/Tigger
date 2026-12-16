package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import Model.*;
import View.GameSetupView;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** additional system scenarios driven through the real event UI. */
@Tag("system")
@Tag("iteration2")
class LandingEventsAdditionalSystemTest {

    @Test
    void questionEffectBlockedImmediatelyCompletesWithoutReopeningQuestion() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(3);
            f.common(f.redToken(), 43);
            Player green = f.game().getPlayers().get(2);
            Token firstBlocker = green.getTokens().get(0);
            Token secondBlocker = green.getTokens().get(1);
            f.common(firstBlocker, 45);
            f.common(secondBlocker, 45);

            f.roll(1, 2);
            f.select(f.redToken());
            assertTrue(f.hasQuestion());

            f.click("B");
            assertTrue(f.eventText().contains("Correct answer"), f.eventText());
            f.click("Continue");
            assertTrue(f.eventText().contains("remains in its current position"), f.eventText());
            f.acknowledge();

            f.assertPosition(f.redToken(), 44);
            f.assertPosition(firstBlocker, 45);
            f.assertPosition(secondBlocker, 45);
            assertFalse(f.hasQuestion());
            assertTrue(f.landings.getPendingEvent().isEmpty());
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    @Test
    void surpriseEffectBlockedImmediatelyCompletesWithoutRepeatingSurprise() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start();
            f.common(f.redToken(), 48);
            Token firstBlocker = f.blueToken();
            Token secondBlocker = f.blue().getTokens().get(1);
            f.common(firstBlocker, 48);
            f.common(secondBlocker, 48);

            f.surprise(30);
            f.roll(1, 2);
            f.select(f.redToken());
            assertTrue(f.eventText().contains("Surprise:"), f.eventText());
            f.assertPosition(f.redToken(), 49);
            f.click("Continue");
            assertTrue(f.eventText().contains("remains in its current position"), f.eventText());
            f.acknowledge();

            f.assertPosition(f.redToken(), 49);
            f.assertPosition(firstBlocker, 48);
            f.assertPosition(secondBlocker, 48);
            assertTrue(f.landings.getPendingEvent().isEmpty());
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    @Test
    void partialForcedMovementTriggersTheNewSpecialSquare() {
        Difficulty level = Difficulty.MEDIUM;
        Board board = eventBoard(level, Difficulty.HARD);
        board = swap(board, pos(level, 49), pos(level, 45));

        try (Fixture f = new Fixture(level, board)) {
            f.start(3);
            f.common(f.redToken(), 43);
            Player green = f.game().getPlayers().get(2);
            Token firstBlocker = green.getTokens().get(0);
            Token secondBlocker = green.getTokens().get(1);
            f.common(firstBlocker, 46);
            f.common(secondBlocker, 46);

            f.roll(1, 2);
            f.select(f.redToken());
            assertTrue(f.hasQuestion());
            f.surprise(20);
            f.click("B");
            // The question feedback is acknowledged before resolving the new landing.
            f.assertPosition(f.redToken(), 45);
            f.assertRedTurn();
            f.acknowledge();

            assertTrue(f.redToken().isInCastle());
            f.assertPosition(firstBlocker, 46);
            f.assertPosition(secondBlocker, 46);
            assertFalse(f.hasQuestion());
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    @Test
    void opponentQuestionDisplaysAnsweringPlayerAndAffectedToken() {
        Difficulty level = Difficulty.MEDIUM;
        Board board = eventBoard(level, Difficulty.EASY);
        board = swap(board, pos(level, 44), pos(level, 58));

        try (Fixture f = new Fixture(level, board)) {
            edt(() -> {
                f.controller.startGame(new GameSettings(List.of(
                        new PlayerConfig("Dana", PlayerColor.RED),
                        new PlayerConfig("Dana Levi", PlayerColor.BLUE)), level));
                return null;
            });
            f.common(f.redToken(), 48);
            Token affected = f.blue().getTokens().get(2);
            f.common(affected, 60);
            f.surprise(10);
            f.roll(1, 2);
            f.select(f.redToken());
            f.acknowledge();
            f.click("BLUE (Dana Levi)");
            f.acknowledge();
            f.click("Roll");
            f.acknowledge();
            f.click("Token 3 (Dana Levi)");
            f.acknowledge();

            assertTrue(f.hasQuestion());
            f.assertRedTurn();
            f.assertPosition(affected, 58);
            PendingEvent question = f.landings.getPendingEvent().orElseThrow();
            assertSame(f.red(), question.getActingPlayer());
            assertSame(affected, question.getSourceToken());
            String context = f.eventText();
            assertTrue(context.contains("Dana (RED) answers"), context);
            assertTrue(context.contains("effect applies to Dana Levi (BLUE), Token 3"), context);

            f.click("B");
            f.acknowledge();
            f.assertPosition(f.redToken(), 49);
            f.assertPosition(affected, 59);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    @Test
    void openingLegendKeepsPendingQuestionAndTurnIntact() {
        Difficulty level = Difficulty.MEDIUM;
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            f.start();
            f.common(f.redToken(), 43);
            f.roll(1, 2);
            f.select(f.redToken());
            assertTrue(f.hasQuestion());
            PendingEvent pending = f.landings.getPendingEvent().orElseThrow();
            TurnPhase phase = f.phase();
            DiceRollResult roll = f.game().getCurrentRoll();

            edt(() -> {
                var legendButton = button(f.view, "Board legend");
                var guide = (javax.swing.JPanel) legendButton.getParent().getParent();
                var scroll = components(guide, javax.swing.JScrollPane.class).getFirst();
                guide.setSize(340, 145);
                guide.doLayout();
                scroll.doLayout();
                scroll.getViewport().doLayout();
                scroll.getViewport().getView().setSize(320, 700);
                ((java.awt.Container) scroll.getViewport().getView()).doLayout();
                legendButton.doClick(0);
                assertTrue(scroll.getViewport().getViewPosition().y > 0);
                return null;
            });
            assertSame(pending, f.landings.getPendingEvent().orElseThrow());
            assertEquals(phase, f.phase());
            assertSame(roll, f.game().getCurrentRoll());
            f.assertRedTurn();
            f.assertPosition(f.redToken(), 44);
            assertTrue(edt(() -> f.answerButton("B").isEnabled()));
            f.click("B");
            f.acknowledge();
            f.assertPosition(f.redToken(), 45);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void opponentSurpriseNeverLeavesHome(int homeIndex) {
        Difficulty level = Difficulty.MEDIUM;
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            f.start(3);
            f.common(f.redToken(), 48);
            Token opponent = f.blueToken();
            f.home(opponent, homeIndex);
            Token witness = f.game().getPlayers().get(2).getTokens().getFirst();
            BoardPosition sharedExit = new BoardPosition(BoardPath.COMMON_52, 38);
            if (homeIndex == 1) {
                f.arrange(() -> witness.enterCommonPath(sharedExit));
            }

            f.surprise(10);
            f.roll(1, 2);
            f.select(f.redToken());
            f.click("Continue");
            f.assertRedTurn();
            if (homeIndex == 0) {
                assertTrue(f.eventText().contains("No opponent has a backward candidate"));
                assertTrue(f.landings.getPendingEvent().isEmpty());
            } else {
                f.click("BLUE (BLUE)");
                f.acknowledge();
                f.opponentRoll = 3; // Requests two backward steps from the second home square.
                f.click("Roll");
                f.acknowledge();
                f.click("Token 1 (BLUE)");
            }
            f.acknowledge();

            assertEquals(new BoardPosition(BoardPath.homeId(PlayerColor.BLUE), 0),
                    opponent.getPosition());
            assertEquals(TokenState.HOME_PATH, opponent.getState());
            if (homeIndex == 1) {
                assertEquals(sharedExit, witness.getPosition(), "The opponent must not capture on the shared path");
            }
            f.assertPosition(f.redToken(), 49);
            assertFalse(f.hasQuestion());
            assertFalse(f.landings.hasActiveChain());
            assertTrue(f.landings.getPendingEvent().isEmpty());
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    /** FR-28, FR-31/32: first correct answer lands on a SECOND question. */
    @Test
    void correctQuestionAnswerCanOpenAnotherQuestionBeforeTurnHandover() {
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
            assertTrue(f.hasQuestion());
            f.assertPosition(f.redToken(), 44);

            f.click("B"); // +1, onto the second question at 45
            f.acknowledge();
            assertTrue(f.hasQuestion(), "The follow-up question must be shown before changing turn");
            f.assertPosition(f.redToken(), 45);
            f.assertRedTurn();
            assertEquals(Difficulty.EASY,
                f.landings.getPendingEvent().orElseThrow().getQuestion().getDifficulty());

            f.click("B"); // second +1, to ordinary square 46
            f.acknowledge();
            assertFalse(f.hasQuestion());
            f.assertPosition(f.redToken(), 46);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    /** FR-28: a backward surprise can land on a question and open the question UI. */
    @Test
    void backwardSurpriseCanOpenQuestionBeforeTurnHandover() {
        Board board = eventBoard(Difficulty.MEDIUM, Difficulty.EASY);
        board = swap(board, pos(Difficulty.MEDIUM, 44), pos(Difficulty.MEDIUM, 46));
        try (Fixture f = new Fixture(Difficulty.MEDIUM, board)) {
            f.start(); f.common(f.redToken(), 48);
            f.surprise(30); // move back three from 49 to question at 46
            f.roll(1, 2); f.select(f.redToken());
            f.acknowledge();
            assertTrue(f.hasQuestion(), "A question reached by a surprise must not be skipped");
            f.assertPosition(f.redToken(), 46);
            f.assertRedTurn();

            f.click("B");
            f.acknowledge();
            f.assertPosition(f.redToken(), 47);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    /**
     * FR-27: check both sides of every weighted random interval, using actual
     * landing processing. Inputs are indices of a nextInt(100) draw, not percentages.
     * The six intervals are [0..9], [10..19], [20..29], [30..59], [60..89], [90..99].
     */
    @ParameterizedTest
    @CsvSource({
        "0,FINISH", "9,FINISH",
        "10,OPPONENT", "19,OPPONENT",
        "20,CASTLE", "29,CASTLE",
        "30,BACK", "59,BACK",
        "60,SKIP", "89,SKIP",
        "90,SPECIAL", "99,SPECIAL"
    })
    void surpriseLotteryBoundarySelectsCorrectSystemEffect(int draw, String expected) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM,
                eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start(3);
            f.common(f.redToken(), 48);
            if ("OPPONENT".equals(expected)) {
                f.common(f.blueToken(), 60); // a legal opponent for this branch
            }
            f.surprise(draw);
            f.roll(1, 2); f.select(f.redToken());
            f.acknowledge();

            switch (expected) {
                case "FINISH" -> {
                    assertTrue(f.redToken().isFinished());
                    assertNull(f.redToken().getPosition());
                    f.assertBlueTurn();
                }
                case "OPPONENT" -> {
                    assertEquals(PendingEventType.OPPONENT_SELECTION,
                        f.landings.getPendingEvent().orElseThrow().getEventType());
                    f.assertRedTurn();
                    f.assertPosition(f.redToken(), 49);
                }
                case "CASTLE" -> {
                    assertTrue(f.redToken().isInCastle());
                    assertNull(f.redToken().getPosition());
                    f.assertBlueTurn();
                }
                case "BACK" -> {
                    f.assertPosition(f.redToken(), 46);
                    f.assertBlueTurn();
                }
                case "SKIP" -> {
                    f.assertPosition(f.redToken(), 49);
                    f.assertBlueTurn();
                    // All other tokens are in castle; RED's next turn is skipped.
                    f.roll(1, 2);
                    assertEquals(PlayerColor.GREEN, f.game().getCurrentPlayer().getColor());
                    f.roll(1, 2);
                    f.assertBlueTurn();
                }
                case "SPECIAL" -> {
                    assertTrue(f.game().getTurnManager().isSpecialTurnActive());
                    f.assertPosition(f.redToken(), 49);
                    f.assertRedTurn();
                }
                default -> fail("Unexpected test scenario: " + expected);
            }
            f.assertHealthy();
        }
    }

    /** FR-29, FR-49: invalid rows must block the actual setup UI, not just throw in a unit test. */
    @ParameterizedTest
    @CsvSource({
        "MEDIUM,DUPLICATE_ID", "MEDIUM,INVALID_ANSWER", "MEDIUM,BLANK_OPTION",
        "MEDIUM,UNKNOWN_DIFFICULTY", "MEDIUM,BLANK_QUESTION",
        "HARD,DUPLICATE_ID", "HARD,INVALID_ANSWER", "HARD,BLANK_OPTION",
        "HARD,UNKNOWN_DIFFICULTY", "HARD,BLANK_QUESTION"
    })
    void malformedRepositoryRowBlocksSetupUntilFixed(Difficulty level, String kind) throws Exception {
        try (Fixture f = new Fixture(level)) {
            List<String> lines = new ArrayList<>(Files.readAllLines(f.bank, StandardCharsets.UTF_8));
            if ("DUPLICATE_ID".equals(kind)) {
                lines.set(1, lines.get(0));
            } else {
                String[] fields = lines.get(0).split("\\t", -1);
                assertEquals(8, fields.length, "The baseline TSV fixture itself must be valid");
                switch (kind) {
                    case "INVALID_ANSWER" -> fields[2] = "4"; // legal indices are 0..3
                    case "BLANK_OPTION" -> fields[7] = "";
                    case "UNKNOWN_DIFFICULTY" -> fields[1] = "NOT_A_LEVEL";
                    case "BLANK_QUESTION" -> fields[3] = "";
                    default -> fail("Unknown TSV corruption: " + kind);
                }
                lines.set(0, String.join("\t", Arrays.asList(fields)));
            }
            Files.write(f.bank, lines, StandardCharsets.UTF_8);

            AtomicInteger visits = new AtomicInteger();
            GameSetupView setup = setup(f, 2, visits);
            startButton(setup);
            assertNull(f.game(), "FR-49 prohibits starting with an invalid required question bank");
            assertEquals(0, visits.get());
            assertTrue(hasVisibleError(setup), "An actionable error should be visible on setup");

            // Recovery: repair ONLY the disposable test bank and retry the same setup.
            f.writeBank(30, EnumSet.allOf(Difficulty.class));
            startButton(setup);
            assertNotNull(f.game());
            assertEquals(1, visits.get());
            f.assertHealthy();
        }
    }
}
