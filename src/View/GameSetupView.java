package View;

import Model.Difficulty;
import Model.BonusContracts.*;
import Model.ExtraContracts.Profile;
import Model.TopicId;
import java.util.UUID;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import Model.PlayerColor;
import Model.PlayerConfig;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingConstants;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;

import java.util.ArrayList;
import java.util.List;

/**
 * Displays the Iteration 1 game configuration screen.
 *
 * This view collects input and forwards the start action to the controller.
 * Player validation and game creation remain outside the view.
 *
 * Construct and access this Swing component on the EDT.
 */
public class GameSetupView extends JPanel {

    private static final Color BACKGROUND = UiTheme.BACKGROUND;
    private static final Color CARD = UiTheme.CARD;
    private static final Color FIELD = UiTheme.INPUT;
    private static final Color GOLD = UiTheme.GOLD;
    private static final Color TEXT = UiTheme.TEXT;
    private static final Color MUTED = UiTheme.MUTED;
    // Setup errors retain their existing alert color for the system UI contract.
    private static final Color ERROR = UiTheme.SETUP_ERROR;

    private JComboBox<Integer> playerCountComboBox;
    private JComboBox<Difficulty> difficultyComboBox;

    private final List<JTextField> nameFields = new ArrayList<>();
    private final List<JComboBox<PlayerColor>> colorSelectors =
            new ArrayList<>();

    private final List<String> savedNames = new ArrayList<>();
    private final List<PlayerColor> savedColors = new ArrayList<>();

    private JButton startButton;
    private JButton backButton;
    private JLabel errorLabel;
    private JPanel playersPanel;

    private final List<Seat> seats = new ArrayList<>();
    private final JButton accessibility = new JButton("Accessibility");
    private boolean busy;
    private final java.util.Set<Component> lockedTopics =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private void lockTopicInputs(Component component) {
        if (component.isEnabled()) {
            lockedTopics.add(component);
            component.setEnabled(false);
        }
        if (component instanceof java.awt.Container container)
            for (var child : container.getComponents()) lockTopicInputs(child);
    }

    /** Keep the original setup usable until the host enables session creation. */
    private boolean sessionMode;

    private final class Seat {
        final UUID guestId = UUID.randomUUID();
        final UUID botId = UUID.randomUUID();
        final JComboBox<PlayerKind> kind = new JComboBox<>(PlayerKind.values());
        final JComboBox<BotLevel> level = new JComboBox<>(BotLevel.values());
        final JComboBox<Profile> profile = new JComboBox<>();
        final JPanel topics = new JPanel(new BorderLayout());
        final int index;
        Supplier<List<TopicId>> readTopics;
        Consumer<List<TopicId>> writeTopics;
        String guestName = "";
        List<TopicId> guestTopics = List.of();
        Profile selected;
        boolean refreshing;

        Seat(int index) {
            this.index = index;
            topics.setOpaque(false);
            profile.addItem(null);
            profile.setRenderer(new DefaultListCellRenderer() {
                @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                        int row, boolean selected, boolean focus) {
                    String caption = value instanceof Profile p
                            ? p.name() + " · " + p.avatarId() + " · " + p.profileId().toString().substring(0, 8)
                            : "Guest";
                    putClientProperty("html.disable", Boolean.TRUE);
                    super.getListCellRendererComponent(list, caption, row, selected, focus);
                    setIcon(AvatarAssets.icon(value instanceof Profile p ? p.avatarId() : null, 32, false));
                    return this;
                }
            });
            for (var box : List.of(kind, level, profile)) styleComboBox(box);
            String prefix = "Player " + (index + 1);
            kind.getAccessibleContext().setAccessibleName(prefix + " type");
            level.getAccessibleContext().setAccessibleName(prefix + " bot level");
            profile.getAccessibleContext().setAccessibleName(prefix + " profile");
            kind.addActionListener(e -> {
                if (isBot() && selected != null) profile.setSelectedIndex(0);
                updateEnabled();
            });
            profile.addActionListener(e -> {
                if (!refreshing) select((Profile) profile.getSelectedItem());
            });
        }

        boolean isBot() { return kind.getSelectedItem() == PlayerKind.BOT; }

        void select(Profile next) {
            if (Objects.equals(selected, next)) return;
            if (selected == null && next != null) {
                guestName = index < nameFields.size() ? nameFields.get(index).getText() : savedNames.get(index);
                if (readTopics != null) guestTopics = List.copyOf(readTopics.get());
            }
            selected = next;
            String name = next == null ? guestName : next.name();
            savedNames.set(index, name);
            if (index < nameFields.size()) nameFields.get(index).setText(name);
            if (writeTopics != null) writeTopics.accept(next == null ? guestTopics : next.preferredTopics());
        }

        void updateEnabled() {
            kind.setEnabled(!busy);
            level.setEnabled(!busy && isBot());
            profile.setEnabled(!busy && !isBot());
        }

        JPanel controls() {
            JPanel panel = new JPanel(new BorderLayout(0, 6));
            panel.setOpaque(false);
            JPanel options = new JPanel(new GridLayout(1, 3, 8, 0));
            options.setOpaque(false);
            options.add(createLabeledField("TYPE", kind));
            options.add(createLabeledField("BOT LEVEL", level));
            options.add(createLabeledField("PROFILE", profile));
            panel.add(options, BorderLayout.NORTH);
            panel.add(topics, BorderLayout.CENTER);
            updateEnabled();
            return panel;
        }

        PlayerSpec spec(PlayerConfig config) {
            Profile p = isBot() ? null : selected;
            UUID id = isBot() ? botId : p == null ? guestId : p.profileId();
            List<TopicId> ranked = readTopics != null ? readTopics.get()
                    : p == null ? List.of() : p.preferredTopics();
            return new PlayerSpec(id, config.getName(), config.getColor(), (PlayerKind) kind.getSelectedItem(),
                    isBot() ? (BotLevel) level.getSelectedItem() : null, ranked,
                    p == null ? "default" : p.avatarId(), p == null ? "default" : p.tokenStyle());
        }
    }

    public SessionSpec getSessionSpec() {
        var configs = getPlayerConfigs();
        var players = new ArrayList<PlayerSpec>();
        for (int i = 0; i < configs.size(); i++) players.add(seats.get(i).spec(configs.get(i)));
        return new SessionSpec(GameMode.LOCAL, getSelectedDifficulty(), players);
    }

    public void setProfileOptions(List<Profile> profiles) {
        var options = List.copyOf(profiles);
        if (options.stream().map(Profile::profileId).distinct().count() != options.size())
            throw new IllegalArgumentException("Duplicate profile ID");
        enableSessions();
        for (Seat seat : seats) {
            Profile previous = seat.selected;
            seat.refreshing = true;
            try {
                seat.profile.removeAllItems();
                seat.profile.addItem(null);
                options.forEach(seat.profile::addItem);
                seat.profile.setSelectedIndex(0);
                if (previous != null) {
                    Profile next = options.stream().filter(p -> p.profileId().equals(previous.profileId()))
                            .findFirst().orElse(null);
                    seat.profile.setSelectedItem(next);
                    if (!previous.equals(next)) seat.select(next);
                }
            } finally {
                seat.refreshing = false;
            }
        }
    }

    /** Bind StudyTopicsPanel via panel::getPreferences and panel::setPreferences. */
    public void setTopicPanel(int slotIndex, JPanel panel, Supplier<List<TopicId>> read,
                              Consumer<List<TopicId>> write) {
        Objects.checkIndex(slotIndex, 4);
        Objects.requireNonNull(panel);
        Objects.requireNonNull(read);
        Objects.requireNonNull(write);
        enableSessions();
        Seat seat = seats.get(slotIndex);
        for (Seat other : seats) {
            if (other != seat && other.topics.isAncestorOf(panel))
                throw new IllegalArgumentException("A topic panel belongs to one seat only.");
        }
        seat.topics.removeAll();
        seat.topics.add(panel);
        if (busy) lockTopicInputs(panel);
        seat.readTopics = read;
        seat.writeTopics = write;
        if (seat.selected != null) write.accept(seat.selected.preferredTopics());
        seat.topics.revalidate();
        seat.topics.repaint();
    }

    public void enableSessions() {
        if (sessionMode) return;
        sessionMode = true;
        rebuildPlayerFields(getSelectedPlayerCount());
        setBusy(busy);
    }

    public void setAccessibilityAction(Runnable action) {
        for (ActionListener listener : accessibility.getActionListeners()) accessibility.removeActionListener(listener);
        accessibility.setVisible(action != null);
        if (action != null) accessibility.addActionListener(e -> action.run());
    }

    public GameSetupView() {
        for (int i = 0; i < 4; i++) seats.add(new Seat(i));
        initializeComponents();
    }

    private void initializeComponents() {
        setLayout(new BorderLayout());
        setBackground(BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));
        setPreferredSize(new Dimension(760, 680));

        JPanel content = new JPanel(new BorderLayout(0, 18));
        content.setOpaque(false);

        content.add(createHeader(), BorderLayout.NORTH);
        content.add(createForm(), BorderLayout.CENTER);
        content.add(createFooter(), BorderLayout.SOUTH);

        // The outer layout centers the form and limits its width.
        // Extra window space does not enlarge individual input fields.
        JPanel centered = new JPanel(null) {
            @Override public void doLayout() {
                int width = Math.min(620, getWidth());
                content.setBounds((getWidth() - width) / 2, 0, width, getHeight());
            }
        };
        centered.setOpaque(false);

        centered.add(content);
        add(centered, BorderLayout.CENTER);

        playerCountComboBox.addActionListener(event -> {
            rebuildPlayerFields(getSelectedPlayerCount());
            clearValidationError();
        });

        rebuildPlayerFields(2);
    }

    private JPanel createHeader() {
        JPanel header = new JPanel();
        header.setOpaque(false);
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));

        JLabel title = createLabel("TIGGER", 38, Font.BOLD, GOLD);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel subtitle = createLabel(
                "SET UP YOUR GAME", 16, Font.BOLD, TEXT);
        subtitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel description = createLabel(
                "Choose your players, colors and difficulty.",
                13,
                Font.PLAIN,
                MUTED);
        description.setAlignmentX(Component.CENTER_ALIGNMENT);

        header.add(title);
        header.add(Box.createVerticalStrut(6));
        header.add(subtitle);
        header.add(Box.createVerticalStrut(8));
        header.add(description);

        return header;
    }

    private JPanel createForm() {
        JPanel form = new JPanel(new BorderLayout(0, 14));
        form.setOpaque(false);

        RoundedPanel settingsCard = new RoundedPanel(CARD, GOLD);
        settingsCard.setLayout(new GridLayout(1, 2, 18, 0));
        settingsCard.setBorder(
                BorderFactory.createEmptyBorder(16, 18, 16, 18));

        playerCountComboBox = new JComboBox<>(new Integer[]{2, 3, 4});
        difficultyComboBox = new JComboBox<>(Difficulty.values());

        styleComboBox(playerCountComboBox);
        styleComboBox(difficultyComboBox);

        settingsCard.add(createLabeledField(
                "PLAYERS", playerCountComboBox));
        settingsCard.add(createLabeledField(
                "DIFFICULTY", difficultyComboBox));

        playersPanel = new JPanel();
        playersPanel.setOpaque(false);
        playersPanel.setLayout(
                new BoxLayout(playersPanel, BoxLayout.Y_AXIS));

        // Scrolling keeps all four player cards accessible when the
        // application provides less vertical space than the form needs.
        JPanel playersContainer = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                // Size to the viewport, including when a vertical scrollbar appears.
                Dimension size = super.getPreferredSize();
                if (getParent() instanceof javax.swing.JViewport viewport)
                    size.width = viewport.getExtentSize().width;
                return size;
            }
        };
        playersContainer.setOpaque(false);
        playersContainer.add(playersPanel, BorderLayout.NORTH);

        JScrollPane scrollPane = new JScrollPane(playersContainer);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.setHorizontalScrollBarPolicy(
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getVerticalScrollBar().setUnitIncrement(18);
        scrollPane.setPreferredSize(new Dimension(580, 330));
        scrollPane.setMinimumSize(new Dimension(360, 140));

        errorLabel = createLabel(" ", 13, Font.PLAIN, ERROR);
        errorLabel.setHorizontalAlignment(SwingConstants.CENTER);
        errorLabel.getAccessibleContext().setAccessibleName("Game settings error");
        form.add(settingsCard, BorderLayout.NORTH);
        form.add(scrollPane, BorderLayout.CENTER);
        form.add(errorLabel, BorderLayout.SOUTH);

        return form;
    }

    private JPanel createFooter() {
        JPanel footer = new JPanel(new BorderLayout(0, 10));
        footer.setOpaque(false);

        startButton = new JButton("START GAME");
        startButton.setFont(
                new Font(Font.SANS_SERIF, Font.BOLD, 17));
        startButton.setForeground(BACKGROUND);
        startButton.setBackground(GOLD);
        startButton.setOpaque(true);
        startButton.setFocusPainted(false);
        startButton.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(
                        new Color(255, 219, 153), 2),
                BorderFactory.createEmptyBorder(12, 38, 12, 38)));
        startButton.setToolTipText(
                "Start a game with the selected settings.");

        JPanel actionPanel = new JPanel(
                new FlowLayout(FlowLayout.CENTER, 12, 0));
        actionPanel.setOpaque(false);
        backButton = new JButton("BACK");
        NavigationButtonStyle.apply(backButton);
        accessibility.setVisible(false);
        actionPanel.add(accessibility);
        actionPanel.add(backButton);
        actionPanel.add(startButton);

        footer.add(actionPanel, BorderLayout.CENTER);

        return footer;
    }

    private JPanel createLabeledField(
            String caption, Component field) {

        JPanel panel = new JPanel(new BorderLayout(0, 7));
        panel.setOpaque(false);
        panel.add(
                createLabel(caption, 11, Font.BOLD, MUTED),
                BorderLayout.NORTH);
        panel.add(field, BorderLayout.CENTER);

        return panel;
    }

    /**
     * Rebuilds the visible player cards while retaining input for
     * temporarily hidden players, for example when changing 4 -> 2 -> 4.
     */
    private void rebuildPlayerFields(int count) {
        for (int i = 0; i < nameFields.size(); i++) {
            savedNames.set(i, nameFields.get(i).getText());
            savedColors.set(
                    i,
                    (PlayerColor) colorSelectors.get(i).getSelectedItem());
        }

        PlayerColor[] availableColors = PlayerColor.values();

        while (savedNames.size() < 4) {
            int index = savedNames.size();
            savedNames.add("");
            savedColors.add(availableColors[index]);
        }

        nameFields.clear();
        colorSelectors.clear();
        playersPanel.removeAll();

        for (int i = 0; i < count; i++) {
            if (i > 0) {
                playersPanel.add(Box.createVerticalStrut(10));
            }

            JTextField nameField = new JTextField(savedNames.get(i), 16);
            nameField.setFont(
                    new Font(Font.SANS_SERIF, Font.PLAIN, 15));
            nameField.setBackground(FIELD);
            nameField.setForeground(TEXT);
            nameField.setCaretColor(TEXT);
            nameField.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(
                            UiTheme.FIELD_BORDER),
                    BorderFactory.createEmptyBorder(7, 10, 7, 10)));
            nameField.setPreferredSize(new Dimension(240, 38));
            nameField.setMinimumSize(new Dimension(70, 38));
            nameField.getAccessibleContext().setAccessibleName(
                    "Player " + (i + 1) + " name");

            JComboBox<PlayerColor> colorSelector =
                    new JComboBox<>(availableColors);

            styleComboBox(colorSelector);
            colorSelector.setSelectedItem(savedColors.get(i));
            colorSelector.setRenderer(new PlayerColorRenderer());
            colorSelector.setMinimumSize(new Dimension(145, 38));
            colorSelector.getAccessibleContext().setAccessibleName(
                    "Player " + (i + 1) + " color");

            nameFields.add(nameField);
            colorSelectors.add(colorSelector);

            playersPanel.add(createPlayerCard(
                    i + 1, nameField, colorSelector));
        }

        playersPanel.revalidate();
        playersPanel.repaint();
    }

    private JPanel createPlayerCard(
            int playerNumber,
            JTextField nameField,
            JComboBox<PlayerColor> colorSelector) {

        RoundedPanel card = new RoundedPanel(
                CARD,
                colorFor((PlayerColor) colorSelector.getSelectedItem()));

        card.setLayout(new BorderLayout(14, 0));
        card.setBorder(
                BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JLabel playerLabel = createLabel(
                "P" + playerNumber, 19, Font.BOLD, GOLD);
        playerLabel.setPreferredSize(new Dimension(40, 40));
        playerLabel.setHorizontalAlignment(SwingConstants.CENTER);

        JPanel fields = new JPanel(new GridBagLayout());
        fields.setOpaque(false);

        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = 0;
        constraints.fill = GridBagConstraints.HORIZONTAL;

        constraints.gridx = 0;
        constraints.weightx = 1;
        constraints.insets = new Insets(0, 0, 0, 12);
        fields.add(
                createLabeledField("PLAYER NAME", nameField),
                constraints);

        constraints.gridx = 1;
        constraints.weightx = 0;
        constraints.insets = new Insets(0, 0, 0, 0);
        fields.add(
                createLabeledField("COLOR", colorSelector),
                constraints);

        card.add(playerLabel, BorderLayout.WEST);
        card.add(fields, BorderLayout.CENTER);
        if (sessionMode) card.add(seats.get(playerNumber - 1).controls(), BorderLayout.SOUTH);

        // Color selection updates decoration only.
        // Duplicate-color validation remains in GameSettings.
        colorSelector.addActionListener(event -> {
            card.setAccentColor(colorFor(
                    (PlayerColor) colorSelector.getSelectedItem()));
        });

        return card;
    }

    private static JLabel createLabel(
            String text, int size, int style, Color color) {

        JLabel label = new JLabel(text);
        label.setFont(new Font(Font.SANS_SERIF, style, size));
        label.setForeground(color);
        return label;
    }

    private static void styleComboBox(JComboBox<?> comboBox) {
        comboBox.setFont(
                new Font(Font.SANS_SERIF, Font.BOLD, 14));
        comboBox.setBackground(FIELD);
        comboBox.setForeground(TEXT);
        comboBox.setPreferredSize(new Dimension(150, 38));
        comboBox.setMinimumSize(new Dimension(110, 38));
        comboBox.setMaximumRowCount(4);
    }

    private static Color colorFor(PlayerColor color) {
        if (color == null) {
            return GOLD;
        }

        return switch (color) {
            case RED -> new Color(239, 100, 108);
            case GREEN -> new Color(83, 197, 132);
            case BLUE -> new Color(105, 157, 245);
            case YELLOW -> new Color(244, 202, 84);
        };
    }

    /**
     * Preserves the original controller-facing API.
     */
    public int getSelectedPlayerCount() {
        return (Integer) playerCountComboBox.getSelectedItem();
    }

    /**
     * Builds configurations for visible players only.
     * Validation exceptions are handled by the existing controller.
     */
    public List<PlayerConfig> getPlayerConfigs() {
        List<PlayerConfig> players = new ArrayList<>();

        for (int i = 0; i < nameFields.size(); i++) {
            players.add(new PlayerConfig(
                    nameFields.get(i).getText(),
                    (PlayerColor) colorSelectors.get(i).getSelectedItem()));
        }

        return players;
    }

    public Difficulty getSelectedDifficulty() {
        return (Difficulty) difficultyComboBox.getSelectedItem();
    }

    /**
     * Displays validation feedback without changing user input.
     * The tooltip preserves the full message if space is limited.
     */
    public void showValidationError(String message) {
        if (message == null || message.isBlank()) {
            message = "Please check the game settings.";
        }

        errorLabel.setText(message);
        errorLabel.setToolTipText(message);
    }

    public void clearValidationError() {
        errorLabel.setText(" ");
        errorLabel.setToolTipText(null);
    }

    /**
     * Replaces the callback to prevent duplicate start actions
     * when the controller binds the view more than once.
     */
    public void setStartAction(Runnable action) {
        for (ActionListener listener : startButton.getActionListeners()) {
            startButton.removeActionListener(listener);
        }

        if (action != null) {
            startButton.addActionListener(event -> action.run());
        }
    }

    public void setBackAction(Runnable action) {
        for (ActionListener listener : backButton.getActionListeners()) {
            backButton.removeActionListener(listener);
        }
        backButton.setEnabled(action != null);
        if (action != null) backButton.addActionListener(e -> action.run());
    }

    public void setBusy(boolean busy) {
        if (!busy) {
            lockedTopics.forEach(input -> input.setEnabled(true));
            lockedTopics.clear();
        } else {
            for (Seat seat : seats) lockTopicInputs(seat.topics);
        }
        this.busy = busy;
        for (Seat seat : seats) seat.updateEnabled();
        accessibility.setEnabled(!busy);
        startButton.setEnabled(!busy);
        playerCountComboBox.setEnabled(!busy);
        difficultyComboBox.setEnabled(!busy);
        nameFields.forEach(field -> field.setEnabled(!busy));
        colorSelectors.forEach(field -> field.setEnabled(!busy));
    }

    /**
     * Renders a colored marker and a readable color name.
     * Text keeps the choice understandable without relying on color alone.
     */
    private static final class PlayerColorRenderer
            extends DefaultListCellRenderer {

        @Override
        public Component getListCellRendererComponent(
                JList<?> list,
                Object value,
                int index,
                boolean isSelected,
                boolean cellHasFocus) {

            JLabel label = (JLabel) super.getListCellRendererComponent(
                    list, value, index, isSelected, cellHasFocus);

            label.setBorder(
                    BorderFactory.createEmptyBorder(6, 9, 6, 9));

            if (value instanceof PlayerColor color) {
                label.setText(color.name());
                label.setIcon(new ColorMarker(colorFor(color)));
                label.setIconTextGap(8);
            } else {
                label.setIcon(null);
            }

            return label;
        }
    }

    private static final class ColorMarker implements javax.swing.Icon {

        private final Color color;

        private ColorMarker(Color color) {
            this.color = color;
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }

        @Override
        public void paintIcon(
                Component component,
                Graphics graphics,
                int x,
                int y) {

            Graphics2D g = (Graphics2D) graphics.create();

            try {
                g.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(color);
                g.fillOval(x + 1, y + 1, 13, 13);
                g.setColor(new Color(60, 60, 60));
                g.drawOval(x + 1, y + 1, 13, 13);
            } finally {
                g.dispose();
            }
        }
    }

    /**
     * Paints reusable rounded cards without external image assets.
     * Custom painting is limited to presentation.
     */
    private static final class RoundedPanel extends JPanel {

        private final Color fillColor;
        private Color accentColor;

        private RoundedPanel(Color fillColor, Color accentColor) {
            this.fillColor = fillColor;
            this.accentColor = accentColor;
            setOpaque(false);
        }

        private void setAccentColor(Color accentColor) {
            this.accentColor = accentColor;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);

            Graphics2D g = (Graphics2D) graphics.create();

            try {
                g.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);

                g.setPaint(new GradientPaint(
                        0, 0, fillColor.brighter(),
                        0, getHeight(), fillColor));

                g.fillRoundRect(
                        1, 1, getWidth() - 3, getHeight() - 3,
                        20, 20);

                g.setColor(accentColor);
                g.setStroke(new BasicStroke(1.5f));
                g.drawRoundRect(
                        1, 1, getWidth() - 3, getHeight() - 3,
                        20, 20);
            } finally {
                g.dispose();
            }
        }
    }
}
