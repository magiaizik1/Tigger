package Controller;

import Model.BoardGenerator;
import Model.Dice;
import Model.Difficulty;
import Model.Game;
import Model.GameHistoryRepository;
import Model.GameResult;
import Model.GameSettings;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.PlayerConfig;
import Model.StorageException;
import Model.Token;
import Model.TurnPhase;
import View.GameView;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the actual departure gate used by Main for all game exit paths. */
class MainExitGuardTest {

    @Test
    void pendingSaveBlocksExitEvenAfterConfirmation() throws Exception {
        CountDownLatch appendStarted = new CountDownLatch(1);
        CountDownLatch releaseAppend = new CountDownLatch(1);
        CountDownLatch saveDisplayed = new CountDownLatch(1);
        AtomicInteger appends = new AtomicInteger();
        AtomicInteger departures = new AtomicInteger();

        GameHistoryRepository repository = new GameHistoryRepository() {
            @Override public List<GameResult> loadAll() { return List.of(); }

            @Override public void append(GameResult result) {
                appends.incrementAndGet();
                appendStarted.countDown();
                try {
                    if (!releaseAppend.await(10, TimeUnit.SECONDS)) {
                        throw new StorageException("Test timed out waiting to complete append");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new StorageException("Test append interrupted", ex);
                }
            }
        };

        GameView view = edt(() -> new GameView() {
            @Override public void showSaveSuccess() {
                super.showSaveSuccess();
                saveDisplayed.countDown();
            }
        });
        GameController controller = edt(() -> {
            GameController c = newController();
            c.setGameView(view);
            c.setGameHistoryRepository(repository);
            c.startGame(settings());
            return c;
        });

        try {
            Game finished = edt(() -> {
                Game game = controller.getGame();
                Player winner = game.getCurrentPlayer();
                winner.getTokens().forEach(Token::finish);
                game.registerFinishedPlayer(winner);
                game.getTurnManager().markGameFinished(game);
                assertTrue(Main.resultSaveInProgress(controller, view));

                // Exit before the result callback must trigger saving, not navigate.
                assertFalse(Main.tryLeaveGame(controller, departures::incrementAndGet));
                assertSame(game, controller.getGame());
                assertEquals(0, departures.get());
                return game;
            });

            assertTrue(appendStarted.await(5, TimeUnit.SECONDS));
            edt(() -> {
                assertTrue(view.isResultDisplayed());
                assertTrue(view.isSavePending());
                assertFalse(Main.tryLeaveGame(controller, departures::incrementAndGet));
                assertSame(finished, controller.getGame());
                assertEquals(0, departures.get());
                return null;
            });

            releaseAppend.countDown();
            assertTrue(saveDisplayed.await(5, TimeUnit.SECONDS));
            edt(() -> {
                assertFalse(Main.resultSaveInProgress(controller, view));
                assertTrue(Main.tryLeaveGame(controller, departures::incrementAndGet));
                assertNull(controller.getGame());
                assertEquals(1, departures.get());
                assertEquals(1, appends.get());
                return null;
            });
        } finally {
            releaseAppend.countDown();
            edt(() -> {
                view.endGameDisplay();
                controller.setGameView(null);
                return null;
            });
        }
    }

    @Test
    void unfinishedGameCanLeaveWithoutSaving() throws Exception {
        edt(() -> {
            GameController controller = newController();
            AtomicInteger appends = new AtomicInteger();
            AtomicInteger departures = new AtomicInteger();
            controller.setGameHistoryRepository(new GameHistoryRepository() {
                @Override public List<GameResult> loadAll() { return List.of(); }
                @Override public void append(GameResult result) { appends.incrementAndGet(); }
            });
            controller.startGame(settings());
            assertFalse(controller.getGame().isFinished());
            assertTrue(Main.tryLeaveGame(controller, departures::incrementAndGet));
            assertNull(controller.getGame());
            assertEquals(1, departures.get());
            assertEquals(0, appends.get());
            return null;
        });
    }

    @Test
    void finishedGameWithoutPresentedResultBlocksExitFeedback() {
        assertFalse(Main.resultSaveInProgress(TurnPhase.WAITING_FOR_ROLL, false, false));
        assertTrue(Main.resultSaveInProgress(TurnPhase.GAME_FINISHED, false, false));
        assertTrue(Main.resultSaveInProgress(TurnPhase.GAME_FINISHED, true, true));
        assertFalse(Main.resultSaveInProgress(TurnPhase.GAME_FINISHED, true, false));
        assertFalse(Main.resultSaveInProgress((TurnPhase) null, false, false));
    }

    private static GameController newController() {
        return new GameController(new Dice(), new BoardGenerator(), new MockMoveAvailability(true));
    }

    private static GameSettings settings() {
        return new GameSettings(List.of(
                new PlayerConfig("Alice", PlayerColor.RED),
                new PlayerConfig("Bob", PlayerColor.BLUE)), Difficulty.EASY);
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
