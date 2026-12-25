package View;

import Model.AccessProfile;
import Model.BonusContracts.Command;
import Model.BonusContracts.CommandType;
import Model.BonusContracts.GameSnapshot;
import Model.BonusContracts.PendingDto;
import Model.BonusContracts.QuestionDto;
import Model.ExtraContracts.TutorialState;
import Model.ExtraContracts.TutorialStep;
import Model.PlayerColor;
import Model.TurnPhase;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A tutorial-only view. It displays the demo snapshot supplied by its controller
 * and sends commands to the injected demo callback, never to the active game.
 * Create and update this panel on the Swing event dispatch thread.
 */
public final class TutorialPanel extends JPanel {
    private static final String[] STEP_TITLES = {
            "Game setup", "Roll the dice", "Choose a token", "Move a token",
            "Answer a question", "Surprise squares", "Double block and capture",
            "Reach the finish", "Accessibility"
    };

    private final JLabel progress = label("tutorialProgress");
    private final JLabel instruction = label("tutorialInstruction");
    private final JLabel gameInfo = label("tutorialGameInfo");
    private final JLabel question = label("tutorialQuestion");
    private final JLabel feedback = label("tutorialFeedback");
    private final JLabel status = label("tutorialStatus");
    private final BoardView demo = new BoardView();
    private final JScrollPane boardScroll = new JScrollPane(demo);
    private final Content body = new Content();
    private final JScrollPane scroll = new JScrollPane(body);
    private final JPanel actions = new JPanel();
    private final JPanel navigation = new JPanel(new GridLayout(2, 2, 8, 8));
    private final JButton back = button("Back", "tutorialBack", KeyEvent.VK_B);
    private final JButton next = button("Next", "tutorialNext", KeyEvent.VK_N);
    private final JButton skip = button("Skip tutorial", "tutorialSkip", KeyEvent.VK_K);
    private final JButton read = button("Read aloud", "tutorialRead", KeyEvent.VK_L);
    private final List<Choice> choices = new ArrayList<>();

    private TutorialState state;
    private GameSnapshot snapshot;
    private AccessProfile access = AccessProfile.defaults();
    private Consumer<Command> action;
    private Runnable backAction, skipAction, returnAction, nextAction;
    private Consumer<String> readAloudAction;
    private boolean busy;
    private boolean tokenGrid;
    private int lastWrapWidth = -1;

    private record Choice(CommandType type, Integer value, PlayerColor target, JButton button) {}

    public TutorialPanel() {
        super(new BorderLayout(8, 8));
        setName("tutorialPanel");
        getAccessibleContext().setAccessibleName("Interactive tutorial");
        setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        actions.setLayout(new BoxLayout(actions, BoxLayout.Y_AXIS));
        demo.setName("tutorialDemoBoard");
        demo.getAccessibleContext().setAccessibleName("Isolated tutorial demo board");
        demo.setReadOnly(true);
        demo.setTokenSelectionHandler(this::selectBoardToken);
        boardScroll.setName("tutorialBoardScroll");
        boardScroll.setPreferredSize(new Dimension(540, 395));
        boardScroll.setMinimumSize(new Dimension(100, 180));
        boardScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 395));
        boardScroll.setBorder(BorderFactory.createEmptyBorder());
        boardScroll.getVerticalScrollBar().setUnitIncrement(20);
        boardScroll.getHorizontalScrollBar().setUnitIncrement(20);
        boardScroll.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { resizeBoard(); }
        });
        navigation.add(back);
        navigation.add(next);
        navigation.add(skip);
        navigation.add(read);
        navigation.setOpaque(false);
        actions.setOpaque(false);
        arrangeContent(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { wrapText(); }
        });
        add(scroll, BorderLayout.CENTER);
        add(navigation, BorderLayout.SOUTH);
        back.addActionListener(e -> { if (back.isEnabled()) invoke(backAction); });
        skip.addActionListener(e -> { if (skip.isEnabled()) invoke(skipAction); });
        next.addActionListener(e -> continueTutorial());
        read.addActionListener(e -> { if (read.isEnabled()) readOut(); });

        setText(progress, "Interactive tutorial");
        setText(instruction, "The tutorial will appear here when started.");
        boardScroll.setVisible(false);
        applyAppearance();
        refreshControls();
    }

    /** The callback must be connected only to TutorialController.advance. */
    public void setAction(Consumer<Command> action) {
        this.action = action;
        refreshControls();
    }

    public void setBackAction(Runnable action) { backAction = action; refreshControls(); }
    public void setSkipAction(Runnable action) { skipAction = action; refreshControls(); }
    public void setReturnAction(Runnable action) { returnAction = action; refreshControls(); }

    /**
     * Optional adapter for an instructional Next without an engine action.
     * By default such a Next sends null to the TutorialController callback.
     * The controller still decides whether its current step may advance.
     */
    public void setNextAction(Runnable action) { nextAction = action; refreshControls(); }

    public void setReadAloudAction(Consumer<String> action) {
        readAloudAction = action;
        refreshControls();
    }

    /** Only the controller's authoritative state and demo snapshot are rendered. */
    public void render(TutorialState value, GameSnapshot frame) {
        Objects.requireNonNull(value, "Tutorial state is required.");
        boolean changed = !value.equals(state) || !Objects.equals(frame, snapshot);
        state = value;
        snapshot = frame;
        busy = false;
        setText(status, "");
        setText(progress, value.completed() ? "Tutorial complete"
                : "Step " + (value.step().ordinal() + 1) + " of " + TutorialStep.values().length
                    + " — " + STEP_TITLES[value.step().ordinal()]);
        setText(instruction, value.instruction());
        boardScroll.setVisible(frame != null);
        if (frame != null) {
            demo.setReadOnly(true);
            demo.renderSnapshot(frame);
        }
        renderDetails();
        rebuildChoices();
        refreshControls();
        if (changed && access.narration() && readAloudAction != null) readOut();
        revalidate();
        repaint();
    }

    /** Unlock input and show a controller-supplied error without advancing the step. */
    public void showError(String message) {
        busy = false;
        setText(status, Objects.requireNonNull(message));
        refreshControls();
    }

    public void setAccessProfile(AccessProfile profile) {
        access = Objects.requireNonNull(profile);
        demo.setAccessProfile(profile);
        resizeBoard();
        applyAppearance();
        refreshControls();
    }

    private void renderDetails() {
        if (snapshot == null) {
            setText(gameInfo, "");
            setText(question, "");
            setText(feedback, "");
            return;
        }
        StringBuilder details = new StringBuilder("Demo • ").append(title(snapshot.difficulty().name()));
        if (snapshot.activePlayer() != null)
            details.append(" • Turn: ").append(title(snapshot.activePlayer().name()));
        if (snapshot.roll() != null) {
            details.append(" • Roll: ").append(snapshot.roll().regular());
            if (snapshot.roll().multiplier() != null)
                details.append(" • Multiplier: ").append(snapshot.roll().multiplier());
        }
        if (snapshot.paused()) details.append(" • Paused");
        if (snapshot.abandoned()) details.append(" • Ended");
        setText(gameInfo, details.toString());
        QuestionDto q = pendingQuestion();
        setText(question, q == null ? "" : q.text());
        String notice = snapshot.notice() == null ? "" : snapshot.notice();
        // Never display an older answer while an unanswered question is active.
        if (state.step() == TutorialStep.QUESTION && snapshot.lastAnswer() != null
                && !snapshot.allowedCommands().contains(CommandType.ANSWER)
                && !(q != null && snapshot.pending() != null && !snapshot.pending().requiresAck())) {
            var answer = snapshot.lastAnswer();
            String answerText = answer.correct() ? "Correct!" : "Incorrect.";
            if (q != null && q.id() == answer.questionId()) {
                answerText += "\nYour answer: " + q.options().get(answer.selectedIndex())
                        + "\nCorrect answer: " + q.options().get(answer.correctIndex());
            } else {
                answerText += " Correct option: " + (char) ('A' + answer.correctIndex()) + ".";
            }
            notice = notice.isBlank() ? answerText : notice + "\n" + answerText;
        }
        setText(feedback, notice);
    }

    private boolean instructional() {
        return state != null && (state.step() == TutorialStep.SETUP
                || state.step() == TutorialStep.ACCESSIBILITY);
    }

    private boolean can(CommandType type) {
        return state != null && !state.completed() && !instructional()
                && snapshot != null && !snapshot.paused() && !snapshot.abandoned()
                && snapshot.phase() != TurnPhase.GAME_FINISHED
                && snapshot.allowedCommands().contains(type) && actor(type) != null;
    }

    private PlayerColor actor(CommandType type) {
        if (snapshot == null) return null;
        PendingDto event = snapshot.pending();
        // Pending-event commands must use the event's actor, not the target color.
        return switch (type) {
            case ANSWER, SELECT_OPPONENT, OPPONENT_ROLL, SELECT_OPPONENT_TOKEN, ACK ->
                    event == null ? snapshot.activePlayer() : event.actor();
            case SPECIAL_ROLL, SELECT_TOKEN ->
                    event == null ? snapshot.activePlayer() : event.actor();
            default -> snapshot.activePlayer();
        };
    }

    private QuestionDto pendingQuestion() {
        return snapshot == null || snapshot.pending() == null ? null : snapshot.pending().question();
    }

    private Set<Integer> eligible(CommandType type) {
        Set<Integer> ids = new LinkedHashSet<>();
        if (!can(type)) return ids;
        if (type == CommandType.SELECT_TOKEN)
            snapshot.legalMoves().forEach(move -> ids.add(move.tokenId()));
        else if (type == CommandType.SELECT_OPPONENT_TOKEN && snapshot.pending() != null)
            ids.addAll(snapshot.pending().eligibleTokenIds());
        return ids;
    }

    private void rebuildChoices() {
        actions.removeAll();
        choices.clear();
        tokenGrid = !eligible(CommandType.SELECT_TOKEN).isEmpty()
                || !eligible(CommandType.SELECT_OPPONENT_TOKEN).isEmpty();
        actions.setLayout(tokenGrid ? new GridLayout(0, 2, 6, 5)
                : new BoxLayout(actions, BoxLayout.Y_AXIS));
        arrangeContent(tokenGrid);
        if (can(CommandType.ROLL)) addChoice(CommandType.ROLL, null, null, "Roll dice", KeyEvent.VK_R);
        if (can(CommandType.SPECIAL_ROLL)) addChoice(CommandType.SPECIAL_ROLL, null, null, "Roll special dice", KeyEvent.VK_R);
        if (can(CommandType.OPPONENT_ROLL)) addChoice(CommandType.OPPONENT_ROLL, null, null, "Roll for opponent", KeyEvent.VK_R);
        for (CommandType type : List.of(CommandType.SELECT_TOKEN, CommandType.SELECT_OPPONENT_TOKEN)) {
            for (int id : eligible(type)) {
                addChoice(type, id, null, "Choose " + tokenLabel(id), 0);
            }
        }
        QuestionDto q = pendingQuestion();
        if (can(CommandType.ANSWER) && q != null) {
            for (int i = 0; i < q.options().size(); i++)
                addChoice(CommandType.ANSWER, i, null, (char) ('A' + i) + ". " + q.options().get(i),
                        KeyEvent.VK_1 + i);
        }
        if (can(CommandType.SELECT_OPPONENT) && snapshot.pending() != null) {
            for (PlayerColor color : snapshot.pending().opponents())
                addChoice(CommandType.SELECT_OPPONENT, null, color, "Choose " + title(color.name()), 0);
        }
        actions.setVisible(!choices.isEmpty());
        applyAppearance();
    }

    /** Match the visible R1/B1 labels produced by BoardView, not internal IDs. */
    private String tokenLabel(int id) {
        java.util.Map<PlayerColor, Integer> numbers = new java.util.EnumMap<>(PlayerColor.class);
        for (var token : snapshot.tokens()) {
            int number = numbers.merge(token.owner(), 1, Integer::sum);
            if (token.tokenId() == id)
                return title(token.owner().name()) + " token " + token.owner().name().charAt(0) + number;
        }
        return "token " + id;
    }

    private void addChoice(CommandType type, Integer value, PlayerColor target, String text, int mnemonic) {
        String name = "tutorial" + type.name() + (value != null ? value : target != null ? target.name() : "");
        JButton button = button(text, name, mnemonic);
        button.putClientProperty("rawText", text);
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        Choice choice = new Choice(type, value, target, button);
        choices.add(choice);
        button.addActionListener(e -> { if (button.isEnabled() && choices.contains(choice))
            send(type, value, target); });
        actions.add(button);
        if (!tokenGrid) actions.add(Box.createVerticalStrut(5));
    }

    private void arrangeContent(boolean boardFirst) {
        body.removeAll();
        List<JComponent> components = new ArrayList<>(List.of(progress, instruction, gameInfo, question));
        if (boardFirst) components.add(boardScroll);
        components.add(actions);
        components.add(feedback);
        if (!boardFirst) components.add(boardScroll);
        components.add(status);
        for (JComponent component : components) {
            component.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(component);
            body.add(Box.createVerticalStrut(8));
        }
    }

    private void selectBoardToken(int tokenId) {
        if (eligible(CommandType.SELECT_TOKEN).contains(tokenId))
            send(CommandType.SELECT_TOKEN, tokenId, null);
        else if (eligible(CommandType.SELECT_OPPONENT_TOKEN).contains(tokenId))
            send(CommandType.SELECT_OPPONENT_TOKEN, tokenId, null);
    }

    private void send(CommandType type, Integer value, PlayerColor target) {
        if (busy || action == null || !can(type)) return;
        boolean valid = switch (type) {
            case SELECT_TOKEN, SELECT_OPPONENT_TOKEN -> value != null && eligible(type).contains(value);
            case ANSWER -> value != null && pendingQuestion() != null && value >= 0
                    && value < pendingQuestion().options().size();
            case SELECT_OPPONENT -> snapshot.pending() != null && snapshot.pending().opponents().contains(target);
            case ACK -> choices.isEmpty() && !hasRequiredInput();
            case ROLL, SPECIAL_ROLL, OPPONENT_ROLL -> true;
            default -> false;
        };
        if (!valid) return;
        Command command = new Command(UUID.randomUUID(), snapshot.version(), actor(type), type, value, target);
        invoke(() -> action.accept(command));
    }

    private boolean hasRequiredInput() {
        return List.of(CommandType.ROLL, CommandType.SPECIAL_ROLL, CommandType.SELECT_TOKEN,
                CommandType.ANSWER, CommandType.SELECT_OPPONENT, CommandType.OPPONENT_ROLL,
                CommandType.SELECT_OPPONENT_TOKEN).stream().anyMatch(this::can);
    }

    private boolean informationalNext() {
        if (state == null || state.completed()) return false;
        if (instructional()) return true;
        // A completed demonstration can have no remaining game command.
        return snapshot != null && !snapshot.paused() && !snapshot.abandoned()
                && !hasRequiredInput() && !can(CommandType.ACK)
                && (state.step() == TutorialStep.MOVE || state.step() == TutorialStep.FINISH)
                && snapshot.phase() == TurnPhase.GAME_FINISHED;
    }

    private void continueTutorial() {
        if (!next.isEnabled()) return;
        if (state.completed()) invoke(returnAction);
        else if (!hasRequiredInput() && can(CommandType.ACK)) send(CommandType.ACK, null, null);
        else if (informationalNext()) {
            if (nextAction != null) invoke(nextAction);
            else if (action != null) invoke(() -> action.accept(null));
        }
    }

    private void invoke(Runnable callback) {
        if (busy || callback == null) return;
        busy = true;
        setText(status, "");
        refreshControls();
        try {
            callback.run();
        } catch (RuntimeException ex) {
            showError("Could not complete the tutorial action. Please try again.");
        }
        // Input stays locked until render or showError, including asynchronous callbacks.
    }

    private void refreshControls() {
        boolean active = state != null && !state.completed() && !busy;
        for (Choice choice : choices)
            choice.button().setEnabled(active && action != null && can(choice.type()));
        boolean tokens = active && action != null && (!eligible(CommandType.SELECT_TOKEN).isEmpty()
                || !eligible(CommandType.SELECT_OPPONENT_TOKEN).isEmpty());
        demo.setReadOnly(!tokens);
        demo.setEnabled(tokens);
        back.setEnabled(active && backAction != null && state.step() != TutorialStep.SETUP);
        skip.setEnabled(active && skipAction != null);
        String nextText = state != null && state.completed() ? "Return to start" : "Next";
        next.putClientProperty("navigationText", nextText);
        next.getAccessibleContext().setAccessibleName(nextText);
        wrapNavigation();
        next.setEnabled(!busy && state != null && (state.completed() ? returnAction != null
                : !hasRequiredInput() && can(CommandType.ACK) ? action != null
                : informationalNext() && (nextAction != null || action != null)));
        read.setEnabled(state != null && readAloudAction != null);
    }

    private void readOut() {
        if (state == null || readAloudAction == null) return;
        StringBuilder narration = new StringBuilder();
        for (JLabel label : List.of(progress, instruction, gameInfo, question, feedback)) {
            if (label.isVisible()) narration.append(label.getClientProperty("rawText")).append(". ");
        }
        for (Choice choice : choices)
            narration.append(choice.button().getClientProperty("rawText")).append(". ");
        try { readAloudAction.accept(narration.toString()); }
        catch (RuntimeException ex) { setText(status, "Read aloud is unavailable."); }
    }

    private void resizeBoard() {
        int width = boardScroll.getWidth(), height = boardScroll.getHeight();
        if (width <= 0 || height <= 0) return;
        int side = Math.max(100, Math.min(width, height) - 3) * access.boardPercent() / 100;
        Dimension size = new Dimension(side, side);
        if (!size.equals(demo.getPreferredSize())) {
            demo.setPreferredSize(size);
            demo.revalidate();
        }
    }

    private void applyAppearance() {
        Color background = access.highContrast() ? Color.BLACK : GameGuidePanel.BACKGROUND;
        Color foreground = access.highContrast() ? Color.WHITE : GameGuidePanel.TEXT;
        Color surface = access.highContrast() ? Color.BLACK : GameGuidePanel.SURFACE;
        Color border = access.highContrast() ? Color.WHITE : GameGuidePanel.BORDER;
        setBackground(background);
        body.setBackground(background);
        scroll.getViewport().setBackground(background);
        boardScroll.getViewport().setBackground(background);
        for (JLabel label : List.of(progress, instruction, gameInfo, question, feedback, status)) {
            int base = label == progress ? 19 : label == instruction || label == question ? 16 : 14;
            label.setFont(new Font(Font.SANS_SERIF, label == progress || label == question
                    ? Font.BOLD : Font.PLAIN, base * access.textPercent() / 100));
            label.setForeground(foreground);
        }
        List<JButton> buttons = new ArrayList<>(List.of(back, next, skip, read));
        choices.forEach(choice -> buttons.add(choice.button()));
        for (JButton button : buttons) {
            button.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13 * access.textPercent() / 100));
            button.setForeground(foreground);
            button.setBackground(surface);
            button.setOpaque(true);
            button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(border),
                    BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        }
        wrapText();
        revalidate();
    }

    private void setText(JLabel label, String text) {
        label.putClientProperty("rawText", text);
        label.getAccessibleContext().setAccessibleName(text);
        label.setVisible(!text.isBlank());
        wrapLabel(label);
    }

    @Override public void doLayout() {
        super.doLayout();
        // BorderLayout has now sized the outer scroll pane. Use its actual viewport
        // bounds after layout so long labels reflow immediately on a smaller window.
        scroll.doLayout();
        if (availableWidth() != lastWrapWidth) {
            wrapText();
            body.revalidate();
        }
    }

    private void wrapText() {
        lastWrapWidth = availableWidth();
        for (JLabel label : List.of(progress, instruction, gameInfo, question, feedback, status)) wrapLabel(label);
        for (Choice choice : choices) {
            JButton button = choice.button();
            String text = (String) button.getClientProperty("rawText");
            int width = tokenGrid ? (availableWidth() - 6) / 2 : availableWidth();
            setWrapped(button, text, Math.max(60, width - 32));
        }
        actions.setMaximumSize(new Dimension(Integer.MAX_VALUE, actions.getPreferredSize().height));
        wrapNavigation();
    }

    private void wrapNavigation() {
        int width = navigation.getWidth() > 0 ? (navigation.getWidth() - 8) / 2 : availableWidth() / 2;
        for (JButton button : List.of(back, next, skip, read)) {
            String raw = (String) button.getClientProperty("navigationText");
            if (raw == null) continue;
            int available = Math.max(55, width - 23);
            if (button.getFontMetrics(button.getFont()).stringWidth(raw) <= available)
                button.setText(raw);
            else setWrapped(button, raw, available);
        }
    }

    private void wrapLabel(JLabel label) {
        Object value = label.getClientProperty("rawText");
        if (value instanceof String text) setWrapped(label, text, Math.max(75, availableWidth() - 10));
    }

    private int availableWidth() {
        int width = scroll.getViewport().getWidth();
        return width > 0 ? width : 540;
    }

    /** Swing HTML CSS units may be wider than device pixels; measure and compensate. */
    private static void setWrapped(JComponent component, String text, int width) {
        Consumer<String> setter = component instanceof JLabel label ? label::setText
                : ((JButton) component)::setText;
        int cssWidth = width;
        setter.accept(html(text, cssWidth));
        Insets insets = component.getInsets();
        int measured = component.getPreferredSize().width - insets.left - insets.right;
        if (measured > width) {
            cssWidth = Math.max(20, (int) ((long) cssWidth * width / measured) - 2);
            setter.accept(html(text, cssWidth));
        }
    }

    private static String html(String value, int width) {
        return "<html><div style='width:" + width + "px'>"
                + value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                       .replace("\n", "<br>") + "</div></html>";
    }

    private static String title(String value) {
        return value.substring(0, 1) + value.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static JLabel label(String name) {
        JLabel label = new JLabel();
        label.setName(name);
        label.setVisible(false);
        return label;
    }

    private static JButton button(String text, String name, int mnemonic) {
        JButton button = new JButton(text);
        button.putClientProperty("navigationText", text);
        button.setName(name);
        button.getAccessibleContext().setAccessibleName(text);
        if (mnemonic != 0) button.setMnemonic(mnemonic);
        return button;
    }

    private static final class Content extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(620, 630); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 20; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(20, r.height - 20); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
