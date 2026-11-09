package View;

import Model.Board;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.Token;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionListener;
import java.awt.event.HierarchyEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/**
 * Displays the Iteration 1 game state and forwards user actions
 * to the controller.
 *
 * Game rules, turn transitions and step calculations remain in
 * the model. This class only formats data and updates Swing controls.
 *
 * Construct this component on the Swing event dispatch thread.
 */
public class GameView extends JPanel {

    private static final Color BACKGROUND =
            new Color(241, 245, 249);

    private static final Color TEXT =
            new Color(30, 41, 59);

    private static final Color MUTED =
            new Color(71, 85, 105);

    private static final Color ACCENT =
            new Color(37, 99, 235);

    private final BoardView boardView;
    private final JPanel playerCard;

    private final JLabel currentPlayerLabel;
    private final JLabel playerColorLabel;
    private final JLabel difficultyLabel;

    private final JLabel regularDieLabel;
    private final JLabel specialDieLabel;
    private final JLabel stepsLabel;

    private final JLabel timerLabel;
    private final JLabel instructionLabel;

    private final JTextArea messageArea;
    private final JButton rollButton;

    // Presentation metadata supplied by the model through the controller.
    private Difficulty displayedDifficulty;

    // Retains the last displayed roll independently of the active model roll.
    // TurnManager may clear the active roll when advancing the turn.
    private DiceRollResult displayedRoll;

    private boolean tokenSelectionEnabled;
    private Timer displayTimer;

    public GameView() {
        setLayout(new BorderLayout(12, 12));
        setBackground(BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(
                16, 16, 16, 16));

        boardView = new BoardView();

        currentPlayerLabel = createLabel(
                "Current player: -", 20, Font.BOLD);

        playerColorLabel = createLabel(
                "Color: -", 13, Font.PLAIN);

        difficultyLabel = createLabel(
                "Difficulty: -", 13, Font.PLAIN);

        timerLabel = createLabel(
                "Time: 00:00", 15, Font.BOLD);

        regularDieLabel = createLabel(
                "Regular die: -", 18, Font.BOLD);

        specialDieLabel = createLabel(
                "Special die: -", 16, Font.BOLD);

        stepsLabel = createLabel(
                "Common: -    Home: -", 14, Font.PLAIN);

        instructionLabel = createLabel(
                "Start a game to begin.", 15, Font.BOLD);

        messageArea = new JTextArea("Welcome to TIGGER.");
        messageArea.setEditable(false);
        messageArea.setFocusable(false);
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.setRows(3);
        messageArea.setFont(new Font(
                Font.SANS_SERIF, Font.PLAIN, 13));
        messageArea.setForeground(MUTED);
        messageArea.setBackground(Color.WHITE);
        messageArea.setBorder(
                BorderFactory.createEmptyBorder(6, 0, 0, 0));

        rollButton = new JButton("Roll dice");
        rollButton.setFont(new Font(
                Font.SANS_SERIF, Font.BOLD, 16));
        rollButton.setBackground(ACCENT);
        rollButton.setForeground(Color.WHITE);
        rollButton.setOpaque(true);
        rollButton.setFocusPainted(false);
        rollButton.setBorder(
                BorderFactory.createEmptyBorder(12, 24, 12, 24));
        rollButton.setToolTipText(
                "Available when the current player may roll.");

        playerCard = createCard();
        playerCard.setLayout(new BorderLayout(12, 0));

        JPanel identity = new JPanel(new GridLayout(2, 1, 0, 4));
        identity.setOpaque(false);
        identity.add(currentPlayerLabel);
        identity.add(playerColorLabel);

        JPanel metadata = new JPanel(new GridLayout(2, 1, 0, 4));
        metadata.setOpaque(false);

        timerLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        difficultyLabel.setHorizontalAlignment(SwingConstants.RIGHT);

        metadata.add(timerLabel);
        metadata.add(difficultyLabel);

        playerCard.add(identity, BorderLayout.CENTER);
        playerCard.add(metadata, BorderLayout.EAST);

        JPanel boardCard = createCard();
        boardCard.setLayout(new BorderLayout());
        boardCard.add(boardView, BorderLayout.CENTER);

        JPanel diceCard = createCard();
        diceCard.setLayout(new BorderLayout(12, 8));

        JPanel diceValues = new JPanel(
                new FlowLayout(FlowLayout.LEADING, 12, 0));
        diceValues.setOpaque(false);
        diceValues.add(regularDieLabel);
        diceValues.add(specialDieLabel);

        diceCard.add(diceValues, BorderLayout.NORTH);
        diceCard.add(stepsLabel, BorderLayout.CENTER);
        diceCard.add(rollButton, BorderLayout.EAST);

        JPanel statusCard = createCard();
        statusCard.setLayout(new BorderLayout(0, 4));
        statusCard.add(instructionLabel, BorderLayout.NORTH);
        statusCard.add(messageArea, BorderLayout.CENTER);

        JLabel simulationLabel = createLabel(
                "Iteration 1: token selection is simulated; "
                        + "tokens do not move.",
                12,
                Font.PLAIN);
        simulationLabel.setForeground(MUTED);

        // BorderLayout avoids stretching the action and message cards
        // vertically when the application window is resized.
        JPanel actionArea = new JPanel(new BorderLayout(0, 10));
        actionArea.setOpaque(false);
        actionArea.add(diceCard, BorderLayout.NORTH);
        actionArea.add(statusCard, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        bottom.setOpaque(false);
        bottom.add(actionArea, BorderLayout.CENTER);
        bottom.add(simulationLabel, BorderLayout.SOUTH);

        add(playerCard, BorderLayout.NORTH);
        add(boardCard, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        specialDieLabel.setVisible(false);
        rollButton.setEnabled(false);
        boardView.setEnabled(false);

        // The controller restarts the display timer when the game
        // becomes visible. Hiding or disposing the view stops it.
        addHierarchyListener(event -> {
            long flags = event.getChangeFlags();

            if ((flags & (HierarchyEvent.SHOWING_CHANGED
                    | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0
                    && !isShowing()) {
                stopDisplayTimer();
            }
        });
    }

    private static JLabel createLabel(
            String text, int size, int style) {

        JLabel label = new JLabel(text);
        label.setFont(new Font(Font.SANS_SERIF, style, size));
        label.setForeground(TEXT);
        return label;
    }

    private static JPanel createCard() {
        JPanel panel = new JPanel();
        panel.setBackground(Color.WHITE);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(
                        new Color(218, 226, 236)),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));
        return panel;
    }

    private static Color playerTextColor(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(202, 55, 65);
            case GREEN -> new Color(27, 120, 66);
            case BLUE -> new Color(49, 99, 202);

            // Darker than the board's yellow to remain readable on white.
            case YELLOW -> new Color(145, 105, 0);
        };
    }

    private static String specialDieName(Difficulty difficulty) {
        if (difficulty == Difficulty.MEDIUM) {
            return "Boost";
        }

        if (difficulty == Difficulty.HARD) {
            return "UltraBoost";
        }

        return "Special die";
    }

    /**
     * Updates board metadata without clearing the last displayed roll.
     *
     * The controller calls this method during ordinary refreshes.
     * Clearing dice values here would erase the result after a turn change.
     */
    public void setBoard(Board board) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBoard(board));
            return;
        }

        boardView.setBoard(board);

        displayedDifficulty = board == null
                ? null
                : board.getDifficulty();

        difficultyLabel.setText(
                "Difficulty: "
                        + (displayedDifficulty == null
                        ? "-"
                        : displayedDifficulty.name()));

        updateDiceLabels();
        refreshGame();
    }

    /**
     * Copies the list before scheduling the UI update.
     * Token objects are read from the model and are never modified here.
     */
    public void setTokens(List<Token> tokens) {
        List<Token> copy = tokens == null
                ? List.of()
                : new ArrayList<>(tokens);

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setTokens(copy));
            return;
        }

        boardView.setTokens(copy);
        refreshGame();
    }

    /**
     * Displays the active player's identity and updates the castle outline.
     * Turn ownership is determined by TurnManager, not by this view.
     */
    public void setCurrentPlayer(Player player) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setCurrentPlayer(player));
            return;
        }

        currentPlayerLabel.setText(player == null
                ? "Current player: -"
                : "Current player: " + player.getName());

        currentPlayerLabel.setToolTipText(
                player == null ? null : player.getName());

        playerColorLabel.setText(player == null
                ? "Color: -"
                : "Color: " + player.getColor().name());

        Color accent = player == null
                ? TEXT
                : playerTextColor(player.getColor());

        playerColorLabel.setForeground(accent);

        playerCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 5, 0, 0, accent),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));

        boardView.setCurrentPlayer(player);
    }

    /**
     * Stores the last result for presentation.
     * Passing null clears it when starting a new game.
     */
    public void showDiceResult(DiceRollResult result) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showDiceResult(result));
            return;
        }

        displayedRoll = result;
        updateDiceLabels();
    }

    /**
     * Renders dice values from model data.
     * Step counts are supplied by DiceRollResult and are not recalculated.
     */
    private void updateDiceLabels() {
        Difficulty difficulty = displayedRoll == null
                ? displayedDifficulty
                : displayedRoll.getDifficulty();

        specialDieLabel.setVisible(
                difficulty != null && difficulty != Difficulty.EASY);

        if (displayedRoll == null) {
            regularDieLabel.setText("Regular die: -");
            specialDieLabel.setText(
                    specialDieName(difficulty) + ": -");
            stepsLabel.setText("Common: -    Home: -");
        } else {
            regularDieLabel.setText(
                    "Regular die: " + displayedRoll.getRegularValue());

            specialDieLabel.setText(
                    specialDieName(difficulty)
                            + ": "
                            + displayedRoll.getMultiplierValue());

            stepsLabel.setText(
                    "Common: " + displayedRoll.getCommonPathSteps()
                            + "    Home: "
                            + displayedRoll.getHomePathSteps());
        }

        revalidate();
        repaint();
    }

    public void updateElapsedTime(long seconds) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> updateElapsedTime(seconds));
            return;
        }

        long safe = Math.max(0, seconds);

        timerLabel.setText(String.format(
                "Time: %02d:%02d", safe / 60, safe % 60));
    }

    /**
     * Displays plain text and wraps long controller messages.
     */
    public void showMessage(String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showMessage(message));
            return;
        }

        messageArea.setText(message == null ? "" : message);
    }

    /**
     * Replaces the previous callback to avoid duplicate handling
     * when the controller reconnects the view.
     */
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
            SwingUtilities.invokeLater(
                    () -> setTokenSelectionAction(handler));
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
        updateInstruction();
    }

    /**
     * Controls board interaction for the selection phase.
     * Individual token validation remains in the model.
     */
    public void setTokenSelectionEnabled(boolean enabled) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> setTokenSelectionEnabled(enabled));
            return;
        }

        tokenSelectionEnabled = enabled;
        boardView.setEnabled(enabled);
        updateInstruction();
    }

    /**
     * Uses controller-provided availability flags.
     * No turn rules are implemented in this method.
     */
    private void updateInstruction() {
        if (tokenSelectionEnabled) {
            instructionLabel.setText(
                    "Next action: select one of your tokens.");
        } else if (rollButton.isEnabled()) {
            instructionLabel.setText(
                    "Next action: roll the dice.");
        } else {
            instructionLabel.setText(
                    "No player action is currently available.");
        }
    }

    /**
     * Starts a display refresh timer using the model's elapsed time.
     * The Swing timer is not the source of game time.
     */
    public void startDisplayTimer(LongSupplier elapsedSeconds) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> startDisplayTimer(elapsedSeconds));
            return;
        }

        if (elapsedSeconds == null) {
            throw new IllegalArgumentException(
                    "Time source is required");
        }

        stopDisplayTimer();
        updateElapsedTime(elapsedSeconds.getAsLong());

        displayTimer = new Timer(
                1000,
                event -> updateElapsedTime(elapsedSeconds.getAsLong()));

        displayTimer.start();
    }

    /**
     * Stops and releases the current display timer.
     * Repeated calls are safe.
     */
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