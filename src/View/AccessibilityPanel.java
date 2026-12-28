package View;

import Model.AccessProfile;
import Model.AccessProfile.ColorMode;
import Model.AccessProfile.TimingMode;
import Model.AccessibilityPreferences;
import Model.StorageException;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Edits a personal accessibility profile without changing the game until Apply. */
public final class AccessibilityPanel extends JPanel {
    private static final Color BACKGROUND = UiTheme.CREAM;
    private static final Color SURFACE = UiTheme.LIGHT_SURFACE;
    private static final Color TEXT = UiTheme.PLUM;
    private static final Color GOLD = UiTheme.GOLD_INK;

    private final JComboBox<Integer> textSize = new JComboBox<>(new Integer[]{100, 125, 150, 175, 200});
    private final JComboBox<Integer> boardSize = new JComboBox<>(new Integer[]{100, 125, 150, 200});
    private final JComboBox<ColorMode> colorMode = new JComboBox<>(ColorMode.values());
    private final JCheckBox highContrast = checkBox("High Contrast", KeyEvent.VK_H, "HC", "highContrast");
    private final JCheckBox narration = checkBox("Screen Narration", KeyEvent.VK_N, "N", "narration");
    private final JCheckBox sound = checkBox("Sounds", KeyEvent.VK_S, "S", "sound");
    private final JCheckBox reducedMotion = checkBox("Reduced Motion", KeyEvent.VK_R, "RM", "reducedMotion");
    private final JCheckBox keyboardHints = checkBox("Keyboard", KeyEvent.VK_K, "K", "keyboardHints");
    private final JCheckBox flexibleTiming = checkBox("Flexible Timing", KeyEvent.VK_F, "T", "flexibleTiming");
    private final JTextArea sample = new JTextArea("Choose one of your tokens.");
    private final JTextArea previewStatus = new JTextArea();
    private final TokenPreview tokenPreview = new TokenPreview();
    private final JTextArea feedback = new JTextArea();
    private final JButton apply = new JButton("Apply");
    private final JButton cancel = new JButton("Cancel");
    private final Font sampleFont;
    private AccessProfile appliedProfile;
    private Function<AccessProfile, CompletionStage<Void>> applyAction;
    private boolean applying;
    private long applyGeneration;
    private Runnable cancelAction;
    private boolean updating;

    public AccessibilityPanel(AccessProfile profile) {
        super(new BorderLayout(0, 12));
        setBackground(BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        getAccessibleContext().setAccessibleName("Accessibility settings");

        JLabel title = new JLabel("Accessibility");
        title.setForeground(GOLD);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 24f));
        add(title, BorderLayout.NORTH);

        JPanel content = verticalPanel();
        content.add(makeComboRow("Text Size", "Aa", KeyEvent.VK_T, textSize, "textPercent"));
        content.add(makeComboRow("Game Scaling", "[]", KeyEvent.VK_G, boardSize, "boardPercent"));
        content.add(makeComboRow("Color Vision", "CV", KeyEvent.VK_V, colorMode, "colorMode"));
        textSize.setRenderer(percentRenderer());
        boardSize.setRenderer(percentRenderer());
        colorMode.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focus) {
                Component component = super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof ColorMode mode) {
                    setText(switch (mode) {
                        case STANDARD -> "Standard";
                        case PROTAN -> "Protan";
                        case DEUTAN -> "Deutan";
                        case TRITAN -> "Tritan";
                        case MONOCHROME -> "Monochrome";
                    });
                }
                return component;
            }
        });

        for (JCheckBox box : new JCheckBox[]{highContrast, narration, sound,
                reducedMotion, keyboardHints, flexibleTiming}) {
            JPanel row = optionRow(10);
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel icon = new JLabel((Icon) box.getClientProperty("categoryIcon"));
            row.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 4));
            row.add(icon, BorderLayout.WEST);
            row.add(box, BorderLayout.CENTER);
            content.add(row);
            box.addActionListener(event -> updatePreview());
        }

        content.add(Box.createVerticalStrut(12));
        JLabel previewHeading = new JLabel("Preview");
        previewHeading.setForeground(TEXT);
        previewHeading.setFont(previewHeading.getFont().deriveFont(Font.BOLD, 16f));
        previewHeading.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(previewHeading);
        configurePreviewText(sample, "previewText", "Sample question instruction");
        sample.setFont(sample.getFont().deriveFont(15f));
        sample.setRows(3);
        sample.setColumns(10);
        sampleFont = sample.getFont();
        content.add(sample);
        tokenPreview.setName("previewBoard");
        JScrollPane boardScroll = new JScrollPane(tokenPreview);
        boardScroll.setName("previewBoardScroll");
        boardScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        boardScroll.setPreferredSize(new Dimension(300, 128));
        boardScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 128));
        boardScroll.getHorizontalScrollBar().setUnitIncrement(16);
        boardScroll.getVerticalScrollBar().setUnitIncrement(16);
        boardScroll.getAccessibleContext().setAccessibleName("Scrollable board preview");
        content.add(boardScroll);
        configurePreviewText(previewStatus, "previewStatus", "Selected accessibility options");
        previewStatus.setRows(6);
        previewStatus.setColumns(10);
        content.add(previewStatus);
        content.add(Box.createVerticalGlue());
        for (Component child : content.getComponents()) {
            if (child instanceof JComponent component) component.setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(null);
        scroll.setName("accessibilityScroll");
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.getAccessibleContext().setAccessibleName("Accessibility options");
        add(scroll, BorderLayout.CENTER);

        configurePreviewText(feedback, "applyFeedback", "Accessibility settings status");
        feedback.setBackground(BACKGROUND);
        feedback.setForeground(TEXT);
        feedback.setRows(3);
        feedback.setVisible(false);
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        footer.setOpaque(false);
        NavigationButtonStyle.shell(cancel);
        NavigationButtonStyle.primary(apply);
        apply.setMnemonic(KeyEvent.VK_A);
        cancel.setMnemonic(KeyEvent.VK_C);
        apply.setName("apply");
        cancel.setName("cancel");
        apply.setEnabled(false);
        cancel.setEnabled(false);
        footer.add(cancel);
        footer.add(apply);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(feedback, BorderLayout.CENTER);
        bottom.add(footer, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);
        apply.addActionListener(event -> applySelection());
        cancel.addActionListener(event -> cancelSelection());
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
        getActionMap().put("cancel", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                if (cancel.isEnabled()) cancelSelection();
            }
        });

        textSize.addActionListener(event -> updatePreview());
        boardSize.addActionListener(event -> updatePreview());
        colorMode.addActionListener(event -> updatePreview());
        setProfile(profile);
    }

    /** Loads local settings and surfaces a recoverable load failure to the user. */
    public AccessibilityPanel(AccessibilityPreferences preferences) {
        this(preferences.load());
        showFeedback(preferences.getLoadWarning());
        setApplyAction(preferences::save);
    }

    private void showFeedback(String message) {
        feedback.setText(message);
        feedback.setVisible(!message.isEmpty());
        revalidate();
    }

    /** Returns the current draft; it is applied only through the Apply callback. */
    public AccessProfile getProfile() {
        return new AccessProfile((Integer) textSize.getSelectedItem(), (Integer) boardSize.getSelectedItem(),
                (ColorMode) colorMode.getSelectedItem(), highContrast.isSelected(), narration.isSelected(),
                sound.isSelected(), reducedMotion.isSelected(), keyboardHints.isSelected(),
                flexibleTiming.isSelected() ? TimingMode.FLEXIBLE : TimingMode.STANDARD);
    }

    /** Replaces the applied baseline as well as the editable draft. */
    public void setProfile(AccessProfile profile) {
        appliedProfile = Objects.requireNonNull(profile, "Accessibility profile is required.");
        invalidatePendingApply();
        updating = true;
        try {
            textSize.setSelectedItem(profile.textPercent());
            boardSize.setSelectedItem(profile.boardPercent());
            colorMode.setSelectedItem(profile.colorMode());
            highContrast.setSelected(profile.highContrast());
            narration.setSelected(profile.narration());
            sound.setSelected(profile.sound());
            reducedMotion.setSelected(profile.reducedMotion());
            keyboardHints.setSelected(profile.keyboardHints());
            flexibleTiming.setSelected(profile.timingMode() == TimingMode.FLEXIBLE);
        } finally {
            updating = false;
        }
        updatePreview();
    }

    /** A callback must throw on unsuccessful persistence/application, not swallow failure. */
    public void setApplyAction(Consumer<AccessProfile> action) {
        setAsyncApplyAction(action == null ? null : value -> {
            action.accept(value);
            return CompletableFuture.completedFuture(null);
        });
    }

    /** For asynchronous persistence: complete successfully only after the save succeeds. */
    public void setAsyncApplyAction(Function<AccessProfile, CompletionStage<Void>> action) {
        if (applying) invalidatePendingApply();
        applyAction = action;
        updateActionState();
    }

    public void setCancelAction(Runnable action) {
        cancelAction = action;
        updateActionState();
    }

    private void applySelection() {
        if (applyAction == null || applying) return;
        AccessProfile selected = getProfile();
        applying = true;
        long ticket = ++applyGeneration;
        updateActionState();
        showFeedback("Applying accessibility preferences...");
        try {
            Objects.requireNonNull(applyAction.apply(selected)).whenComplete((ignored, failure) -> {
                Runnable finish = () -> finishApply(ticket, selected, failure);
                if (SwingUtilities.isEventDispatchThread()) finish.run();
                else SwingUtilities.invokeLater(finish);
            });
        } catch (RuntimeException failure) {
            finishApply(ticket, selected, failure);
        }
    }

    private void invalidatePendingApply() {
        applyGeneration++;
        if (!applying) return;
        applying = false;
        updateActionState();
        showFeedback("");
    }

    private void finishApply(long ticket, AccessProfile selected, Throwable failure) {
        // A profile may change even when both profiles have identical settings.
        // Ignore an older completion entirely, including its status and controls.
        if (ticket != applyGeneration || !applying) return;
        applying = false;
        updateActionState();
        if (failure == null) {
            appliedProfile = selected;
            showFeedback("");
        } else {
            if (failure instanceof CompletionException && failure.getCause() != null)
                failure = failure.getCause();
            String message = failure instanceof StorageException
                    ? failure.getMessage() : "Unable to apply accessibility preferences.";
            showFeedback(message + " Retry or cancel.");
        }
    }

    private void updateActionState() {
        apply.setEnabled(!applying && applyAction != null);
        cancel.setEnabled(!applying && cancelAction != null);
        for (JComponent field : new JComponent[]{textSize, boardSize, colorMode, highContrast,
                narration, sound, reducedMotion, keyboardHints, flexibleTiming})
            field.setEnabled(!applying);
    }

    private void cancelSelection() {
        if (applying) return;
        setProfile(appliedProfile);
        showFeedback("");
        if (cancelAction != null) cancelAction.run();
    }

    private void updatePreview() {
        if (updating) return;
        AccessProfile profile = getProfile();
        Color background = profile.highContrast() ? Color.BLACK : SURFACE;
        Color foreground = profile.highContrast() ? Color.WHITE : TEXT;
        sample.setBackground(background);
        sample.setForeground(foreground);
        sample.setFont(sampleFont.deriveFont(sampleFont.getSize2D() * profile.textPercent() / 100f));
        tokenPreview.update(profile);
        previewStatus.setBackground(background);
        previewStatus.setForeground(foreground);
        previewStatus.setText("Narration: " + onOff(profile.narration())
                + " | Sounds: " + onOff(profile.sound())
                + "\nReduced motion: " + onOff(profile.reducedMotion())
                + " | Keyboard hints: " + onOff(profile.keyboardHints())
                + "\nTiming: " + (profile.timingMode() == TimingMode.FLEXIBLE ? "Flexible" : "Standard")
                + "\n" + (profile.keyboardHints() ? "Tab: next control. Space: toggle. Enter: activate." : ""));
        sample.setMaximumSize(new Dimension(Integer.MAX_VALUE, sample.getPreferredSize().height));
        previewStatus.setMaximumSize(new Dimension(Integer.MAX_VALUE, previewStatus.getPreferredSize().height));
        sample.revalidate();
        previewStatus.revalidate();
        revalidate();
        repaint();
    }

    private static String onOff(boolean enabled) { return enabled ? "On" : "Off"; }

    private static JPanel verticalPanel() {
        JPanel panel = new SettingsContent();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(BACKGROUND);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 8, 12));
        return panel;
    }

    private static final class SettingsContent extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, (orientation == SwingConstants.VERTICAL ? visible.height : visible.width) - 16);
        }
        @Override public boolean getScrollableTracksViewportWidth() {
            return getParent() instanceof JViewport viewport && viewport.getWidth() >= Math.max(260, getMinimumSize().width);
        }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static void configurePreviewText(JTextArea area, String name, String accessibleName) {
        area.setName(name);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        area.setAlignmentX(Component.LEFT_ALIGNMENT);
        area.getAccessibleContext().setAccessibleName(accessibleName);
    }

    private static JPanel optionRow(int gap) {
        return new JPanel(new BorderLayout(gap, 0)) {
            @Override public Dimension getMinimumSize() { return getPreferredSize(); }
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
    }

    private static JPanel makeComboRow(String title, String symbol, int key, JComboBox<?> combo, String name) {
        JPanel row = optionRow(12);
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 4));
        JLabel label = new JLabel(title, SwingConstants.LEFT);
        label.setIcon(new CategoryIcon(symbol, label));
        label.setForeground(TEXT);
        label.setDisplayedMnemonic(key);
        label.setLabelFor(combo);
        NavigationButtonStyle.combo(combo);
        combo.setName(name);
        combo.getAccessibleContext().setAccessibleName(title);
        row.add(label, BorderLayout.WEST);
        row.add(combo, BorderLayout.CENTER);
        return row;
    }

    private static JCheckBox checkBox(String title, int key, String symbol, String name) {
        JCheckBox box = new JCheckBox(title);
        box.setName(name);
        box.setOpaque(false);
        box.setForeground(TEXT);
        box.setMnemonic(key);
        box.putClientProperty("categoryIcon", new CategoryIcon(symbol, box));
        box.getAccessibleContext().setAccessibleName(title);
        return box;
    }

    private static ListCellRenderer<Object> percentRenderer() {
        return new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focus) {
                Component component = super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof Integer percent) setText(percent + "%");
                return component;
            }
        };
    }

    private record CategoryIcon(String symbol, JComponent owner) implements Icon {
        private float scale() { return Math.max(1f, owner.getFont().getSize2D() / 12f); }
        @Override public int getIconWidth() { return Math.round(30 * scale()); }
        @Override public int getIconHeight() { return Math.round(24 * scale()); }

        @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics g = graphics.create();
            try {
                g.setColor(SURFACE);
                int width = getIconWidth(), height = getIconHeight();
                g.fillRoundRect(x, y, width, height, 8, 8);
                g.setColor(GOLD);
                g.setFont(component.getFont().deriveFont(Font.BOLD, 11f * scale()));
                FontMetrics fm = g.getFontMetrics();
                g.drawString(symbol, x + (width - fm.stringWidth(symbol)) / 2,
                        y + (height - fm.getHeight()) / 2 + fm.getAscent());
            } finally { g.dispose(); }
        }
    }

    /** Small, non-interactive sample; the real board remains owned by BoardView. */
    private static final class TokenPreview extends JPanel {
        private AccessProfile profile = AccessProfile.defaults();

        void update(AccessProfile profile) {
            this.profile = profile;
            setBackground(profile.highContrast() ? Color.BLACK : SURFACE);
            setPreferredSize(new Dimension(200 * profile.boardPercent() / 100,
                    72 * profile.boardPercent() / 100));
            getAccessibleContext().setAccessibleName("Board preview");
            getAccessibleContext().setAccessibleDescription("Four distinguishable tokens: circle, square, triangle and diamond. "
                    + profile.colorMode().name() + " color mode, " + profile.boardPercent() + " percent.");
            revalidate();
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double scale = profile.boardPercent() / 100.0;
                g.scale(scale, scale);
                Color[] palette = palette(profile.colorMode());
                for (int i = 0; i < palette.length; i++) {
                    int x = 12 + i * 48;
                    Shape token = switch (i) {
                        case 0 -> new java.awt.geom.Ellipse2D.Double(x, 12, 32, 32);
                        case 1 -> new Rectangle(x, 12, 32, 32);
                        case 2 -> new Polygon(new int[]{x + 16, x, x + 32}, new int[]{12, 44, 44}, 3);
                        default -> new Polygon(new int[]{x + 16, x + 32, x + 16, x}, new int[]{12, 28, 44, 28}, 4);
                    };
                    g.setColor(palette[i]);
                    g.fill(token);
                    g.setColor(profile.highContrast() ? Color.WHITE : new Color(230, 235, 245));
                    g.setStroke(new BasicStroke(1.5f));
                    g.draw(token);
                    g.setColor(profile.highContrast() ? Color.WHITE : UiTheme.PLUM);
                    g.setFont(getFont().deriveFont(Font.BOLD, 12f));
                    g.drawString(Integer.toString(i + 1), x + 12, 60);
                }
            } finally { g.dispose(); }
        }

        private static Color[] palette(ColorMode mode) {
            return switch (mode) {
                case STANDARD -> colors(0xd94a4a, 0x4387de, 0x49a659, 0xf5d04f);
                case PROTAN -> colors(0xd55e00, 0x0072b2, 0x009e73, 0xf0e442);
                case DEUTAN -> colors(0xe69f00, 0x0072b2, 0xcc79a7, 0x56b4e9);
                case TRITAN -> colors(0xd55e00, 0x009e73, 0xcc79a7, 0xf0e442);
                case MONOCHROME -> colors(0x4b4b4b, 0x858585, 0xbdbdbd, 0xf2f2f2);
            };
        }

        private static Color[] colors(int a, int b, int c, int d) {
            return new Color[]{new Color(a), new Color(b), new Color(c), new Color(d)};
        }
    }
}
