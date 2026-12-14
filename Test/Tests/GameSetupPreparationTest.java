package Tests;

import Controller.GameController;
import Controller.QuestionController;
import Controller.GameSetupController;
import Controller.GameSetupControllerTestAccess;
import Model.*;
import View.GameSetupView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.util.Random;
import java.util.stream.IntStream;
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

    @Test void rejectInvisibleNamesBeforeStartingPreparation() throws Exception {
        edt(() -> {
            GameSetupView view = new GameSetupView();
            GameController game = new GameController(new Dice(), new BoardGenerator(),
                    new MockMoveAvailability(true));
            new GameSetupController(view, game, true);
            playerField(view, 2).setText("דנה");
            for (String blank : List.of(" ", "\u00a0", "\u2003", " \u2003\u00a0 ")) {
                playerField(view, 1).setText(blank);
                button(view, "START GAME").doClick(0);
                assertNotNull(find(view, JLabel.class, l -> "Player name cannot be empty.".equals(l.getText())));
                assertTrue(button(view, "START GAME").isEnabled());
                assertNull(game.getGame());
            }
            playerField(view, 1).setText("דנה");
            new GameSettings(view.getPlayerConfigs(), Difficulty.EASY).validate();
        });
    }

    private static JTextField playerField(GameSetupView view, int number) {
        return find(view, JTextField.class, field -> ("Player " + number + " name")
                .equals(field.getAccessibleContext().getAccessibleName()));
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void retryOnSameFormAfterBankFailureOrSkipBankOnEasy(Difficulty level) throws Exception {
        AtomicInteger reads = new AtomicInteger();
        QuestionRepository bank = new QuestionRepository() {
            @Override public List<Question> loadAll() {
                if (reads.incrementAndGet() == 1) throw new StorageException("Bank unavailable");
                return IntStream.rangeClosed(1, 30).mapToObj(id -> new Question(id,
                        "Question " + id, List.of("A", "B", "C", "D"), 0,
                        Difficulty.values()[id % 3])).toList();
            }
            @Override public void saveAll(List<Question> questions) { fail("Unexpected write"); }
        };
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        MovementService moves = new MovementService(routes, blocks, new CaptureService());
        QuestionService questions = new QuestionService(bank, new Random(1));
        LandingResolver resolver = new LandingResolver(moves, questions,
                new SurpriseService(new Random(2), moves), routes, blocks);
        GameController game = new GameController(new Dice(), new BoardGenerator(), moves);
        AtomicInteger starts = new AtomicInteger();
        GameSetupView view = edt(() -> {
            game.configureIteration2(moves, resolver, questions);
            game.setQuestionController(new QuestionController(resolver, new JPanel(), () -> 1,
                    game::handleResolutionProduced, game::handleLandingResolution,
                    game::handleSpecialSelection, game::handleEventError, game::abandonGame));
            GameSetupView form = new GameSetupView();
            GameSetupController setup = new GameSetupController(form, game, true);
            setup.setOnGameStarted(starts::incrementAndGet);
            playerField(form, 1).setText("דנה");
            playerField(form, 2).setText("Bob");
            find(form, JComboBox.class, box -> box.getSelectedItem() instanceof Difficulty)
                    .setSelectedItem(level);
            button(form, "START GAME").doClick(0);
            return form;
        });
        try {
            if (level != Difficulty.EASY) {
                await(() -> find(view, JLabel.class, l -> "Bank unavailable".equals(l.getText())) != null);
                edt(() -> {
                    assertNull(game.getGame());
                    assertEquals(0, starts.get());
                    assertEquals(level, view.getSelectedDifficulty());
                    assertEquals("דנה", playerField(view, 1).getText());
                    JButton retry = button(view, "START GAME");
                    assertTrue(retry.isEnabled());
                    retry.doClick(0);
                    retry.doClick(0); // busy while the second attempt is in flight
                });
            }
            await(() -> game.getGame() != null);
            assertEquals(1, starts.get());
            assertEquals(level == Difficulty.EASY ? 0 : 2, reads.get());
            assertEquals(level, edt(() -> game.getGame().getDifficulty()));
            assertNull(edt(() -> find(view, JLabel.class, l -> "Bank unavailable".equals(l.getText()))));
        } finally {
            edt(game::abandonGame);
        }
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
