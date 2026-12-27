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
        button.setFont(button.getFont().deriveFont(Font.BOLD, (float) UiTheme.BUTTON));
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
            int padding = Math.max(12, (UiTheme.ACTION_HEIGHT + 1
                    - component.getFontMetrics(component.getFont()).getHeight()) / 2);
            insets.set(padding, 16, padding, 16);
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
                        : UiTheme.FIELD_BORDER;
                g.setColor(Color.BLACK.equals(button.getBackground()) ? Color.WHITE : color);
                g.drawRoundRect(x, y, width - 1, height - 1, 16, 16);
                if (focused && width > 2 && height > 2) {
                    g.drawRoundRect(x + 1, y + 1, width - 3, height - 3, 14, 14);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
