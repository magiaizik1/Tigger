package Tests;

import Model.*;
import Controller.GameController;
import View.GameView;
import org.junit.jupiter.api.Test;
import java.awt.GraphicsEnvironment;
import javax.swing.*;
import java.util.List;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Real-window measurement including animation, real controller and actual drawing. */
class DiceDisplayPerformanceTest {
    @Test void PR01_atLeast95Of100DiceRollsDisplayedWithinOneSecond() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a visible desktop; run before submission.");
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
        long[] samples = new long[100];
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
                long start = edt(() -> {
                    JButton roll = button(view, "ROLL DICE");
                    assertTrue(roll.isEnabled());
                    long requestedAt = System.nanoTime();
                    roll.doClick(0);
                    return requestedAt;
                });
                AtomicLong paintedAt = new AtomicLong();
                await(() -> {
                    DiceRollResult result = rolled.get();
                    if (result == null || !view.isShowing()) return false;
                    if (!visibleLabel(view, "Regular die: " + result.getRegularValue())
                            || !visibleLabel(view, "Common: " + result.getCommonPathSteps()
                                    + "    Home: " + result.getHomePathSteps())) return false;
                    if (result.getMultiplierValue() != null) {
                        String name = result.getDifficulty() == Difficulty.MEDIUM ? "Boost" : "UltraBoost";
                        if (!visibleLabel(view, name + ": " + result.getMultiplierValue())) return false;
                    }
                    // End the measurement on the EDT, exactly at synchronous final paint.
                    // Robot.waitForIdle() would include unrelated subsequent events.
                    view.paintImmediately(view.getVisibleRect());
                    paintedAt.set(System.nanoTime());
                    return true;
                });
                long elapsed = paintedAt.get() - start;
                samples[i] = elapsed;
                if (elapsed <= 1_000_000_000L) passed++;
            }
            for (int i = 0; i < samples.length; i++) {
                System.out.printf(Locale.ROOT, "PR-01 roll %d: %.2f ms%n",
                        i + 1, samples[i] / 1_000_000.0);
            }
            long[] sorted = samples.clone();
            Arrays.sort(sorted);
            System.out.printf(Locale.ROOT, "PR-01: %d/100 within 1000 ms; p95: %.2f ms%n",
                    passed, sorted[94] / 1_000_000.0);
            assertTrue(passed >= 95, "Only " + passed + "/100 within 1000 ms.");
        } finally { edt(() -> { controller.abandonGame(); controller.setGameView(null); frame.dispose(); }); }
    }

    private static boolean visibleLabel(GameView view, String text) {
        return find(view, JLabel.class, l -> l.isShowing() && text.equals(l.getText())) != null;
    }
}
