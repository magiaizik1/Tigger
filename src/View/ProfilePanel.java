package View;

import Model.AccessProfile;
import Model.ExtraContracts.Achievement;
import Model.ExtraContracts.Profile;
import Model.TopicId;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Local profile editor. The controller supplies data and performs all persistence.
 * All public UI methods are called on the Swing event dispatch thread.
 */
public final class ProfilePanel extends JPanel {
    private final List<String> allowedAvatars;
    private final List<String> allowedTokenStyles;
    private final JPanel avatarGrid = new JPanel(new GridLayout(0, 2, 8, 8));
    private final JPanel achievements = new JPanel();
    private final JTextField name = new JTextField(22);
    private final JComboBox<ProfileOption> selector = new JComboBox<>();
    private final JComboBox<String> tokenStyle;
    private final Map<String, JToggleButton> avatarButtons = new LinkedHashMap<>();
    private final JPanel topicSection = new JPanel(new BorderLayout());
    private final JLabel topicSummary = new JLabel("No preference");
    private final JLabel status = new JLabel(" ");
    private final JButton save = new JButton("Save");
    private final JButton create = new JButton("Create profile");
    private final JButton report = new JButton("Learning report");
    private final JButton accessibility = new JButton("Accessibility");
    private final JButton delete = new JButton("Delete profile");
    private final Predicate<Profile> confirmDelete;

    private Profile current;
    private List<Profile> profiles = List.of();
    private boolean updating;
    private boolean selectionPending;
    private UUID pendingProfileId;
    private AccessProfile accessProfile = AccessProfile.defaults();
    private Consumer<Profile> saveAction;
    private Consumer<UUID> selectAction;
    private Runnable createAction;
    private Runnable reportAction;
    private Runnable accessibilityAction;
    private Runnable deleteAction;
    private JComponent topicEditor;
    private Consumer<List<TopicId>> writeTopics;
    private Supplier<List<TopicId>> readTopics;

    public ProfilePanel(List<String> avatars, List<String> tokenStyles) {
        this(avatars, tokenStyles, null);
    }

    /** Package-private confirmation seam for headless tests. */
    ProfilePanel(List<String> avatars, List<String> tokenStyles, Predicate<Profile> confirmation) {
        allowedAvatars = validateOptions(avatars, "avatars");
        allowedTokenStyles = validateOptions(tokenStyles, "token styles");
        confirmDelete = confirmation != null ? confirmation : this::confirmDeletion;
        tokenStyle = new JComboBox<>(allowedTokenStyles.toArray(String[]::new));

        setLayout(new BorderLayout(8, 8));
        getAccessibleContext().setAccessibleName("Player profile management");
        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));

        selector.setName("profileSelector");
        selector.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focused) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list, value, index, selected, focused);
                label.putClientProperty("html.disable", Boolean.TRUE);
                label.setText(value == null ? "" : value.toString());
                styleComboLabel(label, selector, selected);
                return label;
            }
        });
        name.setName("profileName");
        tokenStyle.setName("tokenStyle");
        tokenStyle.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focused) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list, value, index, selected, focused);
                label.putClientProperty("html.disable", Boolean.TRUE);
                if (value instanceof String id) {
                    label.setText(displayName(id));
                    label.setIcon(choiceIcon(id));
                }
                styleComboLabel(label, tokenStyle, selected);
                return label;
            }
        });
        JLabel heading = new JLabel("Player profile");
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 24f));
        heading.setName("profileHeading");
        content.add(heading);
        content.add(Box.createVerticalStrut(10));
        content.add(labeled("Profile", selector));
        content.add(labeled("Name", name));

        ButtonGroup avatarsGroup = new ButtonGroup();
        for (String id : allowedAvatars) {
            JToggleButton button = new JToggleButton(displayName(id), AvatarAssets.icon(id, 32, false));
            button.setName("avatar:" + id);
            button.setContentAreaFilled(false);
            button.setOpaque(true);
            button.setBackground(NavigationButtonStyle.SURFACE);
            button.setForeground(NavigationButtonStyle.TEXT);
            button.setFont(button.getFont().deriveFont((float) UiTheme.BODY));
            button.setDisabledIcon(button.getIcon());
            button.setBorder(new AvatarBorder());
            button.getAccessibleContext().setAccessibleName(displayName(id) + " avatar");
            avatarsGroup.add(button);
            avatarButtons.put(id, button);
            avatarGrid.add(button);
        }
        content.add(section("Avatar", avatarGrid));
        content.add(labeled("Token style", tokenStyle));

        topicSummary.setName("topicSummary");
        topicSection.add(topicSummary, BorderLayout.CENTER);
        content.add(section("Preferred study topics (up to 3, ranked)", topicSection));

        achievements.setName("achievements");
        achievements.setLayout(new BoxLayout(achievements, BoxLayout.Y_AXIS));
        content.add(section("Achievements", achievements));

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);

        setButtonNames();
        JPanel actions = new JPanel(new GridLayout(0, 2, 8, 8));
        actions.add(create);
        actions.add(save);
        actions.add(report);
        actions.add(delete);
        actions.add(accessibility);
        status.setName("profileStatus");
        status.putClientProperty("html.disable", Boolean.TRUE);
        status.getAccessibleContext().setAccessibleName("Profile status");
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(status, BorderLayout.NORTH);
        footer.add(actions, BorderLayout.CENTER);
        footer.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(footer);
        content.add(Box.createVerticalGlue());

        selector.addActionListener(e -> {
            if (!updating && !selectionPending && selectAction != null) {
                ProfileOption option = (ProfileOption) selector.getSelectedItem();
                if (option != null && !Objects.equals(option.id(), current == null ? null : current.profileId())) {
                    // The controller can load profiles asynchronously. Do not let the user
                    // edit or delete the previous profile while the new selection loads.
                    selectionPending = true;
                    pendingProfileId = option.id();
                    status.setText("Loading profile...");
                    refreshEnabledState();
                    selectAction.accept(option.id());
                }
            }
        });
        save.addActionListener(e -> saveProfile());
        create.addActionListener(e -> { if (createAction != null) createAction.run(); });
        report.addActionListener(e -> { if (current != null && reportAction != null) reportAction.run(); });
        accessibility.addActionListener(e -> {
            if (accessibilityAction != null) accessibilityAction.run();
        });
        delete.addActionListener(e -> {
            if (current != null && deleteAction != null && confirmDelete.test(current)) {
                deleteAction.run();
            }
        });
        render(null, List.of());
        setAccessProfile(accessProfile);
    }

    private void setButtonNames() {
        save.setName("profileSave");
        create.setName("profileCreate");
        report.setName("profileReport");
        accessibility.setName("profileAccessibility");
        delete.setName("profileDelete");
    }

    private static List<String> validateOptions(List<String> values, String label) {
        List<String> copy = List.copyOf(values);
        if (!copy.contains("default") || copy.stream().anyMatch(String::isBlank)
                || new HashSet<>(copy).size() != copy.size()) {
            throw new IllegalArgumentException("Unique " + label + " including default are required.");
        }
        return copy;
    }

    private static final class AvatarBorder extends javax.swing.border.AbstractBorder {
        @Override public Insets getBorderInsets(Component c, Insets insets) {
            insets.set(8, 12, 8, 12);
            return insets;
        }
        @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            boolean selected = ((AbstractButton) c).isSelected();
            Graphics2D copy = (Graphics2D) g.create();
            try {
                copy.setColor(Color.BLACK.equals(c.getBackground()) ? Color.WHITE
                        : selected || c.isFocusOwner() ? NavigationButtonStyle.GOLD : NavigationButtonStyle.FIELD_BORDER);
                copy.setStroke(new BasicStroke(selected ? 3 : 1));
                copy.drawRoundRect(x+2, y+2, w-5, h-5, 16, 16);
                if (selected) copy.fillOval(x+8, y+8, 8, 8);
                if (c.isFocusOwner()) copy.drawRect(x+5, y+5, w-11, h-11);
            } finally { copy.dispose(); }
        }
    }

    private static JPanel labeled(String title, JComponent input) {
        JLabel label = new JLabel(title);
        label.setLabelFor(input);
        input.getAccessibleContext().setAccessibleName(title);
        if (title.equals("Name")) label.setDisplayedMnemonic('N');
        if (title.equals("Profile")) label.setDisplayedMnemonic('P');
        if (title.equals("Token style")) label.setDisplayedMnemonic('T');
        JPanel row = new JPanel(new BorderLayout(8, 4));
        row.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        row.add(label, BorderLayout.NORTH);
        row.add(input, BorderLayout.CENTER);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    private static JPanel section(String title, JComponent content) {
        JPanel panel = new JPanel(new BorderLayout(8, 6));
        panel.setBorder(BorderFactory.createTitledBorder(NavigationButtonStyle.cardBorder(8), title));
        panel.add(content, BorderLayout.CENTER);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return panel;
    }

    /** Supplies the selectable profiles; identity is always the UUID, not the name. */
    public void setProfiles(List<Profile> profiles) {
        List<Profile> copy = List.copyOf(profiles);
        if (copy.stream().map(Profile::profileId).distinct().count() != copy.size()) {
            throw new IllegalArgumentException("Duplicate profile IDs.");
        }
        this.profiles = copy;
        rebuildSelector();
    }

    /** A null UUID represents the guest selection. No events are emitted by render. */
    public void setSelectAction(Consumer<UUID> action) {
        selectAction = Objects.requireNonNull(action);
        refreshEnabledState();
    }

    /**
     * Connect the shared StudyTopicsPanel (M17) when it is available.
     * The controller supplies component, setter and getter; the view never
     * creates a second topic catalog or accesses the database.
     */
    public void setTopicEditor(JComponent component,
            Consumer<List<TopicId>> setPreferences, Supplier<List<TopicId>> getPreferences) {
        Objects.requireNonNull(component);
        Objects.requireNonNull(setPreferences);
        Objects.requireNonNull(getPreferences);
        setPreferences.accept(current == null ? List.of() : current.preferredTopics());
        topicEditor = component;
        writeTopics = setPreferences;
        readTopics = getPreferences;
        topicSection.removeAll();
        topicSection.add(topicSummary, BorderLayout.NORTH);
        topicSection.add(topicEditor, BorderLayout.CENTER);
        refreshEnabledState();
        topicSection.revalidate();
        topicSection.repaint();
    }

    /** A null profile renders a non-persistent guest with the default appearance. */
    public void render(Profile profile, List<Achievement> earned) {
        List<Achievement> awards = List.copyOf(earned);
        if (profile != null && (!allowedAvatars.contains(profile.avatarId())
                || !allowedTokenStyles.contains(profile.tokenStyle()))) {
            throw new IllegalArgumentException("Profile appearance is not supported.");
        }
        selectionPending = false;
        pendingProfileId = null;
        current = profile;
        name.setText(profile == null ? "Guest" : profile.name());
        avatarButtons.get(profile == null ? "default" : profile.avatarId()).setSelected(true);
        tokenStyle.setSelectedItem(profile == null ? "default" : profile.tokenStyle());
        List<TopicId> topics = profile == null ? List.of() : profile.preferredTopics();
        topicSummary.setText(topics.isEmpty() ? "No preference" : topics.stream()
                .map(topic -> displayName(topic.name())).collect(Collectors.joining(", ")));
        if (writeTopics != null) writeTopics.accept(topics);
        renderAchievements(profile == null ? List.of() : awards);
        status.setText(" ");
        rebuildSelector();
        refreshEnabledState();
        revalidate();
        repaint();
    }

    private void rebuildSelector() {
        updating = true;
        try {
            selector.removeAllItems();
            ProfileOption guest = new ProfileOption(null, "Guest (no saved profile)");
            selector.addItem(guest);
            List<Profile> available = new ArrayList<>(profiles);
            if (current != null && available.stream().noneMatch(p -> p.profileId().equals(current.profileId()))) {
                available.add(current);
            } else if (current != null) {
                available.replaceAll(p -> p.profileId().equals(current.profileId()) ? current : p);
            }
            ProfileOption selected = guest;
            UUID desired = selectionPending ? pendingProfileId : current == null ? null : current.profileId();
            for (Profile profile : available) {
                // The full UUID makes even identical display names distinguishable.
                boolean duplicateName = available.stream().filter(p ->
                        p.name().equalsIgnoreCase(profile.name())).count() > 1;
                String label = profile.name() + (duplicateName ? " (" + profile.profileId() + ")" : "");
                ProfileOption option = new ProfileOption(profile.profileId(), label);
                selector.addItem(option);
                if (Objects.equals(desired, option.id())) selected = option;
            }
            selector.setSelectedItem(selected);
        } finally {
            updating = false;
        }
    }

    private void renderAchievements(List<Achievement> earned) {
        achievements.removeAll();
        if (earned.isEmpty()) {
            achievements.add(new JLabel("No achievements yet."));
        } else {
            for (Achievement award : earned) {
                JPanel card = new JPanel(new BorderLayout(8, 4));
                JLabel title = new JLabel("", choiceIcon("star"), JLabel.LEADING);
                // Plain text areas avoid interpreting imported names/descriptions as HTML.
                title.putClientProperty("html.disable", Boolean.TRUE);
                title.setText(award.name());
                JTextArea description = new JTextArea(award.description());
                description.setEditable(false);
                description.setLineWrap(true);
                description.setWrapStyleWord(true);
                description.setOpaque(false);
                description.setFocusable(false);
                description.getAccessibleContext().setAccessibleName("Achievement description");
                card.add(title, BorderLayout.NORTH);
                card.add(description, BorderLayout.CENTER);
                card.add(new JLabel("Earned: " + award.earnedAt().toString().substring(0, 10)), BorderLayout.SOUTH);
                card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(NavigationButtonStyle.BORDER),
                        BorderFactory.createEmptyBorder(12, 12, 12, 12)));
                card.setAlignmentX(Component.LEFT_ALIGNMENT);
                achievements.add(card);
            }
        }
        applyAccessStyle(achievements);
        achievements.revalidate();
        achievements.repaint();
    }

    public void setSaveAction(Consumer<Profile> action) {
        saveAction = Objects.requireNonNull(action);
        refreshEnabledState();
    }

    public void setCreateAction(Runnable action) {
        createAction = Objects.requireNonNull(action);
        refreshEnabledState();
    }

    public void setReportAction(Runnable action) {
        reportAction = Objects.requireNonNull(action);
        refreshEnabledState();
    }

    /** Opens the shared settings for guests and players without committing profile edits. */
    public void setAccessibilityAction(Runnable action) {
        accessibilityAction = Objects.requireNonNull(action);
        refreshEnabledState();
    }

    public void setDeleteAction(Runnable action) {
        deleteAction = Objects.requireNonNull(action);
        refreshEnabledState();
    }

    private void saveProfile() {
        if (current == null || selectionPending || saveAction == null) return;
        Profile edited;
        try {
            String avatar = avatarButtons.entrySet().stream()
                    .filter(entry -> entry.getValue().isSelected()).map(Map.Entry::getKey)
                    .findFirst().orElse("default");
            List<TopicId> topics = readTopics == null ? current.preferredTopics() : readTopics.get();
            edited = new Profile(current.profileId(), name.getText(), avatar,
                    (String) tokenStyle.getSelectedItem(), topics);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            status.setText(invalid.getMessage() == null ? "Invalid profile preferences." : invalid.getMessage());
            return;
        }
        status.setText(" ");
        // The controller persists the DTO, reports failures and renders the saved state.
        saveAction.accept(edited);
    }

    /** Allows the controller to display a persistence/validation error without changing data. */
    public void showError(String message) {
        Objects.requireNonNull(message);
        if (selectionPending) {
            selectionPending = false;
            pendingProfileId = null;
            rebuildSelector();
            refreshEnabledState();
        }
        status.setText(message);
    }

    private void refreshEnabledState() {
        boolean editable = current != null && !selectionPending;
        selector.setEnabled(!selectionPending && selectAction != null);
        name.setEditable(editable);
        name.setEnabled(editable);
        avatarButtons.values().forEach(button -> button.setEnabled(editable));
        tokenStyle.setEnabled(editable);
        if (topicEditor != null) {
            topicEditor.setVisible(editable);
            topicSummary.setVisible(!editable);
        }
        save.setEnabled(editable && saveAction != null);
        delete.setEnabled(editable && deleteAction != null);
        accessibility.setEnabled(accessibilityAction != null);
        report.setEnabled(editable && reportAction != null);
        create.setEnabled(!selectionPending && createAction != null);
    }

    /**
     * Applies the shared accessibility settings without reading or saving them.
     * The accessibility coordinator owns narration and the embedded M17 editor's settings.
     */
    public void setAccessProfile(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile is required.");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setAccessProfile(profile));
            return;
        }
        accessProfile = profile;
        applyAccessStyle(this);
        revalidate();
        repaint();
    }

    private record BaseStyle(Font font, TitledBorder title, Font titleFont, Color titleColor) {}

    private record ContrastStyle(Color foreground, Color background, boolean opaque,
                                 boolean contentFilled, Color caretColor, Color selectionColor,
                                 Color selectedTextColor, Color disabledTextColor) {}

    /** Use unscaled base values, so repeated application never compounds text size. */
    private void applyAccessStyle(Component component) {
        if (component == topicEditor) return;
        if (component instanceof JComponent control) {
            if (control.getClientProperty("profile.baseStyle") == null) {
                if (control instanceof JButton action) {
                    if (action == save) NavigationButtonStyle.primary(action);
                    else if (action == delete) NavigationButtonStyle.danger(action);
                    else NavigationButtonStyle.shell(action);
                } else if (control instanceof JPanel || control instanceof JViewport
                        || control instanceof JLabel || control instanceof JTextArea) {
                    control.setBackground(control == this || control instanceof JViewport ? NavigationButtonStyle.BACKGROUND
                            : control.getParent() == achievements ? NavigationButtonStyle.SURFACE : NavigationButtonStyle.CARD);
                    control.setForeground(NavigationButtonStyle.TEXT);
                    control.setFont(control.getFont().deriveFont("profileHeading".equals(control.getName()) ? 24f : (float) UiTheme.BODY));
                } else if (control instanceof JTextField field) {
                    NavigationButtonStyle.field(field);
                    field.setFont(field.getFont().deriveFont((float) UiTheme.BODY));
                }
                if (control instanceof JComboBox<?> combo) NavigationButtonStyle.combo(combo);
                TitledBorder title = control.getBorder() instanceof TitledBorder t ? t : null;
                control.putClientProperty("profile.baseStyle", new BaseStyle(control.getFont(),
                        title, title == null ? null : title.getTitleFont(),
                        title == null ? null : NavigationButtonStyle.PURPLE));
            }
            BaseStyle base = (BaseStyle) control.getClientProperty("profile.baseStyle");
            float factor = accessProfile.textPercent() / 100f;
            if (base.font() != null) control.setFont(base.font().deriveFont(base.font().getSize2D() * factor));
            applyContrast(control);
            if (base.title() != null) {
                TitledBorder title = base.title();
                Font font = base.titleFont() == null ? base.font() : base.titleFont();
                control.setBorder(BorderFactory.createTitledBorder(
                        accessProfile.highContrast() ? BorderFactory.createLineBorder(Color.WHITE) : title.getBorder(),
                        title.getTitle(), title.getTitleJustification(), title.getTitlePosition(),
                        font == null ? null : font.deriveFont(font.getSize2D() * factor),
                        accessProfile.highContrast() ? Color.WHITE : base.titleColor()));
            }
            if (control instanceof JToggleButton button && button.getName() != null
                    && button.getName().startsWith("avatar:")) {
                button.setIcon(AvatarAssets.icon(button.getName().substring(7), Math.round(32 * factor),
                        accessProfile.highContrast()));
                button.setDisabledIcon(button.getIcon());
            }
            if (control instanceof JLabel label && label.getIcon() instanceof ChoiceIcon icon) {
                label.setIcon(choiceIcon(icon.id()));
            }
        }
        // The look-and-feel owns the combo's internal arrow, scrollbar and button components.
        if (component instanceof Container container && !(component instanceof JComboBox<?>)
                && !(component instanceof JScrollBar) && !(component instanceof AbstractButton)
                && !(component instanceof javax.swing.text.JTextComponent)) {
            for (Component child : container.getComponents()) applyAccessStyle(child);
        }
    }

    private void applyContrast(JComponent control) {
        ContrastStyle original = (ContrastStyle) control.getClientProperty("profile.contrastStyle");
        javax.swing.text.JTextComponent text = control instanceof javax.swing.text.JTextComponent t ? t : null;
        if (accessProfile.highContrast()) {
            if (original == null) {
                control.putClientProperty("profile.contrastStyle", new ContrastStyle(
                        control.getForeground(), control.getBackground(), control.isOpaque(),
                        control instanceof AbstractButton b && b.isContentAreaFilled(),
                        text == null ? null : text.getCaretColor(),
                        text == null ? null : text.getSelectionColor(),
                        text == null ? null : text.getSelectedTextColor(),
                        text == null ? null : text.getDisabledTextColor()));
            }
            control.setForeground(Color.WHITE);
            control.setBackground(Color.BLACK);
            control.setOpaque(true);
            if (text != null) {
                text.setCaretColor(Color.WHITE);
                text.setSelectionColor(Color.WHITE);
                text.setSelectedTextColor(Color.BLACK);
                text.setDisabledTextColor(Color.WHITE);
            }
            if (control instanceof AbstractButton button) button.setContentAreaFilled(false);
        } else if (original != null) {
            control.setForeground(original.foreground());
            Color background = original.background();
            // The text field may have switched from guest to editable while contrast was on.
            // Restore the look-and-feel's current enabled/disabled background, not a stale one.
            if (control instanceof JTextField field && background instanceof javax.swing.plaf.UIResource) {
                String key = !field.isEnabled() ? "TextField.disabledBackground"
                        : !field.isEditable() ? "TextField.inactiveBackground" : "TextField.background";
                Color currentBackground = UIManager.getColor(key);
                if (currentBackground != null) background = currentBackground;
            }
            control.setBackground(background);
            if (text != null) {
                text.setCaretColor(original.caretColor());
                text.setSelectionColor(original.selectionColor());
                text.setSelectedTextColor(original.selectedTextColor());
                text.setDisabledTextColor(original.disabledTextColor());
            }
            if (control instanceof AbstractButton button) button.setContentAreaFilled(original.contentFilled());
            control.setOpaque(original.opaque());
            control.putClientProperty("profile.contrastStyle", null);
        }
    }

    private void styleComboLabel(JLabel label, JComboBox<?> combo, boolean selected) {
        label.setFont(combo.getFont());
        if (accessProfile.highContrast()) {
            label.setForeground(selected ? Color.BLACK : Color.WHITE);
            label.setBackground(selected ? Color.WHITE : Color.BLACK);
        }
    }

    private ChoiceIcon choiceIcon(String id) {
        return new ChoiceIcon(id, 32 * accessProfile.textPercent() / 100,
                accessProfile.highContrast());
    }

    private boolean confirmDeletion(Profile profile) {
        return JOptionPane.showConfirmDialog(this,
                "Delete this saved profile? This removes the profile entry. "
                        + "Existing game history and learning records are not erased.",
                "Delete profile", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                == JOptionPane.YES_OPTION;
    }

    private static String displayName(String id) {
        String text = id.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private record ProfileOption(UUID id, String label) {
        @Override public String toString() { return label; }
    }

    /** Original geometric icons; no external character artwork or dependencies. */
    private record ChoiceIcon(String id, int size, boolean highContrast) implements Icon {
        @Override public int getIconWidth() { return size; }
        @Override public int getIconHeight() { return size; }

        @Override public void paintIcon(Component c, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.translate(x, y);
                g.scale(size / 32.0, size / 32.0);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color color = highContrast ? c.getForeground()
                        : c.isEnabled() ? new Color(47, 105, 145) : Color.GRAY;
                Color inset = highContrast ? c.getBackground() : Color.WHITE;
                g.setColor(color);
                {
                    switch (id) {
                        case "star" -> {
                            Path2D path = new Path2D.Double();
                            for (int i = 0; i < 10; i++) {
                                double angle = -Math.PI / 2 + i * Math.PI / 5;
                                double radius = i % 2 == 0 ? 14 : 6;
                                double px = 16 + radius * Math.cos(angle);
                                double py = 16 + radius * Math.sin(angle);
                                if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                            }
                            path.closePath();
                            g.fill(path);
                        }
                        case "diamond" -> g.fillPolygon(new int[]{16, 30, 16, 2},
                                new int[]{2, 16, 30, 16}, 4);
                        case "ring" -> {
                            g.setStroke(new BasicStroke(5));
                            g.drawOval(5, 5, 22, 22);
                        }
                        case "stripe" -> {
                            g.fillOval(2, 2, 28, 28);
                            g.setColor(inset);
                            g.fillRect(3, 13, 26, 6);
                        }
                        case "shield" -> g.fillPolygon(new int[]{4, 28, 26, 16, 6},
                                new int[]{4, 4, 21, 30, 21}, 5);
                        default -> g.fillOval(2, 2, 28, 28);
                    }
                }
            } finally {
                g.dispose();
            }
        }
    }
}
