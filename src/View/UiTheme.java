package View;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/** Shared palette. Existing dark surfaces remain compatible with other screens;
 *  light gameplay surfaces and action colors are available to all views. */
final class UiTheme {
    private UiTheme() {}
    static final Color CREAM = new Color(0xFFF7E7);
    static final Color PLUM = new Color(0x302347);
    static final Color ROYAL_BLUE = new Color(0x245B82);
    static final Color ACTION_GOLD = new Color(0xF5C35E);
    static final Color PAPER = new Color(0xFFFCF5);
    static final Color LIGHT_SURFACE = new Color(0xF5E9D4);
    static final Color LIGHT_BORDER = new Color(0xB29B75);
    static final Color DARK_MUTED = new Color(0x64566D);
    static final Color GOLD_INK = new Color(0x79521C);

    static final Color BACKGROUND = PLUM;
    static final Color CARD = new Color(0x3C2D53);
    static final Color SURFACE = new Color(0x4B395F);
    static final Color BORDER = new Color(0x88759B);
    static final Color FIELD_BORDER = new Color(0xB4A4C3);
    static final Color GOLD = ACTION_GOLD;
    static final Color TEXT = CREAM;
    static final Color MUTED = new Color(0xE1D6ED);
    static final Color INPUT = new Color(0x261C39);
    static final Color SUCCESS = new Color(0xB4F3CB);
    static final Color ERROR = new Color(0xFFB4B8);
    static final Color SETUP_ERROR = new Color(0xFFA5A5);
    static final Color DISABLED = new Color(0xB8ADCA);
    static final Color CONTRAST_DISABLED = new Color(0xB8B8B8);
    static final int BODY = 14, HEADING = 24, SUBHEADING = 18, BUTTON = 15, ACTION_HEIGHT = 44;

    /** A lightweight Swing button skin; retains the original model, actions and keyboard bindings. */
    static void styleGameButton(JButton button) {
        button.setUI(new BasicButtonUI() {
            @Override public void paint(Graphics graphics, javax.swing.JComponent component) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    AbstractButton b = (AbstractButton) component;
                    Color fill = b.getBackground();
                    boolean contrast = Color.BLACK.equals(fill);
                    if (b.isEnabled() && !contrast && b.getModel().isPressed()) {
                        fill = mix(fill, PLUM, .15);
                    } else if (b.isEnabled() && !contrast && b.getModel().isRollover()) {
                        fill = Color.WHITE.equals(b.getForeground())
                                ? mix(fill, PLUM, .10) : mix(fill, Color.WHITE, .18);
                    }
                    g.setColor(fill);
                    g.fillRoundRect(0, 0, b.getWidth(), b.getHeight(), 16, 16);
                    // A dashed outline distinguishes unavailable actions even without color.
                    if (contrast && !b.isEnabled()) {
                        g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND,
                                10f, new float[]{4f, 3f}, 0f));
                    }
                    boolean focused = b.isEnabled() && b.isFocusPainted() && b.isFocusOwner();
                    g.setColor(contrast ? (b.isEnabled() ? Color.WHITE : CONTRAST_DISABLED)
                            : focused ? ROYAL_BLUE : LIGHT_BORDER);
                    g.drawRoundRect(0, 0, b.getWidth()-1, b.getHeight()-1, 16, 16);
                    if (focused) {
                        g.setColor(contrast || Color.WHITE.equals(b.getForeground()) ? Color.WHITE : PLUM);
                        g.drawRoundRect(2, 2, b.getWidth()-5, b.getHeight()-5, 12, 12);
                    }
                } finally { g.dispose(); }
                super.paint(graphics, component);
            }

            @Override protected void paintFocus(Graphics g, AbstractButton b, Rectangle viewRect,
                                                Rectangle textRect, Rectangle iconRect) {
                // Focus is drawn by the two-line outline in paint().
            }

            @Override protected void paintText(Graphics g, AbstractButton b, Rectangle r, String text) {
                g.setColor(b.getForeground());
                BasicGraphicsUtils.drawStringUnderlineCharAt(g, text, b.getDisplayedMnemonicIndex(),
                        r.x, r.y + g.getFontMetrics().getAscent());
            }
        });
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setFocusPainted(true); // Keep Swing focus painting enabled; the custom UI draws it.
        button.setRolloverEnabled(true);
        button.setFont(button.getFont().deriveFont(Font.BOLD, (float) BUTTON));
        button.setBorder(BorderFactory.createEmptyBorder(13, 12, 13, 12));
    }

    private static Color mix(Color source, Color target, double ratio) {
        return new Color((int) (source.getRed() * (1-ratio) + target.getRed() * ratio),
                (int) (source.getGreen() * (1-ratio) + target.getGreen() * ratio),
                (int) (source.getBlue() * (1-ratio) + target.getBlue() * ratio));
    }

    static void gameButtonColors(JButton button, boolean primary, boolean contrast) {
        button.setBackground(contrast ? Color.BLACK : !button.isEnabled() ? LIGHT_SURFACE
                : primary ? ACTION_GOLD : ROYAL_BLUE);
        button.setForeground(contrast ? (button.isEnabled() ? Color.WHITE : CONTRAST_DISABLED)
                : !button.isEnabled() ? DARK_MUTED
                : primary ? PLUM : Color.WHITE);
    }
}
