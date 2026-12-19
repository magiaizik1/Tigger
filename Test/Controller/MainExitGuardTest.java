package Controller;

import Model.AdminAuthConfig;
import Model.CsvGameHistoryRepository;
import Model.SqliteQuestionRepository;
import Model.Board;
import Model.BoardGenerator;
import Model.BoardPath;
import Model.BoardPosition;
import Model.DiceRollResult;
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
import Model.Question;
import Model.StorageException;
import Model.Token;
import Model.TurnPhase;
import View.AdminLoginView;
import View.GameHistoryView;
import View.GameView;
import View.GameSetupView;
import View.QuestionAdminView;
import View.StartView;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.ZoneOffset;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.WindowEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.Timer;
import org.junit.jupiter.api.Tag;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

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

    @Test
    @Tag("desktop")
    void productionReturnToMenuWaitsForSave() throws Exception {
        exerciseProductionExit(false);
    }

    @Test
    @Tag("desktop")
    void productionWindowCloseWaitsForSave() throws Exception {
        exerciseProductionExit(true);
    }

    @Test
    @Tag("desktop")
    void productionMenuRoutesAndCancelledLogin(@TempDir Path temp) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a graphical desktop.");
        Path config = temp.resolve("admin.properties");
        AdminAuthConfig.initialize(config, "test-only-password".toCharArray());
        var auth = AdminAuthConfig.load(config).orElseThrow();
        var bank = new SqliteQuestionRepository(temp.resolve("bank.db"));
        var history = new CsvGameHistoryRepository(temp.resolve("games.csv"), ZoneOffset.UTC);
        JFrame frame = edt(() -> Main.openApplication(bank, history, auth, new Dice()).frame());
        try {
            edt(() -> {
                StartView start = component(frame, StartView.class);
                assertScreen(frame, StartView.class);
                button(start, "Game History").doClick(0);
                assertScreen(frame, GameHistoryView.class);
                button(component(frame, GameHistoryView.class), "Back").doClick(0);
                assertScreen(frame, StartView.class);
                button(start, "Question Management").doClick(0);
                assertScreen(frame, AdminLoginView.class);
                AdminLoginView login = component(frame, AdminLoginView.class);
                JPasswordField password = component(login, JPasswordField.class);
                password.setText("test-only-password");
                button(login, "LOGIN").doClick(0);
                assertFalse(password.isEnabled());
                button(login, "CANCEL").doClick(0);
                assertScreen(frame, StartView.class);

                // The next login goes through the same serialized authentication path.
                button(start, "Question Management").doClick(0);
                assertEquals(0, password.getPassword().length);
                password.setText("wrong-password");
                button(login, "LOGIN").doClick(0);
                return null;
            });
            awaitEdt(() -> components(component(frame, AdminLoginView.class), JLabel.class)
                    .stream().anyMatch(label -> label.getText() != null
                            && label.getText().startsWith("Login failed")));
            edt(() -> {
                assertScreen(frame, AdminLoginView.class);
                button(component(frame, AdminLoginView.class), "CANCEL").doClick(0);
                assertScreen(frame, StartView.class);
                button(component(frame, StartView.class), "New Game").doClick(0);
                assertScreen(frame, GameSetupView.class);
                button(component(frame, GameSetupView.class), "BACK").doClick(0);
                assertScreen(frame, StartView.class);
                return null;
            });
        } finally {
            edt(() -> {
                frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
                frame.dispose();
                return null;
            });
        }
    }

    @Test
    @Tag("desktop")
    void firstRunCreatesConfigurationAndShowsLoginWithoutRestart(@TempDir Path temp) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a graphical desktop.");
        String previous = System.getProperty("tigger.dataDir");
        System.setProperty("tigger.dataDir", temp.toString());
        Path config = temp.resolve("admin.properties");
        JFrame frame = null;
        try {
            var bank = new SqliteQuestionRepository(temp.resolve("bank.db"));
            bank.initializeIfFirstRun(List.of(new Question(1, "Test question?",
                    List.of("A", "B", "C", "D"), 0, Difficulty.EASY)));
            var history = new CsvGameHistoryRepository(temp.resolve("games.csv"), ZoneOffset.UTC);
            JFrame appFrame = edt(() -> Main.openApplication(bank, history, Main.loadAdminAuth(),
                    new Dice()).frame());
            frame = appFrame;
            edt(() -> {
                assertScreen(appFrame, StartView.class);
                respondToSetup(appFrame, null);
                assertScreen(appFrame, StartView.class);
                assertFalse(Files.exists(config));

                respondToSetup(appFrame, "test-only-password");
                assertScreen(appFrame, AdminLoginView.class);
                assertTrue(Files.isRegularFile(config));
                assertFalse(Files.readString(config).contains("test-only-password"));
                AdminLoginView login = component(appFrame, AdminLoginView.class);
                component(login, JPasswordField.class).setText("wrong-password");
                button(login, "LOGIN").doClick(0);
                return null;
            });
            awaitEdt(() -> components(component(appFrame, AdminLoginView.class), JLabel.class)
                    .stream().anyMatch(label -> label.getText() != null
                            && label.getText().startsWith("Login failed")));
            edt(() -> {
                assertScreen(appFrame, AdminLoginView.class);
                AdminLoginView login = component(appFrame, AdminLoginView.class);
                component(login, JPasswordField.class).setText("test-only-password");
                button(login, "LOGIN").doClick(0);
                return null;
            });
            awaitEdt(() -> component(appFrame, QuestionAdminView.class).isShowing()
                    && component(component(appFrame, QuestionAdminView.class),
                            javax.swing.JTable.class).getRowCount() == 1);
            edt(() -> {
                button(component(appFrame, QuestionAdminView.class), "Logout").doClick(0);
                assertScreen(appFrame, StartView.class);
                Timer unexpected = new Timer(25, event -> {
                    for (Window window : Window.getWindows()) {
                        if (window instanceof JDialog dialog && dialog.getOwner() == appFrame
                                && dialog.isShowing()) dialog.dispose();
                    }
                });
                unexpected.start();
                try {
                    button(component(appFrame, StartView.class), "Question Management").doClick(0);
                } finally {
                    unexpected.stop();
                }
                assertScreen(appFrame, AdminLoginView.class);
                return null;
            });
            assertTrue(AdminAuthConfig.load(config).isPresent());
        } finally {
            JFrame opened = frame;
            if (opened != null) edt(() -> { opened.dispose(); return null; });
            if (previous == null) System.clearProperty("tigger.dataDir");
            else System.setProperty("tigger.dataDir", previous);
        }
    }

    @Test
    @Tag("desktop")
    void invalidExistingAdminConfigurationCannotBeOverwritten(@TempDir Path temp) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a graphical desktop.");
        String previous = System.getProperty("tigger.dataDir");
        System.setProperty("tigger.dataDir", temp.toString());
        Path config = temp.resolve("admin.properties");
        byte[] original = "invalid configuration".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(config, original);
        JFrame frame = null;
        try {
            var bank = new SqliteQuestionRepository(temp.resolve("bank.db"));
            var history = new CsvGameHistoryRepository(temp.resolve("games.csv"), ZoneOffset.UTC);
            JFrame appFrame = edt(() -> Main.openApplication(bank, history, Main.loadAdminAuth(),
                    new Dice()).frame());
            frame = appFrame;
            edt(() -> {
                AtomicBoolean errorSeen = new AtomicBoolean();
                Timer dismiss = new Timer(25, event -> {
                    for (Window window : Window.getWindows()) {
                        if (window instanceof JDialog dialog && dialog.getOwner() == appFrame
                                && dialog.isShowing()) {
                            var fields = components(dialog, JPasswordField.class);
                            if (fields.isEmpty()) errorSeen.set(true);
                            dialog.dispose();
                        }
                    }
                });
                dismiss.start();
                try {
                    button(component(appFrame, StartView.class), "Question Management").doClick(0);
                } finally {
                    dismiss.stop();
                }
                assertTrue(errorSeen.get(), "An existing invalid configuration must show an error, not setup");
                assertScreen(appFrame, StartView.class);
                return null;
            });
            assertArrayEquals(original, Files.readAllBytes(config));
        } finally {
            JFrame opened = frame;
            if (opened != null) edt(() -> { opened.dispose(); return null; });
            if (previous == null) System.clearProperty("tigger.dataDir");
            else System.setProperty("tigger.dataDir", previous);
        }
    }

    /** Respond to the real modal setup form from the EDT's nested event loop. */
    private static void respondToSetup(JFrame frame, String password) {
        AtomicBoolean answered = new AtomicBoolean();
        Timer responder = new Timer(25, event -> {
            for (Window window : Window.getWindows()) {
                if (!(window instanceof JDialog dialog) || dialog.getOwner() != frame
                        || !dialog.isShowing()) continue;
                var fields = components(dialog, JPasswordField.class);
                if (fields.size() == 2 && answered.compareAndSet(false, true)) {
                    if (password != null) fields.forEach(field -> field.setText(password));
                    component(dialog, JOptionPane.class).setValue(password == null
                            ? JOptionPane.CANCEL_OPTION : JOptionPane.OK_OPTION);
                }
            }
        });
        Timer timeout = new Timer(10_000, event -> {
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.getOwner() == frame
                        && dialog.isShowing()) dialog.dispose();
            }
        });
        timeout.setRepeats(false);
        responder.start();
        timeout.start();
        try {
            button(component(frame, StartView.class), "Question Management").doClick(0);
        } finally {
            responder.stop();
            timeout.stop();
        }
        assertTrue(answered.get(), "The real two-field setup dialog must be displayed");
    }

    private static void assertScreen(JFrame frame, Class<?> expected) {
        var visible = java.util.Arrays.stream(frame.getContentPane().getComponents())
                .filter(Component::isShowing).toList();
        assertEquals(1, visible.size());
        assertInstanceOf(expected, visible.getFirst());
    }

    @Test
    void compactHardBoardUsesOwnerNumbersAndHonorsSelectionGate() throws Exception {
        edt(() -> {
            GameView view = new GameView();
            view.setSize(800, 680);
            Board board = new BoardGenerator().createBoard(Difficulty.HARD);
            view.setBoard(board);
            Player player = new Player("<html>דנה", PlayerColor.BLUE, 9);
            for (Token token : player.getTokens()) {
                token.enterCommonPath(board.getStartPosition(player.getColor()));
            }
            view.setTokens(player.getTokens());
            view.setCurrentPlayer(player);
            view.doLayout();
            view.getBoardView().getParent().doLayout();
            assertTrue(view.getBoardView().getWidth() > 300);
            JLabel turn = components(view, JLabel.class).stream()
                    .filter(l -> "<html>דנה's turn".equals(l.getText())).findFirst().orElseThrow();
            assertNull(turn.getClientProperty("html"));
            List<Integer> choices = new java.util.ArrayList<>();
            view.setTokenSelectionAction(choices::add);
            view.setTokenSelectionEnabled(true);
            for (int i = 1; i <= 4; i++) button(view, String.valueOf(i)).doClick(0);
            assertEquals(List.of(9, 10, 11, 12), choices);
            player.getTokens().getFirst().finish();
            view.setTokenSelectionEnabled(true);
            assertFalse(button(view, "1").isEnabled());
            view.setTokenSelectionEnabled(false);
            button(view, "2").doClick(0);
            assertEquals(4, choices.size());
            view.setBoard(new BoardGenerator().createBoard(Difficulty.EASY));
            assertFalse(button(view, "2").getParent().isVisible());
            return null;
        });
    }

    private void exerciseProductionExit(boolean closeAfterSave) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a graphical desktop.");
        CountDownLatch appendStarted = new CountDownLatch(1);
        CountDownLatch releaseAppend = new CountDownLatch(1);
        AtomicInteger appends = new AtomicInteger();
        GameHistoryRepository history = new GameHistoryRepository() {
            @Override public List<GameResult> loadAll() { return List.of(); }
            @Override public void append(GameResult result) {
                appends.incrementAndGet();
                appendStarted.countDown();
                try {
                    if (!releaseAppend.await(15, TimeUnit.SECONDS)) {
                        throw new StorageException("Test append timed out");
                    }
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new StorageException("Test append interrupted", failure);
                }
            }
        };
        Dice dice = new Dice() {
            @Override public DiceRollResult roll(Difficulty difficulty) {
                return new DiceRollResult(difficulty, 1, null);
            }
        };
        Main.ApplicationWindow application = edt(() -> MainTestAccess.open(history, dice));
        JFrame frame = application.frame();
        GameController controller = application.controller();
        try {
            GameView view = edt(() -> {
                button(frame, "New Game").doClick(0);
                GameSetupView setup = component(frame, GameSetupView.class);
                assertTrue(setup.isShowing());
                List<JTextField> fields = components(setup, JTextField.class);
                assertEquals(2, fields.size());
                fields.get(0).setText("Alice");
                fields.get(1).setText("Bob");
                button(setup, "START GAME").doClick(0);
                return component(frame, GameView.class);
            });
            awaitEdt(() -> controller.getGame() != null && view.isShowing());

            Game finished = edt(() -> {
                Game game = controller.getGame();
                Player active = game.getCurrentPlayer();
                active.getTokens().subList(1, 4).forEach(Token::finish);
                Token last = active.getTokens().getFirst();
                last.enterHomePath(new BoardPosition(BoardPath.homeId(active.getColor()), 4));
                controller.handleDiceRoll();
                assertEquals(TurnPhase.WAITING_FOR_SELECTION, game.getTurnManager().getPhase());
                controller.handleTokenSelection(last.getId());
                return game;
            });
            assertTrue(appendStarted.await(5, TimeUnit.SECONDS));
            edt(() -> {
                assertTrue(finished.isFinished());
                assertTrue(view.isResultDisplayed());
                assertTrue(view.isSavePending());
                JButton menu = button(view, "Return to menu");
                assertTrue(menu.isShowing());
                assertFalse(menu.isEnabled(), "Return to menu must be disabled while saving");
                menu.doClick(0);
                assertSame(finished, controller.getGame());
                assertTrue(view.isShowing());

                // Dispatch the real window event; close its informational modal
                // through the EDT's nested event loop, not by bypassing Main.
                AtomicBoolean dialogSeen = new AtomicBoolean();
                Timer dismiss = new Timer(25, event -> {
                    for (Window window : Window.getWindows()) {
                        if (window instanceof JDialog dialog && dialog.getOwner() == frame
                                && dialog.isShowing()) {
                            dialogSeen.set(true);
                            dialog.dispose();
                        }
                    }
                });
                dismiss.start();
                try {
                    frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
                } finally {
                    dismiss.stop();
                }
                assertTrue(dialogSeen.get(), "The real window-close path must show save feedback");
                assertTrue(frame.isDisplayable());
                assertSame(finished, controller.getGame());
                assertTrue(view.isShowing());
                return null;
            });
            releaseAppend.countDown();
            awaitEdt(() -> view.isResultDisplayed() && !view.isSavePending());

            edt(() -> {
                assertEquals(1, appends.get());
                if (closeAfterSave) {
                    frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
                    assertFalse(frame.isDisplayable());
                } else {
                    JButton menu = button(view, "Return to menu");
                    assertTrue(menu.isEnabled());
                    menu.doClick(0);
                    assertTrue(component(frame, StartView.class).isShowing());
                    assertFalse(view.isShowing());
                }
                assertNull(controller.getGame());
                return null;
            });
            if (!closeAfterSave) {
                edt(() -> {
                    button(component(frame, StartView.class), "New Game").doClick(0);
                    button(component(frame, GameSetupView.class), "START GAME").doClick(0);
                    return null;
                });
                awaitEdt(() -> controller.getGame() != null && view.isShowing());
                edt(() -> {
                    Game next = controller.getGame();
                    assertNotEquals(finished.getGameId(), next.getGameId());
                    assertFalse(next.getStartTime().isBefore(finished.getEndTime()));
                    assertNull(next.getCurrentRoll());
                    assertFalse(view.isResultDisplayed());
                    assertTrue(controller.tryAbandonGame());
                    view.endGameDisplay();
                    return null;
                });
            }
        } finally {
            releaseAppend.countDown();
            edt(() -> {
                controller.setGameView(null);
                frame.dispose();
                return null;
            });
        }
    }

    private static void awaitEdt(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (!edt(condition::getAsBoolean)) {
            if (System.nanoTime() >= deadline) fail("Timed out waiting for GUI state");
            Thread.sleep(10);
        }
    }

    private static JButton button(Container root, String text) {
        return components(root, JButton.class).stream()
                .filter(b -> text.equals(b.getText())).findFirst()
                .orElseThrow(() -> new AssertionError("Missing button: " + text));
    }

    private static <T extends Component> T component(Container root, Class<T> type) {
        return components(root, type).stream().findFirst()
                .orElseThrow(() -> new AssertionError("Missing component: " + type.getName()));
    }

    private static <T extends Component> List<T> components(Container root, Class<T> type) {
        List<T> found = new java.util.ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) found.add(type.cast(child));
            if (child instanceof Container nested) found.addAll(components(nested, type));
        }
        return found;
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
