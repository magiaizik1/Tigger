package SystemTests;

import Model.*;
import View.GameView;
import java.awt.Container;
import java.util.List;
import javax.swing.JButton;
import org.junit.jupiter.api.Test;

import static SystemTests.SystemTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class HardNumberedSelectionSystemTest {

    @Test
    void crowdedTokensSelectOneMoveAndRemainLockedDuringResizedQuestion() {
        try (Fixture f = new Fixture(Difficulty.HARD, eventBoard(Difficulty.HARD, Difficulty.EASY))) {
            // Use the same event host for the controller and GameView as Main does.
            edt(() -> {
                f.publisher.removeListener(f.view.getBoardView());
                f.publisher.removeListener(f.view);
                f.view = new GameView(f.eventHost);
                f.publisher.addListener(f.view.getBoardView());
                f.publisher.addListener(f.view);
                f.controller.setGameView(f.view);
                return null;
            });
            f.start();
            List<Token> tokens = f.red().getTokens();
            f.arrange(() -> tokens.forEach(token -> token.enterCommonPath(pos(Difficulty.HARD, 43))));
            f.roll(1, 2);
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());

            edt(() -> {
                resize(f.view, 800, 680);
                for (int i = 1; i <= 4; i++) assertTrue(button(f.view, String.valueOf(i)).isEnabled());
                JButton third = button(f.view, "3");
                third.doClick(0);
                third.doClick(0);
                button(f.view, "4").doClick(0);
                return null;
            });
            f.acknowledge();
            assertTrue(f.hasQuestion());
            PendingEvent question = f.landings.getPendingEvent().orElseThrow();
            assertSame(tokens.get(2), question.getSourceToken());
            assertEquals(TurnPhase.WAITING_FOR_EVENT, f.phase());
            assertPositions(tokens, 44);
            edt(() -> {
                resize(f.view, 960, 760);
                resize(f.view, 800, 680);
                for (int i = 1; i <= 4; i++) {
                    JButton choice = button(f.view, String.valueOf(i));
                    assertFalse(choice.isEnabled());
                    choice.doClick(0);
                }
                return null;
            });
            assertSame(question, f.landings.getPendingEvent().orElseThrow());
            assertPositions(tokens, 44);
            f.click("B");
            f.acknowledge();
            assertPositions(tokens, 45);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    @Test
    void illegalCastleChoiceDoesNotConsumeTheRollOrMoveAnotherToken() {
        try (Fixture f = new Fixture(Difficulty.HARD, eventBoard(Difficulty.HARD, Difficulty.EASY))) {
            f.start();
            List<Token> tokens = f.red().getTokens();
            f.common(tokens.get(2), 42);
            f.roll(1, 2);
            DiceRollResult roll = f.game().getCurrentRoll();
            edt(() -> {
                button(f.view, "1").doClick(0);
                button(f.view, "1").doClick(0);
                return null;
            });
            assertSame(roll, f.game().getCurrentRoll());
            assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.phase());
            assertTrue(tokens.get(0).isInCastle());
            assertTrue(tokens.get(1).isInCastle());
            assertTrue(tokens.get(3).isInCastle());
            f.assertPosition(tokens.get(2), 42);
            edt(() -> { button(f.view, "3").doClick(0); return null; });
            f.assertPosition(tokens.get(2), 43);
            f.assertBlueTurn();
            f.assertHealthy();
        }
    }

    private static void assertPositions(List<Token> tokens, int selectedPosition) {
        for (int i = 0; i < tokens.size(); i++) {
            assertEquals(pos(Difficulty.HARD, i == 2 ? selectedPosition : 43), tokens.get(i).getPosition());
        }
    }

    private static void resize(Container root, int width, int height) {
        root.setSize(width, height);
        layoutTree(root);
    }

    private static void layoutTree(Container root) {
        root.doLayout();
        for (var child : root.getComponents()) {
            if (child instanceof Container nested && child.isVisible()) layoutTree(nested);
        }
    }
}
