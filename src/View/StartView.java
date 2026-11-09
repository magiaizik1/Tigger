package View;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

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
 * Styling follows the shared dark-and-gold theme.
 * Existing actions and Iteration 1 availability remain unchanged.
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
        setLayout(new GridBagLayout());
        setBackground(new Color(22, 28, 46));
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
        title.setForeground(new Color(238, 185, 94));
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel subtitle = new JLabel("Ludo Game");
        subtitle.setFont(new Font(
                Font.SANS_SERIF, Font.PLAIN, 20));
        subtitle.setForeground(new Color(250, 245, 232));
        subtitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        JPanel colors = new JPanel(
                new FlowLayout(FlowLayout.CENTER, 10, 0));
        colors.setOpaque(false);
        colors.setAlignmentX(Component.CENTER_ALIGNMENT);

        // Preserve the four existing player-color decorations.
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
        note.setForeground(new Color(185, 195, 213));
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
     * Creates consistently sized buttons without changing their actions.
     * Unavailable features remain disabled.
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
        button.setOpaque(true);
        button.setEnabled(enabled);

        if (enabled) {
            button.setBackground(new Color(238, 185, 94));
            button.setForeground(new Color(55, 32, 17));

            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(
                            new Color(255, 219, 153), 2),
                    BorderFactory.createEmptyBorder(10, 18, 10, 18)));
        } else {
            button.setBackground(new Color(35, 44, 65));
            button.setForeground(new Color(185, 195, 213));

            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(
                            new Color(91, 100, 120)),
                    BorderFactory.createEmptyBorder(10, 18, 10, 18)));
        }

        return button;
    }

    /**
     * Replaces callbacks to prevent duplicate action execution.
     * Registering a callback does not enable a disabled feature.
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