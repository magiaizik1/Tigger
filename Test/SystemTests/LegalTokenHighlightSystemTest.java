package SystemTests;

import Model.Difficulty;
import Model.Token;
import Model.TurnPhase;
import View.BoardView;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.swing.JFrame;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static SystemTests.SystemTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

@Tag("system")
@Tag("iteration3")
class LegalTokenHighlightSystemTest {
    @Test
    void onlyLegalTokensAreHighlightedAndChoicesClearDuringQuestionAndNextTurn() {
        Difficulty level = Difficulty.MEDIUM;
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            f.start();
            f.common(f.redToken(), 43);
            f.common(f.blueToken(), 60);
            assertHighlights(f);

            f.roll(1, 2);
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());
            assertHighlights(f, f.redToken());
            f.select(f.redToken());
            assertTrue(f.hasQuestion());
            assertHighlights(f);
            assertFalse(edt(() -> f.view.getBoardView().isEnabled()));

            f.click("B");
            f.acknowledge();
            f.assertBlueTurn();
            assertHighlights(f);
            f.roll(1, 2);
            assertHighlights(f, f.blueToken());
            f.assertHealthy();
        }
    }

    @Test
    void lastMoveClearsHighlightsWhenTheGameFinishes() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start();
            f.arrange(() -> f.red().getTokens().subList(1, 4).forEach(Token::finish));
            f.home(f.redToken(), 4);
            f.roll(1, null);
            assertHighlights(f, f.redToken());

            f.select(f.redToken());
            f.acknowledge();
            assertEquals(TurnPhase.GAME_FINISHED, f.phase());
            assertHighlights(f);
            assertFalse(edt(() -> f.view.getBoardView().isEnabled()));
            f.assertHealthy();
        }
    }

    @Test
    void ultraBoostShowsOnlyEligibleCommonAndHomeTokensAfterAcknowledgement() {
        Difficulty level = Difficulty.HARD;
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            f.start();
            Token home = f.red().getTokens().get(1);
            f.home(home, 1);
            f.common(f.redToken(), 48);
            f.surprise(90);
            f.roll(1, 2);
            f.select(f.redToken());
            f.acknowledge();
            assertTrue(f.game().getTurnManager().isSpecialTurnActive());
            assertHighlights(f);

            f.roll(1, 6);
            assertTrue(f.game().getCurrentRoll().isSpecialRoll());
            assertHighlights(f);
            f.acknowledge();
            assertHighlights(f, f.redToken(), home);
            edt(() -> {
                assertEquals(button(f.view, "1").getBackground(), button(f.view, "2").getBackground());
                assertNotEquals(button(f.view, "1").getBackground(), button(f.view, "3").getBackground());
                return null;
            });
            f.select(home);
            f.acknowledge();
            f.assertBlueTurn();
            assertHighlights(f);
            f.assertHealthy();
        }
    }

    @Test
    void actualDiceAnimationKeepsTheBoardUnhighlightedUntilTheRollSettles() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a Swing display for dice animation.");
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            JFrame frame = edt(() -> {
                JFrame window = new JFrame("Legal token highlighting");
                window.setContentPane(f.view);
                window.setSize(1000, 760);
                window.setVisible(true);
                return window;
            });
            try {
                f.start();
                f.common(f.redToken(), 12);
                f.queueRoll(1, null);
                CountDownLatch selectionReady = new CountDownLatch(1);
                edt(() -> {
                    f.publisher.addListener(game -> {
                        if (game.getTurnManager().getPhase() == TurnPhase.WAITING_FOR_SELECTION) {
                            selectionReady.countDown();
                        }
                    });
                    button(f.view, "ROLL DICE").doClick(0);
                    assertFalse(button(f.view, "ROLLING...").isEnabled());
                    assertFalse(f.view.getBoardView().isEnabled());
                    assertHighlights(f);
                    return null;
                });
                assertTrue(selectionReady.await(5, TimeUnit.SECONDS), "The roll must finish and allow selection");
                assertHighlights(f, f.redToken());
                f.assertHealthy();
            } finally {
                edt(() -> { frame.dispose(); return null; });
            }
        }
    }

    private static void assertHighlights(Fixture fixture, Token... tokens) {
        Set<Integer> expected = Arrays.stream(tokens).map(Token::getId).collect(Collectors.toSet());
        edt(() -> {
            var field = BoardView.class.getDeclaredField("highlightedTokenIds");
            field.setAccessible(true);
            assertEquals(expected, field.get(fixture.view.getBoardView()));
            return null;
        });
    }
}
