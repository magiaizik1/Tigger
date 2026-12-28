package View;

import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/** Shared navigation styling. Styling never binds or changes an action. */
public final class NavigationButtonStyle {
    private NavigationButtonStyle() {}

    // The approved shell palette is usable while the independent UiTheme PR
    // is in progress. Once its light palette lands, use its shared values.
    private static final boolean LIGHT_THEME = UiTheme.BACKGROUND.getRed() >= 200;
    static final Color BACKGROUND = theme(UiTheme.BACKGROUND, 0xFFF7E7);
    static final Color CARD = theme(UiTheme.CARD, 0xFFFCF4);
    static final Color SURFACE = theme(UiTheme.SURFACE, 0xF4E7CF);
    static final Color BORDER = theme(UiTheme.BORDER, 0xC1A77C);
    static final Color FIELD_BORDER = theme(UiTheme.FIELD_BORDER, 0x927C5B);
    static final Color GOLD = theme(UiTheme.GOLD, 0xF5C35E);
    static final Color TEXT = theme(UiTheme.TEXT, 0x302347);
    static final Color MUTED = theme(UiTheme.MUTED, 0x5D516D);
    static final Color INPUT = theme(UiTheme.INPUT, 0xFFFFFF);
    static final Color SUCCESS = theme(UiTheme.SUCCESS, 0x22634B);
    static final Color ERROR = theme(UiTheme.ERROR, 0xA1263C);
    static final Color DISABLED = theme(UiTheme.DISABLED, 0x726878);
    static final Color BLUE = new Color(0x245B82);
    static final Color PURPLE = new Color(0x302347);

    private static Color theme(Color shared, int interim) {
        return LIGHT_THEME ? shared : new Color(interim);
    }

    /** Keep the shared theme for callers outside the desktop shell. */
    public static void apply(JButton button) {
        style(button, UiTheme.SURFACE, UiTheme.TEXT);
    }

    static void shell(AbstractButton button) { style(button, SURFACE, TEXT); }
    static void primary(AbstractButton button) { style(button, GOLD, PURPLE); }
    static void online(AbstractButton button) { style(button, BLUE, Color.WHITE); }
    static void danger(AbstractButton button) { style(button, ERROR, Color.WHITE); }

    static void style(AbstractButton button, Color background, Color foreground) {
        if (!(button.getUI() instanceof RoundedButtonUI)) {
            button.setUI(new RoundedButtonUI());
        }
        button.setFont(button.getFont().deriveFont(Font.BOLD, (float) UiTheme.BUTTON));
        button.setBackground(background);
        button.setForeground(foreground);
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setRolloverEnabled(true);
        button.setFocusPainted(false); // the rounded border draws keyboard focus
        button.setBorder(new NavigationBorder());
        if (button.getClientProperty("navigation.scrollOnFocus") == null) {
            button.putClientProperty("navigation.scrollOnFocus", Boolean.TRUE);
            button.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusGained(java.awt.event.FocusEvent event) {
                    button.scrollRectToVisible(new Rectangle(0, 0, button.getWidth(), button.getHeight()));
                }
            });
        }
    }

    static javax.swing.border.Border cardBorder(int padding) {
        return BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1, true),
                BorderFactory.createEmptyBorder(padding, padding, padding, padding));
    }

    static void field(javax.swing.text.JTextComponent field) {
        field.setBackground(INPUT);
        field.setForeground(TEXT);
        field.setCaretColor(TEXT);
        field.setDisabledTextColor(DISABLED);
        field.setSelectionColor(BLUE);
        field.setSelectedTextColor(Color.WHITE);
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(FIELD_BORDER, 1, true),
                BorderFactory.createEmptyBorder(7, 9, 7, 9)));
    }

    static void combo(JComboBox<?> box) {
        box.setBackground(INPUT);
        box.setForeground(TEXT);
    }

    static void table(JTable table) {
        table.setBackground(CARD);
        table.setForeground(TEXT);
        table.setSelectionBackground(BLUE);
        table.setSelectionForeground(Color.WHITE);
        table.getTableHeader().setBackground(PURPLE);
        table.getTableHeader().setForeground(Color.WHITE);
        table.getTableHeader().setFont(table.getFont().deriveFont(Font.BOLD));
    }

    private static Color mix(Color a, Color b, float amount) {
        return new Color(Math.round(a.getRed() * (1 - amount) + b.getRed() * amount),
                Math.round(a.getGreen() * (1 - amount) + b.getGreen() * amount),
                Math.round(a.getBlue() * (1 - amount) + b.getBlue() * amount));
    }

    /** Use Swing's existing button model, listeners, key bindings and label painting. */
    private static final class RoundedButtonUI extends BasicButtonUI {
        @Override public void update(Graphics graphics, JComponent c) {
            AbstractButton button = (AbstractButton) c;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color background = button.getBackground();
                boolean contrast = Color.BLACK.equals(background) && Color.WHITE.equals(button.getForeground());
                if (!contrast) {
                    if (!button.isEnabled()) background = mix(background, c.getParent() == null
                            ? BACKGROUND : c.getParent().getBackground(), .55f);
                    else if (button.getModel().isSelected()) background = mix(background, GOLD, .30f);
                    else if (button.getModel().isPressed()) background = mix(background, button.getForeground(), .15f);
                    else if (button.getModel().isRollover()) background = mix(background, button.getForeground(), .07f);
                }
                g.setColor(background);
                g.fill(new RoundRectangle2D.Double(1, 1, Math.max(0, c.getWidth()-2),
                        Math.max(0, c.getHeight()-2), 16, 16));
            } finally { g.dispose(); }
            paint(graphics, c);
        }

        @Override protected void paintText(Graphics g, AbstractButton b, Rectangle textRect, String text) {
            if (b.isEnabled()) {
                super.paintText(g, b, textRect, text);
            } else {
                g.setColor(Color.BLACK.equals(b.getBackground()) ? Color.LIGHT_GRAY
                        : mix(b.getForeground(), b.getBackground(), .38f));
                BasicGraphicsUtils.drawStringUnderlineCharAt(g, text, b.getDisplayedMnemonicIndex(),
                        textRect.x, textRect.y + g.getFontMetrics().getAscent());
            }
        }
    }

    private static final class NavigationBorder extends AbstractBorder {
        @Override public Insets getBorderInsets(Component component, Insets insets) {
            int padding = Math.max(10, (UiTheme.ACTION_HEIGHT + 1
                    - component.getFontMetrics(component.getFont()).getHeight()) / 2);
            insets.set(padding, 14, padding, 14);
            return insets;
        }

        @Override public void paintBorder(Component component, Graphics graphics,
                                          int x, int y, int width, int height) {
            if (width < 4 || height < 4) return;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                AbstractButton button = (AbstractButton) component;
                boolean focus = component.isFocusOwner() && component.isEnabled();
                boolean contrast = Color.BLACK.equals(button.getBackground());
                Color outline = contrast ? Color.WHITE : focus || button.getModel().isSelected()
                        ? button.getForeground() : FIELD_BORDER;
                g.setColor(outline);
                g.drawRoundRect(x, y, width - 1, height - 1, 16, 16);
                if (focus || button.getModel().isSelected()) {
                    g.setStroke(new BasicStroke(2f));
                    g.drawRoundRect(x + 2, y + 2, width - 5, height - 5, 12, 12);
                }
            } finally { g.dispose(); }
        }
    }
}
