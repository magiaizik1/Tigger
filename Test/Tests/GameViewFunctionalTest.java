package Tests;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;
import View.GameView;

/** Visible feedback and action availability through public Swing behavior. */
class GameViewFunctionalTest {

    @Test
    void enabledAndDisabledTokenSelectionForwardTheExactIdThroughGameView()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            Board board = TestBoards.create(Difficulty.MEDIUM);

            Player red = new Player("Red", PlayerColor.RED, 1);
            Token selectedToken = red.getTokens().get(2);

            selectedToken.enterHomePath(
                    new BoardPosition(
                            BoardPath.homeId(PlayerColor.RED), 2));

            view.setBoard(board);
            view.setTokens(List.of(selectedToken));

            BoardView boardView =
                    components(view, BoardView.class).get(0);

            boardView.setSize(640, 640);

            BufferedImage image = new BufferedImage(
                    640, 640, BufferedImage.TYPE_INT_ARGB);

            Graphics2D graphics = image.createGraphics();

            try {
                boardView.paint(graphics);
            } finally {
                graphics.dispose();
            }

            AtomicInteger id = new AtomicInteger(-1);
            AtomicInteger calls = new AtomicInteger();

            view.setTokenSelectionAction(tokenId -> {
                id.set(tokenId);
                calls.incrementAndGet();
            });

            view.setTokenSelectionEnabled(true);

            Point found = null;

            for (int y = 4; y < 640 && found == null; y += 8) {
                for (int x = 4; x < 640; x += 8) {
                    boardView.dispatchEvent(
                            new MouseEvent(
                                    boardView,
                                    MouseEvent.MOUSE_CLICKED,
                                    0, 0, x, y, 1, false,
                                    MouseEvent.BUTTON1));

                    if (id.get() >= 0) {
                        found = new Point(x, y);
                        break;
                    }
                }
            }

            assertNotNull(found);
            assertEquals(selectedToken.getId(), id.get());
            assertEquals(1, calls.get());

            view.setTokenSelectionEnabled(false);

            boardView.dispatchEvent(
                    new MouseEvent(
                            boardView,
                            MouseEvent.MOUSE_CLICKED,
                            0, 0,
                            found.x, found.y,
                            1, false,
                            MouseEvent.BUTTON1));

            assertEquals(1, calls.get());

            view.setTokenSelectionEnabled(true);

            boardView.dispatchEvent(
                    new MouseEvent(
                            boardView,
                            MouseEvent.MOUSE_CLICKED,
                            0, 0,
                            found.x, found.y,
                            1, false,
                            MouseEvent.BUTTON1));

            assertEquals(2, calls.get());
        });
    }

    /** I2-M4: ordinary dice values, including zero common movement. */
    @Test
    void ordinaryDiceShowAllMeaningfulValuesForEveryDifficulty()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty difficulty : Difficulty.values()) {
                GameView view = new GameView();
                view.setBoard(TestBoards.create(difficulty));

                Integer multiplier =
                        difficulty == Difficulty.EASY ? null : 3;

                view.showDiceResult(
                        new DiceRollResult(difficulty, 2, multiplier));

                assertTrue(
                        labels(view).contains("Regular die: 2"));

                assertTrue(
                        labels(view).contains(
                                "Common: "
                                        + (difficulty == Difficulty.EASY
                                                ? 2 : 4)
                                        + " Home: 2"));

                if (difficulty != Difficulty.EASY) {
                    assertTrue(
                            components(view, JLabel.class).stream()
                                    .anyMatch(label ->
                                            label.isVisible()
                                                    && label.getText() != null
                                                    && label.getText().matches(
                                                            ".*(?:Boost|UltraBoost|Special die):\\s*3")));

                    view.showDiceResult(
                            new DiceRollResult(difficulty, 2, 1));

                    assertTrue(
                            labels(view).contains("Common: 0 Home: 2"));
                }
            }
        });
    }

    @Test
    void specialUltraBoostValuesAreVisibleEvenInAnEasyGame()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty difficulty : Difficulty.values()) {
                GameView view = new GameView();
                view.setBoard(TestBoards.create(difficulty));

                view.showDiceResult(
                        new DiceRollResult(
                                difficulty, 3, 5, RollKind.SPECIAL));

                assertTrue(
                        labels(view).contains("Regular die: 3"));

                assertTrue(
                        labels(view).contains("Common: 12 Home: 3"));

                assertTrue(
                        components(view, JLabel.class).stream()
                                .anyMatch(label ->
                                        label.isVisible()
                                                && label.getText() != null
                                                && label.getText().matches(
                                                        ".*:\\s*5")),
                        "I2-M4 / FR-27: the special multiplier must be visible in "
                                + difficulty);
            }
        });
    }

    @Test
    void controllerSuppliedEventLockAndRestorationAffectActualAvailability()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            view.setRollAction(() -> {
            });

            view.setRollEnabled(true);
            assertTrue(rollButton(view).isEnabled());

            view.setRollEnabled(false);
            view.setTokenSelectionEnabled(false);
            view.showMessage("Waiting for a question answer");

            assertFalse(rollButton(view).isEnabled());

            assertFalse(
                    components(view, BoardView.class).get(0).isEnabled());

            assertTrue(
                    components(view, JTextArea.class).stream()
                            .anyMatch(area ->
                                    area.getText().contains(
                                            "Waiting for a question answer")));

            view.setRollEnabled(true);
            assertTrue(rollButton(view).isEnabled());

            view.showMessage("No legal move is available");

            assertTrue(
                    components(view, JTextArea.class).stream()
                            .anyMatch(area ->
                                    area.getText().contains("No legal move")));
        });
    }

    /** A real window is required; the test does not fake isShowing. */
    @Test
    @Tag("desktop")
    void enabledRollInvokesOnlyTheReplacementCallbackOnce()
            throws Exception {

        assumeFalse(
                GraphicsEnvironment.isHeadless(),
                "Requires a real graphical desktop");

        AtomicReference<JFrame> window = new AtomicReference<>();
        AtomicInteger oldCalls = new AtomicInteger();
        AtomicInteger newCalls = new AtomicInteger();
        CountDownLatch complete = new CountDownLatch(1);

        try {
            SwingUtilities.invokeAndWait(() -> {
                GameView view = new GameView();
                JFrame frame = new JFrame();

                window.set(frame);
                frame.setContentPane(view);
                frame.pack();
                frame.setVisible(true);

                view.setRollAction(oldCalls::incrementAndGet);
                view.setRollEnabled(true);

                rollButton(view).doClick(0);

                // Rebinding cancels the old preview and replaces its callback.
                view.setRollAction(() -> {
                    newCalls.incrementAndGet();
                    complete.countDown();
                });

                rollButton(view).doClick(0);

                for (JButton button : components(view, JButton.class)) {
                    button.doClick(0);
                }
            });

            assertTrue(
                    complete.await(4, TimeUnit.SECONDS),
                    "Roll callback did not arrive");

            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, oldCalls.get());
                assertEquals(1, newCalls.get());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (window.get() != null) {
                    window.get().dispose();
                }
            });
        }
    }

    private static <T> List<T> components(
            Container parent,
            Class<T> type) {

        List<T> result = new ArrayList<>();

        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) {
                result.add(type.cast(child));
            }

            if (child instanceof Container nested) {
                result.addAll(components(nested, type));
            }
        }

        return result;
    }

    private static List<String> labels(GameView view) {
        return components(view, JLabel.class).stream()
                .map(label -> label.getText() == null
                        ? ""
                        : label.getText()
                                .replaceAll("\\s+", " ")
                                .trim())
                .toList();
    }

    private static JButton rollButton(GameView view) {
        return components(view, JButton.class).stream()
                .filter(button -> "ROLL DICE".equals(button.getText()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void showsTheCurrentPlayerAndUpdatesItWhenTheTurnChanges()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            view.setCurrentPlayer(
                    new Player("Roni", PlayerColor.RED, 1));

            assertTrue(labels(view).contains("Roni's turn"));
            assertTrue(labels(view).contains("Color: RED"));

            view.setCurrentPlayer(
                    new Player("Magi", PlayerColor.BLUE, 5));

            assertTrue(labels(view).contains("Magi's turn"));
            assertFalse(labels(view).contains("Roni's turn"));
            assertTrue(labels(view).contains("Color: BLUE"));
            assertFalse(labels(view).contains("Color: RED"));

            view.setCurrentPlayer(
                    new Player("Green", PlayerColor.GREEN, 9));

            assertTrue(labels(view).contains("Green's turn"));
            assertTrue(labels(view).contains("Color: GREEN"));
            assertFalse(labels(view).contains("Color: BLUE"));
        });
    }

    @Test
    void displaysSuppliedDiceValuesAndStepsWithoutChangingTheTokens()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            Player player = new Player("Red", PlayerColor.RED, 1);

            view.setTokens(player.getTokens());

            view.showDiceResult(
                    new DiceRollResult(Difficulty.MEDIUM, 3, 3));

            assertTrue(labels(view).contains("Regular die: 3"));
            assertTrue(labels(view).contains("Common: 6 Home: 3"));

            assertTrue(
                    player.getTokens().stream()
                            .allMatch(Token::isInCastle));

            view.showDiceResult(null);

            assertTrue(labels(view).contains("Regular die: -"));
            assertTrue(labels(view).contains("Common: - Home: -"));
        });
    }

    @Test
    void ordinaryRefreshKeepsTheLastDiceResultVisible()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            Board board = new BoardGenerator(
                    new Random(42)).createBoard(Difficulty.HARD);

            view.setBoard(board);

            view.showDiceResult(
                    new DiceRollResult(Difficulty.HARD, 2, 4));

            view.setTokens(
                    new Player("Red", PlayerColor.RED, 1).getTokens());

            view.setBoard(board);
            view.refreshGame();

            assertTrue(labels(view).contains("Regular die: 2"));
            assertTrue(labels(view).contains("Common: 6 Home: 2"));
        });
    }

    @Test
    void rollAvailabilityRequiresBothControllerPermissionAndACallback()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            AtomicInteger calls = new AtomicInteger();

            view.setRollEnabled(true);
            assertFalse(rollButton(view).isEnabled());

            view.setRollAction(calls::incrementAndGet);
            assertTrue(rollButton(view).isEnabled());

            view.setRollEnabled(false);
            rollButton(view).doClick(0);

            assertFalse(rollButton(view).isEnabled());
            assertEquals(0, calls.get());

            view.setRollEnabled(true);
            view.setRollAction(null);

            assertFalse(rollButton(view).isEnabled());
        });
    }

    @Test
    void tokenSelectionAvailabilityFollowsControllerPermission()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            BoardView board =
                    components(view, BoardView.class).get(0);

            view.setTokenSelectionEnabled(false);
            assertFalse(board.isEnabled());

            view.setTokenSelectionEnabled(true);
            assertTrue(board.isEnabled());

            view.setTokenSelectionEnabled(false);
            assertFalse(board.isEnabled());
        });
    }

    @Test
    void elapsedTimeUsesMinuteBoundariesAndDoesNotDisplayNegativeTime()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            long[] seconds = {-1, 0, 59, 60, 61, 3600};

            String[] expected = {
                "Time: 00:00",
                "Time: 00:00",
                "Time: 00:59",
                "Time: 01:00",
                "Time: 01:01",
                "Time: 60:00"
            };

            for (int i = 0; i < seconds.length; i++) {
                view.updateElapsedTime(seconds[i]);
                assertTrue(labels(view).contains(expected[i]));
            }
        });
    }

    @Test
    void feedbackMessagesAreReplacedAndCanBeCleared()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            view.showMessage("Select a token");

            assertTrue(
                    components(view, JTextArea.class).stream()
                            .anyMatch(area ->
                                    "Select a token".equals(area.getText())));

            view.showMessage("Move blocked");

            assertTrue(
                    components(view, JTextArea.class).stream()
                            .anyMatch(area ->
                                    "Move blocked".equals(area.getText())));

            assertTrue(
                    components(view, JTextArea.class).stream()
                            .noneMatch(area ->
                                    "Select a token".equals(area.getText())));

            view.showMessage(null);

            assertTrue(
                    components(view, JTextArea.class).stream()
                            .noneMatch(area ->
                                    "Move blocked".equals(area.getText())));
        });
    }
}