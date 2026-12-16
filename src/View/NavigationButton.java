package View;

import java.awt.Font;
import javax.swing.BorderFactory;
import javax.swing.JButton;

/** Secondary action that returns to a previous screen or closes the current flow. */
final class NavigationButton {
    private NavigationButton() { }

    static JButton create(String text) {
        JButton button = new JButton(text);
        button.setOpaque(true);
        button.setFont(button.getFont().deriveFont(Font.BOLD, 13f));
        button.setBackground(GameGuidePanel.SURFACE);
        button.setForeground(GameGuidePanel.TEXT);
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(GameGuidePanel.BORDER),
                BorderFactory.createEmptyBorder(8, 12, 8, 12)));
        return button;
    }
}
