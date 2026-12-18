package Tests;

import Model.*;
import Controller.*;
import View.*;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Component-level navigation and regression tests for the Iteration 3 screens. */
class FinalNavigationSystemTest {
    @Test void allStartActionsConnected() throws Exception {
        edt(() -> {
            StartView view = new StartView();
            AtomicInteger count = new AtomicInteger();
            view.setNewGameAction(count::incrementAndGet);
            view.setHistoryAction(count::incrementAndGet);
            view.setAdminAction(count::incrementAndGet);
            for (String name : List.of("New Game", "Game History", "Question Management")) {
                assertTrue(button(view, name).isEnabled());
                button(view, name).doClick();
            }
            assertEquals(3, count.get());
        });
    }
    @Test void setupBackWorks() throws Exception {
        edt(() -> {
            GameSetupView view = new GameSetupView();
            AtomicInteger calls = new AtomicInteger();
            view.setBackAction(calls::incrementAndGet);
            view.setBusy(true);
            assertFalse(button(view, "START GAME").isEnabled());
            button(view, "BACK").doClick();
            assertEquals(1, calls.get());
            view.setBusy(false);
            assertTrue(button(view, "START GAME").isEnabled());
        });
    }
    @Test void invalidSetupDoesNotStart() throws Exception {
        edt(() -> {
            GameSetupView view = new GameSetupView();
            // Actual user field; no direct GameController change.
            JTextField name = find(view, JTextField.class, x -> true);
            name.setText("");
            GameController game = new GameController(new Dice(), new BoardGenerator(), new MockMoveAvailability(true));
            GameSetupController setup = new GameSetupController(view, game, true);
            AtomicInteger navigations = new AtomicInteger();
            setup.setOnGameStarted(navigations::incrementAndGet);
            setup.handleStartGame();
            assertNull(game.getGame());
            assertEquals(0, navigations.get());
        });
    }
    @Test void managementRequiresLogin() throws Exception {
        var auth = auth();
        var bank = new MemoryRepository();
        edt(() -> {
            QuestionAdminController controller = new QuestionAdminController(
                    new QuestionAdminService(bank, auth), auth, new AdminLoginView(), new QuestionAdminView());
            controller.handleAddQuestion(question(3));
            assertEquals(0, bank.reads);
            assertEquals(0, bank.writes);
        });
    }
    @Test void resultViewDisplaysSaveErrorWithoutHidingRanking() throws Exception {
        edt(() -> {
            GameView view = new GameView();
            view.showGameResult(result());
            view.showSaveError("Test storage failure");
            assertTrue(view.isResultDisplayed());
            assertFalse(view.isSavePending());
            assertNotNull(find(view, JLabel.class, l -> l.getText().contains("Test storage failure")));
            assertNotNull(find(view, JTextArea.class, area -> area.getText().contains("Winner: Alice")));
        });
    }
    @Test void newGameClearsOldEventsAndTimers() throws Exception {
        edt(() -> {
            GameController game = new GameController(new Dice(), new BoardGenerator(), new MockMoveAvailability(true));
            GameView view = new GameView();
            game.setGameView(view);
            game.setStateChangedAction(() -> {
                if (game.getGame() != null) view.onGameStateChanged(game.getGame());
            });
            GameSettings settings = new GameSettings(List.of(
                    new PlayerConfig("Alice", PlayerColor.RED),
                    new PlayerConfig("Bob", PlayerColor.BLUE)), Difficulty.EASY);
            game.startGame(settings);
            Game old = game.getGame();
            view.showGameResult(result());
            view.showSaveSuccess();
            assertTrue(game.tryAbandonGame());
            assertNull(game.getGame());
            game.startGame(settings);
            assertNotSame(old, game.getGame());
            assertFalse(view.isResultDisplayed());
            assertFalse(view.isSavePending());
            assertNull(game.getGame().getCurrentRoll());
            view.endGameDisplay();
            game.setGameView(null);
        });
    }
    @Test void allRequiredScreenComponentsExist() throws Exception {
        edt(() -> {
            assertNotNull(button(new StartView(), "New Game"));
            assertNotNull(button(new GameSetupView(), "START GAME"));
            assertNotNull(button(new GameView(), "ROLL DICE"));
            assertNotNull(new AdminLoginView());
            assertNotNull(button(new QuestionAdminView(), "Logout"));
            assertNotNull(button(new GameHistoryView(), "Back"));
        });
    }
}
