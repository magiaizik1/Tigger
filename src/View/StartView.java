
package View;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

public class StartView extends JPanel {

    private JButton newGameButton;
    private JButton historyButton;
    private JButton adminButton;

    public StartView() {
        initializeComponents();
    }

    private void initializeComponents() {

        setLayout(new BorderLayout(20, 20));
        setPreferredSize(new Dimension(600, 450));

        JLabel titleLabel = new JLabel(
                "TIGGER - Ludo Game",
                SwingConstants.CENTER
        );

        titleLabel.setFont(new Font(
                "Arial",
                Font.BOLD,
                30
        ));

        add(titleLabel, BorderLayout.NORTH);

        JPanel buttonsPanel = new JPanel(
                new GridLayout(3, 1, 15, 15)
        );

        newGameButton = new JButton("New Game");
        historyButton = new JButton("Game History");
        adminButton = new JButton("Question Management");

        historyButton.setEnabled(false);
        adminButton.setEnabled(false);

        buttonsPanel.add(newGameButton);
        buttonsPanel.add(historyButton);
        buttonsPanel.add(adminButton);

        JPanel centerPanel = new JPanel(
                new BorderLayout()
        );

        centerPanel.add(
                buttonsPanel,
                BorderLayout.CENTER
        );

        add(centerPanel, BorderLayout.CENTER);
    }

    public void setNewGameAction(Runnable action) {

        for (var listener : newGameButton.getActionListeners()) {
            newGameButton.removeActionListener(listener);
        }

        if (action != null) {
            newGameButton.addActionListener(
                    e -> action.run()
            );
        }
    }

    public void setHistoryAction(Runnable action) {

        for (var listener : historyButton.getActionListeners()) {
            historyButton.removeActionListener(listener);
        }

        if (action != null) {
            historyButton.addActionListener(
                    e -> action.run()
            );
        }
    }

    public void setAdminAction(Runnable action) {

        for (var listener : adminButton.getActionListeners()) {
            adminButton.removeActionListener(listener);
        }

        if (action != null) {
            adminButton.addActionListener(
                    e -> action.run()
            );
        }
    }
}
