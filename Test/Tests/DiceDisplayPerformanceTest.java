package Tests;

import Model.*;
import Controller.GameController;
import View.GameView;
import org.junit.jupiter.api.Test;
import java.awt.GraphicsEnvironment;
import java.awt.Robot;
import javax.swing.*;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Real-window measurement including animation, real controller and actual drawing. */
class DiceDisplayPerformanceTest {
    @Test void PR01_atLeast95Of100DiceRollsDisplayedWithinOneSecond() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a visible desktop; run before submission.");
        Robot robot = new Robot();
        AtomicReference<DiceRollResult> rolled = new AtomicReference<>();
        GameView view = edt(() -> {
            return new GameView() {
                @Override public void showDiceResult(DiceRollResult result) {
                    super.showDiceResult(result);
                    if (result != null) rolled.set(result);
                }
            };
        });
        // Deterministic no-legal-move fixture: normal TurnManager still advances
        // turns and six streaks, so all 100 requests are legal without movement.
        GameController controller = new GameController(new Dice(new Random(8)),
                new BoardGenerator(new Random(9)), new MockMoveAvailability(false));
        JFrame frame = edt(() -> {
            JFrame f = new JFrame("PR-01"); f.setContentPane(view); f.setSize(1000, 760);
            controller.setGameView(view);
            controller.setStateChangedAction(() -> {
                if (controller.getGame() != null) {
                    view.getBoardView().onGameStateChanged(controller.getGame());
                    view.onGameStateChanged(controller.getGame());
                }
            });
            f.setVisible(true); return f;
        });
        int passed = 0;
        try {
            for (int i = 0; i < 100; i++) {
                if (i == 0 || i == 34 || i == 67) {
                    Difficulty difficulty = Difficulty.values()[i == 0 ? 0 : i == 34 ? 1 : 2];
                    edt(() -> controller.startGame(new GameSettings(List.of(
                        new PlayerConfig("Alice", PlayerColor.RED),
                        new PlayerConfig("Bob", PlayerColor.BLUE)), difficulty)));
                }
                rolled.set(null);
                assertTrue(edt(() -> controller.getGame().getTurnManager().canRoll()));
                long start = System.nanoTime();
                edt(() -> button(view, "ROLL DICE").doClick(0));
                await(() -> rolled.get() != null && find(view, JLabel.class,
                        l -> l.isShowing() && l.getText().equals("Regular die: " + rolled.get().getRegularValue())) != null);
                edt(() -> {
                    // paintImmediately performs synchronous rendering, not a repaint request.
                    assertTrue(view.isShowing());
                    view.paintImmediately(view.getVisibleRect());
                });
                robot.waitForIdle();
                java.awt.Toolkit.getDefaultToolkit().sync();
                long elapsed = System.nanoTime() - start;
                if (elapsed <= 1_000_000_000L) passed++;
            }
            System.out.println("PR-01: " + passed + "/100 within 1000 ms");
            assertTrue(passed >= 95, "Only " + passed + "/100 within 1000 ms.");
        } finally { edt(() -> { controller.abandonGame(); controller.setGameView(null); frame.dispose(); }); }
    }
}
