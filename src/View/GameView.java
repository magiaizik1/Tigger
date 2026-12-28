package View;

import Model.Board;
import Model.AccessProfile;
import Model.BonusContracts.CommandType;
import Model.BonusContracts.GameEvent;
import Model.BonusContracts.GameSnapshot;
import Model.BonusContracts.EventKind;
import Model.BonusContracts.PlayerDto;
import Model.BonusContracts.PlayerKind;
import Model.BonusContracts.TokenDto;
import Model.BonusContracts.MoveDto;
import Model.BonusContracts.LastRollDto;
import Model.Game;
import Model.GameResult;
import Model.GameStateListener;
import Model.TurnPhase;
import Model.DiceRollResult;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.Token;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.event.HierarchyEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.UUID;
import java.awt.Container;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * Responsibilities:
 * - Display board, player identity, dice results and elapsed time.
 * - Play presentation-only dice animation.
 * - Forward user actions to the controller.
 *
 * Game rules and random roll generation remain in the model.
 * Construct and access this component on the Swing EDT.
 */
public class GameView extends JPanel implements GameStateListener {

    // Snapshot mode is separate from the original mutable-model listener.
    private GameSnapshot bonusSnapshot;
    private final JPanel roster = transparentPanel(new GridLayout(0, 1, 0, 8));
    private int rosterWidth;
    private AccessProfile accessProfile = AccessProfile.defaults();
    private final GameFeedbackPanel bonusFeedback = new GameFeedbackPanel();
    private final DiceAnimationPanel bonusDice = new DiceAnimationPanel();
    private final JLabel bonusRollOwner = new JLabel("Last roll");
    // Presentation only: the current legal roll may be cleared by the engine
    // when a turn completes. Retain the last available authoritative result.
    private LastRollDto lastDisplayedSnapshotRoll;
    private final JPanel bonusControls = transparentPanel(new BorderLayout(4, 3));
    private final JButton pauseButton = new JButton("Pause");
    private final JButton resumeButton = new JButton("Resume");
    private final JButton saveButton = new JButton("Save game");
    private final JButton accessButton = new JButton("Accessibility");
    private final JLabel bonusSaveStatus = new JLabel(" ");
    private final JScrollPane zoomBoard = new JScrollPane();
    private final Map<Component, Font> baseFonts = new IdentityHashMap<>();
    private final Map<Component, Color> baseForegrounds = new IdentityHashMap<>();
    private final Map<Component, Color> baseBackgrounds = new IdentityHashMap<>();
    private final Integer[] bonusTokenIds = new Integer[Player.TOKEN_COUNT];
    private JPanel legacyDiceResults;
    private Runnable pauseAction, resumeAction, saveAction, accessibilityAction;
    private boolean bonusResultDisplayed;
    private boolean localInputEnabled = true;
    private boolean bonusSaving;

    private Game observedGame;
    private GameResult displayedResult;
    private boolean resultDisplayed;
    private boolean savePending;
    private Runnable returnToMenuAction;
    private final JPanel resultPanel = new JPanel(new BorderLayout(12, 12));
    private final JTextArea resultText = new JTextArea();
    private final JLabel saveStatus = new JLabel(" ");
    private final JButton resultBack = new JButton("Return to menu");
    private final JButton gameBack = new JButton("Leave game");
    private final JPanel boardCard;
    private TurnPhase displayedPhase;
    private Board displayedBoard;
    private Player displayedPlayer;
    private DiceRollResult observedRoll;
    private boolean observedSpecialTurn;
    private long animationGeneration;
    private LongSupplier timeSource;
    private long timeGeneration;
    private String actionInstruction;
    private Set<Integer> eligibleTokenIds = Set.of();
    private String tokenSelectionInstruction;

    /** Exposes the distinct board listener for registration by the composition root. */
    public BoardView getBoardView() {
        return boardView;
    }

    @Override
    public void onGameStateChanged(Game game) {
        java.util.Objects.requireNonNull(game, "game is required");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> onGameStateChanged(game));
            return;
        }
        leaveSnapshotMode();
        boolean newGame = observedGame != game;
        TurnPhase phase = game.getTurnManager().getPhase();
        boolean specialTurn = game.getTurnManager().isSpecialTurnActive();
        if (newGame || displayedPhase != phase
                || displayedPlayer != game.getCurrentPlayer()
                || observedRoll != game.getCurrentRoll()
                || observedSpecialTurn != specialTurn) {
            actionInstruction = null;
            clearTokenSelectionGuide();
            cancelDiceAnimation();
        }
        observedGame = game;
        if (displayedBoard != game.getBoard()) showRules(false);
        displayedBoard = game.getBoard();
        displayedPlayer = game.getCurrentPlayer();
        displayedPhase = phase;
        observedRoll = game.getCurrentRoll();
        observedSpecialTurn = specialTurn;
        if (newGame) {
            resetResultDisplay();
            if (phase != TurnPhase.GAME_FINISHED) startDisplayTimer(game::getElapsedSeconds);
        }
        if (phase == TurnPhase.GAME_FINISHED) {
            endGameDisplay();
            updateElapsedTime(game.getElapsedSeconds());
            refreshGame();
            return;
        }
        displayedDifficulty = game.getDifficulty();
        difficultyLabel.setText("Difficulty: " + displayedDifficulty.name());
        guide.setDifficulty(displayedDifficulty);
        // BoardView is registered separately and receives its own board update.
        updatePlayerLabels(game.getCurrentPlayer());
        updateElapsedTime(game.getElapsedSeconds());
        if (newGame || (game.getCurrentRoll() != null && game.getCurrentRoll() != displayedRoll)) {
            showDiceResult(game.getCurrentRoll());
        }
        // Controller setters are the sole authority for action availability.
        // A state notification must not override an intentional restriction
        // or disable a controller-authorized special selection.
        applyControlAvailability();
        refreshGame();
    }


    private static final Color BACKGROUND = UiTheme.CREAM;
    private static final Color CARD = UiTheme.PAPER;
    private static final Color TEXT = UiTheme.PLUM;
    private static final Color MUTED = UiTheme.DARK_MUTED;
    private static final Color GOLD = UiTheme.GOLD_INK;
    private static final Color BORDER = UiTheme.LIGHT_BORDER;

    private final BoardView boardView;
    private final JPanel playerCard;
    private final JPanel playerDetails;
    private final JPanel buttonPanel;

    private final JLabel currentPlayerLabel;
    private final JLabel playerColorLabel;
    private final JLabel difficultyLabel;
    private final JLabel timerLabel;

    private final JLabel regularDieLabel;
    private final JLabel specialDieLabel;
    private final JLabel stepsLabel;
    private final JLabel instructionLabel;

    private final JTextArea messageArea;
    private final JButton rollButton;
    private final JPanel tokenBar = transparentPanel(new GridLayout(1, Player.TOKEN_COUNT, 4, 0));
    private final JButton[] tokenButtons = new JButton[Player.TOKEN_COUNT];
    private IntConsumer tokenAction;
    private final GameGuidePanel guide = new GameGuidePanel();
    private final JButton rulesButton = new JButton("Show rules");
    private final TurnBeacon turnBeacon = new TurnBeacon();
    private final Timer turnPulse = new Timer(95, e -> turnBeacon.advance());

    private final JPanel controls;
    private final JPanel playPanel;
    private final JScrollPane compactControls = new JScrollPane(
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    private final JScrollPane sidebar = new JScrollPane(
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    private final JPanel eventHost;
    private boolean controlsOnSide;

    private Difficulty displayedDifficulty;
    private DiceRollResult displayedRoll;

    // Availability is supplied by the controller, never inferred here.
    private boolean rollAllowed;
    private boolean selectionAllowed;

    private Runnable rollAction;
    private Timer displayTimer;
    private Timer diceAnimationTimer;
    private boolean diceAnimating;

    public GameView() {
        this(new JPanel(new BorderLayout()));
    }

    public GameView(JPanel eventHost) {
        this.eventHost = eventHost;
        setLayout(new BorderLayout(8, 8));
        setBackground(BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        boardView = new BoardView();

        currentPlayerLabel = createLabel(
                "Waiting for players", 22, Font.BOLD, TEXT);
        currentPlayerLabel.putClientProperty("html.disable", Boolean.TRUE);

        playerColorLabel = createLabel(
                "Color: -", 13, Font.BOLD, MUTED);

        timerLabel = createLabel(
                "Time: 00:00", 15, Font.BOLD, GOLD);

        difficultyLabel = createLabel(
                "Difficulty: -", 13, Font.PLAIN, MUTED);

        regularDieLabel = createLabel(
                "Regular die: -", 16, Font.BOLD, TEXT);

        specialDieLabel = createLabel(
                "Special die: -", 15, Font.BOLD, TEXT);

        stepsLabel = createLabel(
                "Common: -    Home: -", 13, Font.PLAIN, MUTED);

        instructionLabel = createLabel(
                "Start a game to begin.", 14, Font.BOLD, GOLD);

        messageArea = new JTextArea("Welcome to TIGGER.");
        messageArea.setEditable(false);
        messageArea.setFocusable(true);
        messageArea.setFocusTraversalKeysEnabled(true);
        messageArea.getAccessibleContext().setAccessibleName("Game updates");
        instructionLabel.getAccessibleContext().setAccessibleName("Next action");
        instructionLabel.addPropertyChangeListener("text", event -> {
            String text = instructionLabel.getText();
            instructionLabel.setToolTipText(text);
            instructionLabel.getAccessibleContext().setAccessibleDescription(text);
        });
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.setRows(2);
        messageArea.setFont(
                new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        messageArea.setForeground(TEXT);
        messageArea.setBackground(CARD);
        messageArea.setBorder(
                BorderFactory.createEmptyBorder(5, 0, 0, 0));

        rollButton = new JButton("ROLL DICE");
        rollButton.setFont(
                new Font(Font.SANS_SERIF, Font.BOLD, 16));
        rollButton.setOpaque(true);
        rollButton.setFocusPainted(true);
        rollButton.setIcon(new DieIcon(5, 0, false, 30));
        rollButton.setIconTextGap(5);
        rollButton.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        UiTheme.styleGameButton(rollButton);

        rollButton.setToolTipText(
                "Roll when the current turn allows it.");

        playerCard = createCard();
        playerCard.setLayout(new BorderLayout(12, 0));

        JPanel identity = transparentPanel(new BorderLayout(0, 2));
        playerCard.add(turnBeacon, BorderLayout.WEST);
        javax.swing.JCheckBox motion = new javax.swing.JCheckBox("Reduce motion");
        motion.setOpaque(false);
        motion.setForeground(TEXT);
        motion.setToolTipText("Keep the turn light steady and skip the dice animation.");
        motion.addActionListener(e -> {
            reducedMotion = motion.isSelected();
            if (bonusSnapshot != null) {
                bonusDice.setReducedMotion(reducedMotion || accessProfile.reducedMotion());
                boardView.setAccessProfile(new AccessProfile(accessProfile.textPercent(), accessProfile.boardPercent(),
                        accessProfile.colorMode(), accessProfile.highContrast(), accessProfile.narration(), accessProfile.sound(),
                        reducedMotion || accessProfile.reducedMotion(), accessProfile.keyboardHints(), accessProfile.timingMode()));
            }
            syncTurnPulse();
        });
        identity.add(currentPlayerLabel, BorderLayout.NORTH);
        identity.add(playerColorLabel, BorderLayout.SOUTH);

        JPanel metadata = transparentPanel(new BorderLayout(0, 2));
        timerLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        difficultyLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        metadata.add(timerLabel, BorderLayout.NORTH);
        metadata.add(difficultyLabel, BorderLayout.SOUTH);

        playerCard.add(identity, BorderLayout.CENTER);
        playerDetails = transparentPanel(new BorderLayout(8, 0));
        playerDetails.add(motion, BorderLayout.WEST);
        playerDetails.add(metadata, BorderLayout.EAST);
        playerCard.add(playerDetails, BorderLayout.EAST);

        boardCard = createCard();
        boardCard.setLayout(new BorderLayout());
        boardCard.add(boardView, BorderLayout.CENTER);

        JPanel diceCard = createCard();
        diceCard.setLayout(new BorderLayout(6, 0));

        JLabel lastRollLabel = createLabel(
                "LAST ROLL", 11, Font.BOLD, GOLD);

        // Equal columns avoid wrapping one die onto another row.
        JPanel diceValues = transparentPanel(
                new GridLayout(1, 2, 6, 0));
        diceValues.add(regularDieLabel);
        diceValues.add(specialDieLabel);

        JPanel results = transparentPanel(new BorderLayout(0, 4));
        results.add(lastRollLabel, BorderLayout.NORTH);
        results.add(diceValues, BorderLayout.CENTER);
        results.add(stepsLabel, BorderLayout.SOUTH);

        buttonPanel = transparentPanel(new GridLayout(1, 0, 6, 6));
        buttonPanel.add(rollButton);
        UiTheme.styleGameButton(gameBack);
        buttonPanel.add(gameBack);
        gameBack.addActionListener(e -> {
            if (returnToMenuAction != null) returnToMenuAction.run();
        });
        gameBack.setEnabled(false);

        legacyDiceResults = results;
        JPanel diceDisplay = transparentPanel(new BorderLayout());
        JPanel diceHeader = transparentPanel(new BorderLayout());
        diceHeader.add(results, BorderLayout.CENTER);
        bonusRollOwner.setFont(bonusRollOwner.getFont().deriveFont(Font.BOLD, 14f));
        bonusRollOwner.setForeground(UiTheme.ROYAL_BLUE);
        bonusRollOwner.setVisible(false);
        diceHeader.add(bonusRollOwner, BorderLayout.SOUTH);
        diceDisplay.add(diceHeader, BorderLayout.NORTH);
        diceDisplay.add(bonusDice, BorderLayout.CENTER);
        diceCard.add(diceDisplay, BorderLayout.CENTER);
        bonusDice.setVisible(false);

        JPanel statusCard = createCard();
        statusCard.setLayout(new BorderLayout(0, 4));
        statusCard.add(instructionLabel, BorderLayout.NORTH);

        // Long messages remain accessible without increasing window height.
        JScrollPane messages = new JScrollPane(messageArea);
        messages.setBorder(BorderFactory.createEmptyBorder());
        messages.getViewport().setBackground(CARD);
        messages.setHorizontalScrollBarPolicy(
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        statusCard.add(messages, BorderLayout.CENTER);
        JPanel allActions = transparentPanel(new BorderLayout());
                JPanel bonusButtons = transparentPanel(new GridLayout(0,2,6,6));
        for (JButton button : List.of(pauseButton, resumeButton, saveButton, accessButton)) {
            UiTheme.styleGameButton(button);
            bonusButtons.add(button);
        }
        bonusControls.add(bonusButtons, BorderLayout.CENTER);
        bonusSaveStatus.setForeground(MUTED);
        bonusControls.add(bonusSaveStatus, BorderLayout.SOUTH);
        bonusControls.setVisible(false);
        allActions.add(bonusControls, BorderLayout.CENTER);
        statusCard.add(allActions, BorderLayout.SOUTH);
        pauseButton.addActionListener(e -> { if (pauseButton.isEnabled() && pauseAction != null) pauseAction.run(); });
        resumeButton.addActionListener(e -> { if (resumeButton.isEnabled() && resumeAction != null) resumeAction.run(); });
        saveButton.addActionListener(e -> { if (saveButton.isEnabled() && saveAction != null) saveAction.run(); });
        accessButton.addActionListener(e -> { if (accessButton.isEnabled() && accessibilityAction != null) accessibilityAction.run(); });
        zoomBoard.setBorder(BorderFactory.createEmptyBorder());
        zoomBoard.getVerticalScrollBar().setUnitIncrement(24);
        zoomBoard.getHorizontalScrollBar().setUnitIncrement(24);
        zoomBoard.getAccessibleContext().setAccessibleName("Scrollable game board");

        tokenBar.setVisible(false);
        for (int i = 0; i < tokenButtons.length; i++) {
            int index = i;
            JButton choice = new JButton(String.valueOf(i + 1));
            UiTheme.styleGameButton(choice);
            UiTheme.gameButtonColors(choice, false, false);
            choice.setToolTipText("Select token " + (i + 1));
            choice.getAccessibleContext().setAccessibleName(choice.getToolTipText());
            choice.setEnabled(false);
            choice.addActionListener(e -> {
                if (bonusSnapshot != null) {
                    Integer id = bonusTokenIds[index];
                    if (choice.isEnabled() && id != null && canChooseSnapshotToken(id) && tokenAction != null) {
                        setSelectedToken(id);
                        tokenAction.accept(id);
                    }
                    return;
                }
                if (choice.isEnabled() && boardView.isEnabled() && tokenAction != null
                        && displayedPlayer != null) {
                    Token token = displayedPlayer.getTokens().get(index);
                    if (!token.isFinished()) tokenAction.accept(token.getId());
                }
            });
            tokenButtons[i] = choice;
            tokenBar.add(choice);
        }

        JPanel actions = transparentPanel(new BorderLayout(0, 6));
        actions.add(buttonPanel, BorderLayout.NORTH);
        JPanel detailCards = transparentPanel(new BorderLayout(0, 6));
        detailCards.add(diceCard, BorderLayout.NORTH);
        detailCards.add(statusCard, BorderLayout.CENTER);
        actions.add(detailCards, BorderLayout.CENTER);
        boardCard.add(tokenBar, BorderLayout.SOUTH);

        controls = new ControlsPanel();
        playPanel = transparentPanel(new BorderLayout(0, 6));
        playPanel.add(actions, BorderLayout.NORTH);
        playPanel.add(eventHost, BorderLayout.CENTER);
        controls.add(playPanel, BorderLayout.NORTH);
        JPanel help = transparentPanel(new BorderLayout(0, 4));
        UiTheme.styleGameButton(rulesButton);
        rulesButton.addActionListener(e -> showRules(!guide.isVisible()));
        help.add(rulesButton, BorderLayout.NORTH);
        help.add(guide, BorderLayout.CENTER);
        controls.add(help, BorderLayout.CENTER);
        roster.setName("playerCards");
        roster.getAccessibleContext().setAccessibleName("Players");
        roster.setVisible(false);
        controls.add(roster, BorderLayout.SOUTH);
        showRules(false);
        eventHost.setOpaque(false);

        add(playerCard, BorderLayout.NORTH);
        add(boardCard, BorderLayout.CENTER);
        compactControls.setBorder(BorderFactory.createEmptyBorder());
        compactControls.getViewport().setBackground(BACKGROUND);
        compactControls.getVerticalScrollBar().setUnitIncrement(18);
        compactControls.getAccessibleContext().setAccessibleName("Game controls and guide");
        sidebar.setBorder(BorderFactory.createEmptyBorder());
        sidebar.getViewport().setBackground(BACKGROUND);
        sidebar.getVerticalScrollBar().setUnitIncrement(18);
        sidebar.getAccessibleContext().setAccessibleName("Game sidebar");
        compactControls.setViewportView(controls);
        add(compactControls, BorderLayout.SOUTH);
        resultPanel.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));
        resultText.setEditable(false);
        resultText.setLineWrap(true);
        resultText.setWrapStyleWord(true);
        resultText.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 20));
        resultPanel.setBackground(BACKGROUND);
        resultText.setBackground(CARD);
        resultText.setForeground(TEXT);
        resultText.setBorder(BorderFactory.createEmptyBorder(18, 18, 18, 18));
        saveStatus.setForeground(MUTED);
        resultPanel.add(createLabel("Game Results", 30, Font.BOLD, GOLD), BorderLayout.NORTH);
        resultPanel.add(new JScrollPane(resultText), BorderLayout.CENTER);
        JPanel resultFooter = transparentPanel(new BorderLayout(8, 8));
        resultFooter.add(saveStatus, BorderLayout.CENTER);
        UiTheme.styleGameButton(resultBack);
        resultFooter.add(resultBack, BorderLayout.EAST);
        resultPanel.add(resultFooter, BorderLayout.SOUTH);
        resultBack.addActionListener(e -> {
            if (!savePending && returnToMenuAction != null) returnToMenuAction.run();
        });

        rememberFonts(this);
        rememberFonts(resultPanel);
        refreshActionColors();
        updateDiceLabels();
        applyControlAvailability();

        // Hiding or disposing the screen cancels pending visual work.
        // A cancelled preview must never invoke a delayed roll callback.
        addHierarchyListener(event -> {
            long flags = event.getChangeFlags();

            if ((flags & (HierarchyEvent.SHOWING_CHANGED
                    | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0) {
                if (!isShowing()) {
                    pauseDisplayTimer();
                    cancelDiceAnimation();
                } else {
                    resumeDisplayTimer();
                }
                syncTurnPulse();
            }
        });
    }

    @Override
    public void doLayout() {
        if (resultDisplayed || bonusResultDisplayed) { super.doLayout(); return; }
        boolean useSidebar = getWidth() >= (accessProfile.textPercent() > 100 ? 850 : 700);
        // At enlarged text sizes keep the metadata below the player name instead of
        // occupying the entire horizontal header and hiding the active player.
        BorderLayout headerLayout = (BorderLayout) playerCard.getLayout();
        String detailPosition = getWidth() < 700 || accessProfile.textPercent() > 100
                ? BorderLayout.SOUTH : BorderLayout.EAST;
        if (!detailPosition.equals(headerLayout.getConstraints(playerDetails))) {
            playerCard.remove(playerDetails);
            playerCard.add(playerDetails, detailPosition);
        }
        if (useSidebar != controlsOnSide) {
            controlsOnSide = useSidebar;
            if (useSidebar) {
                remove(compactControls);
                compactControls.setViewportView(null);
                sidebar.setViewportView(controls);
                add(sidebar, BorderLayout.EAST);
            } else {
                remove(sidebar);
                sidebar.setViewportView(null);
                compactControls.setViewportView(controls);
                add(compactControls, BorderLayout.SOUTH);
            }
        }
        boolean hasEvent = eventHost.getComponentCount() > 0;
        int width = useSidebar ? Math.clamp(getWidth() - 420, 280, accessProfile.textPercent() > 100 ? 540 : 442)
                : Math.max(0, getWidth() - getInsets().left - getInsets().right);
        int usableWidth = Math.max(1, width - 20);
        GridLayout actionLayout = (GridLayout) buttonPanel.getLayout();
        int columns = rollButton.getPreferredSize().width + gameBack.getPreferredSize().width + 40 <= usableWidth ? 2 : 1;
        actionLayout.setRows(columns == 2 ? 1 : 0);
        actionLayout.setColumns(columns);
        if (bonusSnapshot != null && rosterWidth != usableWidth) {
            rosterWidth = usableWidth;
            sizePlayerCards();
        }
        int eventHeight = 0;
        if (hasEvent) {
            eventHeight = useSidebar ? Math.min(360, getHeight() * 42 / 100)
                    : Math.max(200, eventHost.getLayout().preferredLayoutSize(eventHost).height);
        }
        setPreferredSizeIfChanged(eventHost, new Dimension(usableWidth, eventHeight));
        // Reserve space for the legend even when an event fills the side column.
        // Both layouts can scroll rather than clipping controls below the event.
        int contentHeight = playPanel.getPreferredSize().height + rulesButton.getPreferredSize().height
                + (guide.isVisible() ? 300 : 8)
                + (roster.isVisible() ? roster.getPreferredSize().height + 8 : 0);
        int contentWidth = Math.max(usableWidth, playPanel.getMinimumSize().width);
        setPreferredSizeIfChanged(controls, new Dimension(contentWidth, contentHeight));
        if (useSidebar) {
            setPreferredSizeIfChanged(sidebar, new Dimension(width, 0));
        } else {
            int dockHeight = Math.min(getHeight() / 2, (hasEvent ? 330 : 235)
                    + accessProfile.textPercent() - 100);
            setPreferredSizeIfChanged(compactControls, new Dimension(width, dockHeight));
        }
        super.doLayout();
        if (bonusSnapshot != null) updateZoom();
    }

    private void showRules(boolean visible) {
        guide.setVisible(visible);
        if (visible) guide.scrollToStart();
        rulesButton.setText(visible ? "Hide rules" : "Show rules");
        rulesButton.getAccessibleContext().setAccessibleDescription(
                visible ? "Hide game rules and board legend" : "Show game rules and board legend");
        revalidate();
        repaint();
    }

    private static final class ControlsPanel extends JPanel implements Scrollable {
        ControlsPanel() {
            super(new BorderLayout(0, 4));
            setOpaque(false);
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 18; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) {
            return Math.max(18, r.height - 18);
        }
        @Override public boolean getScrollableTracksViewportWidth() {
            return getParent() instanceof javax.swing.JViewport viewport
                    && viewport.getExtentSize().width >= getPreferredSize().width;
        }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static void setPreferredSizeIfChanged(Component component, Dimension size) {
        if (!size.equals(component.getPreferredSize())) component.setPreferredSize(size);
    }

    private static JPanel transparentPanel(
            java.awt.LayoutManager layout) {

        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    private static JLabel createLabel(
            String text, int size, int style, Color color) {

        JLabel label = new JLabel(text);
        label.setFont(new Font(Font.SANS_SERIF, style, size));
        label.setForeground(color);
        return label;
    }

    private static JPanel createCard() {
        JPanel panel = new JPanel();
        panel.setBackground(CARD);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1, true),
                BorderFactory.createEmptyBorder(10, 12, 10, 12)));
        return panel;
    }

    private static Color playerAccent(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(0xA82F3D);
            case GREEN -> new Color(0x176B43);
            case BLUE -> UiTheme.ROYAL_BLUE;
            case YELLOW -> UiTheme.GOLD_INK;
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
     * Updates board metadata while preserving the last displayed roll
     * during ordinary refreshes.
     */
    public void setBoard(Board board) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBoard(board));
            return;
        }

        leaveSnapshotMode();
        if (displayedBoard != board) {
            clearTokenSelectionGuide();
            cancelDiceAnimation();
            stopDisplayTimer();
            observedGame = null;
            observedRoll = null;
            displayedPhase = null;
            displayedRoll = null;
            actionInstruction = null;
            showRules(false);
            displayedBoard = board;
        }
        boardView.setBoard(board);
        displayedDifficulty = board == null
                ? null : board.getDifficulty();
        guide.setDifficulty(displayedDifficulty);
        updateTokenButtons();

        difficultyLabel.setText(
                "Difficulty: " + (displayedDifficulty == null
                        ? "-" : displayedDifficulty.name()));

        if (!diceAnimating) {
            updateDiceLabels();
        }

        refreshGame();
    }

    /**
     * Copies the collection before scheduling the UI update.
     * The view never modifies the token objects.
     */
    public void setTokens(List<Token> tokens) {
        List<Token> copy = tokens == null
                ? List.of() : new ArrayList<>(tokens);

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setTokens(copy));
            return;
        }

        boardView.setTokens(copy);
        refreshGame();
    }

    public void setCurrentPlayer(Player player) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setCurrentPlayer(player));
            return;
        }

        if (displayedPlayer != player) {
            actionInstruction = null;
            clearTokenSelectionGuide();
            cancelDiceAnimation();
        }
        displayedPlayer = player;
        updatePlayerLabels(player);
        boardView.setCurrentPlayer(player);
        updateTokenButtons();
    }

    private void updatePlayerLabels(Player player) {
        Color accent = accessProfile.highContrast() ? Color.WHITE : player == null
                ? GOLD : playerAccent(player.getColor());

        currentPlayerLabel.setText(player == null
                ? "Waiting for players"
                : player.getName() + "'s turn");
        currentPlayerLabel.setForeground(accent);
        currentPlayerLabel.getAccessibleContext().setAccessibleName(player == null
                ? "Waiting for players" : "Current turn: " + player.getName() + ", " + player.getColor());
        turnBeacon.setAccent(accent);
        syncTurnPulse();
        currentPlayerLabel.setToolTipText(
                player == null ? null : "Player: " + player.getName());

        playerColorLabel.setText(player == null
                ? "Color: -"
                : "Color: " + player.getColor().name());
        playerColorLabel.setForeground(accent);

        playerCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 5, 0, 0, accent),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));

    }

    private boolean reducedMotion;

    private void syncTurnPulse() {
        boolean active = bonusSnapshot != null
                ? bonusSnapshot.activePlayer() != null && !bonusSnapshot.paused() && !bonusSnapshot.abandoned()
                : displayedPlayer != null;
        if (!reducedMotion && !accessProfile.reducedMotion() && active && isShowing() && !resultDisplayed
                && !bonusResultDisplayed && displayedPhase != TurnPhase.GAME_FINISHED) {
            if (!turnPulse.isRunning()) turnPulse.start();
        } else {
            turnPulse.stop();
        }
    }

    private static final class TurnBeacon extends javax.swing.JComponent {
        private Color accent = GOLD;
        private int frame;

        TurnBeacon() {
            setPreferredSize(new Dimension(36, 42));
        }

        void setAccent(Color color) {
            if (!accent.equals(color)) {
                accent = color;
                frame = 0;
                repaint();
            }
        }

        void advance() {
            frame = (frame + 1) % 18;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int x = getWidth() / 2;
                int y = getHeight() / 2;
                int radius = 12 + (int) (3 * Math.sin(frame * Math.PI / 9));
                g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 80));
                g.fillOval(x - radius, y - radius, radius * 2, radius * 2);
                g.setColor(accent);
                g.fillOval(x - 6, y - 6, 12, 12);
            } finally {
                g.dispose();
            }
        }
    }

    /**
     * Displays a controller-supplied result.
     * Null resets presentation for a new game.
     */
    public void showDiceResult(DiceRollResult result) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showDiceResult(result));
            return;
        }

        cancelDiceAnimation();
        displayedRoll = result;
        updateDiceLabels();
    }

    private void updateDiceLabels() {
        if (bonusSnapshot != null) return;
        Difficulty difficulty = displayedRoll == null
                ? displayedDifficulty : displayedRoll.getDifficulty();

        specialDieLabel.setVisible(
                difficulty != null && (difficulty != Difficulty.EASY
                        || displayedRoll != null && displayedRoll.isSpecialRoll()));

        if (displayedRoll == null) {
            regularDieLabel.setText("Regular die: -");
            specialDieLabel.setText(specialDieName(difficulty) + ": -");
            stepsLabel.setText("Common: -    Home: -");
            regularDieLabel.setIcon(new DieIcon(0, 0, false));
            specialDieLabel.setIcon(new DieIcon(0, 0, true));
        } else {
            regularDieLabel.setText(
                    "Regular die: " + displayedRoll.getRegularValue());

            Integer multiplier = displayedRoll.getMultiplierValue();

            specialDieLabel.setText(
                    (displayedRoll.isSpecialRoll() ? "UltraBoost" : specialDieName(difficulty)) + ": "
                            + (multiplier == null ? "-" : multiplier));

            stepsLabel.setText(
                    "Common: " + displayedRoll.getCommonPathSteps()
                            + "    Home: "
                            + displayedRoll.getHomePathSteps());

            regularDieLabel.setIcon(
                    new DieIcon(displayedRoll.getRegularValue(), 0, false));
            specialDieLabel.setIcon(
                    new DieIcon(multiplier == null ? 0 : multiplier, 0, true));
        }

        updateDieAccessibility(regularDieLabel, "Regular die",
                displayedRoll == null ? 0 : displayedRoll.getRegularValue());
        updateDieAccessibility(specialDieLabel,
                displayedRoll != null && displayedRoll.isSpecialRoll()
                        ? "UltraBoost" : specialDieName(difficulty),
                displayedRoll == null || displayedRoll.getMultiplierValue() == null
                        ? 0 : displayedRoll.getMultiplierValue());

        regularDieLabel.setIconTextGap(8);
        specialDieLabel.setIconTextGap(8);
        revalidate();
        repaint();
    }

    private static void updateDieAccessibility(JLabel label, String kind, int value) {
        // Only report settled results, never the animation's intermediate faces.
        String description = kind + ": " + (value == 0 ? "not rolled" : value);
        label.getAccessibleContext().setAccessibleName(description);
        label.setToolTipText(description);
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

    public void showMessage(String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showMessage(message));
            return;
        }

        messageArea.setText(message == null ? "" : message);
        messageArea.setCaretPosition(0);
    }

    /**
     * Rebinding replaces the callback and cancels an unfinished preview.
     */
    public void setRollAction(Runnable action) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setRollAction(action));
            return;
        }

        cancelDiceAnimation();
        rollAction = action;

        for (ActionListener listener : rollButton.getActionListeners()) {
            rollButton.removeActionListener(listener);
        }

        if (action != null) {
            rollButton.addActionListener(event -> animateDiceRoll());
        }

        applyControlAvailability();
    }

    public void setTokenSelectionAction(IntConsumer handler) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> setTokenSelectionAction(handler));
            return;
        }

        tokenAction = handler;
        updateTokenButtons();
        if (handler == null) {
            boardView.setTokenSelectionHandler(null);
            boardView.setSelectedToken(null);
            return;
        }

        boardView.setTokenSelectionHandler(tokenId -> {
            if (bonusSnapshot != null && !canChooseSnapshotToken(tokenId)) return;
            // Immediate visual feedback is provisional. If the controller
            // rejects this click, it must call setSelectedToken(null).
            // Keep the highlight assignment before the callback so a
            // synchronous rejection can clear it without being overwritten.
            setSelectedToken(tokenId);
            handler.accept(tokenId);
        });
    }

    /**
     * Updates or clears the selection highlight. The controller is
     * responsible for clearing provisional feedback after a rejected move.
     */
    public void setSelectedToken(Integer tokenId) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setSelectedToken(tokenId));
            return;
        }
        boardView.setSelectedToken(tokenId);
    }

    public void setRollEnabled(boolean enabled) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setRollEnabled(enabled));
            return;
        }

        rollAllowed = enabled;
        if (!enabled) {
            cancelDiceAnimation();
        }
        applyControlAvailability();
    }

    public void setTokenSelectionEnabled(boolean enabled) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> setTokenSelectionEnabled(enabled));
            return;
        }

        selectionAllowed = enabled;
        if (!enabled) {
            clearTokenSelectionGuide();
            boardView.setSelectedToken(null);
        }
        applyControlAvailability();
    }

    /** Displays the choices supplied by the movement service for the settled roll. */
    public void setEligibleTokens(List<Token> tokens) {
        List<Token> choices = List.copyOf(tokens);
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setEligibleTokens(choices));
            return;
        }
        eligibleTokenIds = choices.stream().map(Token::getId).collect(Collectors.toUnmodifiableSet());
        tokenSelectionInstruction = describeTokenChoices(choices);
        applyControlAvailability();
    }

    private static String describeTokenChoices(List<Token> choices) {
        if (choices.isEmpty()) {
            return null;
        }
        if (choices.stream().allMatch(Token::isInCastle)) {
            return "Choose a highlighted castle token to enter.";
        }
        if (choices.stream().anyMatch(Token::isInCastle)) {
            return "Choose a highlighted castle or board token.";
        }
        String color = choices.getFirst().getOwner().getColor().name().toLowerCase(Locale.ROOT);
        return "Choose a highlighted " + color + " board token.";
    }

    private void clearTokenSelectionGuide() {
        eligibleTokenIds = Set.of();
        tokenSelectionInstruction = null;
    }

    /** Controller-supplied text for questions, opponent choices or special rolls. */
    public void setActionInstruction(String instruction) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setActionInstruction(instruction));
            return;
        }
        actionInstruction = instruction == null || instruction.isBlank()
                ? null : instruction;
        applyControlAvailability();
    }

    // Use the same controller gate and owner-relative numbering as the board.
    private void updateTokenButtons() {
        if (bonusSnapshot != null) { updateSnapshotTokenButtons(); return; }
        tokenBar.setVisible(displayedDifficulty == Difficulty.HARD);
        boolean available = tokenBar.isVisible() && boardView.isEnabled() && selectionAllowed
                && tokenAction != null && displayedPlayer != null;
        for (int i = 0; i < tokenButtons.length; i++) {
            Token token = available ? displayedPlayer.getTokens().get(i) : null;
            JButton button = tokenButtons[i];
            button.setEnabled(token != null && !token.isFinished());
            boolean highlighted = token != null && eligibleTokenIds.contains(token.getId());
            UiTheme.gameButtonColors(button, highlighted, accessProfile.highContrast());
        }
    }

    /**
     * Temporary animation locks do not overwrite controller availability.
     */
    private void applyControlAvailability() {
        if (bonusSnapshot != null) { applySnapshotControls(); return; }
        boolean finished = resultDisplayed || displayedPhase == TurnPhase.GAME_FINISHED;
        boolean canRoll = !finished && rollAllowed
                && !diceAnimating
                && rollAction != null;

        rollButton.setEnabled(canRoll);
        boolean canSelect = !finished && selectionAllowed && !diceAnimating;
        boardView.setEnabled(canSelect);
        boardView.setHighlightedTokenIds(canSelect ? eligibleTokenIds : Set.of());
        updateTokenButtons();

        rollButton.setText(diceAnimating ? "ROLLING..." : "ROLL DICE");
        refreshActionColors();

        if (diceAnimating) {
            instructionLabel.setText("Rolling the dice...");
        } else if (actionInstruction != null) {
            instructionLabel.setText(actionInstruction);
        } else if (canSelect) {
            instructionLabel.setText(tokenSelectionInstruction == null
                    ? "Choose one of your tokens." : tokenSelectionInstruction);
        } else if (canRoll) {
            instructionLabel.setText(observedSpecialTurn
                    ? "Roll the dice for your UltraBoost turn." : "Roll the dice.");
        } else if (displayedPhase == TurnPhase.WAITING_FOR_EVENT) {
            instructionLabel.setText("Follow the question or surprise below.");
        } else if (displayedPhase == TurnPhase.RESOLVING) {
            instructionLabel.setText("Moving your token. Please wait...");
        } else {
            instructionLabel.setText(
                    "Please wait for the next action.");
        }
    }

    /**
     * Plays a short preview, then invokes the controller exactly once.
     * Preview values are decorative and are never written to the model.
     */

private void animateDiceRoll() {
    if (bonusSnapshot != null) {
        if (rollButton.isEnabled() && canRollSnapshot() && rollAction != null) rollAction.run();
        return;
    }
    if (resultDisplayed || displayedPhase == TurnPhase.GAME_FINISHED || diceAnimating || !rollAllowed
            || rollAction == null || !isShowing()) {
        return;
    }

    if (reducedMotion) {
        rollAction.run();
        return;
    }
    diceAnimating = true;
    applyControlAvailability();

    regularDieLabel.setText("Rolling...");
    specialDieLabel.setText("Rolling...");

    final int[] frame = {0};
    final long generation = animationGeneration;
    final Game game = observedGame;
    final Board board = displayedBoard;
    final Player player = displayedPlayer;
    final Runnable callback = rollAction;
    final TurnPhase phase = game == null ? null
            : game.getTurnManager().getPhase();
    final DiceRollResult roll = game == null ? null : game.getCurrentRoll();
    final boolean special = game != null
            && game.getTurnManager().isSpecialTurnActive();

    if (special) {
        specialDieLabel.setVisible(true);
    }

    diceAnimationTimer = new Timer(70, event -> {
        if (generation != animationGeneration) {
            ((Timer) event.getSource()).stop();
            return;
        }
        if (observedGame != game || displayedBoard != board
                || displayedPlayer != player || rollAction != callback
                || !rollAllowed || !isShowing()
                || game != null && (game.getCurrentPlayer() != player
                    || game.getTurnManager().getPhase() != phase
                    || game.getCurrentRoll() != roll
                    || game.getTurnManager().isSpecialTurnActive() != special)) {
            cancelDiceAnimation();
            return;
        }
        frame[0]++;

        int offset = frame[0] % 2 == 0 ? 2 : -2;
        int regularPreview = 1 + frame[0] % 6;
        int specialRange = special ? 6
                : displayedDifficulty == Difficulty.MEDIUM ? 3 : 6;

        regularDieLabel.setIcon(
                new DieIcon(regularPreview, offset, false));
        specialDieLabel.setIcon(
                new DieIcon(1 + frame[0] % specialRange, -offset, true));

        if (frame[0] >= 9) {
            ((Timer) event.getSource()).stop();
            animationGeneration++;
            diceAnimationTimer = null;
            diceAnimating = false;

            updateDiceLabels();
            applyControlAvailability();

            callback.run();
        }
    });

    diceAnimationTimer.start();
}

    private void cancelDiceAnimation() {
        animationGeneration++;
        if (diceAnimationTimer != null) {
            diceAnimationTimer.stop();
            diceAnimationTimer = null;
        }

        diceAnimating = false;
        updateDiceLabels();
        applyControlAvailability();
    }

    /**
     * Refreshes the model's elapsed time; it does not own game time.
     */
    public void startDisplayTimer(LongSupplier elapsedSeconds) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> startDisplayTimer(elapsedSeconds));
            return;
        }

        if (elapsedSeconds == null) {
            throw new IllegalArgumentException("Time source is required");
        }

        stopDisplayTimer();
        timeSource = elapsedSeconds;
        updateElapsedTime(elapsedSeconds.getAsLong());
        resumeDisplayTimer();
    }

    public void stopDisplayTimer() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::stopDisplayTimer);
            return;
        }

        pauseDisplayTimer();
        timeSource = null;
    }

    private void pauseDisplayTimer() {
        timeGeneration++;
        if (displayTimer != null) {
            displayTimer.stop();
            displayTimer = null;
        }
    }

    private void resumeDisplayTimer() {
        if (resultDisplayed || displayedPhase == TurnPhase.GAME_FINISHED
                || !isShowing() || timeSource == null || displayTimer != null) {
            return;
        }
        LongSupplier source = timeSource;
        long generation = timeGeneration;
        updateElapsedTime(source.getAsLong());
        displayTimer = new Timer(1000, event -> {
            if (generation == timeGeneration && source == timeSource && isShowing()) {
                updateElapsedTime(source.getAsLong());
            }
        });
        displayTimer.start();
    }

    /** Called by the controller when leaving a game permanently. */
    public void endGameDisplay() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::endGameDisplay);
            return;
        }
        stopDisplayTimer();
        turnPulse.stop();
        if (bonusSnapshot != null) {
            localInputEnabled = false;
            bonusDice.setReducedMotion(true);
            applySnapshotControls();
            return;
        }
        boardView.setCurrentPlayer(null);
        setRollEnabled(false);
        setTokenSelectionEnabled(false);
        setActionInstruction(null);
    }

    public void showGameResult(GameResult result) {
        showGameResult(result, List.of());
    }

    /** Displays colors in ranking order when a name appears more than once. */
    public void showGameResult(GameResult result, List<PlayerColor> rankedColors) {
        java.util.Objects.requireNonNull(result, "Game result is required");
        List<String> names = result.getRankedPlayerNames();
        List<PlayerColor> colors = List.copyOf(rankedColors);
        if (!colors.isEmpty() && colors.size() != names.size()) {
            throw new IllegalArgumentException("A color is required for each ranked player");
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showGameResult(result, colors));
            return;
        }
        leaveSnapshotMode();
        if (resultDisplayed && displayedResult.getGameId().equals(result.getGameId())) return;
        displayedResult = result;
        resultDisplayed = true;
        endGameDisplay();
        long seconds = result.getDuration().getSeconds();
        String duration = String.format(java.util.Locale.ROOT, "%02d:%02d:%02d",
                seconds / 3600, (seconds / 60) % 60, seconds % 60);
        List<String> labels = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (!colors.isEmpty() && names.stream().map(Model.TextValidation::comparisonKey)
                    .filter(Model.TextValidation.comparisonKey(name)::equals).count() > 1) {
                name += " (" + colors.get(i).name() + ")";
            }
            labels.add(name);
        }
        // A literal name can match another player's name after adding the suffix.
        if (!colors.isEmpty() && labels.stream().map(Model.TextValidation::comparisonKey).distinct().count() < labels.size()) {
            for (int i = 0; i < names.size(); i++) {
                labels.set(i, colors.get(i).name() + ": " + names.get(i));
            }
        }
        StringBuilder summary = new StringBuilder("Winner: ")
                .append(labels.getFirst()).append("\n\nFinal ranking:\n");
        for (int i = 0; i < labels.size(); i++) {
            summary.append(i + 1).append(". ").append(labels.get(i)).append('\n');
        }
        summary.append("\nDifficulty: ").append(result.getDifficulty())
                .append("\nDuration: ").append(duration);
        resultText.setText(summary.toString());
        resultText.setCaretPosition(0);
        playerCard.setVisible(false);
        controls.setVisible(false);
        compactControls.setVisible(false);
        sidebar.setVisible(false);
        remove(boardCard);
        add(resultPanel, BorderLayout.CENTER);
        showSavePending();
        revalidate();
        repaint();
    }

    // Original MVC result callbacks are only for the legacy history/CSV view.
    // A snapshot save must use the explicit UUID + version overloads below.
    public void showSavePending() { updateSaveStatus("Saving result...", true); }
    public void showSaveSuccess() { updateSaveStatus("Result saved.", false); }
    public void showSaveError(String message) {
        updateSaveStatus("Result not saved: " + message, false);
    }
    private void updateSaveStatus(String message, boolean pending) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> updateSaveStatus(message, pending));
            return;
        }
        if (!resultDisplayed) return;
        savePending = pending;
        saveStatus.setText(message);
        saveStatus.setToolTipText(message);
        resultBack.setEnabled(!pending && returnToMenuAction != null);
        refreshActionColors();
    }
    public boolean isSavePending() { return bonusSnapshot != null ? bonusSaving : savePending; }
    public boolean isResultDisplayed() { return resultDisplayed || bonusResultDisplayed; }
    public void setReturnToMenuAction(Runnable action) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setReturnToMenuAction(action));
            return;
        }
        returnToMenuAction = action;
        bonusFeedback.setReturnAction(action);
        gameBack.setEnabled(action != null && !bonusSaving);
        resultBack.setEnabled(action != null && !savePending);
        refreshActionColors();
    }
    public void resetResultDisplay() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::resetResultDisplay);
            return;
        }
        if (bonusSnapshot != null) leaveSnapshotMode();
        if (resultDisplayed) {
            remove(resultPanel);
            add(boardCard, BorderLayout.CENTER);
            playerCard.setVisible(true);
            controls.setVisible(true);
            compactControls.setVisible(true);
            sidebar.setVisible(true);
        }
        resultDisplayed = false;
        displayedResult = null;
        savePending = false;
        saveStatus.setText(" ");
        saveStatus.setToolTipText(null);
        resultText.setText("");
        revalidate();
        repaint();
    }

    /**
     * Read-only session/version check for presentation callbacks. The coordinator
     * calls this on the EDT after the controller has rendered the snapshot.
     */
    public boolean isPresentingSnapshot(GameSnapshot state) {
        Objects.requireNonNull(state, "Snapshot is required");
        if (!SwingUtilities.isEventDispatchThread())
            throw new IllegalStateException("Snapshot presentation must be checked on the EDT.");
        return localInputEnabled && bonusSnapshot != null
                && bonusSnapshot.gameId().equals(state.gameId())
                && bonusSnapshot.version() == state.version();
    }

    /**
     * Presents the authoritative immutable game state. The engine owns all
     * rules, command versions, elapsed time and question handling.
     */
    public void renderSnapshot(GameSnapshot state, List<GameEvent> events) {
        Objects.requireNonNull(state, "Snapshot is required");
        List<GameEvent> copy = List.copyOf(events);
        onEdt(() -> {
            GameSnapshot previous = bonusSnapshot;
            boolean newGame = previous == null || !previous.gameId().equals(state.gameId());
            if (!newGame && state.version() < previous.version()) return;
            if (resultDisplayed) resetResultDisplay();
            if (newGame) {
                stopDisplayTimer();
                cancelDiceAnimation();
                observedGame = null;
                displayedPlayer = null;
                displayedBoard = null;
                displayedRoll = null;
                observedRoll = null;
                actionInstruction = null;
                showRules(false);
                resetSnapshotDice();
            }
            if (newGame || previous.version() != state.version()) clearBonusSaveStatus();
            bonusSnapshot = state;
            displayedPhase = state.phase();
            displayedDifficulty = state.difficulty();
            observedSpecialTurn = state.allowedCommands().contains(CommandType.SPECIAL_ROLL);
            guide.setDifficulty(state.difficulty());
            difficultyLabel.setText("Difficulty: " + state.difficulty());
            updateElapsedTime(state.elapsedMillis()/1000);
            bonusControls.setVisible(true);
            legacyDiceResults.setVisible(false);
            bonusDice.setVisible(true);
            bonusRollOwner.setVisible(true);
            boardView.setReadOnly(false);
            boardView.renderSnapshot(state);
            updateZoom();
            updateSnapshotPlayer();
            renderSnapshotDice(previous, state, copy, newGame);
            bonusFeedback.render(state, copy);
            String message = state.notice();
            if (!copy.isEmpty()) {
                message = copy.stream().map(GameEvent::message).filter(m -> !m.isBlank())
                        .collect(Collectors.joining("\n"));
            }
            if (message == null || message.isBlank()) message = state.paused() ? "Game paused." : "";
            showMessage(message);
            displayBonusResult(terminalSnapshot());
            applyControlAvailability();
            syncTurnPulse();
            refreshGame();
        });
    }

    private void resetSnapshotDice() {
        lastDisplayedSnapshotRoll = null;
        bonusRollOwner.setText("Last roll");
        bonusDice.reset();
    }

    private void renderSnapshotDice(GameSnapshot previous, GameSnapshot state,
                                    List<GameEvent> events, boolean newGame) {
        boolean motionReduced = reducedMotion || accessProfile.reducedMotion() || state.paused();
        bonusDice.setReducedMotion(motionReduced);
        LastRollDto latest = state.lastRoll();
        if (latest == null) {
            // A snapshot without physical throw evidence must never display a
            // previous turn's numbers or infer them from movement legality.
            if (lastDisplayedSnapshotRoll != null) resetSnapshotDice();
            return;
        }
        // The active seat can already be the next player; identify the thrower
        // independently so the displayed dice are not mistaken for a new turn.
        bonusRollOwner.setText("Last roll: " + latest.actor());
        if (latest.equals(lastDisplayedSnapshotRoll)) return;

        boolean forwardEvent = !newGame && latest.version() > previous.version()
                && events.stream().anyMatch(event -> event.kind() == EventKind.DICE
                        && event.eventId().equals(latest.eventId()));
        // An authoritative recovery at the same snapshot version may replace
        // previously shown evidence. Reset the presentation cache, not the game.
        if (lastDisplayedSnapshotRoll != null
                && latest.version() <= lastDisplayedSnapshotRoll.version()) {
            bonusDice.reset();
            forwardEvent = false;
        }
        lastDisplayedSnapshotRoll = latest;
        if (forwardEvent && !motionReduced) {
            bonusDice.showRoll(latest.roll(), latest.diceDifficulty(), latest.eventId());
        } else {
            bonusDice.showSettledRoll(latest.roll(), latest.diceDifficulty(), latest.eventId());
        }
    }

    public void setPauseAction(Runnable action) { onEdt(() -> { pauseAction = action; applyControlAvailability(); }); }
    public void setResumeAction(Runnable action) { onEdt(() -> { resumeAction = action; applyControlAvailability(); }); }
    public void setSaveAction(Runnable action) { onEdt(() -> { saveAction = action; applyControlAvailability(); }); }
    public void setAccessibilityAction(Runnable action) { onEdt(() -> { accessibilityAction = action; applyControlAvailability(); }); }
    public void setReplayAction(Runnable action) { onEdt(() -> bonusFeedback.setReplayAction(action)); }
    public void setReportAction(Runnable action) { onEdt(() -> bonusFeedback.setReportAction(action)); }

    /** Network controllers can disable input for seats not owned by this client. */
    public void setLocalInputEnabled(boolean enabled) {
        onEdt(() -> { localInputEnabled = enabled; applyControlAvailability(); });
    }

    public void setAccessProfile(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile is required");
        onEdt(() -> {
            accessProfile = profile;
            boardView.setAccessProfile(profile);
            bonusFeedback.setAccessProfile(profile);
            guide.setAccessProfile(profile);
            bonusDice.setAccessProfile(profile);
            bonusDice.setReducedMotion(reducedMotion || profile.reducedMotion()
                    || bonusSnapshot != null && bonusSnapshot.paused());
            baseFonts.forEach((component, font) -> component.setFont(
                    font.deriveFont(font.getSize2D() * profile.textPercent()/100f)));
            baseForegrounds.forEach((component, color) -> {
                // Gameplay buttons are styled separately according to availability.
                if (component instanceof JLabel || component instanceof JTextArea
                        || component instanceof javax.swing.JCheckBox)
                    component.setForeground(profile.highContrast() ? Color.WHITE : color);
            });
            baseBackgrounds.forEach((component, color) ->
                    component.setBackground(profile.highContrast() ? Color.BLACK : color));
            setBackground(profile.highContrast() ? Color.BLACK : BACKGROUND);
            resultPanel.setBackground(getBackground());
            if (bonusSnapshot != null) { updateZoom(); updateSnapshotPlayer(); }
            else updatePlayerLabels(displayedPlayer);
            applyControlAvailability();
            refreshActionColors();
            syncTurnPulse();
            revalidate();
            repaint();
        });
    }

    private void rememberFonts(Container container) {
        for (Component component : container.getComponents()) {
            if (component == guide || component == bonusDice || component == boardView
                    || component == eventHost || component == bonusFeedback) continue;
            if (component.getBackground() != null && !(component instanceof JButton))
                baseBackgrounds.putIfAbsent(component, component.getBackground());
            if (component.getFont() != null) baseFonts.putIfAbsent(component, component.getFont());
            if (component.getForeground() != null) baseForegrounds.putIfAbsent(component, component.getForeground());
            if (component instanceof Container nested) rememberFonts(nested);
        }
    }

    private void refreshActionColors() {
        for (JButton button : List.of(rollButton, gameBack, pauseButton, resumeButton,
                saveButton, accessButton, rulesButton, resultBack)) {
            UiTheme.gameButtonColors(button, button == rollButton, accessProfile.highContrast());
        }
    }

    private void updateZoom() {
        boolean explicitZoom = bonusSnapshot != null && accessProfile.boardPercent() > 100;
        boolean compact = bonusSnapshot != null && boardCard.getWidth() > 0 && boardCard.getHeight() > 0
                && Math.min(boardCard.getWidth(), boardCard.getHeight() - (tokenBar.isVisible() ? tokenBar.getPreferredSize().height : 0)) < 380;
        boolean zoom = explicitZoom || compact;
        int side = compact && !explicitZoom ? 380 : 640 * accessProfile.boardPercent() / 100;
        setPreferredSizeIfChanged(boardView, new Dimension(side, side));
        if (zoom && boardView.getParent() != zoomBoard.getViewport()) {
            boardCard.remove(boardView);
            zoomBoard.setViewportView(boardView);
            boardCard.add(zoomBoard, BorderLayout.CENTER);
            boardCard.revalidate();
        } else if (!zoom && boardView.getParent() != boardCard) {
            boardCard.remove(zoomBoard);
            zoomBoard.setViewportView(null);
            boardCard.add(boardView, BorderLayout.CENTER);
            boardCard.revalidate();
        }
    }

    // Keep the existing scrollable controls and board geometry independent.
    private void sizePlayerCards() {
        for (Component row : roster.getComponents()) {
            JPanel card = (JPanel) row;
            JTextArea text = (JTextArea) card.getComponent(1);
            int available = Math.max(80, rosterWidth - card.getComponent(0).getPreferredSize().width - 64);
            text.setSize(available, Short.MAX_VALUE);
        }
    }

    private void renderPlayerCards(PlayerColor actor) {
        roster.removeAll();
        boolean contrast = accessProfile.highContrast();
        int scale = accessProfile.textPercent();
        for (PlayerDto player : bonusSnapshot.players()) {
            boolean current = player.color() == actor;
            JPanel card = new JPanel(new BorderLayout(12, 0));
            card.setBackground(contrast ? Color.BLACK : UiTheme.PAPER);
            Color border = contrast ? Color.WHITE : current ? UiTheme.ROYAL_BLUE : BORDER;
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(border, current ? 3 : 1, true),
                    BorderFactory.createEmptyBorder(8, 8, 8, 8)));
            card.add(new JLabel("", AvatarAssets.icon(player.avatarId(), 48 * scale / 100, contrast), JLabel.LEADING), BorderLayout.WEST);
            int count = player.finishedTokens();
            String role = player.kind() == PlayerKind.BOT ? "Bot" : "Human";
            String name = player.name() + (current ? " · Current turn" : "");
            String summary = name + "\n" + player.color() + " · " + role + "\n"
                    + "●".repeat(count) + "○".repeat(4 - count) + "  " + count + "/4 finished";
            JTextArea text = new JTextArea(summary);
            text.setName("player:" + player.color());
            text.setEditable(false);
            text.setFocusable(false);
            text.setOpaque(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setFont(text.getFont().deriveFont(current ? Font.BOLD : Font.PLAIN, UiTheme.BODY * scale / 100f));
            text.setForeground(contrast ? Color.WHITE : current ? UiTheme.ROYAL_BLUE : TEXT);
            text.getAccessibleContext().setAccessibleName(name + ", " + player.color() + ", " + role
                    + ", " + count + " of 4 finished");
            card.add(text, BorderLayout.CENTER);
            roster.add(card);
        }
        sizePlayerCards();
        roster.setVisible(true);
        roster.revalidate();
        roster.repaint();
    }

    private void updateSnapshotPlayer() {
        PlayerColor color = bonusSnapshot.pending() == null
                ? bonusSnapshot.activePlayer() : bonusSnapshot.pending().actor();
        boolean ended = bonusSnapshot.abandoned() || bonusSnapshot.phase() == TurnPhase.GAME_FINISHED;
        renderPlayerCards(ended || bonusSnapshot.paused() ? null : color);
        PlayerDto player = bonusSnapshot.players().stream()
                .filter(p -> p.color() == color).findFirst().orElse(null);
        Color accent = accessProfile.highContrast() ? Color.WHITE : color == null ? GOLD : snapshotAccent(color);
        String name = player == null ? (color == null ? "Waiting for players" : color.name())
                : player.name() + (player.kind() == PlayerKind.BOT ? " (Computer)" : "");
        currentPlayerLabel.setText(color == null ? name : name + "'s turn");
        currentPlayerLabel.getAccessibleContext().setAccessibleName("Current turn: " + name);
        currentPlayerLabel.setToolTipText(name);
        currentPlayerLabel.setForeground(accent);
        playerColorLabel.setText("Color: " + (color == null ? "-" : color.name()));
        playerColorLabel.setForeground(accent);
        turnBeacon.setAccent(accent);
        playerCard.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,5,0,0,accent),
                BorderFactory.createEmptyBorder(10,12,10,12)));
    }

    private Color snapshotAccent(PlayerColor color) {
        if (accessProfile.highContrast()) return Color.WHITE;
        int index = switch (color) { case RED -> 0; case BLUE -> 1; case GREEN -> 2; case YELLOW -> 3; };
        int[] palette = switch (accessProfile.colorMode()) {
            case STANDARD -> null;
            case PROTAN -> new int[]{0x8E471E,0x245B82,0x226A56,0x786000};
            case DEUTAN -> new int[]{0x805819,0x245B82,0x8B3B71,0x28667B};
            case TRITAN -> new int[]{0x8E471E,0x226A56,0x8B3B71,0x786000};
            case MONOCHROME -> new int[]{0x333333,0x484848,0x555555,0x626262};
        };
        return palette == null ? playerAccent(color) : new Color(palette[index]);
    }

    private boolean terminalSnapshot() {
        return bonusSnapshot != null && (bonusSnapshot.abandoned() || bonusSnapshot.phase() == TurnPhase.GAME_FINISHED);
    }

    private boolean canActSnapshot() {
        if (bonusSnapshot == null || terminalSnapshot() || bonusSnapshot.paused() || !localInputEnabled) return false;
        PlayerColor actor = bonusSnapshot.pending() == null
                ? bonusSnapshot.activePlayer() : bonusSnapshot.pending().actor();
        return bonusSnapshot.players().stream().anyMatch(p -> p.color() == actor && p.kind() == PlayerKind.HUMAN);
    }

    private boolean canRollSnapshot() {
        return canActSnapshot() && (bonusSnapshot.allowedCommands().contains(CommandType.ROLL)
                || bonusSnapshot.allowedCommands().contains(CommandType.SPECIAL_ROLL));
    }

    private Set<Integer> snapshotTokenIds() {
        if (!canActSnapshot()) return Set.of();
        if (bonusSnapshot.allowedCommands().contains(CommandType.SELECT_TOKEN))
            return bonusSnapshot.legalMoves().stream().map(MoveDto::tokenId).collect(Collectors.toUnmodifiableSet());
        if (bonusSnapshot.allowedCommands().contains(CommandType.SELECT_OPPONENT_TOKEN) && bonusSnapshot.pending() != null)
            return Set.copyOf(bonusSnapshot.pending().eligibleTokenIds());
        return Set.of();
    }

    private boolean canChooseSnapshotToken(int id) { return snapshotTokenIds().contains(id); }

    private void updateSnapshotTokenButtons() {
        Set<Integer> ids = snapshotTokenIds();
        // The board always supports all legal choices. Number buttons are
        // secondary keyboard controls for an individual owner's four tokens.
        List<TokenDto> eligible = bonusSnapshot.tokens().stream().filter(t -> ids.contains(t.tokenId())).toList();
        java.util.Set<PlayerColor> owners = eligible.stream().map(TokenDto::owner).collect(Collectors.toSet());
        List<TokenDto> candidates = owners.size() == 1 ? bonusSnapshot.tokens().stream()
                .filter(t -> t.owner() == eligible.getFirst().owner()).toList() : List.of();
        tokenBar.setVisible(!candidates.isEmpty());
        for (int i = 0; i < tokenButtons.length; i++) {
            JButton button = tokenButtons[i];
            TokenDto token = i < candidates.size() ? candidates.get(i) : null;
            bonusTokenIds[i] = token == null ? null : token.tokenId();
            boolean allowed = token != null && ids.contains(token.tokenId()) && tokenAction != null;
            button.setEnabled(allowed);
            button.setText(String.valueOf(i+1));
            button.setToolTipText(token == null ? "Token " + (i+1) : token.owner() + " token " + (i+1));
            button.getAccessibleContext().setAccessibleName(button.getToolTipText());
            UiTheme.gameButtonColors(button, allowed, accessProfile.highContrast());
        }
    }

    private void applySnapshotControls() {
        boolean active = !terminalSnapshot();
        boolean canRoll = canRollSnapshot() && rollAction != null;
        boolean canSelect = !snapshotTokenIds().isEmpty() && tokenAction != null;
        rollButton.setEnabled(canRoll);
        rollButton.setText(observedSpecialTurn ? "ROLL ULTRABOOST" : "ROLL DICE");

        boardView.setEnabled(canSelect);
        updateSnapshotTokenButtons();
        pauseButton.setEnabled(active && localInputEnabled && !bonusSnapshot.paused()
                && bonusSnapshot.allowedCommands().contains(CommandType.PAUSE) && pauseAction != null);
        resumeButton.setEnabled(active && localInputEnabled && bonusSnapshot.paused()
                && bonusSnapshot.allowedCommands().contains(CommandType.RESUME) && resumeAction != null);
        saveButton.setEnabled(active && !bonusSaving && saveAction != null);
        accessButton.setEnabled(accessibilityAction != null);
        gameBack.setEnabled(returnToMenuAction != null && !bonusSaving);
        String instruction = terminalSnapshot() ? "Game ended." : bonusSnapshot.paused() ? "Game paused."
                : canSelect ? "Choose a highlighted token." : canRoll ? "Roll the dice."
                : bonusSnapshot.phase() == TurnPhase.WAITING_FOR_EVENT ? "Follow the question or surprise below."
                : "Please wait for the next action.";
        refreshActionColors();
        if (accessProfile.keyboardHints() && canSelect) instruction += " Use arrow keys and Enter.";
        instructionLabel.setText(instruction);
    }

    private void displayBonusResult(boolean terminal) {
        if (bonusResultDisplayed == terminal) return;
        bonusResultDisplayed = terminal;
        if (terminal) { remove(boardCard); add(bonusFeedback, BorderLayout.CENTER); }
        else { remove(bonusFeedback); add(boardCard, BorderLayout.CENTER); }
        playerCard.setVisible(!terminal);
        controls.setVisible(!terminal);
        compactControls.setVisible(!terminal);
        sidebar.setVisible(!terminal);
        if (terminal) turnPulse.stop();
        revalidate(); repaint();
    }

    /** Snapshot-mode callbacks must carry the version of the journal actually saved. */
    public void showSavePending(UUID gameId, long version) {
        onEdt(() -> updateBonusSave(gameId, version, 0, "Saving game..."));
    }

    public void showSaveSuccess(UUID gameId, long version) {
        onEdt(() -> updateBonusSave(gameId, version, 1, "Game saved."));
    }

    public void showSaveError(UUID gameId, long version, String message) {
        onEdt(() -> updateBonusSave(gameId, version, 2, Objects.requireNonNull(message)));
    }

    private void updateBonusSave(UUID id, long version, int state, String message) {
        // Never infer a callback's version from the currently displayed snapshot.
        if (bonusSnapshot == null || !bonusSnapshot.gameId().equals(id)
                || bonusSnapshot.version() != version) return;
        bonusSaving = state == 0;
        bonusSaveStatus.setText(state == 2 ? "Game not saved: " + message : message);
        bonusSaveStatus.setToolTipText(bonusSaveStatus.getText());
        switch (state) {
            case 0 -> bonusFeedback.showSavePending(id, version);
            case 1 -> bonusFeedback.showSaveSuccess(id, version);
            default -> bonusFeedback.showSaveError(id, version, message);
        }
        applySnapshotControls();
    }

    private void clearBonusSaveStatus() {
        bonusSaving = false;
        bonusSaveStatus.setText(" ");
        bonusSaveStatus.setToolTipText(null);
    }

    private void leaveSnapshotMode() {
        if (bonusSnapshot == null) return;
        displayBonusResult(false);
        bonusSnapshot = null;
        roster.removeAll();
        roster.setVisible(false);
        clearBonusSaveStatus();
        bonusFeedback.clearSession();
        resetSnapshotDice();
        bonusDice.setVisible(false);
        bonusRollOwner.setVisible(false);
        legacyDiceResults.setVisible(true);
        bonusControls.setVisible(false);
        boardView.setReadOnly(false);
        updateZoom();
        observedSpecialTurn = false;
        rollAllowed = selectionAllowed = false;
        displayedPhase = null;
        for (int i = 0; i < tokenButtons.length; i++) {
            tokenButtons[i].setToolTipText("Select token " + (i+1));
            tokenButtons[i].getAccessibleContext().setAccessibleName(tokenButtons[i].getToolTipText());
            bonusTokenIds[i] = null;
        }
    }

    private static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) action.run(); else SwingUtilities.invokeLater(action);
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

    /**
     * Resource-free die illustration.
     * Zero represents the empty face before the first roll.
     */
    private static final class DieIcon implements Icon {

        private final int value;
        private final int offset;

        private final boolean multiplier;

        private final int size;

        private DieIcon(int value, int offset, boolean multiplier) {
            this(value, offset, multiplier, 44);
        }

        private DieIcon(int value, int offset, boolean multiplier, int size) {
            this.size = size;
            this.multiplier = multiplier;
            if (value < 0 || value > 6) {
                throw new IllegalArgumentException(
                        "Die display value must be between 0 and 6");
            }

            this.value = value;
            this.offset = offset;
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(
                Component component, Graphics graphics, int x, int y) {

            Graphics2D g = (Graphics2D) graphics.create();

            try {
                // Reserve two pixels of travel and space for the lower shadow.
                double scale = Math.min((getIconWidth() - 6) / 51.0,
                        (getIconHeight() - 6) / 53.0);
                g.translate(x + (getIconWidth() - 51 * scale) / 2 + offset,
                        y + (getIconHeight() - 53 * scale) / 2 - offset);
                g.scale(scale, scale);
                g.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);

                g.setColor(new Color(0, 0, 0, 90));
                g.fillRoundRect(3, 5, 48, 48, 12, 12);

                Color top = multiplier ? new Color(255, 238, 185) : Color.WHITE;
                Color bottom = multiplier ? new Color(246, 185, 86) : new Color(200, 223, 250);
                g.setPaint(new java.awt.GradientPaint(0, 0, top, 12, 48, bottom));
                g.fillRoundRect(0, 0, 48, 48, 12, 12);
                g.setColor(multiplier ? GOLD : new Color(150, 194, 240));
                g.drawRoundRect(0, 0, 48, 48, 12, 12);

                g.setColor(new Color(23, 35, 56));

                if (value == 0) {
                    g.drawLine(19, 24, 29, 24);
                    return;
                }

                if (value % 2 == 1) {
                    pip(g, 24, 24);
                }
                if (value >= 2) {
                    pip(g, 13, 13);
                    pip(g, 35, 35);
                }
                if (value >= 4) {
                    pip(g, 35, 13);
                    pip(g, 13, 35);
                }
                if (value == 6) {
                    pip(g, 13, 24);
                    pip(g, 35, 24);
                }
            } finally {
                g.dispose();
            }
        }

        private static void pip(Graphics2D graphics, int x, int y) {
            graphics.fillOval(x - 4, y - 4, 8, 8);
        }
    }
}
