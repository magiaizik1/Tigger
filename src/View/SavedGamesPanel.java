package View;

import Model.AccessProfile;
import Model.BonusContracts.GameSnapshot;
import Model.SavedGameRepository.SaveInfo;

import javax.swing.*;
import javax.swing.event.ChangeListener;
import java.awt.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Presents saved sessions and navigates immutable replay frames.
 * The controller owns storage, restoration, and deletion; this view never
 * submits game commands or mutates a journal.
 */
public final class SavedGamesPanel extends JPanel {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm")
            .withZone(ZoneId.systemDefault());
    private final DefaultListModel<SaveInfo> model = new DefaultListModel<>();
    private final JList<SaveInfo> saves = new JList<>(model);
    private final BoardView board = new BoardView();
    private final DiceAnimationPanel recordedDice = new DiceAnimationPanel();
    private final JLabel recordedDiceLabel = new JLabel("Recorded dice");
    private final JPanel replayBoard = new JPanel(new BorderLayout(8, 8));
    private final JButton resume = new JButton("Resume");
    private final JButton replay = new JButton("Replay");
    private final JButton delete = new JButton("Delete");
    private final JButton back = new JButton("Return");
    private final JButton previous = new JButton("Previous");
    private final JButton next = new JButton("Next");
    private final JButton play = new JButton("Play");
    private final JSlider position = new JSlider(0, 0, 0);
    private final JLabel frameLabel = new JLabel("Select a saved game to begin.");
    private final JTextArea details = new JTextArea(3, 25);
    private final Predicate<SaveInfo> confirmDelete;
    private final Timer playback = new Timer(750, event -> advance());
    private Consumer<UUID> resumeAction, replayAction, deleteAction;
    private Runnable returnAction;
    private List<GameSnapshot> frames = List.of();
    private UUID selectedGame;
    private boolean updating;
    private final List<Component> scalable = new ArrayList<>();
    private final java.util.Map<Component, Color[]> originalColors = new java.util.IdentityHashMap<>();
    private final java.util.Map<Component, Font> originalFonts = new java.util.IdentityHashMap<>();

    public SavedGamesPanel() {
        this(null);
    }

    /** A confirm callback allows headless testing without bypassing the production confirmation. */
    SavedGamesPanel(Predicate<SaveInfo> confirmation) {
        super(new BorderLayout(12, 12));
        confirmDelete = confirmation == null ? info -> JOptionPane.showConfirmDialog(this,
                "Permanently delete the selected saved game?", "Delete saved game",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION : confirmation;
        setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
        saves.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        saves.getAccessibleContext().setAccessibleName("Saved games");
        saves.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof SaveInfo info) {
                    setText(DATE.format(info.startedAt()) + " | " + info.difficulty() + " | "
                            + (info.finished() ? "Finished (replay only)" : "In progress")
                            + " | " + info.commandCount() + " commands");
                    setToolTipText("Game ID: " + info.gameId());
                }
                return this;
            }
        });
        saves.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !updating) selectionChanged();
        });
        JPanel left = new JPanel(new BorderLayout(6,6));
        JLabel title = new JLabel("Saved games");
        title.setLabelFor(saves);
        left.add(title, BorderLayout.NORTH);
        JScrollPane listScroll = new JScrollPane(saves);
        listScroll.getViewport().setBackground(NavigationButtonStyle.INPUT);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        left.add(listScroll, BorderLayout.CENTER);
        JPanel commands = new JPanel(new GridLayout(0,2,6,6));
        for (JButton button : List.of(resume, replay, delete, back)) commands.add(button);
        left.add(commands, BorderLayout.SOUTH);
        board.setReadOnly(true);
        board.setTokenSelectionHandler(null);
        JScrollPane boardScroll = new JScrollPane(board);
        boardScroll.getVerticalScrollBar().setUnitIncrement(24);
        boardScroll.getHorizontalScrollBar().setUnitIncrement(24);
        replayBoard.add(boardScroll, BorderLayout.CENTER);
        JPanel transport = new JPanel(new BorderLayout(5,5));
        position.getAccessibleContext().setAccessibleName("Replay frame");
        frameLabel.setLabelFor(position);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.CENTER));
        controls.add(previous); controls.add(play); controls.add(next);
        transport.add(frameLabel, BorderLayout.NORTH);
        transport.add(position, BorderLayout.CENTER);
        transport.add(controls, BorderLayout.SOUTH);
        details.setLineWrap(true); details.setWrapStyleWord(true); details.setEditable(false);
        details.getAccessibleContext().setAccessibleName("Replay frame details");
        JPanel bottom = new JPanel(new BorderLayout(5,5));
        bottom.add(transport, BorderLayout.NORTH);
        bottom.add(new JScrollPane(details), BorderLayout.CENTER);
        recordedDice.setReducedMotion(true);
        recordedDice.getAccessibleContext().setAccessibleName("Recorded dice");
        JPanel diceArea = new JPanel(new BorderLayout(0, 4));
        diceArea.add(recordedDiceLabel, BorderLayout.NORTH);
        diceArea.add(recordedDice, BorderLayout.CENTER);
        bottom.add(diceArea, BorderLayout.EAST);
        replayBoard.add(bottom, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, replayBoard);
        split.setResizeWeight(.32);
        split.setContinuousLayout(true);
        add(split, BorderLayout.CENTER);

        resume.addActionListener(event -> {
            SaveInfo info = saves.getSelectedValue();
            if (info != null && !info.finished() && resumeAction != null) resumeAction.accept(info.gameId());
        });
        replay.addActionListener(event -> {
            SaveInfo info = saves.getSelectedValue();
            if (canReplay(info)) {
                stopPlayback();
                replayAction.accept(info.gameId());
            }
        });
        delete.addActionListener(event -> {
            SaveInfo info = saves.getSelectedValue();
            if (info != null && deleteAction != null && confirmDelete.test(info)) {
                stopPlayback();
                deleteAction.accept(info.gameId());
            }
        });
        back.addActionListener(event -> {
            stopPlayback();
            if (returnAction != null) returnAction.run();
        });
        previous.addActionListener(event -> seek(position.getValue()-1));
        next.addActionListener(event -> seek(position.getValue()+1));
        play.addActionListener(event -> {
            if (playback.isRunning()) stopPlayback();
            else if (frames.size() > 1) {
                if (position.getValue() == frames.size()-1) seek(0);
                playback.start();
                updateControls();
            }
        });
        ChangeListener sliderChanged = event -> { if (!updating && !frames.isEmpty()) displayFrame(position.getValue()); };
        position.addChangeListener(sliderChanged);
        addHierarchyListener(event -> { if (!isShowing()) stopPlayback(); });
        setBackground(NavigationButtonStyle.BACKGROUND);
        for (JPanel panel : List.of(left, commands, transport, controls, bottom, diceArea, replayBoard))
            panel.setBackground(NavigationButtonStyle.CARD);
        left.setBorder(NavigationButtonStyle.cardBorder(10));
        replayBoard.setBorder(NavigationButtonStyle.cardBorder(10));
        for (JButton action : List.of(resume, replay, delete, back, previous, play, next)) {
            if (action == resume) NavigationButtonStyle.primary(action);
            else if (action == replay) NavigationButtonStyle.online(action);
            else if (action == delete) NavigationButtonStyle.danger(action);
            else NavigationButtonStyle.shell(action);
        }
        title.setFont(title.getFont().deriveFont(Font.BOLD, (float) UiTheme.HEADING));
        title.setForeground(NavigationButtonStyle.PURPLE);
        frameLabel.setForeground(NavigationButtonStyle.TEXT);
        recordedDiceLabel.setForeground(NavigationButtonStyle.TEXT);
        saves.setBackground(NavigationButtonStyle.INPUT);
        saves.setForeground(NavigationButtonStyle.TEXT);
        saves.setSelectionBackground(NavigationButtonStyle.BLUE);
        saves.setSelectionForeground(Color.WHITE);
        details.setBackground(NavigationButtonStyle.SURFACE);
        details.setForeground(NavigationButtonStyle.TEXT);
        for (Component component : List.of(title, saves, resume, replay, delete, back, previous, next, play,
                frameLabel, details, position, recordedDiceLabel)) {
            scalable.add(component);
            originalFonts.put(component, component.getFont());
        }
        rememberColors(this);
        clearReplay();
        updateControls();
    }

    /** Replaces the catalog, preserving selection by UUID, never by name or index. */
    public void render(List<SaveInfo> values) {
        List<SaveInfo> copy = List.copyOf(Objects.requireNonNull(values, "Save list is required"));
        if (new HashSet<>(copy.stream().map(SaveInfo::gameId).toList()).size() != copy.size())
            throw new IllegalArgumentException("Duplicate saved game IDs.");
        onEdt(() -> {
            UUID before = selectedGame;
            updating = true;
            try {
                model.clear();
                int index = -1;
                for (int i = 0; i < copy.size(); i++) {
                    model.addElement(copy.get(i));
                    if (copy.get(i).gameId().equals(before)) index = i;
                }
                saves.setSelectedIndex(index);
            } finally { updating = false; }
            selectionChanged();
        });
    }

    /** Select a known saved game by UUID, for example after the final-result Replay action. */
    public void selectGame(UUID gameId) {
        Objects.requireNonNull(gameId);
        onEdt(() -> {
            for (int index = 0; index < model.size(); index++) {
                if (model.get(index).gameId().equals(gameId)) {
                    saves.setSelectedIndex(index);
                    return;
                }
            }
            saves.clearSelection();
        });
    }

    public void showFrame(GameSnapshot state) { showFrames(List.of(Objects.requireNonNull(state))); }

    /** Displays ordered frames supplied by the controller, not reconstructed by the UI. */
    public void showFrames(List<GameSnapshot> states) {
        List<GameSnapshot> copy = List.copyOf(Objects.requireNonNull(states, "Replay frames are required"));
        if (!copy.isEmpty()) {
            UUID id = copy.getFirst().gameId();
            long previousVersion = -1;
            for (GameSnapshot state : copy) {
                if (!state.gameId().equals(id) || state.version() <= previousVersion)
                    throw new IllegalArgumentException("Replay frames must belong to one game and ascend by version.");
                previousVersion = state.version();
            }
        }
        onEdt(() -> {
            // Asynchronous restoration may complete after selection changed.
            if (!copy.isEmpty() && !copy.getFirst().gameId().equals(selectedGame)) return;
            stopPlayback();
            if (copy.isEmpty()) { clearReplay(); updateControls(); return; }
            frames = copy;
            updating = true;
            try {
                position.setMaximum(copy.size()-1);
                position.setValue(0);
            } finally { updating = false; }
            displayFrame(0);
        });
    }

    public void setResumeAction(Consumer<UUID> action) { onEdt(() -> { resumeAction = action; updateControls(); }); }
    public void setReplayAction(Consumer<UUID> action) { onEdt(() -> { replayAction = action; updateControls(); }); }
    public void setDeleteAction(Consumer<UUID> action) { onEdt(() -> { deleteAction = action; updateControls(); }); }
    public void setReturnAction(Runnable action) { onEdt(() -> { returnAction = action; updateControls(); }); }

    public void setAccessProfile(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile is required");
        onEdt(() -> {
            board.setAccessProfile(profile);
            recordedDice.setAccessProfile(profile);
            // Replay always presents settled evidence, even when live animation is enabled.
            recordedDice.setReducedMotion(true);
            for (var entry : originalColors.entrySet()) {
                entry.getKey().setBackground(profile.highContrast() ? Color.BLACK : entry.getValue()[0]);
                entry.getKey().setForeground(profile.highContrast() ? Color.WHITE : entry.getValue()[1]);
            }
            saves.setSelectionBackground(profile.highContrast() ? Color.WHITE : NavigationButtonStyle.BLUE);
            saves.setSelectionForeground(profile.highContrast() ? Color.BLACK : Color.WHITE);
            for (Component component : scalable) {
                Font base = originalFonts.get(component);
                if (base != null) component.setFont(base.deriveFont(base.getSize2D() * profile.textPercent()/100f));
            }
            revalidate();
            repaint();
        });
    }

    private void rememberColors(Component component) {
        if (component == board || component == recordedDice) return;
        originalColors.put(component, new Color[]{component.getBackground(), component.getForeground()});
        if (component instanceof Container container)
            for (Component child : container.getComponents()) rememberColors(child);
    }

    private void selectionChanged() {
        SaveInfo current = saves.getSelectedValue();
        UUID id = current == null ? null : current.gameId();
        if (!Objects.equals(id, selectedGame)) {
            selectedGame = id;
            clearReplay();
        }
        updateControls();
    }

    private void clearReplay() {
        stopPlayback();
        frames = List.of();
        updating = true;
        try { position.setMaximum(0); position.setValue(0); }
        finally { updating = false; }
        board.setVisible(false);
        frameLabel.setText("Select Replay to view recorded moves.");
        details.setText("");
        recordedDice.reset();
        recordedDiceLabel.setText("Recorded dice");
    }

    private void displayFrame(int index) {
        if (index < 0 || index >= frames.size()) return;
        GameSnapshot state = frames.get(index);
        board.setReadOnly(true);
        board.renderSnapshot(state);
        board.setVisible(true);
        long seconds = state.elapsedMillis()/1000;
        frameLabel.setText("Frame " + (index+1) + " of " + frames.size() + " | Version " + state.version()
                + " | " + String.format("%02d:%02d", seconds/60, seconds%60));
        StringBuilder text = new StringBuilder("Turn: ").append(state.activePlayer() == null ? "None" : state.activePlayer());
        text.append(" | ").append(state.phase().name().replace('_',' '));
        if (state.paused()) text.append(" | Paused");
        if (state.abandoned()) text.append(" | Abandoned");
        if (state.notice() != null && !state.notice().isBlank()) text.append("\n").append(state.notice());
        if (state.pending() != null && state.pending().question() != null)
            text.append("\nQuestion: ").append(state.pending().question().text());
        if (state.lastAnswer() != null)
            text.append("\nPrevious answer: ").append(state.lastAnswer().correct() ? "Correct" : "Incorrect");
        // Each frame is authoritative. Reset the event cache so seeking backwards
        // to an earlier throw displays it again, even at the same difficulty.
        recordedDice.reset();
        var lastRoll = state.lastRoll();
        if (lastRoll != null) {
            recordedDice.showSettledRoll(lastRoll.roll(), lastRoll.diceDifficulty(), lastRoll.eventId());
            recordedDiceLabel.setText("Recorded dice – " + lastRoll.actor());
            text.append("\nRecorded dice: ").append(lastRoll.actor()).append(" | ")
                    .append(lastRoll.commandType()).append(" | ").append(lastRoll.diceDifficulty())
                    .append(" | Version ").append(lastRoll.version());
        } else {
            recordedDiceLabel.setText("Recorded dice");
        }
        if (!state.ranking().isEmpty()) text.append("\nRanking: ").append(state.ranking());
        details.setText(text.toString()); details.setCaretPosition(0);
        if (index == frames.size()-1) stopPlayback();
        updateControls();
    }

    private void seek(int index) {
        if (index >= 0 && index < frames.size()) position.setValue(index);
    }

    private void advance() {
        if (position.getValue()+1 >= frames.size()) stopPlayback();
        else seek(position.getValue()+1);
    }

    private void stopPlayback() {
        playback.stop();
        play.setText("Play");
    }

    /** A user-initiated replay is available only for a terminal saved session. */
    private boolean canReplay(SaveInfo info) {
        return info != null && info.finished() && replayAction != null;
    }

    private void updateControls() {
        SaveInfo info = saves.getSelectedValue();
        resume.setEnabled(info != null && !info.finished() && resumeAction != null);
        replay.setEnabled(canReplay(info));
        replay.setToolTipText(info != null && !info.finished()
                ? "Finish the game before replaying it." : null);
        delete.setEnabled(info != null && deleteAction != null);
        back.setEnabled(returnAction != null);
        position.setEnabled(frames.size() > 1);
        previous.setEnabled(!frames.isEmpty() && position.getValue() > 0);
        next.setEnabled(!frames.isEmpty() && position.getValue() < frames.size()-1);
        play.setEnabled(frames.size() > 1);
        play.setText(playback.isRunning() ? "Pause" : "Play");
    }

    private static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) action.run();
        else SwingUtilities.invokeLater(action);
    }
}
