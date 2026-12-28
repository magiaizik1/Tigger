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
import javax.swing.JToggleButton;
import javax.swing.ButtonGroup;
import javax.swing.AbstractButton;
import javax.swing.JViewport;
import javax.swing.Scrollable;
import java.awt.Rectangle;
import javax.swing.SwingConstants;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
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
import java.util.EnumSet;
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

    private static final Color BACKGROUND = NavigationButtonStyle.BACKGROUND;
    private static final Color CARD = NavigationButtonStyle.CARD;
    private static final Color FIELD = NavigationButtonStyle.INPUT;
    private static final Color GOLD = NavigationButtonStyle.GOLD;
    private static final Color TEXT = NavigationButtonStyle.TEXT;
    private static final Color MUTED = NavigationButtonStyle.MUTED;
    private static final Color ERROR = NavigationButtonStyle.ERROR;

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
    private final List<AbstractButton> setupChoices = new ArrayList<>();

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
    private boolean updatingBotDefaults;

    private final class Seat {
        final UUID guestId = UUID.randomUUID();
        final UUID botId = UUID.randomUUID();
        final JComboBox<PlayerKind> kind = new JComboBox<>(PlayerKind.values());
        final JComboBox<BotLevel> level = new JComboBox<>(BotLevel.values());
        final JComboBox<Profile> profile = new JComboBox<>();
        final JPanel topics = new JPanel(new BorderLayout());
        JPanel profileField;
        final int index;
        Supplier<List<TopicId>> readTopics;
        Consumer<List<TopicId>> writeTopics;
        String guestName = "";
        List<TopicId> guestTopics = List.of();
        Profile selected;
        boolean refreshing;
        boolean wasBot;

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
            level.setSelectedItem(BotLevel.MEDIUM);
            String prefix = "Player " + (index + 1);
            kind.getAccessibleContext().setAccessibleName(prefix + " type");
            level.getAccessibleContext().setAccessibleName(prefix + " bot level");
            profile.getAccessibleContext().setAccessibleName(prefix + " profile");
            kind.addActionListener(e -> {
                boolean bot = isBot();
                if (bot != wasBot && index < nameFields.size()) {
                    if (bot) {
                        rememberHumanFields(index);
                    } else {
                        nameFields.get(index).setText(savedNames.get(index));
                        colorSelectors.get(index).setSelectedItem(savedColors.get(index));
                    }
                }
                wasBot = bot;
                refreshBotDefaults();
            });
            profile.addActionListener(e -> {
                if (!refreshing) select((Profile) profile.getSelectedItem());
            });
        }

        boolean isBot() { return kind.getSelectedItem() == PlayerKind.BOT; }

        void select(Profile next) {
            if (Objects.equals(selected, next)) return;
            if (selected == null && next != null) {
                guestName = !isBot() && index < nameFields.size()
                        ? nameFields.get(index).getText() : savedNames.get(index);
                if (readTopics != null) guestTopics = List.copyOf(readTopics.get());
            }
            selected = next;
            String name = next == null ? guestName : next.name();
            savedNames.set(index, name);
            if (!isBot() && index < nameFields.size()) nameFields.get(index).setText(name);
            if (writeTopics != null) writeTopics.accept(next == null ? guestTopics : next.preferredTopics());
        }

        void updateEnabled() {
            kind.setEnabled(!busy);
            level.setEnabled(!busy && isBot());
            profile.setEnabled(!busy && !isBot());
            if (profileField != null) profileField.setVisible(!isBot());
            topics.setVisible(!isBot());
            if (index < nameFields.size()) {
                nameFields.get(index).setEnabled(!busy && !isBot());
                colorSelectors.get(index).setEnabled(!busy && !isBot());
            }
        }

        JPanel controls() {
            JPanel panel = new JPanel(new BorderLayout(0, 6));
            panel.setOpaque(false);
            JPanel options = new JPanel(new GridLayout(1, 3, 8, 0));
            options.setOpaque(false);
            options.add(createLabeledField("TYPE", kind));
            options.add(createLabeledField("BOT LEVEL", level));
            profileField = createLabeledField("PROFILE", profile);
            options.add(profileField);
            panel.add(options, BorderLayout.NORTH);
            panel.add(topics, BorderLayout.CENTER);
            updateEnabled();
            return panel;
        }

        PlayerSpec spec(PlayerConfig config) {
            Profile p = isBot() ? null : selected;
            UUID id = isBot() ? botId : p == null ? guestId : p.profileId();
            List<TopicId> ranked = isBot() ? List.of() : readTopics != null ? readTopics.get()
                    : p == null ? List.of() : p.preferredTopics();
            return new PlayerSpec(id, config.getName(), config.getColor(), (PlayerKind) kind.getSelectedItem(),
                    isBot() ? (BotLevel) level.getSelectedItem() : null, ranked,
                    p == null ? "default" : p.avatarId(), p == null ? "default" : p.tokenStyle());
        }
    }

    public SessionSpec getSessionSpec() {
        refreshBotDefaults();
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

        JPanel content = new SetupBody();
        content.setLayout(new BorderLayout(0, 14));
        content.setOpaque(false);
        content.add(createHeader(), BorderLayout.NORTH);
        content.add(createForm(), BorderLayout.CENTER);
        // Keep setup actions visible while long forms scroll.
        add(createFooter(), BorderLayout.SOUTH);

        JScrollPane scroll = new JScrollPane(content);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.getAccessibleContext().setAccessibleName("Game setup form");
        add(scroll, BorderLayout.CENTER);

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

        JLabel title = createLabel("TIGGER", 28, Font.BOLD, NavigationButtonStyle.PURPLE);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel subtitle = createLabel(
                "Set up your game", 25, Font.BOLD, TEXT);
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

        playerCountComboBox = new JComboBox<>(new Integer[]{2, 3, 4});
        difficultyComboBox = new JComboBox<>(Difficulty.values());
        JPanel settings = new JPanel();
        settings.setLayout(new BoxLayout(settings, BoxLayout.Y_AXIS));
        settings.setBackground(CARD);
        settings.setBorder(NavigationButtonStyle.cardBorder(14));
        settings.add(choiceGroup("1. Choose difficulty", difficultyComboBox,
                List.of("Easy", "Medium", "Hard"),
                List.of("Great for beginners", "A balanced challenge", "For experienced players")));
        settings.add(Box.createVerticalStrut(12));
        settings.add(choiceGroup("2. Number of players", playerCountComboBox,
                List.of("2 players", "3 players", "4 players"), List.of("Two seats", "Three seats", "Four seats")));

        playersPanel = new JPanel();
        playersPanel.setOpaque(false);
        playersPanel.setLayout(new BoxLayout(playersPanel, BoxLayout.Y_AXIS));
        JPanel players = new JPanel(new BorderLayout(0, 8));
        players.setBackground(CARD);
        players.setBorder(NavigationButtonStyle.cardBorder(12));
        players.add(createLabel("3. Set up players", 18, Font.BOLD, TEXT), BorderLayout.NORTH);
        players.add(playersPanel, BorderLayout.CENTER);

        errorLabel = createLabel(" ", 13, Font.PLAIN, ERROR);
        errorLabel.setHorizontalAlignment(SwingConstants.CENTER);
        errorLabel.getAccessibleContext().setAccessibleName("Game settings error");
        JPanel columns = new ResponsiveForm(settings, players);
        form.add(columns, BorderLayout.CENTER);
        form.add(errorLabel, BorderLayout.SOUTH);
        return form;
    }

    /** Accessible choice cards share the existing combo models, preserving
     * the controller-facing API and programmatic selection semantics. */
    private JPanel choiceGroup(String caption, JComboBox<?> model, List<String> names, List<String> hints) {
        JPanel group = new JPanel(new BorderLayout(0, 6));
        group.setOpaque(false);
        group.add(createLabel(caption, 17, Font.BOLD, TEXT), BorderLayout.NORTH);
        JPanel cards = new JPanel(new GridLayout(1, 3, 8, 0));
        cards.setOpaque(false);
        ButtonGroup choices = new ButtonGroup();
        List<JToggleButton> buttons = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            final int index = i;
            JToggleButton button = new JToggleButton(names.get(i));
            NavigationButtonStyle.shell(button);
            button.setToolTipText(hints.get(i));
            button.getAccessibleContext().setAccessibleDescription(hints.get(i));
            choices.add(button);
            buttons.add(button);
            setupChoices.add(button);
            cards.add(button);
            button.addActionListener(event -> model.setSelectedIndex(index));
        }
        Runnable sync = () -> {
            int selected = model.getSelectedIndex();
            if (selected >= 0) choices.setSelected(buttons.get(selected).getModel(), true);
            // Styling conveys selection in addition to the button's selected state
            // and focus/selection outline, not by color alone.
            for (int i = 0; i < buttons.size(); i++) {
                JToggleButton button = buttons.get(i);
                button.setToolTipText(hints.get(i) + (i == selected ? " (selected)" : ""));
            }
        };
        model.addActionListener(event -> sync.run());
        sync.run();
        model.setVisible(false);
        model.setFocusable(false);
        group.add(model, BorderLayout.SOUTH);
        group.add(cards, BorderLayout.CENTER);
        return group;
    }

    private static final class SetupBody extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(940, 650); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) { return Math.max(24, r.height-24); }
        @Override public boolean getScrollableTracksViewportWidth() {
            return getParent() instanceof JViewport viewport && viewport.getWidth() >= getMinimumSize().width;
        }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** Change the arrangement, not the controls, when space or scaled fonts require it. */
    private static final class ResponsiveForm extends JPanel {
        private final JPanel settings, players;
        ResponsiveForm(JPanel settings, JPanel players) {
            super(new GridBagLayout());
            this.settings = settings;
            this.players = players;
            setOpaque(false);
            add(settings);
            add(players);
        }
        private boolean wide(int width) {
            return width >= settings.getMinimumSize().width + players.getMinimumSize().width + 16;
        }
        @Override public Dimension getMinimumSize() {
            Dimension a = settings.getMinimumSize(), b = players.getMinimumSize();
            return new Dimension(Math.max(a.width, b.width), a.height + b.height + 12);
        }
        @Override public Dimension getPreferredSize() {
            Dimension a = settings.getPreferredSize(), b = players.getPreferredSize();
            int width = getParent() == null ? 0 : getParent().getWidth();
            if (width > 0 && !wide(width)) return new Dimension(Math.max(a.width,b.width),a.height+b.height+12);
            return new Dimension(a.width+b.width+16,Math.max(a.height,b.height));
        }
        @Override public void doLayout() {
            boolean side = wide(getWidth());
            GridBagLayout layout = (GridBagLayout)getLayout();
            GridBagConstraints c = new GridBagConstraints();
            c.gridx=0; c.gridy=0; c.weightx=side ? .38 : 1; c.fill=GridBagConstraints.HORIZONTAL;
            c.anchor=GridBagConstraints.NORTH; c.weighty=side ? 1 : 0;
            c.insets=side ? new Insets(0,0,0,8) : new Insets(0,0,12,0);
            layout.setConstraints(settings,c);
            c.gridx=side ? 1:0; c.gridy=side ? 0:1; c.weightx=side ? .62 : 1;
            c.weighty=1; c.insets=side ? new Insets(0,8,0,0) : new Insets(0,0,0,0);
            layout.setConstraints(players,c);
            super.doLayout();
        }
    }

    private JPanel createFooter() {
        JPanel footer = new JPanel(new BorderLayout(0, 10));
        footer.setOpaque(false);

        startButton = new JButton("START GAME");
        NavigationButtonStyle.primary(startButton);
        startButton.setToolTipText(
                "Start a game with the selected settings.");

        JPanel actionPanel = new JPanel(
                new GridLayout(1, 2, 10, 6));
        actionPanel.setOpaque(false);
        backButton = new JButton("BACK");
        NavigationButtonStyle.shell(backButton);
        NavigationButtonStyle.shell(accessibility);
        accessibility.setVisible(false);
        actionPanel.add(accessibility);
        actionPanel.add(backButton);
        footer.add(actionPanel, BorderLayout.NORTH);
        footer.add(startButton, BorderLayout.CENTER);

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
            if (!sessionMode || !seats.get(i).isBot()) rememberHumanFields(i);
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
            NavigationButtonStyle.field(nameField);
            nameField.setMinimumSize(new Dimension(100, 38));
            nameField.getAccessibleContext().setAccessibleName(
                    "Player " + (i + 1) + " name");

            JComboBox<PlayerColor> colorSelector =
                    new JComboBox<>(availableColors) {
                        @Override public Dimension getPreferredSize() {
                            Dimension natural = super.getPreferredSize();
                            return new Dimension(Math.max(150, natural.width), Math.max(38, natural.height));
                        }
                        @Override public Dimension getMinimumSize() { return getPreferredSize(); }
                    };

            styleComboBox(colorSelector);
            colorSelector.setSelectedItem(savedColors.get(i));
            colorSelector.setRenderer(new PlayerColorRenderer());
            colorSelector.getAccessibleContext().setAccessibleName(
                    "Player " + (i + 1) + " color");

            nameFields.add(nameField);
            colorSelectors.add(colorSelector);

            playersPanel.add(createPlayerCard(
                    i + 1, nameField, colorSelector));
        }

        refreshBotDefaults();
        playersPanel.revalidate();
        playersPanel.repaint();
    }

    private void rememberHumanFields(int index) {
        savedNames.set(index, nameFields.get(index).getText());
        savedColors.set(index, (PlayerColor) colorSelectors.get(index).getSelectedItem());
    }

    /** Human colors take priority. Give visible computer seats deterministic unused colors. */
    private void refreshBotDefaults() {
        if (!sessionMode || updatingBotDefaults) return;
        updatingBotDefaults = true;
        try {
            var used = EnumSet.noneOf(PlayerColor.class);
            for (int i = 0; i < colorSelectors.size(); i++) {
                if (!seats.get(i).isBot()) {
                    var color = (PlayerColor) colorSelectors.get(i).getSelectedItem();
                    if (color != null) used.add(color);
                }
            }
            int computer = 0;
            for (int i = 0; i < colorSelectors.size(); i++) {
                Seat seat = seats.get(i);
                if (seat.isBot()) {
                    nameFields.get(i).setText("Computer " + (++computer));
                    for (PlayerColor color : PlayerColor.values()) {
                        if (used.add(color)) {
                            colorSelectors.get(i).setSelectedItem(color);
                            break;
                        }
                    }
                }
                seat.updateEnabled();
            }
        } finally {
            updatingBotDefaults = false;
        }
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
                "Player " + playerNumber, 17, Font.BOLD, TEXT);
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

        card.add(playerLabel, BorderLayout.NORTH);
        card.add(fields, BorderLayout.CENTER);
        if (sessionMode) card.add(seats.get(playerNumber - 1).controls(), BorderLayout.SOUTH);

        // Human color changes reassign computer colors; human conflicts still
        // use the existing validation in GameSettings.
        colorSelector.addActionListener(event -> {
            card.setAccentColor(colorFor(
                    (PlayerColor) colorSelector.getSelectedItem()));
            refreshBotDefaults();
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
        comboBox.setMinimumSize(new Dimension(95, 38));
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
        setupChoices.forEach(choice -> choice.setEnabled(!busy));
        if (!sessionMode) {
            nameFields.forEach(field -> field.setEnabled(!busy));
            colorSelectors.forEach(field -> field.setEnabled(!busy));
        }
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

        private Color accentColor;

        private RoundedPanel(Color fillColor, Color accentColor) {
            setBackground(fillColor);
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
                        0, 0, Color.BLACK.equals(getBackground()) ? Color.BLACK : getBackground().brighter(),
                        0, getHeight(), getBackground()));

                g.fillRoundRect(
                        1, 1, getWidth() - 3, getHeight() - 3,
                        20, 20);

                g.setColor(Color.BLACK.equals(getBackground()) ? Color.WHITE : accentColor);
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
