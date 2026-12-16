package View;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JPanel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.awt.geom.RoundRectangle2D;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;

import static View.GameGuidePanel.*;

/** Application entry screen and a quick reference for first-time players. */
public class StartView extends JPanel {

    private final JButton newGameButton = createButton("New Game", true);
    private final JButton historyButton = createButton("Game History", false);
    private final JButton adminButton = createButton("Question Management", false);

    public StartView() {
        super(new GridBagLayout());
        setBackground(BACKGROUND);
        setPreferredSize(new Dimension(1050, 730));
        setBorder(BorderFactory.createEmptyBorder(26, 26, 26, 26));

        JPanel hero = new HeroPanel();
        JPanel menu = new JPanel();
        menu.setOpaque(false);
        menu.setLayout(new BoxLayout(menu, BoxLayout.Y_AXIS));
        addCentered(menu, label("TIGGER", 58, Font.BOLD, GOLD));
        menu.add(Box.createVerticalStrut(2));
        addCentered(menu, label("Ludo Game", 20, Font.PLAIN, TEXT));
        menu.add(Box.createVerticalStrut(24));
        addCentered(menu, newGameButton);
        menu.add(Box.createVerticalStrut(9));
        addCentered(menu, historyButton);
        menu.add(Box.createVerticalStrut(9));
        addCentered(menu, adminButton);

        GridBagConstraints menuPosition = new GridBagConstraints();
        menuPosition.weightx = 1;
        menuPosition.weighty = 1;
        menuPosition.anchor = GridBagConstraints.SOUTH;
        menuPosition.fill = GridBagConstraints.HORIZONTAL;
        menuPosition.insets = new Insets(0, 16, 25, 16);
        hero.add(menu, menuPosition);

        GridBagConstraints left = new GridBagConstraints();
        left.gridx = 0;
        left.weightx = 1;
        left.weighty = 1;
        left.fill = GridBagConstraints.BOTH;
        left.insets = new Insets(0, 0, 0, 22);
        add(hero, left);

        GameGuidePanel rules = new GameGuidePanel();
        rules.setPreferredSize(new Dimension(365, 530));
        rules.setMinimumSize(new Dimension(290, 250));
        GridBagConstraints right = new GridBagConstraints();
        right.gridx = 1;
        right.weighty = 1;
        right.fill = GridBagConstraints.BOTH;
        add(rules, right);

        historyButton.setToolTipText("View saved game results.");
        adminButton.setToolTipText("Manage questions as an administrator.");
    }

    private static void addCentered(JPanel panel, javax.swing.JComponent component) {
        component.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(component);
    }

    private static JButton createButton(String text, boolean primary) {
        JButton button = new JButton(text);
        Dimension size = new Dimension(310, 46);
        button.setPreferredSize(size);
        button.setMinimumSize(new Dimension(220, 46));
        button.setMaximumSize(size);
        button.setFont(button.getFont().deriveFont(Font.BOLD, 15f));
        button.setOpaque(true);
        button.setBackground(primary ? GOLD : SURFACE);
        button.setForeground(primary ? BACKGROUND : TEXT);
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(primary ? new Color(255, 226, 169) : BORDER),
                BorderFactory.createEmptyBorder(8, 14, 8, 14)));
        button.setEnabled(primary);
        return button;
    }

    private static void replaceAction(JButton button, Runnable action) {
        for (ActionListener listener : button.getActionListeners()) {
            button.removeActionListener(listener);
        }
        button.setEnabled(action != null);
        if (action != null) button.addActionListener(event -> action.run());
    }

    public void setNewGameAction(Runnable action) { replaceAction(newGameButton, action); }
    public void setHistoryAction(Runnable action) { replaceAction(historyButton, action); }
    public void setAdminAction(Runnable action) { replaceAction(adminButton, action); }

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

    /** The illustration fills the hero panel and fades into the menu background. */
    private static final class HeroPanel extends JPanel {
        private static final BufferedImage IMAGE = loadArtwork();

        HeroPanel() {
            super(new GridBagLayout());
            setOpaque(false);
            setPreferredSize(new Dimension(740, 730));
            setMinimumSize(new Dimension(252, 340));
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
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                int width = getWidth();
                int height = getHeight();
                if (width <= 0 || height <= 0) return;
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.clip(new RoundRectangle2D.Double(0, 0, width, height, 24, 24));
                g.setColor(BACKGROUND);
                g.fillRect(0, 0, width, height);
                if (IMAGE == null) return; // The menu remains usable without the artwork.

                // Exclude the unrelated title and loading bar from the supplied image.
                int sourceTop = IMAGE.getHeight() * 35 / 100;
                int sourceBottom = IMAGE.getHeight() * 89 / 100;
                int sourceHeight = sourceBottom - sourceTop;
                int artWidth = Math.min(width, height);
                int artHeight = Math.round((float) artWidth * sourceHeight / IMAGE.getWidth());
                int artX = (width - artWidth) / 2;
                int artY = Math.max(0, (artWidth - artHeight) / 2 - 8);
                g.drawImage(IMAGE, artX, artY, artX + artWidth, artY + artHeight,
                        0, sourceTop, IMAGE.getWidth(), sourceBottom, null);

                // Fade into the existing theme so the title and controls remain readable.
                float fadeStart = artWidth * 0.36f;
                float fadeEnd = artWidth * 0.80f;
                g.setPaint(new GradientPaint(0, fadeStart,
                        new Color(BACKGROUND.getRed(), BACKGROUND.getGreen(), BACKGROUND.getBlue(), 0),
                        0, fadeEnd, BACKGROUND));
                g.fillRect(0, (int) fadeStart, width, height - (int) fadeStart);
            } finally {
                g.dispose();
            }
        }
    }
}
