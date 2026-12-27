package View;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JViewport;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;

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
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static View.GameGuidePanel.*;

/**
 * Entry screen for local and online play, learning, personal settings and
 * administration. Each action is bound by the application controller.
 * This view neither creates games nor accesses repositories or services.
 */
public class StartView extends JPanel {
    private static final int OUTER_MARGIN = 18;
    private static final int SECTION_GAP = 14;
    private static final int STACK_THRESHOLD = 600;
    private static final int BUTTON_HEIGHT = UiTheme.ACTION_HEIGHT;

    private final JButton newGameButton;
    private final JButton onlineButton;
    private final JButton resumeButton;
    private final JButton replayButton;
    private final JButton practiceButton;
    private final JButton tutorialButton;
    private final JButton tournamentButton;
    private final JButton profileButton;
    private final JButton accessibilityButton;
    private final JButton historyButton;
    private final JButton adminButton;

    private final JPanel entryPanel;
    private final GameGuidePanel guidePanel;
    private final GridBagLayout screenLayout;
    private boolean stacked;

    /** Builds the complete entry screen; Main connects its navigation actions. */
    public StartView() {
        screenLayout = new GridBagLayout();
        setLayout(screenLayout);
        setBackground(BACKGROUND);
        setPreferredSize(new Dimension(1050, 730));
        setMinimumSize(new Dimension(360, 440));
        setBorder(BorderFactory.createEmptyBorder(
                OUTER_MARGIN, OUTER_MARGIN, OUTER_MARGIN, OUTER_MARGIN));
        getAccessibleContext().setAccessibleName("TIGGER main menu");

        newGameButton = menuButton("New Game", KeyEvent.VK_N,
                "Start a local game with human or computer players.", true);
        onlineButton = menuButton("Play Online", KeyEvent.VK_O,
                "Create or join a real-time multiplayer room.", false);
        resumeButton = menuButton("Resume Saved Game", KeyEvent.VK_S,
                "Continue a previously saved game.", false);
        replayButton = menuButton("Replay", KeyEvent.VK_R,
                "Watch a recorded game again.", false);
        practiceButton = menuButton("Practice", KeyEvent.VK_P,
                "Practice selected learning topics without a match.", false);
        tutorialButton = menuButton("Tutorial", KeyEvent.VK_T,
                "Learn the rules with interactive guidance.", false);
        tournamentButton = menuButton("Tournament", KeyEvent.VK_U,
                "Create or join a tournament.", false);
        profileButton = menuButton("Player Profile", KeyEvent.VK_F,
                "Manage your profile, avatar and preferences.", false);
        accessibilityButton = menuButton("Accessibility", KeyEvent.VK_A,
                "Adjust text, colors, audio and flexible timing.", false);
        historyButton = menuButton("Game History", KeyEvent.VK_H,
                "View saved game results.", false);
        adminButton = menuButton("Question Management", KeyEvent.VK_Q,
                "Manage questions as an administrator.", false);

        entryPanel = createEntryPanel();
        guidePanel = new GameGuidePanel();
        guidePanel.setMinimumSize(new Dimension(240, 150));
        guidePanel.setPreferredSize(new Dimension(330, 550));

        // Reuse each component during a resize so callback bindings and focus
        // state are never discarded when the panel changes arrangement.
        add(entryPanel, entryConstraints(false));
        add(guidePanel, guideConstraints(false));
    }

    private JPanel createEntryPanel() {
        JPanel entry = new JPanel(new BorderLayout(0, 12));
        entry.setOpaque(false);
        entry.setMinimumSize(new Dimension(250, 220));
        entry.setPreferredSize(new Dimension(630, 650));
        MenuBody menu = new MenuBody();
        menu.addHero(new HeroPanel());
        menu.addSection("Play", newGameButton, onlineButton, resumeButton,
                replayButton, tournamentButton);
        menu.addSection("Learn", practiceButton, tutorialButton);
        menu.addSection("Preferences", profileButton, accessibilityButton);
        menu.addSection("Records and administration", historyButton, adminButton);
        menu.add(Box.createVerticalStrut(4));

        JScrollPane scroll = new JScrollPane(menu,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.getAccessibleContext().setAccessibleName("Game and learning menu");
        entry.add(scroll, BorderLayout.CENTER);
        return entry;
    }

    private static JButton menuButton(String text, int mnemonic,
                                     String description, boolean primary) {
        JButton button = new JButton(text) {
            @Override public Dimension getPreferredSize() {
                Dimension natural = super.getPreferredSize();
                return new Dimension(Math.max(225, natural.width), Math.max(BUTTON_HEIGHT, natural.height));
            }

            @Override public Dimension getMinimumSize() {
                Dimension preferred = super.getPreferredSize();
                return new Dimension(Math.max(160, preferred.width), Math.max(BUTTON_HEIGHT, preferred.height));
            }
        };
        button.setFont(button.getFont().deriveFont(Font.BOLD, (float) UiTheme.BUTTON));
        button.setHorizontalAlignment(SwingConstants.LEADING);
        button.setMnemonic(mnemonic);
        button.setOpaque(true);
        button.setBackground(primary ? GOLD : SURFACE);
        button.setForeground(primary ? BACKGROUND : TEXT);
        button.setFocusPainted(true);
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(primary ? new Color(255, 226, 169) : UiTheme.FIELD_BORDER),
                BorderFactory.createEmptyBorder(8, 12, 8, 12)));
        button.putClientProperty("actionDescription", description);
        button.getAccessibleContext().setAccessibleName(text);
        button.getAccessibleContext().setAccessibleDescription(description);
        button.setToolTipText(description);

        // Keep the legacy New Game button enabled by default. Bonus entry
        // points are unavailable until their actual controller binds them.
        button.setEnabled(primary);
        if (!primary) {
            updateAvailabilityDescription(button, false);
        }

        button.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent event) {
                button.scrollRectToVisible(new Rectangle(0, 0,
                        button.getWidth(), button.getHeight()));
            }
        });
        return button;
    }

    private static void updateAvailabilityDescription(JButton button, boolean available) {
        String purpose = (String) button.getClientProperty("actionDescription");
        String description = available ? purpose : purpose + " Not available yet.";
        button.getAccessibleContext().setAccessibleDescription(description);
        button.setToolTipText(description);
    }

    /**
     * Replaces the previous navigation callback instead of accumulating
     * listeners. A null action detaches it and disables the control.
     */
    private static void replaceAction(JButton button, Runnable action) {
        for (ActionListener listener : button.getActionListeners()) {
            button.removeActionListener(listener);
        }
        if (action != null) {
            button.addActionListener(event -> action.run());
        }
        button.setEnabled(action != null);
        updateAvailabilityDescription(button, action != null);
    }

    public void setNewGameAction(Runnable action) {
        replaceAction(newGameButton, action);
    }

    public void setHistoryAction(Runnable action) {
        replaceAction(historyButton, action);
    }

    public void setAdminAction(Runnable action) {
        replaceAction(adminButton, action);
    }

    public void setOnlineAction(Runnable action) {
        replaceAction(onlineButton, action);
    }

    public void setAccessibilityAction(Runnable action) {
        replaceAction(accessibilityButton, action);
    }

    public void setResumeAction(Runnable action) {
        replaceAction(resumeButton, action);
    }

    public void setPracticeAction(Runnable action) {
        replaceAction(practiceButton, action);
    }

    public void setTutorialAction(Runnable action) {
        replaceAction(tutorialButton, action);
    }

    public void setTournamentAction(Runnable action) {
        replaceAction(tournamentButton, action);
    }

    public void setProfileAction(Runnable action) {
        replaceAction(profileButton, action);
    }

    public void setReplayAction(Runnable action) {
        replaceAction(replayButton, action);
    }

    private static GridBagConstraints entryConstraints(boolean stacked) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = stacked ? 1.0 : 0.65;
        c.weighty = stacked ? 0.67 : 1.0;
        c.fill = GridBagConstraints.BOTH;
        c.insets = stacked ? new Insets(0, 0, SECTION_GAP, 0)
                : new Insets(0, 0, 0, SECTION_GAP);
        return c;
    }

    private static GridBagConstraints guideConstraints(boolean stacked) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = stacked ? 0 : 1;
        c.gridy = stacked ? 1 : 0;
        c.weightx = stacked ? 1.0 : 0.35;
        c.weighty = stacked ? 0.33 : 1.0;
        c.fill = GridBagConstraints.BOTH;
        return c;
    }

    /**
     * Switches to a stacked guide on narrow displays. Both the menu and
     * guide have their own vertical scrolling so all controls remain
     * reachable even when the platform window cannot fit everything.
     */
    @Override
    public void doLayout() {
        boolean shouldStack = getWidth() > 0 && getWidth() < STACK_THRESHOLD;
        if (shouldStack != stacked) {
            stacked = shouldStack;
            screenLayout.setConstraints(entryPanel, entryConstraints(stacked));
            screenLayout.setConstraints(guidePanel, guideConstraints(stacked));
        }
        super.doLayout();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setPaint(new GradientPaint(0, 0, new Color(40, 49, 84),
                    getWidth(), getHeight(), BACKGROUND));
            g.fillRect(0, 0, getWidth(), getHeight());
        } finally {
            g.dispose();
        }
    }

    /**
     * A scrollable menu whose section grids adapt to the viewport width.
     * No horizontal scroll is needed when the window becomes narrower.
     */
    private static final class MenuBody extends JPanel implements Scrollable {
        private static final int GRID_GAP = 8;
        private final List<JPanel> grids = new ArrayList<>();
        private final List<JPanel> sections = new ArrayList<>();
        private HeroPanel hero;
        private int columns = 1;

        MenuBody() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 5));
        }

        void addHero(HeroPanel panel) {
            hero = panel;
            panel.setAlignmentX(Component.LEFT_ALIGNMENT);
            add(panel);
            add(Box.createVerticalStrut(12));
        }

        void addSection(String title, JButton... buttons) {
            JPanel section = new JPanel(new BorderLayout(0, 7)) {
                @Override public Dimension getMaximumSize() {
                    return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
                }
            };
            section.setBackground(CARD);
            section.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(BORDER),
                    BorderFactory.createEmptyBorder(10, 10, 10, 10)));
            section.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel heading = label(title, 15, Font.BOLD, GOLD);
            heading.getAccessibleContext().setAccessibleName(title);
            section.add(heading, BorderLayout.NORTH);

            JPanel grid = new JPanel(new GridLayout(0, columns, GRID_GAP, GRID_GAP));
            grid.setOpaque(false);
            for (JButton button : buttons) grid.add(button);
            grids.add(grid);
            sections.add(section);
            section.add(grid, BorderLayout.CENTER);
            add(section);
            add(Box.createVerticalStrut(GRID_GAP));
        }

        private int widestButton(JPanel grid) {
            int width = 0;
            for (Component button : grid.getComponents()) {
                width = Math.max(width, button.getPreferredSize().width);
            }
            return width;
        }

        private int minimumReadableWidth() {
            int width = hero == null ? 0 : hero.getMinimumSize().width;
            for (int i = 0; i < sections.size(); i++) {
                JPanel section = sections.get(i);
                var padding = section.getInsets();
                Component heading = ((BorderLayout) section.getLayout()).getLayoutComponent(BorderLayout.NORTH);
                width = Math.max(width, Math.max(widestButton(grids.get(i)), heading.getPreferredSize().width)
                        + padding.left + padding.right);
            }
            return width + getInsets().left + getInsets().right;
        }

        private int twoColumnWidth() {
            int width = 0;
            for (int i = 0; i < grids.size(); i++) {
                Insets padding = sections.get(i).getInsets();
                width = Math.max(width, 2 * widestButton(grids.get(i)) + GRID_GAP + padding.left + padding.right);
            }
            return width + getInsets().left + getInsets().right;
        }

        private int availableViewportWidth() {
            return getParent() instanceof JViewport viewport && viewport.getExtentSize().width > 0
                    ? viewport.getExtentSize().width : Math.max(getWidth(), minimumReadableWidth());
        }

        private void adjustColumns(int width) {
            int newColumns = width >= twoColumnWidth() ? 2 : 1;
            if (columns == newColumns) return;
            columns = newColumns;
            for (int i = 0; i < grids.size(); i++) {
                JPanel grid = grids.get(i);
                ((GridLayout) grid.getLayout()).setColumns(columns);
                grid.invalidate();
                sections.get(i).invalidate();
            }
            invalidate();
        }

        @Override public Dimension getPreferredSize() {
            int width = Math.max(availableViewportWidth(), minimumReadableWidth());
            adjustColumns(width);
            // Compute current section heights without relying on BoxLayout's cached measurements.
            int height = getInsets().top + getInsets().bottom;
            for (Component component : getComponents()) height += component.getPreferredSize().height;
            return new Dimension(width, height);
        }

        @Override public void setBounds(int x, int y, int width, int height) {
            int previous = columns;
            adjustColumns(width);
            super.setBounds(x, y, width, height);
            if (previous != columns) revalidate();
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(560, 520); }
        @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(24, (orientation == SwingConstants.VERTICAL ? visibleRect.height : visibleRect.width) - BUTTON_HEIGHT);
        }
        @Override public boolean getScrollableTracksViewportWidth() {
            return availableViewportWidth() >= minimumReadableWidth();
        }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** Keeps the original TIGGER artwork while leaving the menu readable. */
    private static final class HeroPanel extends JPanel {
        private static final BufferedImage IMAGE = loadArtwork();

        HeroPanel() {
            super(new BorderLayout());
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(12, 19, 12, 19));

            JPanel title = new JPanel();
            title.setOpaque(false);
            title.setLayout(new BoxLayout(title, BoxLayout.Y_AXIS));
            title.add(Box.createVerticalGlue());
            title.add(label("TIGGER", 36, Font.BOLD, GOLD));
            title.add(Box.createVerticalStrut(3));
            title.add(label("Educational Ludo", 16, Font.PLAIN, TEXT));
            title.add(Box.createVerticalGlue());
            add(title, BorderLayout.WEST);
        }

        @Override public Dimension getPreferredSize() {
            Dimension natural = super.getPreferredSize();
            return new Dimension(Math.max(500, natural.width), Math.max(132, natural.height));
        }

        @Override public Dimension getMinimumSize() {
            Dimension natural = super.getPreferredSize();
            return new Dimension(Math.max(220, natural.width), Math.max(132, natural.height));
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        private static BufferedImage loadArtwork() {
            try (InputStream input = StartView.class.getResourceAsStream("start-artwork.jpg")) {
                return input == null ? null : ImageIO.read(input);
            } catch (IOException exception) {
                return null;
            }
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }

            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.clip(new RoundRectangle2D.Double(0, 0, width, height, 22, 22));
                g.setColor(CARD);
                g.fillRect(0, 0, width, height);

                if (IMAGE != null && width >= 330) {
                    // Use the artwork portion only, not its embedded title/loading strip.
                    int sourceTop = IMAGE.getHeight() * 35 / 100;
                    int sourceBottom = IMAGE.getHeight() * 89 / 100;
                    int artWidth = Math.min(width * 52 / 100, 310);
                    int artX = width - artWidth;
                    int sourceHeight = sourceBottom - sourceTop;
                    int displayHeight = Math.round((float) artWidth * sourceHeight / IMAGE.getWidth());
                    int artY = (height - displayHeight) / 2;
                    g.drawImage(IMAGE, artX, artY, width, artY + displayHeight,
                            0, sourceTop, IMAGE.getWidth(), sourceBottom, null);
                    g.setPaint(new GradientPaint(artX, 0, CARD,
                            artX + Math.max(1, artWidth / 3), 0,
                            new Color(CARD.getRed(), CARD.getGreen(), CARD.getBlue(), 0)));
                    g.fillRect(artX, 0, artWidth, height);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
