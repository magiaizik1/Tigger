package View;

import Model.AccessProfile;
import Model.BonusContracts.*;
import Model.PlayerColor;
import Model.TurnPhase;

import javax.swing.*;
import java.awt.*;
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
    private final JPanel content = new JPanel(new BorderLayout(8, 8));
    private final JScrollPane scroll = new JScrollPane(content);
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
        setBackground(GameGuidePanel.BACKGROUND);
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
        scroll.getHorizontalScrollBar().setUnitIncrement(24);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(GameGuidePanel.BACKGROUND);
        add(scroll, BorderLayout.CENTER);
        JPanel actions = new JPanel(new GridLayout(0, 1, 0, 4));
        actions.setOpaque(false);
        for (JButton button : List.of(replay, report, back)) {
            NavigationButtonStyle.apply(button);
            button.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusGained(java.awt.event.FocusEvent event) {
                    content.scrollRectToVisible(SwingUtilities.convertRectangle(button.getParent(),
                            button.getBounds(), content));
                }
            });
            actions.add(button);
        }
        replay.addActionListener(e -> { if (replay.isEnabled() && replayAction != null) replayAction.run(); });
        report.addActionListener(e -> { if (report.isEnabled() && reportAction != null) reportAction.run(); });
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
            step.setForeground(profile.highContrast() ? Color.WHITE : i == 0 ? GameGuidePanel.GOLD : GameGuidePanel.TEXT);
            step.setBackground(profile.highContrast() ? Color.BLACK : GameGuidePanel.SURFACE);
            step.setOpaque(true);
            step.setToolTipText(text);
            step.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 4, 0, 0, step.getForeground()),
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
            Color base = GameGuidePanel.SURFACE;
            int lift = (int) (24 * Math.sin(Math.PI * progress));
            first.setBackground(new Color(base.getRed() + lift, base.getGreen() + lift, base.getBlue()));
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
        row.setForeground(profile.highContrast() ? Color.WHITE : winner ? GameGuidePanel.GOLD : GameGuidePanel.TEXT);
        row.setBorder(BorderFactory.createEmptyBorder(7, 8, 7, 8));
        row.setToolTipText(text);
        ranking.add(row);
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
        for (JButton button : List.of(replay, report, back))
            button.setFont(button.getFont().deriveFont(14f * value.textPercent() / 100));
        scroll.getViewport().setBackground(value.highContrast() ? Color.BLACK : GameGuidePanel.BACKGROUND);
        duration.setForeground(value.highContrast() ? Color.WHITE : GameGuidePanel.TEXT);
        saveStatus.setForeground(value.highContrast() ? Color.WHITE : GameGuidePanel.TEXT);
        status.setForeground(value.highContrast() ? Color.WHITE : GameGuidePanel.GOLD);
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

    private void updateActions() {
        boolean finished = terminal();
        boolean confirmed = saveState == SaveState.CONFIRMED;
        boolean retry = finished && saveState == SaveState.FAILED;
        replay.setEnabled(finished && confirmed && replayAction != null);
        // During a final save the learning report must not navigate to
        // partially persisted data. Active-session behavior is unchanged.
        report.setEnabled(current != null && (!finished || confirmed) && reportAction != null);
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

    private static JLabel label(String text, int size, int style) {
        JLabel result = new JLabel(text);
        result.putClientProperty("html.disable", Boolean.TRUE);
        result.setFont(new Font(Font.SANS_SERIF, style, size));
        result.setForeground(GameGuidePanel.TEXT);
        return result;
    }
}
