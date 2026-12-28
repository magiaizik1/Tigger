package View;

import Model.AccessProfile;
import Model.BonusContracts.GameMode;
import Model.Difficulty;
import Model.ExtraContracts.Profile;
import Model.ExtraContracts.TournamentMatch;
import Model.ExtraContracts.TournamentSnapshot;
import Model.ExtraContracts.TournamentStatus;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Tournament view. All bracket participants, results and match IDs come from
 * the immutable service snapshot. This panel only forwards controller callbacks.
 * Create and update Swing components on the event dispatch thread.
 */
public final class TournamentPanel extends JPanel {
    private final DefaultListModel<Profile> profileModel = new DefaultListModel<>();
    private final JList<Profile> profiles = new JList<>(profileModel);
    private List<Profile> entrants = List.of();
    private final JComboBox<Difficulty> difficulty = new JComboBox<>(Difficulty.values());
    private final JComboBox<TournamentSnapshot> saved = new JComboBox<>();
    private final Content content = new Content();
    private final JScrollPane scroll = new JScrollPane(content);
    private final JPanel setup = vertical();
    private final JPanel active = vertical();
    private final JPanel bracket = new JPanel();
    private final JPanel footer = new JPanel(new GridLayout(0, 2, 8, 6));

    private final JLabel title = label("Tournament", "tournamentTitle", 20, true);
    private final JLabel status = label("", "tournamentStatus", 14, false);
    private final JLabel selection = label("", "tournamentSelection", 14, false);
    private final JLabel summary = label("", "tournamentSummary", 15, false);
    private final JLabel champion = label("", "tournamentChampion", 18, true);
    private final JLabel ranking = label("", "tournamentRanking", 14, false);
    private final JLabel invitation = label("", "tournamentInvitation", 14, false);
    private final JLabel room = label("", "tournamentRoom", 14, false);
    private final JLabel feedback = label("", "tournamentFeedback", 14, false);

    private final JButton createProfiles = button("Create player profiles", "tournamentCreateProfiles", KeyEvent.VK_N);
    private final JButton create = button("Create tournament", "tournamentCreate", KeyEvent.VK_C);
    private final JButton resume = button("Resume tournament", "tournamentResume", KeyEvent.VK_R);
    private final JButton play = button("Play next match", "tournamentPlay", KeyEvent.VK_P);
    private final JButton save = button("Save tournament", "tournamentSave", KeyEvent.VK_S);
    private final JButton startOnline = button("Start tournament", "tournamentStartOnline", KeyEvent.VK_T);
    private final JButton openRoom = button("Open match room", "tournamentOpenRoom", KeyEvent.VK_O);
    private final JButton restart = button("Tournament setup", "tournamentSetup", KeyEvent.VK_U);
    private final JButton back = button("Back", "tournamentBack", KeyEvent.VK_B);

    private final List<JLabel> matchLabels = new ArrayList<>();
    private final List<JPanel> rounds = new ArrayList<>();

    private TournamentSnapshot snapshot;
    private TournamentMatch next;
    private AccessProfile access = AccessProfile.defaults();
    private UUID viewerProfileId;
    private UUID invitationTournament;
    private String inviteCode;
    private String linkedRoom;
    private String roomLink;
    private boolean busy;
    private boolean selectingProfiles;
    private int lastWidth = -1;

    private BiConsumer<List<Profile>, Difficulty> createAction;
    private Consumer<UUID> playMatchAction, resumeAction, saveAction, startOnlineAction;
    private Consumer<String> roomAction;
    private Runnable returnAction, createProfilesAction;

    public TournamentPanel() {
        super(new BorderLayout(8, 8));
        setName("tournamentPanel");
        getAccessibleContext().setAccessibleName("Tournament");
        setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { reflow(); }
        });
        configureSetup();
        bracket.setName("tournamentBracket");
        bracket.setOpaque(false);
        bracket.getAccessibleContext().setAccessibleName("Tournament bracket by round");
        for (JComponent c : List.of(status, summary, invitation, bracket, room, champion, ranking)) addRow(active, c);
        for (JComponent c : List.of(title, setup, active, feedback)) addRow(content, c);
        footer.setOpaque(false);
        add(scroll, BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);

        createProfiles.addActionListener(e -> { if (createProfiles.isEnabled()) runImmediate(createProfilesAction); });
        create.addActionListener(e -> {
            if (create.isEnabled()) {
                List<Profile> ordered = List.copyOf(entrants);
                Difficulty selected = (Difficulty) difficulty.getSelectedItem();
                invoke(() -> createAction.accept(ordered, selected));
            }
        });
        resume.addActionListener(e -> {
            TournamentSnapshot selected = (TournamentSnapshot) saved.getSelectedItem();
            if (resume.isEnabled() && selected != null) invoke(() -> resumeAction.accept(selected.tournamentId()));
        });
        play.addActionListener(e -> {
            if (play.isEnabled() && next != null) {
                UUID matchId = next.matchId();
                invoke(() -> playMatchAction.accept(matchId));
            }
        });
        save.addActionListener(e -> {
            if (save.isEnabled() && snapshot != null) runImmediate(() -> saveAction.accept(snapshot.tournamentId()));
        });
        startOnline.addActionListener(e -> {
            if (startOnline.isEnabled()) invoke(() -> startOnlineAction.accept(snapshot.tournamentId()));
        });
        openRoom.addActionListener(e -> {
            if (openRoom.isEnabled() && next != null) runImmediate(() -> roomAction.accept(next.roomCode()));
        });
        restart.addActionListener(e -> { if (restart.isEnabled()) showSetup(); });
        back.addActionListener(e -> { if (back.isEnabled()) runImmediate(returnAction); });
        profiles.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !selectingProfiles) updateSelection();
        });
        saved.addActionListener(e -> refreshControls());
        showSetup();
    }

    private void configureSetup() {
        profiles.setName("tournamentProfiles");
        profiles.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        profiles.getAccessibleContext().setAccessibleName("Choose four to eight player profiles");
        profiles.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                putClientProperty("html.disable", true);
                if (value instanceof Profile p) setText(p.name() + "  [" + shortId(p.profileId()) + "]");
                return this;
            }
        });
        JScrollPane listScroll = new JScrollPane(profiles);
        listScroll.setName("tournamentProfileScroll");
        listScroll.setPreferredSize(new Dimension(500, 220));
        listScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 220));
        difficulty.setName("tournamentDifficulty");
        JLabel level = label("Difficulty", "tournamentDifficultyLabel", 14, true);
        level.setLabelFor(difficulty);
        level.setDisplayedMnemonic(KeyEvent.VK_D);
        difficulty.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        saved.setName("tournamentSaved");
        saved.getAccessibleContext().setAccessibleName("Saved tournaments");
        saved.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        saved.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof TournamentSnapshot t) setText(t.entrants().size() + " players · "
                        + pretty(t.difficulty()) + " · " + pretty(t.status()) + " · " + shortId(t.tournamentId()));
                return this;
            }
        });
        for (JComponent c : List.of(
                label("Choose players", "tournamentEntrantsHeading", 17, true),
                label("Select 4–8 profiles. Seed order follows the list order; the highest seeds receive any byes.",
                        "tournamentSeedHint", 14, false),
                listScroll, selection, createProfiles, level, difficulty,
                label("Saved tournaments", "tournamentSavedHeading", 17, true), saved)) addRow(setup, c);
    }

    /** Supply actual stored profiles from the controller, never invented profiles. */
    public void setAvailableProfiles(List<Profile> values) {
        List<Profile> copy = List.copyOf(values);
        if (copy.stream().map(Profile::profileId).distinct().count() != copy.size())
            throw new IllegalArgumentException("Player profiles must have distinct IDs.");
        var selected = new HashSet<>(entrants.stream().map(Profile::profileId).toList());
        selectingProfiles = true;
        try {
            profileModel.clear();
            for (Profile p : copy) profileModel.addElement(p);
            for (int i = 0; i < profileModel.size(); i++)
                if (selected.contains(profileModel.get(i).profileId())) profiles.addSelectionInterval(i, i);
        } finally { selectingProfiles = false; }
        updateSelection();
    }

    /** Convenient when the composition root has already chosen the entrants. */
    public void setEntrants(List<Profile> values) {
        setAvailableProfiles(values);
        if (!profileModel.isEmpty()) profiles.setSelectionInterval(0, profileModel.size() - 1);
    }

    public void setSavedTournaments(List<TournamentSnapshot> values) {
        List<TournamentSnapshot> copy = List.copyOf(values);
        UUID selected = saved.getSelectedItem() instanceof TournamentSnapshot t ? t.tournamentId() : null;
        saved.setModel(new DefaultComboBoxModel<>(copy.toArray(TournamentSnapshot[]::new)));
        if (selected != null) copy.stream().filter(t -> t.tournamentId().equals(selected))
                .findFirst().ifPresent(saved::setSelectedItem);
        refreshControls();
    }

    public void setCreateProfilesAction(Runnable action) { createProfilesAction = action; refreshControls(); }
    public void setCreateAction(BiConsumer<List<Profile>, Difficulty> action) { createAction = action; refreshControls(); }
    public void setPlayMatchAction(Consumer<UUID> action) { playMatchAction = action; refreshControls(); }
    public void setResumeAction(Consumer<UUID> action) { resumeAction = action; refreshControls(); }
    public void setSaveAction(Consumer<UUID> action) { saveAction = action; refreshControls(); }
    public void setStartOnlineAction(Consumer<UUID> action) { startOnlineAction = action; refreshControls(); }
    public void setRoomAction(Consumer<String> action) { roomAction = action; refreshControls(); }
    public void setReturnAction(Runnable action) { returnAction = action; refreshControls(); }

    /** Authenticated profile supplied by the online adapter; the view is not an authorization layer. */
    public void setViewerProfileId(UUID profileId) {
        viewerProfileId = profileId;
        refreshOnlineDetails();
        refreshControls();
    }

    /** Host-only invitation, separate from the public tournament snapshot. */
    public void setInviteCode(UUID tournamentId, String code) {
        invitationTournament = Objects.requireNonNull(tournamentId);
        inviteCode = code;
        refreshOnlineDetails();
    }

    /** Optional actual link supplied by the room adapter (never guess a server address). */
    public void setRoomLink(String roomCode, String link) {
        linkedRoom = roomCode;
        roomLink = link;
        refreshOnlineDetails();
    }

    public void showSetup() {
        snapshot = null;
        next = null;
        busy = false;
        setText(title, "Tournament");
        setText(feedback, "");
        setup.setVisible(true);
        active.setVisible(false);
        updateSelection();
        scroll.getVerticalScrollBar().setValue(0);
        applyAppearance();
    }

    /** Refresh after create, resume, room binding or a completed authoritative game. */
    public void render(TournamentSnapshot value) {
        snapshot = Objects.requireNonNull(value);
        next = value.status() == TournamentStatus.IN_PROGRESS ? value.matches().stream()
                .filter(m -> !m.finished() && m.profileIds().size() == 2).findFirst().orElse(null) : null;
        busy = false;
        setText(title, "Tournament bracket");
        setText(feedback, "");
        setup.setVisible(false);
        active.setVisible(true);
        setText(status, pretty(value.status()) + " · " + pretty(value.mode()) + " · " + pretty(value.difficulty()));
        setText(summary, value.entrants().size() + " players"
                + (value.status() == TournamentStatus.CREATED ? " · registration open" : " · single elimination"));
        rebuildBracket();
        if (value.status() == TournamentStatus.FINISHED && !value.finalRanking().isEmpty()) {
            setText(champion, "Champion: " + profileLabel(value.finalRanking().getFirst()));
            StringBuilder text = new StringBuilder("Final ranking");
            for (int i = 0; i < value.finalRanking().size(); i++)
                text.append("\n").append(i + 1).append(". ").append(profileLabel(value.finalRanking().get(i)));
            setText(ranking, text.toString());
        } else {
            setText(champion, "");
            setText(ranking, "");
        }
        refreshOnlineDetails();
        refreshControls();
        applyAppearance();
        revalidate();
        repaint();
    }

    public void showError(String message) {
        busy = false;
        setText(feedback, Objects.requireNonNull(message));
        refreshControls();
        reflow();
    }

    public void setAccessProfile(AccessProfile profile) {
        access = Objects.requireNonNull(profile);
        applyAppearance();
        revalidate();
        repaint();
    }

    private void updateSelection() {
        entrants = List.copyOf(profiles.getSelectedValuesList());
        int available = profiles.getModel().getSize();
        setText(selection, available < 4
                ? "Create " + (4 - available) + " more player profile(s) to start a tournament."
                : entrants.size() + " selected · " + (entrants.size() < 4 || entrants.size() > 8 ? "Choose 4–8 players." : "Ready to create."));
        refreshControls();
        reflow();
    }

    private boolean host() {
        return snapshot != null && snapshot.mode() == GameMode.ONLINE && viewerProfileId != null
                && viewerProfileId.equals(snapshot.hostProfileId());
    }

    private void refreshOnlineDetails() {
        boolean online = snapshot != null && snapshot.mode() == GameMode.ONLINE;
        setText(invitation, online && host() && snapshot.tournamentId().equals(invitationTournament)
                && inviteCode != null && !inviteCode.isBlank() ? "Tournament invite: " + inviteCode : "");
        String code = online && next != null ? next.roomCode() : null;
        setText(room, code == null ? "" : "Match room: " + code
                + (code.equals(linkedRoom) && roomLink != null && !roomLink.isBlank() ? "\nGame link: " + roomLink : ""));
        reflow();
    }

    private String profileLabel(UUID id) {
        if (snapshot != null) {
            for (int i = 0; i < snapshot.entrants().size(); i++) {
                Profile profile = snapshot.entrants().get(i);
                if (profile.profileId().equals(id)) return profile.name() + " (seed " + (i + 1) + ")";
            }
        }
        return shortId(id);
    }

    /** Group supplied matches by their already-recorded winner relationships. */
    private void rebuildBracket() {
        bracket.removeAll();
        rounds.clear();
        matchLabels.clear();
        if (snapshot.status() == TournamentStatus.CREATED) {
            JPanel registration = vertical();
            JLabel heading = label("Registered players", "tournamentRegistered", 16, true);
            matchLabels.add(heading);
            addRow(registration, heading);
            for (Profile p : snapshot.entrants()) {
                JLabel item = label(profileLabel(p.profileId()), "tournamentRegistered" + p.profileId(), 14, false);
                matchLabels.add(item);
                addRow(registration, item);
            }
            rounds.add(registration);
        } else {
            int count = snapshot.entrants().size() > 4 ? 3 : 2;
            List<List<TournamentMatch>> groups = new ArrayList<>();
            for (int i = 0; i < count; i++) groups.add(new ArrayList<>());
            Map<UUID, Integer> wonRound = new HashMap<>();
            for (TournamentMatch match : snapshot.matches()) {
                int index = match.profileIds().stream().mapToInt(id -> wonRound.getOrDefault(id, 0))
                        .max().orElse(0);
                index = Math.min(index, count - 1);
                groups.get(index).add(match);
                if (match.finished() && !match.ranking().isEmpty())
                    wonRound.put(match.ranking().getFirst(), index + 1);
            }
            for (int i = 0; i < groups.size(); i++) {
                JPanel round = vertical();
                String heading = i == groups.size() - 1 ? "Final" : i == groups.size() - 2 ? "Semifinals" : "Quarterfinals";
                JLabel roundLabel = label(heading, "tournamentRound" + (i + 1), 16, true);
                matchLabels.add(roundLabel);
                addRow(round, roundLabel);
                for (TournamentMatch match : groups.get(i)) addRow(round, matchCard(match));
                if (groups.get(i).isEmpty()) {
                    JLabel placeholder = label("Awaiting previous round results", "tournamentAwaiting" + (i + 1), 13, false);
                    matchLabels.add(placeholder);
                    addRow(round, placeholder);
                }
                round.add(Box.createVerticalGlue());
                rounds.add(round);
            }
        }
        rounds.forEach(bracket::add);
        reflow();
    }

    private JPanel matchCard(TournamentMatch match) {
        JPanel card = vertical();
        card.setName("tournamentMatch" + match.matchId());
        card.putClientProperty("matchCard", true);
        boolean current = next != null && next.matchId().equals(match.matchId());
        card.putClientProperty("currentMatch", current);
        String heading = match.profileIds().size() == 1 ? "Bye" : current ? "Next match"
                : match.finished() ? "Completed match" : "Waiting match";
        JLabel state = label(heading, "matchStatus" + match.matchId(), 15, true);
        String players = String.join("\nvs\n", match.profileIds().stream().map(this::profileLabel).toList());
        JLabel names = label(players, "matchPlayers" + match.matchId(), 14, false);
        String detail;
        if (match.finished()) detail = (match.profileIds().size() == 1 ? "Advances: " : "Winner: ")
                + profileLabel(match.ranking().getFirst());
        else if (match.gameId() != null) detail = "Game already assigned";
        else if (match.roomCode() != null) detail = "Room ready";
        else detail = "Not started";
        JLabel outcome = label(detail, "matchOutcome" + match.matchId(), 13, false);
        for (JLabel label : List.of(state, names, outcome)) {
            matchLabels.add(label);
            addRow(card, label);
        }
        return card;
    }

    private void refreshControls() {
        boolean setupMode = snapshot == null;
        createProfiles.setVisible(setupMode && profiles.getModel().getSize() < 4 && createProfilesAction != null);
        createProfiles.setEnabled(!busy && createProfiles.isVisible());
        boolean online = !setupMode && snapshot.mode() == GameMode.ONLINE;
        boolean local = !setupMode && snapshot.mode() == GameMode.LOCAL;
        boolean playable = !busy && next != null && playMatchAction != null
                && (local || online && host() && next.roomCode() == null && next.gameId() == null);
        create.setEnabled(!busy && setupMode && createAction != null && entrants.size() >= 4
                && entrants.size() <= 8 && difficulty.getSelectedItem() != null);
        resume.setEnabled(!busy && setupMode && resumeAction != null && saved.getSelectedItem() != null);
        profiles.setEnabled(!busy && setupMode);
        difficulty.setEnabled(!busy && setupMode);
        saved.setEnabled(!busy && setupMode);
        play.setText(online ? "Create match room"
                : next != null && next.gameId() != null ? "Resume match" : "Play next match");
        play.getAccessibleContext().setAccessibleName(play.getText());
        play.setEnabled(playable);
        startOnline.setEnabled(!busy && online && host() && snapshot.status() == TournamentStatus.CREATED
                && snapshot.entrants().size() >= 4 && snapshot.entrants().size() <= 8
                && snapshot.entrants().stream().anyMatch(p -> p.profileId().equals(viewerProfileId))
                && startOnlineAction != null);
        openRoom.setEnabled(!busy && online && next != null && next.roomCode() != null
                && viewerProfileId != null && next.profileIds().contains(viewerProfileId) && roomAction != null);
        save.setEnabled(!busy && !setupMode && saveAction != null && (local || host()));
        restart.setEnabled(!busy && !setupMode);
        back.setEnabled(!busy && returnAction != null);

        footer.removeAll();
        if (setupMode) {
            footer.add(create);
            footer.add(resume);
        } else {
            if (local && next != null || online && host() && next != null && next.roomCode() == null) footer.add(play);
            if (online && host() && snapshot.status() == TournamentStatus.CREATED) footer.add(startOnline);
            if (online && next != null && next.roomCode() != null) footer.add(openRoom);
            if (local || host()) footer.add(save);
            footer.add(restart);
        }
        footer.add(back);
        footer.revalidate();
        footer.repaint();
        reflow();
    }

    private void invoke(Runnable callback) {
        if (busy) return;
        busy = true;
        setText(feedback, "");
        refreshControls();
        try { callback.run(); }
        catch (RuntimeException e) { showError("Could not complete the tournament action. Please try again."); }
        // Controller calls render or showError after an asynchronous request.
    }

    private void runImmediate(Runnable callback) {
        if (busy || callback == null) return;
        busy = true;
        setText(feedback, "");
        refreshControls();
        try { callback.run(); }
        catch (RuntimeException e) { showError("Could not complete the tournament action. Please try again."); }
        finally { busy = false; refreshControls(); }
    }

    @Override public void doLayout() {
        super.doLayout();
        scroll.doLayout();
        if (lastWidth != availableWidth()) reflow();
    }

    private int availableWidth() {
        int width = scroll.getViewport().getWidth();
        return width > 0 ? width : 600;
    }

    private void reflow() {
        int width = availableWidth();
        lastWidth = width;
        int columns = Math.max(1, rounds.size());
        if (width < columns * 245 * access.textPercent() / 100) columns = 1;
        if (bracket.getLayout() instanceof GridLayout grid) {
            if (grid.getColumns() != columns) bracket.setLayout(new GridLayout(0, columns, 10, 10));
        } else bracket.setLayout(new GridLayout(0, columns, 10, 10));
        int cardWidth = Math.max(80, (width - (columns - 1) * 10) / columns - 30);
        for (JLabel label : matchLabels) wrap(label, cardWidth);
        for (JLabel label : List.of(title, status, selection, summary, champion, ranking, invitation, room, feedback))
            wrap(label, Math.max(80, width - 12));
        for (Component child : setup.getComponents()) {
            if (child instanceof JLabel label) wrap(label, Math.max(80, width - 12));
        }
        int footerWidth = Math.max(85, (getWidth() - 36) / 2 - 24);
        for (JButton button : List.of(create, resume, play, save, startOnline, openRoom, restart, back)) {
            String raw = button.getAccessibleContext().getAccessibleName();
            if (raw == null) continue;
            if (button.getFontMetrics(button.getFont()).stringWidth(raw) <= footerWidth || getWidth() <= 0)
                button.setText(raw);
            else {
                button.setText(markup(raw, footerWidth));
                int measured = button.getPreferredSize().width - button.getInsets().left - button.getInsets().right;
                if (measured > footerWidth)
                    button.setText(markup(raw, Math.max(20, (int) ((long) footerWidth * footerWidth / measured) - 2)));
            }
        }
        // BoxLayout is allowed to wrap height, never stretch a compact row arbitrarily.
        content.revalidate();
    }

    private void applyAppearance() {
        Color bg = access.highContrast() ? Color.BLACK : NavigationButtonStyle.BACKGROUND;
        Color fg = access.highContrast() ? Color.WHITE : NavigationButtonStyle.TEXT;
        setBackground(bg);
        scroll.getViewport().setBackground(bg);
        style(content, bg, fg);
        style(footer, bg, fg);
        // Style buttons even when they are temporarily outside the footer.
        for (JButton button : List.of(create, resume, play, save, startOnline, openRoom, restart, back)) style(button, bg, fg);
        difficulty.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(38, difficulty.getPreferredSize().height)));
        saved.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(42, saved.getPreferredSize().height)));
        reflow();
    }

    private void style(Component component, Color bg, Color fg) {
        if (component instanceof JComponent c) {
            if (c instanceof JLabel label) {
                int size = (int) label.getClientProperty("fontSize");
                boolean bold = Boolean.TRUE.equals(label.getClientProperty("bold"));
                label.setFont(new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size * access.textPercent() / 100));
                label.setForeground(fg);
            } else if (c instanceof JButton button) {
                if (button == create || button == play || button == startOnline || button == openRoom)
                    NavigationButtonStyle.primary(button);
                else NavigationButtonStyle.shell(button);
                button.setFont(button.getFont().deriveFont(14f * access.textPercent() / 100));
                if (access.highContrast()) {
                    button.setBackground(Color.BLACK);
                    button.setForeground(Color.WHITE);
                }
            } else if (c instanceof JPanel panel) {
                panel.setBackground(bg);
                if (Boolean.TRUE.equals(panel.getClientProperty("matchCard"))) {
                    panel.setOpaque(true);
                    panel.setBackground(access.highContrast() ? Color.BLACK : NavigationButtonStyle.CARD);
                    Color borderColor = access.highContrast() ? Color.WHITE : Boolean.TRUE.equals(panel.getClientProperty("currentMatch"))
                            ? NavigationButtonStyle.BLUE : NavigationButtonStyle.BORDER;
                    panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(borderColor, 2),
                            BorderFactory.createEmptyBorder(9, 10, 4, 10)));
                }
            } else if (c == profiles || c == difficulty || c == saved) {
                c.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14 * access.textPercent() / 100));
                c.setForeground(fg);
                c.setBackground(access.highContrast() ? Color.BLACK : NavigationButtonStyle.SURFACE);
                if (c == profiles) {
                    profiles.setSelectionBackground(access.highContrast() ? Color.WHITE : NavigationButtonStyle.BLUE);
                    profiles.setSelectionForeground(access.highContrast() ? Color.BLACK : Color.WHITE);
                }
            }
        }
        if (component instanceof JPanel p) for (Component child : p.getComponents()) style(child, bg, fg);
        else if (component instanceof JScrollPane pane && pane.getViewport().getView() != null)
            style(pane.getViewport().getView(), bg, fg);
    }

    private static void setText(JLabel label, String text) {
        label.putClientProperty("rawText", text);
        label.setText(text.isBlank() ? "" : markup(text, 500));
        label.getAccessibleContext().setAccessibleName(text);
        label.setVisible(!text.isBlank());
    }

    private static void wrap(JLabel label, int width) {
        Object raw = label.getClientProperty("rawText");
        if (!(raw instanceof String text) || text.isBlank()) return;
        label.setText(markup(text, width));
        int measured = label.getPreferredSize().width;
        if (measured > width)
            label.setText(markup(text, Math.max(20, (int) ((long) width * width / measured) - 2)));
    }

    private static String markup(String text, int width) {
        return "<html><div style='width:" + width + "px'>"
                + text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                      .replace("\n", "<br>") + "</div></html>";
    }

    private static JPanel vertical() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        return panel;
    }

    private static JLabel label(String text, String name, int fontSize, boolean bold) {
        JLabel label = new JLabel();
        label.setName(name);
        label.putClientProperty("fontSize", fontSize);
        label.putClientProperty("bold", bold);
        setText(label, text);
        return label;
    }

    private static JButton button(String text, String name, int mnemonic) {
        JButton b = new JButton(text);
        b.setName(name);
        b.setMnemonic(mnemonic);
        b.getAccessibleContext().setAccessibleName(text);
        return b;
    }

    private static void addRow(JPanel parent, JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        parent.add(component);
        parent.add(Box.createVerticalStrut(7));
    }

    private static String shortId(UUID id) { return id.toString().substring(0, 8); }
    private static String pretty(Enum<?> value) {
        String text = value.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static final class Content extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(740, 620); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 20; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(20, r.height - 20); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
