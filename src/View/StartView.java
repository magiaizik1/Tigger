package View;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Box;
import javax.swing.BoxLayout;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagLayout;
import java.awt.event.ActionListener;

/**
 * Displays the application entry screen.
 *
 * Only New Game is available in Iteration 1.
 * Future features remain disabled even when callbacks are registered.
 *
 * Construct and configure this component on the Swing EDT.
 */
public class StartView extends JPanel {

    private JButton newGameButton;
    private JButton historyButton;
    private JButton adminButton;

    public StartView() {
        initializeComponents();
    }

    private void initializeComponents() {
        // Center a compact menu instead of stretching buttons
        // across the entire application window.
        setLayout(new GridBagLayout());
        setBackground(new Color(241, 245, 249));
        setPreferredSize(new Dimension(760, 540));
        setBorder(BorderFactory.createEmptyBorder(
                24, 24, 24, 24));

        JPanel content = new JPanel();
        content.setOpaque(false);
        content.setLayout(
                new BoxLayout(content, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("TIGGER");
        title.setFont(new Font(
                Font.SANS_SERIF, Font.BOLD, 44));
        title.setForeground(new Color(30, 41, 59));
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel subtitle = new JLabel("Ludo Game");
        subtitle.setFont(new Font(
                Font.SANS_SERIF, Font.PLAIN, 20));
        subtitle.setForeground(new Color(71, 85, 105));
        subtitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        JPanel colors = new JPanel(
                new FlowLayout(FlowLayout.CENTER, 10, 0));
        colors.setOpaque(false);
        colors.setAlignmentX(Component.CENTER_ALIGNMENT);

        Color[] palette = {
                new Color(202, 55, 65),
                new Color(35, 150, 83),
                new Color(224, 177, 24),
                new Color(49, 99, 202)
        };

        for (Color color : palette) {
            JPanel swatch = new JPanel();
            swatch.setBackground(color);
            swatch.setPreferredSize(new Dimension(32, 6));
            colors.add(swatch);
        }

        newGameButton = createButton("New Game", true);
        historyButton = createButton("Game History", false);
        adminButton = createButton("Question Management", false);

        historyButton.setToolTipText(
                "Not available in Iteration 1.");

        adminButton.setToolTipText(
                "Not available in Iteration 1.");

        JLabel note = new JLabel(
                "History and question management are not available yet.");

        note.setFont(new Font(
                Font.SANS_SERIF, Font.PLAIN, 12));
        note.setForeground(new Color(71, 85, 105));
        note.setAlignmentX(Component.CENTER_ALIGNMENT);

        content.add(title);
        content.add(Box.createVerticalStrut(4));
        content.add(subtitle);
        content.add(Box.createVerticalStrut(16));
        content.add(colors);
        content.add(Box.createVerticalStrut(30));
        content.add(newGameButton);
        content.add(Box.createVerticalStrut(12));
        content.add(historyButton);
        content.add(Box.createVerticalStrut(12));
        content.add(adminButton);
        content.add(Box.createVerticalStrut(18));
        content.add(note);

        add(content);
    }

    /**
     * Creates consistently sized menu actions.
     * Disabled actions communicate the current iteration boundary.
     */
    private static JButton createButton(
            String text, boolean enabled) {

        JButton button = new JButton(text);
        Dimension size = new Dimension(300, 48);

        button.setPreferredSize(size);
        button.setMinimumSize(size);
        button.setMaximumSize(size);
        button.setAlignmentX(Component.CENTER_ALIGNMENT);

        button.setFont(new Font(
                Font.SANS_SERIF, Font.BOLD, 15));
        button.setFocusPainted(false);
        button.setEnabled(enabled);

        if (enabled) {
            button.setBackground(new Color(37, 99, 235));
            button.setForeground(Color.WHITE);
            button.setOpaque(true);
        }

        return button;
    }

    /**
     * Replaces callbacks instead of accumulating listeners.
     * Registering a callback does not enable a future feature.
     */
    private static void replaceAction(
            JButton button, Runnable action) {

        for (ActionListener listener : button.getActionListeners()) {
            button.removeActionListener(listener);
        }

        if (action != null) {
            button.addActionListener(event -> action.run());
        }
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
}