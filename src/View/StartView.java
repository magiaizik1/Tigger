package View;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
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

        JPanel hero = new JPanel();
        hero.setOpaque(false);
        hero.setLayout(new BoxLayout(hero, BoxLayout.Y_AXIS));
        addCentered(hero, createArtwork());
        hero.add(Box.createVerticalStrut(8));
        addCentered(hero, label("TIGGER", 62, Font.BOLD, GOLD));
        addCentered(hero, label("Ludo Game", 22, Font.PLAIN, TEXT));
        hero.add(Box.createVerticalStrut(26));
        addCentered(hero, newGameButton);
        hero.add(Box.createVerticalStrut(9));
        addCentered(hero, historyButton);
        hero.add(Box.createVerticalStrut(9));
        addCentered(hero, adminButton);

        GridBagConstraints left = new GridBagConstraints();
        left.gridx = 0;
        left.weightx = 1;
        left.weighty = 1;
        left.fill = GridBagConstraints.HORIZONTAL;
        left.insets = new Insets(0, 0, 0, 20);
        add(hero, left);

        GameGuidePanel rules = new GameGuidePanel();
        rules.setPreferredSize(new Dimension(350, 530));
        rules.setMinimumSize(new Dimension(290, 250));
        GridBagConstraints right = new GridBagConstraints();
        right.gridx = 1;
        right.weightx = 0.35;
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
        Dimension size = new Dimension(280, 44);
        button.setPreferredSize(size);
        button.setMinimumSize(size);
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

    private static javax.swing.JComponent createArtwork() {
        if (GameArtwork.IMAGE == null) {
            return new GameMark(); // Keep the menu usable if the resource is unavailable.
        }
        return new GameArtwork();
    }

    /** Displays the chosen artwork without its unrelated title or loading bar. */
    private static final class GameArtwork extends javax.swing.JComponent {
        private static final BufferedImage IMAGE = loadArtwork();

        GameArtwork() {
            Dimension size = new Dimension(240, 240);
            setPreferredSize(size);
            setMaximumSize(size);
            setMinimumSize(new Dimension(190, 190));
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
                int sourceTop = IMAGE.getHeight() * 35 / 100;
                int sourceBottom = IMAGE.getHeight() * 89 / 100;
                int sourceHeight = sourceBottom - sourceTop;
                double scale = Math.min((double) getWidth() / IMAGE.getWidth(),
                        (double) getHeight() / sourceHeight);
                int width = (int) Math.round(IMAGE.getWidth() * scale);
                int height = (int) Math.round(sourceHeight * scale);
                int x = (getWidth() - width) / 2;
                int y = (getHeight() - height) / 2;
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.clip(new RoundRectangle2D.Double(x, y, width, height, 20, 20));
                g.drawImage(IMAGE, x, y, x + width, y + height,
                        0, sourceTop, IMAGE.getWidth(), sourceBottom, null);
            } finally {
                g.dispose();
            }
        }
    }

    /** Decorative game pieces and a die, drawn at the interface's native resolution. */
    private static final class GameMark extends javax.swing.JComponent {
        GameMark() {
            Dimension size = new Dimension(200, 130);
            setPreferredSize(size);
            setMaximumSize(size);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.translate(getWidth() / 2, getHeight() / 2);
                for (int y = -54; y <= 18; y += 18) {
                    for (int x = -81; x <= 63; x += 18) {
                        g.setColor(new Color(130, 151, 215, 30));
                        g.fillRoundRect(x, y, 15, 15, 4, 4);
                    }
                }
                g.setColor(new Color(111, 166, 255));
                g.fillOval(-75, 29, 27, 27);
                g.setColor(new Color(115, 224, 172));
                g.fillOval(53, -38, 25, 25);
                g.setColor(new Color(255, 135, 142));
                g.fillOval(50, 29, 20, 20);
                g.rotate(-0.19);
                g.setColor(new Color(102, 71, 36));
                g.fillRoundRect(-36, -29, 72, 72, 18, 18);
                g.setColor(GOLD);
                g.fillRoundRect(-36, -36, 72, 72, 18, 18);
                g.setColor(BACKGROUND);
                for (int i = -1; i <= 1; i++) {
                    g.fillOval(i * 18 - 5, i * 18 - 5, 10, 10);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
