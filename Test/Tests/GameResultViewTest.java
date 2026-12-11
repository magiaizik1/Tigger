package Tests;

import Model.*;
import View.GameView;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class GameResultViewTest {
    @Test void finishedGameDisablesControlsAndStopsTimer() throws Exception {
        edt(() -> {
            GameView view = new GameView();
            view.setRollAction(() -> fail("Roll after finish"));
            view.setRollEnabled(true);
            view.setTokenSelectionEnabled(true);
            AtomicInteger timerReads = new AtomicInteger();
            view.startDisplayTimer(() -> timerReads.incrementAndGet());
            view.showGameResult(result());
            view.setRollEnabled(true); // late UI update must not reenable actions
            view.setTokenSelectionEnabled(true);
            assertFalse(view.getBoardView().isEnabled());
            assertTrue(view.isResultDisplayed());
            assertTrue(view.isSavePending());
            assertEquals(1, timerReads.get());
            view.endGameDisplay();
        });
    }
    @Test void runningTimerActuallyStopsWhenResultsAppear() throws Exception {
        CountDownLatch firstTick = new CountDownLatch(1);
        CountDownLatch unexpectedTick = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
        // Make the timer active even under headless JUnit, without creating a JFrame.
        GameView view = edt(() -> new GameView() {
            @Override public boolean isShowing() { return true; }
        });
        try {
            edt(() -> view.startDisplayTimer(() -> {
                int count = reads.incrementAndGet();
                if (count >= 3) firstTick.countDown();
                if (finished.get()) unexpectedTick.countDown();
                return count;
            }));
            assertTrue(firstTick.await(5, TimeUnit.SECONDS), "Timer never ticked");
            edt(() -> {
                view.showGameResult(result());
                finished.set(true);
            });
            int readsAtFinish = reads.get();
            assertFalse(unexpectedTick.await(1200, TimeUnit.MILLISECONDS));
            assertEquals(readsAtFinish, reads.get());
        } finally {
            edt(view::endGameDisplay);
        }
    }

    @Test void resultScreenSurvivesSaveError() throws Exception {
        edt(() -> {
            GameView view = new GameView();
            AtomicInteger exits = new AtomicInteger();
            view.setReturnToMenuAction(exits::incrementAndGet);
            view.showGameResult(result());
            JButton back = button(view, "Return to menu");
            assertFalse(back.isEnabled());
            view.showSaveError("Disk unavailable");
            assertTrue(view.isResultDisplayed());
            assertFalse(view.isSavePending());
            JTextArea content = find(view, JTextArea.class, a -> a.getText().contains("Winner: Alice"));
            assertNotNull(content);
            assertTrue(content.getText().contains("2. Bob"));
            assertTrue(content.getText().contains("00:01:15"));
            assertTrue(content.getText().contains("MEDIUM"));
            assertNotNull(find(view, JLabel.class, l -> l.getText().contains("Disk unavailable")));
            back.doClick();
            assertEquals(1, exits.get());
            view.resetResultDisplay();
            assertFalse(view.isResultDisplayed());
        });
    }
}
