
package View;

import Model.Board;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Player;
import Model.Token;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.event.ActionListener;
import java.awt.event.HierarchyEvent;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/** Displays game state and delegates button/token events to a controller. */
public class GameView extends JPanel {

    private final BoardView boardView;
    private final JLabel currentPlayerLabel;
    private final JLabel regularDieLabel;
    private final JLabel specialDieLabel;
    private final JLabel stepsLabel;
    private final JLabel timerLabel;
    private final JLabel messageLabel;
    private final JButton rollButton;
    private Timer displayTimer;

    public GameView() {
        setLayout(new BorderLayout(10, 10));
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        boardView = new BoardView();
        currentPlayerLabel = new JLabel("Current player: -");
        regularDieLabel = new JLabel("Regular die: -");
        specialDieLabel = new JLabel("Special die: -");
        stepsLabel = new JLabel("Steps: -");
        timerLabel = new JLabel("Time: 00:00");
        messageLabel = new JLabel("Welcome to TIGGER");
        rollButton = new JButton("Roll dice");

        JPanel top = new JPanel(new GridLayout(1, 2, 8, 8));
        top.add(currentPlayerLabel);
        top.add(timerLabel);

        JPanel dice = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 4));
        dice.add(regularDieLabel);
        dice.add(specialDieLabel);
        dice.add(stepsLabel);

        JPanel controls = new JPanel(new FlowLayout());
        controls.add(rollButton);
        controls.add(messageLabel);

        JPanel bottom = new JPanel(new GridLayout(2, 1));
        bottom.add(dice);
        bottom.add(controls);

        add(top, BorderLayout.NORTH);
        add(boardView, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        specialDieLabel.setVisible(false);
        rollButton.setEnabled(false);
        boardView.setEnabled(false);

        addHierarchyListener(event -> {
            long flags = event.getChangeFlags();
            if ((flags & (HierarchyEvent.SHOWING_CHANGED
                    | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0
                    && !isShowing()) {
                stopDisplayTimer();
            }
        });
    }

    public void setBoard(Board board) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBoard(board));
            return;
        }
        boardView.setBoard(board);
        specialDieLabel.setVisible(board != null
                && board.getDifficulty() != Difficulty.EASY);
        refreshGame();
    }

    public void setTokens(List<Token> tokens) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setTokens(tokens));
            return;
        }
        boardView.setTokens(tokens);
        refreshGame();
    }

    public void setCurrentPlayer(Player player) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setCurrentPlayer(player));
            return;
        }
        currentPlayerLabel.setText(player == null
                ? "Current player: -" : "Current player: " + player.getName());
    }

    public void showDiceResult(DiceRollResult result) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showDiceResult(result));
            return;
        }
        if (result == null) {
            regularDieLabel.setText("Regular die: -");
            specialDieLabel.setText("Special die: -");
            stepsLabel.setText("Steps: -");
            return;
        }
        regularDieLabel.setText("Regular die: " + result.getRegularValue());
        boolean special = result.getDifficulty() != Difficulty.EASY;
        specialDieLabel.setVisible(special);
        if (special) {
            specialDieLabel.setText(
                    (result.getDifficulty() == Difficulty.MEDIUM
                            ? "Boost: " : "UltraBoost: ")
                            + result.getMultiplierValue());
        }
        stepsLabel.setText("Common steps: " + result.getCommonPathSteps()
                + " | Home steps: " + result.getHomePathSteps());
    }

    public void updateElapsedTime(long seconds) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> updateElapsedTime(seconds));
            return;
        }
        long safe = Math.max(0, seconds);
        timerLabel.setText(String.format("Time: %02d:%02d",
                safe / 60, safe % 60));
    }

    public void showMessage(String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showMessage(message));
            return;
        }
        messageLabel.setText(message == null ? "" : message);
    }

    public void setRollAction(Runnable action) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setRollAction(action));
            return;
        }
        for (ActionListener listener : rollButton.getActionListeners()) {
            rollButton.removeActionListener(listener);
        }
        if (action != null) {
            rollButton.addActionListener(event -> action.run());
        }
    }

    public void setTokenSelectionAction(IntConsumer handler) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setTokenSelectionAction(handler));
            return;
        }
        boardView.setTokenSelectionHandler(handler);
    }

    public void setRollEnabled(boolean enabled) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setRollEnabled(enabled));
            return;
        }
        rollButton.setEnabled(enabled);
    }

    public void setTokenSelectionEnabled(boolean enabled) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setTokenSelectionEnabled(enabled));
            return;
        }
        boardView.setEnabled(enabled);
    }

    public void startDisplayTimer(LongSupplier elapsedSeconds) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> startDisplayTimer(elapsedSeconds));
            return;
        }
        if (elapsedSeconds == null) {
            throw new IllegalArgumentException("Time source is required");
        }
        stopDisplayTimer();
        updateElapsedTime(elapsedSeconds.getAsLong());
        displayTimer = new Timer(1000,
                event -> updateElapsedTime(elapsedSeconds.getAsLong()));
        displayTimer.start();
    }

    public void stopDisplayTimer() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::stopDisplayTimer);
            return;
        }
        if (displayTimer != null) {
            displayTimer.stop();
            displayTimer = null;
        }
    }

    public void refreshGame() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::refreshGame);
            return;
        }
        boardView.refreshBoard();
        revalidate();
        repaint();
    }
}
