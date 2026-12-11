package Tests;

import Controller.GameController;
import Controller.GameSetupController;
import Controller.GameSetupControllerTestAccess;
import Model.*;
import View.GameSetupView;
import org.junit.jupiter.api.Test;
import javax.swing.SwingWorker;
import javax.swing.SwingUtilities;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class GameSetupPreparationTest {
    private static CountDownLatch completion(SwingWorker<?, ?> worker) {
        CountDownLatch done = new CountDownLatch(1);
        worker.addPropertyChangeListener(e -> {
            if ("state".equals(e.getPropertyName()) && e.getNewValue() == SwingWorker.StateValue.DONE)
                done.countDown();
        });
        return done;
    }
    private static GameSettings settings(String name) {
        return new GameSettings(List.of(new PlayerConfig(name, PlayerColor.RED),
                new PlayerConfig("Bob", PlayerColor.BLUE)), Difficulty.EASY);
    }

    @Test void cancelledPreparationCannotStartGame() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger generated = new AtomicInteger();
        BoardGenerator generator = new BoardGenerator() {
            @Override public Board createBoard(Difficulty difficulty) {
                if (generated.incrementAndGet() == 1) {
                    assertFalse(SwingUtilities.isEventDispatchThread());
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("timeout");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt(); throw new AssertionError(ex);
                    }
                }
                return super.createBoard(difficulty);
            }
        };
        GameController game = new GameController(new Dice(), generator, new MockMoveAvailability(true));
        AtomicInteger navigations = new AtomicInteger();
        GameSetupController setup = edt(() -> {
            GameSetupController controller = new GameSetupController(new GameSetupView(), game, true);
            controller.setOnGameStarted(navigations::incrementAndGet);
            return controller;
        });
        CountDownLatch oldDone = edt(() -> completion(
                GameSetupControllerTestAccess.prepare(setup, settings("Cancelled"))));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            edt(setup::cancelPreparation);
        } finally { release.countDown(); }
        assertTrue(oldDone.await(5, TimeUnit.SECONDS));
        assertNull(edt(game::getGame), "Cancelled preparation committed a game");
        assertEquals(0, navigations.get());

        CountDownLatch newDone = edt(() -> completion(
                GameSetupControllerTestAccess.prepare(setup, settings("New player"))));
        assertTrue(newDone.await(5, TimeUnit.SECONDS));
        assertEquals(1, navigations.get());
        assertEquals("New player", edt(() -> game.getGame().getPlayers().get(0).getName()));
        edt(game::abandonGame);
    }
}
