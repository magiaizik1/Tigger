package Controller;

import Model.*;
import Model.BonusContracts.*;
import View.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Exercises the production bonus window, not the legacy composition test hook. */
class MainBonusIntegrationTest {
    @TempDir Path root;

    @Test void desktopStartMenuLaunchesEngineAndDurableResume() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Desktop required");
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var bonus = new Main.DesktopBonus(questions, history, CourseCorpus.loadBundled(), root);
        var application = edt(() -> Main.openBonusApplication(questions, history, null, bonus));
        JFrame frame = application.frame();
        GameController controller = application.controller();
        try {
            edt(() -> {
                var start = find(frame, StartView.class);
                assertTrue(start.isShowing());
                button(start, "New Game").doClick(0);
                return null;
            });
            var setup = edt(() -> find(frame, GameSetupView.class));
            await(() -> setup.isShowing() && button(setup, "START GAME").isEnabled());
            edt(() -> {
                List<JTextField> names = descendants(setup, JTextField.class);
                assertTrue(names.size() >= 2);
                names.get(0).setText("Alice"); names.get(1).setText("Bob");
                button(setup, "START GAME").doClick(0);
                return null;
            });
            var game = edt(() -> find(frame, GameView.class));
            await(() -> controller.bonusSnapshot() != null && game.isShowing());
            UUID id = edt(() -> controller.bonusSnapshot().gameId());
            await(() -> bonus.saves.load(id).isPresent() && !game.isSavePending());
            edt(() -> {
                assertNull(controller.getGame());
                assertEquals(2, controller.bonusSnapshot().players().size());
                assertTrue(button(game, "Pause").isEnabled());
                button(game, "Pause").doClick(0);
                assertTrue(controller.bonusSnapshot().paused());
                return null;
            });
            await(() -> !game.isSavePending());
            edt(() -> { button(game, "Leave game").doClick(0); return null; });
            await(() -> controller.bonusSnapshot() == null && find(frame, StartView.class).isShowing());
            edt(() -> {
                var start = find(frame, StartView.class);
                button(start, "Resume Saved Game").doClick(0);
                return null;
            });
            var saved = edt(() -> find(frame, SavedGamesPanel.class));
            await(() -> saved.isShowing() && descendants(saved, JList.class).getFirst().getModel().getSize() == 1);
            edt(() -> { saved.selectGame(id); button(saved, "Resume").doClick(0); return null; });
            await(() -> controller.bonusSnapshot() != null && game.isShowing());
            edt(() -> {
                assertEquals(id, controller.bonusSnapshot().gameId());
                assertTrue(controller.bonusSnapshot().paused());
                assertTrue(button(game, "Resume").isEnabled());
                return null;
            });
        } finally {
            edt(() -> { bonus.close(); frame.dispose(); return null; });
        }
    }

    private static JButton button(Container root, String label) {
        return descendants(root, JButton.class).stream().filter(b -> label.equals(b.getText())).findFirst().orElseThrow();
    }
    private static <T extends Component> T find(Container root, Class<T> type) {
        return descendants(root, type).stream().findFirst().orElseThrow();
    }
    private static <T extends Component> List<T> descendants(Container root, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component component : root.getComponents()) {
            if (type.isInstance(component)) result.add(type.cast(component));
            if (component instanceof Container nested) result.addAll(descendants(nested, type));
        }
        return result;
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (edt(condition::getAsBoolean)) return;
            Thread.sleep(25);
        }
        fail("UI did not reach expected state");
    }
    private static <T> T edt(Callable<T> action) throws Exception {
        return GameControllerBonusTest.edt(action);
    }
}
