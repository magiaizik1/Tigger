package View;

import javax.swing.JButton;
import javax.swing.border.AbstractBorder;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Insets;

/** Consistent styling for Back, Cancel, Leave game, Return to menu and Logout. */
public final class NavigationButtonStyle {
    private NavigationButtonStyle() {}

    /** Styles an existing button without changing its text, actions or enabled state. */
    public static void apply(JButton button) {
        button.setFont(button.getFont().deriveFont(Font.BOLD, 15f));
        button.setBackground(GameGuidePanel.SURFACE);
        button.setForeground(GameGuidePanel.TEXT);
        button.setContentAreaFilled(false);
        button.setOpaque(true);
        button.setRolloverEnabled(true);
        button.setFocusPainted(false); // The shared border draws the keyboard focus.
        button.setBorder(new NavigationBorder());
    }

    private static final class NavigationBorder extends AbstractBorder {
        @Override
        public Insets getBorderInsets(Component component, Insets insets) {
            insets.set(11, 18, 11, 18);
            return insets;
        }

        @Override
        public void paintBorder(Component component, Graphics graphics,
                                int x, int y, int width, int height) {
            Graphics g = graphics.create();
            try {
                boolean focused = component.isFocusOwner() && component.isEnabled();
                JButton button = (JButton) component;
                Color color = !component.isEnabled() ? GameGuidePanel.BORDER
                        : focused || button.getModel().isPressed() ? GameGuidePanel.GOLD
                        : button.getModel().isRollover() ? GameGuidePanel.MUTED
                        : new Color(116, 135, 166);
                g.setColor(color);
                g.drawRect(x, y, width - 1, height - 1);
                if (focused && width > 2 && height > 2) {
                    g.drawRect(x + 1, y + 1, width - 3, height - 3);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
