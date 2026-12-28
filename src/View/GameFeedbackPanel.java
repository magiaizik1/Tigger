package View;

import Model.AccessProfile;
import Model.BonusContracts.*;
import Model.PlayerColor;
import Model.TurnPhase;

import javax.swing.*;
import java.awt.*;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Read-only feedback, final rankings and storage status for a session. */
public final class GameFeedbackPanel extends JPanel {
    private final JLabel status = label("Waiting for game", 20, Font.BOLD);
    private final JLabel duration = label("Active time: 00:00", 14, Font.PLAIN);
    private final JLabel saveStatus = label(" ", 13, Font.PLAIN);
    private final JPanel ranking = new JPanel();
    private final JPanel content = new ResultContent();
    private final JScrollPane scroll = new JScrollPane(content,
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    private int viewportWidth;
    private Timer celebration;
    private UUID celebratedGame;
    private final JButton replay = new JButton("Replay");
    private final JButton report = new JButton("Learning report");
    private final JButton back = new JButton("Return");
    private GameSnapshot current;
    private final Set<UUID> retiredGames = new HashSet<>();
    private Runnable replayAction, reportAction, returnAction;
    // Scoped to the currently rendered game/version. CONFIRMED is a
    // monotonic terminal state for that checkpoint, not a global saved flag.
    private enum SaveState { UNCONFIRMED, PENDING, FAILED, CONFIRMED }
    private SaveState saveState = SaveState.UNCONFIRMED;
    private AccessProfile profile = AccessProfile.defaults();

    public GameFeedbackPanel() {
        super(new BorderLayout(8, 8));
        setBackground(NavigationButtonStyle.BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        getAccessibleContext().setAccessibleName("Game feedback and ranking");
        JPanel header = new JPanel();
        header.setOpaque(false);
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.add(status);
        header.add(duration);
        header.add(saveStatus);
        content.setOpaque(false);
        content.add(header, BorderLayout.NORTH);
        ranking.setOpaque(false);
        ranking.setLayout(new BoxLayout(ranking, BoxLayout.Y_AXIS));
        content.add(ranking, BorderLayout.CENTER);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.getViewport().addChangeListener(event -> {
            int width = scroll.getViewport().getExtentSize().width;
            if (width != viewportWidth) {
                viewportWidth = width;
                // Invalidate BoxLayout size caches when text needs different line breaks.
                invalidateLayoutTree(content);
                content.revalidate();
            }
        });
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(NavigationButtonStyle.BACKGROUND);
        add(scroll, BorderLayout.CENTER);
        JPanel actions = new JPanel(new GridLayout(0, 1, 0, 4));
        actions.setOpaque(false);
        for (JButton button : List.of(replay, report, back)) {
            if (button == replay) NavigationButtonStyle.primary(button);
            else NavigationButtonStyle.shell(button);
            button.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusGained(java.awt.event.FocusEvent event) {
                    content.scrollRectToVisible(SwingUtilities.convertRectangle(button.getParent(),
                            button.getBounds(), content));
                }
            });
            actions.add(button);
        }
        replay.addActionListener(e -> { if (replay.isEnabled() && replayAction != null) replayAction.run(); });
        report.addActionListener(e -> { if (report.isEnabled() && canOpenReport()) reportAction.run(); });
        back.addActionListener(e -> { if (back.isEnabled() && returnAction != null) returnAction.run(); });
        content.add(actions, BorderLayout.SOUTH);
        updateActions();
    }

    public void render(GameSnapshot snapshot, List<GameEvent> events) {
        Objects.requireNonNull(snapshot, "Snapshot is required");
        List<GameEvent> copy = List.copyOf(events);
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> render(snapshot, copy)); return;
        }
        if (retiredGames.contains(snapshot.gameId())) return;
        boolean newGame = current == null || !current.gameId().equals(snapshot.gameId());
        if (!newGame && snapshot.version() < current.version()) return;
        // A refresh may update presentation/elapsed time, but completion and
        // final ranking cannot change without a new accepted command.
        if (!newGame && snapshot.version() == current.version()
                && (snapshot.abandoned() != current.abandoned()
                    || (snapshot.phase() == TurnPhase.GAME_FINISHED) != (current.phase() == TurnPhase.GAME_FINISHED)
                    || terminal() && !snapshot.ranking().equals(current.ranking()))) return;
        if (newGame && current != null) retiredGames.add(current.gameId());
        if (newGame || snapshot.version() != current.version()) clearSaveStatus();
        current = snapshot;
        duration.setText("Active time: " + time(snapshot.elapsedMillis()) + "  •  " + snapshot.difficulty());
        if (hasPodium()) {
            status.setText("Congratulations! Winner: " + playerName(snapshot.ranking().getFirst()));
        } else if (snapshot.abandoned()) {
            status.setText("Game ended — replay only");
        } else if (snapshot.phase() == TurnPhase.GAME_FINISHED) {
            status.setText("Game finished");
        } else if (snapshot.paused()) {
            status.setText("Game paused");
        } else {
            GameEvent last = copy.isEmpty() ? null : copy.getLast();
            if (last != null && last.kind() == EventKind.ANSWERED && last.answer() != null)
                status.setText(last.answer().correct() ? "Correct answer! Well done!" : "Incorrect answer — keep learning.");
            else if (last != null && !last.message().isBlank()) status.setText(last.message());
            else if (snapshot.notice() != null && !snapshot.notice().isBlank()) status.setText(snapshot.notice());
            else status.setText(snapshot.activePlayer() == null ? "Waiting for game" : "Turn: " + playerName(snapshot.activePlayer()));
        }
        status.setToolTipText(status.getText());
        renderRanking();
        updateActions();
        revalidate(); repaint();
    }

    private boolean hasPodium() {
        if (current == null || current.abandoned() || current.phase() != TurnPhase.GAME_FINISHED) return false;
        List<PlayerColor> places = current.ranking();
        return places.size() >= 2 && places.size() == current.players().size()
                && new HashSet<>(places).size() == places.size()
                && current.players().stream().allMatch(player -> places.contains(player.color()));
    }

    private void renderPodium(List<PlayerColor> places) {
        JPanel podium = new JPanel();
        podium.setName("Victory podium");
        podium.getAccessibleContext().setAccessibleName(podium.getName());
        podium.setLayout(new BoxLayout(podium, BoxLayout.Y_AXIS));
        podium.setOpaque(false);
        podium.setAlignmentX(LEFT_ALIGNMENT);
        for (int i = 0; i < Math.min(3, places.size()); i++) {
            String text = "Place " + (i + 1) + " · " + playerName(places.get(i));
            JLabel step = label(text, i == 0 ? 19 : 16, Font.BOLD);
            PlayerColor color = places.get(i);
            current.players().stream().filter(p -> p.color() == color).findFirst().ifPresent(player ->
                    step.setIcon(AvatarAssets.icon(player.avatarId(), 56 * profile.textPercent() / 100,
                            profile.highContrast())));
            step.setIconTextGap(12);
            step.setFont(step.getFont().deriveFont(step.getFont().getSize2D() * profile.textPercent() / 100f));
            step.setForeground(profile.highContrast() ? Color.WHITE : NavigationButtonStyle.TEXT);
            step.setBackground(profile.highContrast() ? Color.BLACK : i == 0 ? NavigationButtonStyle.GOLD : NavigationButtonStyle.CARD);
            step.setOpaque(true);
            step.setToolTipText(text);
            step.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 5, 0, 0, profile.highContrast() ? Color.WHITE : seatColor(color)),
                    BorderFactory.createEmptyBorder(8, 12, 8, 12)));
            podium.add(step);
        }
        ranking.add(podium);
        if (current.gameId().equals(celebratedGame)) return;
        celebratedGame = current.gameId();
        if (profile.reducedMotion() || profile.highContrast()) return;
        // A single soft highlight, independent of the save callback and controls.
        JLabel first = (JLabel) podium.getComponent(0);
        long started = System.nanoTime();
        celebration = new Timer(32, event -> {
            double progress = Math.min(1.0, (System.nanoTime() - started) / 550_000_000.0);
            Color base = NavigationButtonStyle.GOLD;
            int lift = (int) (24 * Math.sin(Math.PI * progress));
            first.setBackground(new Color(Math.min(255, base.getRed() + lift), Math.min(255, base.getGreen() + lift), base.getBlue()));
            if (progress >= 1) stopCelebration();
        });
        celebration.start();
    }

    private void stopCelebration() {
        if (celebration != null) { celebration.stop(); celebration = null; }
    }

    @Override public void removeNotify() {
        stopCelebration();
        super.removeNotify();
    }

    private void renderRanking() {
        stopCelebration();
        ranking.removeAll();
        if (current == null) return;
        List<PlayerColor> places = current.ranking();
        boolean victory = hasPodium();
        if (victory) renderPodium(places);
        for (PlayerColor color : places) {
            int place = places.indexOf(color) + 1;
            addRow(place + ". " + playerName(color), place == 1 && victory);
        }
        for (PlayerDto player : current.players()) {
            if (!places.contains(player.color())) {
                addRow(playerName(player.color()) + "  ·  " + player.finishedTokens() + "/4 tokens finished", false);
            }
        }
    }

    private void addRow(String text, boolean winner) {
        JLabel row = label(text, winner ? 20 : 15, winner ? Font.BOLD : Font.PLAIN);
        row.setFont(row.getFont().deriveFont(row.getFont().getSize2D() * profile.textPercent() / 100f));
        row.setForeground(profile.highContrast() ? Color.WHITE : NavigationButtonStyle.TEXT);
        row.setBorder(BorderFactory.createEmptyBorder(7, 8, 7, 8));
        row.setToolTipText(text);
        ranking.add(row);
    }

    private static Color seatColor(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(0xB63843);
            case BLUE -> new Color(0x245B9A);
            case GREEN -> new Color(0x26784A);
            case YELLOW -> new Color(0xB48A1F);
        };
    }

    private String playerName(PlayerColor color) {
        // Color is a seat identity, not a visual-only distinction.
        return current.players().stream().filter(p -> p.color() == color)
                .map(p -> p.name() + " (" + color.name() + ")").findFirst().orElse(color.name());
    }

    public void setAccessProfile(AccessProfile value) {
        Objects.requireNonNull(value);
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setAccessProfile(value)); return;
        }
        profile = value;
        status.setFont(status.getFont().deriveFont(20f * value.textPercent() / 100));
        duration.setFont(duration.getFont().deriveFont(14f * value.textPercent() / 100));
        saveStatus.setFont(saveStatus.getFont().deriveFont(13f * value.textPercent() / 100));
        Color background = value.highContrast() ? Color.BLACK : NavigationButtonStyle.BACKGROUND;
        for (JButton button : List.of(replay, report, back)) {
            button.setFont(button.getFont().deriveFont(14f * value.textPercent() / 100));
            // The navigation border already draws a white outline and a double
            // keyboard-focus outline when the button background is black.
            button.setBackground(value.highContrast() ? Color.BLACK : button == replay ? NavigationButtonStyle.GOLD : NavigationButtonStyle.SURFACE);
            button.setForeground(value.highContrast() ? Color.WHITE : NavigationButtonStyle.TEXT);
        }
        setBackground(background);
        scroll.setBackground(background);
        scroll.getViewport().setBackground(background);
        duration.setForeground(value.highContrast() ? Color.WHITE : NavigationButtonStyle.TEXT);
        saveStatus.setForeground(value.highContrast() ? Color.WHITE : saveState == SaveState.FAILED ? NavigationButtonStyle.ERROR
                : saveState == SaveState.CONFIRMED ? NavigationButtonStyle.SUCCESS : NavigationButtonStyle.TEXT);
        status.setForeground(value.highContrast() ? Color.WHITE : NavigationButtonStyle.PURPLE);
        renderRanking();
        revalidate(); repaint();
    }

    public void setReplayAction(Runnable action) {
        onEdt(() -> { replayAction = action; updateActions(); });
    }

    public void setReportAction(Runnable action) {
        onEdt(() -> { reportAction = action; updateActions(); });
    }

    /**
     * A guarded host request to leave, not unconditional navigation. On a
     * failed terminal save the existing controller retries that checkpoint
     * and refuses departure. Reuse the same request for the retry affordance
     * rather than creating a second persistence writer.
     */
    public void setReturnAction(Runnable action) {
        onEdt(() -> { returnAction = action; updateActions(); });
    }

    /**
     * Every storage callback must identify the version captured when the save
     * started, not the version that happens to be displayed on completion.
     * The controller publishes the snapshot before reporting its save state.
     */
    public void showSavePending(UUID gameId, long version) {
        updateSave(gameId, version, "Saving game...", SaveState.PENDING);
    }

    public void showSaveSuccess(UUID gameId, long version) {
        updateSave(gameId, version, "Game saved.", SaveState.CONFIRMED);
    }

    public void showSaveError(UUID gameId, long version, String message) {
        updateSave(gameId, version, "Game not saved: " + Objects.requireNonNull(message), SaveState.FAILED);
    }

    private void updateSave(UUID id, long version, String message, SaveState next) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> updateSave(id, version, message, next)); return;
        }
        if (current == null || !current.gameId().equals(id) || current.version() != version) return;
        // No late PENDING/FAILED message may reopen an acknowledged version.
        // An actual newer frame resets the state, and a failed version can
        // still transition through PENDING on retry before it is confirmed.
        if (saveState == SaveState.CONFIRMED) return;
        saveState = next;
        saveStatus.setForeground(profile.highContrast() ? Color.WHITE : next == SaveState.FAILED ? NavigationButtonStyle.ERROR
                : next == SaveState.CONFIRMED ? NavigationButtonStyle.SUCCESS : NavigationButtonStyle.TEXT);
        saveStatus.setText(message);
        saveStatus.setToolTipText(message);
        updateActions();
    }

    private void clearSaveStatus() {
        saveState = SaveState.UNCONFIRMED;
        saveStatus.setText(" ");
        saveStatus.setToolTipText(null);
    }

    /** Called when the host leaves snapshot mode, even if it later resumes the same game. */
    void clearSession() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::clearSession); return;
        }
        current = null;
        retiredGames.clear();
        clearSaveStatus();
        status.setText("Waiting for game");
        status.setToolTipText(null);
        duration.setText("Active time: 00:00");
        renderRanking();
        updateActions();
    }

    private boolean terminal() {
        return current != null && (current.abandoned() || current.phase() == TurnPhase.GAME_FINISHED);
    }

    private boolean canOpenReport() {
        return current != null && current.players().stream().anyMatch(player -> player.kind() == PlayerKind.HUMAN)
                && (!terminal() || saveState == SaveState.CONFIRMED) && reportAction != null;
    }

    private void updateActions() {
        boolean finished = terminal();
        boolean confirmed = saveState == SaveState.CONFIRMED;
        boolean retry = finished && saveState == SaveState.FAILED;
        replay.setEnabled(finished && confirmed && replayAction != null);
        // During a final save the learning report must not navigate to
        // partially persisted data. Active-session behavior is unchanged.
        report.setEnabled(canOpenReport());
        back.setText(retry ? "Retry save" : "Return");
        back.setToolTipText(retry ? "Retry saving this result before returning."
                : finished && !confirmed ? "Wait for the final save to finish." : null);
        back.setEnabled(current != null && returnAction != null
                && saveState != SaveState.PENDING && (!finished || confirmed || retry));
    }

    private static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) action.run();
        else SwingUtilities.invokeLater(action);
    }

    private static String time(long millis) {
        long seconds = millis / 1000;
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    private JLabel label(String text, int size, int style) {
        JLabel result = new WrappingLabel(text);
        result.putClientProperty("html.disable", Boolean.TRUE);
        result.setFont(new Font(Font.SANS_SERIF, style, size));
        result.setForeground(NavigationButtonStyle.TEXT);
        result.setAlignmentX(LEFT_ALIGNMENT);
        return result;
    }

    private static void invalidateLayoutTree(Container root) {
        for (Component child : root.getComponents())
            if (child instanceof Container nested) invalidateLayoutTree(nested);
        root.invalidate();
    }

    /** A result may grow vertically, never horizontally past its viewport. */
    private static final class ResultContent extends JPanel implements Scrollable {
        private ResultContent() { super(new BorderLayout(8, 8)); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(24, visible.height - 24);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private int resultWidth() {
        if (scroll != null && scroll.getViewport().getExtentSize().width > 0)
            return scroll.getViewport().getExtentSize().width;
        Insets insets = getInsets();
        int available = getWidth() - insets.left - insets.right;
        return available > 0 ? available : 600;
    }

    /**
     * Width-aware plain-text label. Retains the original text and tooltip for
     * assistive technology, and wraps even long unbroken player names without
     * interpreting user-supplied text as HTML. Text and icon share the same row.
     */
    private final class WrappingLabel extends JLabel {
        private WrappingLabel(String text) { super(text); }

        private int iconWidth() {
            return getIcon() == null ? 0 : getIcon().getIconWidth() + getIconTextGap();
        }

        private List<TextLayout> lines(int width) {
            Insets insets = getInsets();
            int textWidth = Math.max(1, width - insets.left - insets.right - iconWidth());
            var context = getFontMetrics(getFont()).getFontRenderContext();
            List<TextLayout> result = new ArrayList<>();
            String text = Objects.requireNonNullElse(getText(), "");
            for (String paragraph : text.split("\\R", -1)) {
                AttributedString attributed = new AttributedString(paragraph.isEmpty() ? " " : paragraph);
                attributed.addAttribute(TextAttribute.FONT, getFont());
                var iterator = attributed.getIterator();
                var measurer = new LineBreakMeasurer(iterator, context);
                while (measurer.getPosition() < iterator.getEndIndex())
                    result.add(measurer.nextLayout(textWidth));
            }
            return result;
        }

        private float textHeight(List<TextLayout> lines) {
            float height = 0;
            for (TextLayout line : lines) height += line.getAscent() + line.getDescent() + line.getLeading();
            return height;
        }

        @Override public Dimension getPreferredSize() {
            int width = resultWidth();
            Insets insets = getInsets();
            int iconHeight = getIcon() == null ? 0 : getIcon().getIconHeight();
            int height = insets.top + insets.bottom
                    + Math.max(iconHeight, (int) Math.ceil(textHeight(lines(width))));
            return new Dimension(width, height);
        }

        @Override public Dimension getMinimumSize() { return new Dimension(1, getPreferredSize().height); }
        @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                if (isOpaque()) {
                    g.setColor(getBackground());
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
                Insets insets = getInsets();
                int innerHeight = Math.max(0, getHeight() - insets.top - insets.bottom);
                if (getIcon() != null)
                    getIcon().paintIcon(this, g, insets.left,
                            insets.top + Math.max(0, (innerHeight - getIcon().getIconHeight()) / 2));
                List<TextLayout> wrapped = lines(getWidth());
                int left = insets.left + iconWidth();
                int right = getWidth() - insets.right;
                float y = insets.top + Math.max(0, (innerHeight - textHeight(wrapped)) / 2);
                g.setColor(getForeground());
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                for (TextLayout line : wrapped) {
                    y += line.getAscent();
                    line.draw(g, line.isLeftToRight() ? left : Math.max(left, right - line.getAdvance()), y);
                    y += line.getDescent() + line.getLeading();
                }
            } finally { g.dispose(); }
        }
    }
}
