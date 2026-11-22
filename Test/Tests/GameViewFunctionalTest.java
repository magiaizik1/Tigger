package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;
import View.GameView;

/**
 * Checks visible feedback and controller-controlled action availability.
 * All Swing interactions run on the EDT.
 */
class GameViewFunctionalTest {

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
        return components(view, JLabel.class)
                .stream()
                .map(JLabel::getText)
                .toList();
    }

    private static JButton rollButton(GameView view) {
        return components(view, JButton.class)
                .stream()
                .filter(button ->
                        "ROLL DICE".equals(button.getText()))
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
        });
    }

    @Test
    void displaysSuppliedDiceValuesAndStepsWithoutChangingTheTokens()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            Player player =
                    new Player("Red", PlayerColor.RED, 1);

            view.setTokens(player.getTokens());

            view.showDiceResult(
                    new DiceRollResult(Difficulty.MEDIUM, 3, 3));

            assertTrue(labels(view).contains("Regular die: 3"));
            assertTrue(labels(view).contains("Common: 6    Home: 3"));

            assertTrue(
                    player.getTokens().stream()
                            .allMatch(Token::isInCastle));

            view.showDiceResult(null);

            assertTrue(labels(view).contains("Regular die: -"));
            assertTrue(labels(view).contains("Common: -    Home: -"));
        });
    }

    @Test
    void ordinaryRefreshKeepsTheLastDiceResultVisible()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();

            Board board = new BoardGenerator(new Random(42))
                    .createBoard(Difficulty.HARD);

            view.setBoard(board);

            view.showDiceResult(
                    new DiceRollResult(Difficulty.HARD, 2, 4));

            view.setTokens(
                    new Player("Red", PlayerColor.RED, 1).getTokens());

            view.setBoard(board);
            view.refreshGame();

            assertTrue(labels(view).contains("Regular die: 2"));
            assertTrue(labels(view).contains("Common: 6    Home: 2"));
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