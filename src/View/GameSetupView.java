
package View;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;

import Model.Difficulty;
import Model.PlayerColor;
import Model.PlayerConfig;

public class GameSetupView extends JPanel {

    private JComboBox<Integer> playerCountComboBox;
    private List<JTextField> nameFields;
    private List<JComboBox<PlayerColor>> colorSelectors;
    private JComboBox<Difficulty> difficultyComboBox;
    private JButton startButton;
    private JLabel errorLabel;
    private JPanel playersPanel;

    private final List<String> savedNames = new ArrayList<>();
    private final List<PlayerColor> savedColors = new ArrayList<>();

    public GameSetupView() {
        nameFields = new ArrayList<>();
        colorSelectors = new ArrayList<>();
        initializeComponents();
    }

    private void initializeComponents() {

        setLayout(new BorderLayout(10, 10));
        setBorder(BorderFactory.createEmptyBorder(
                20, 20, 20, 20));

        JLabel titleLabel = new JLabel(
                "Game Setup", JLabel.CENTER);

        add(titleLabel, BorderLayout.NORTH);

        JPanel mainPanel = new JPanel(
                new BorderLayout(10, 10));

        JPanel settingsPanel = new JPanel(
                new GridLayout(2, 2, 10, 10));

        settingsPanel.add(new JLabel(
                "Number of Players:"));

        playerCountComboBox = new JComboBox<>(
                new Integer[]{2, 3, 4});

        settingsPanel.add(playerCountComboBox);

        settingsPanel.add(new JLabel(
                "Difficulty:"));

        difficultyComboBox = new JComboBox<>(
                Difficulty.values());

        settingsPanel.add(difficultyComboBox);

        mainPanel.add(settingsPanel, BorderLayout.NORTH);

        playersPanel = new JPanel();
        mainPanel.add(playersPanel, BorderLayout.CENTER);

        add(mainPanel, BorderLayout.CENTER);

        JPanel bottomPanel = new JPanel(
                new BorderLayout(5, 5));

        errorLabel = new JLabel(" ", JLabel.CENTER);
        errorLabel.setForeground(Color.RED);

        bottomPanel.add(errorLabel, BorderLayout.NORTH);

        JPanel buttonPanel = new JPanel(
                new FlowLayout(FlowLayout.CENTER));

        startButton = new JButton("Start Game");
        buttonPanel.add(startButton);

        bottomPanel.add(buttonPanel, BorderLayout.CENTER);

        add(bottomPanel, BorderLayout.SOUTH);

        // Rebuild fields when the player count changes.
        playerCountComboBox.addActionListener(e -> {
            rebuildPlayerFields(getSelectedPlayerCount());
            clearValidationError();
        });

        rebuildPlayerFields(2);
    }

    private void rebuildPlayerFields(int count) {

        // Save current values before rebuilding the fields.
        for (int i = 0; i < nameFields.size(); i++) {
            savedNames.set(i, nameFields.get(i).getText());

            savedColors.set(i,
                    (PlayerColor) colorSelectors.get(i)
                            .getSelectedItem());
        }

        nameFields.clear();
        colorSelectors.clear();

        playersPanel.removeAll();

        playersPanel.setLayout(
                new GridLayout(count, 3, 10, 10));

        PlayerColor[] availableColors =
                PlayerColor.values();

        // Keep values of temporarily hidden players.
        while (savedNames.size() < count) {
            int index = savedNames.size();

            savedNames.add("");
            savedColors.add(availableColors[index]);
        }

        for (int i = 0; i < count; i++) {

            JLabel playerLabel = new JLabel(
                    "Player " + (i + 1) + ":");

            JTextField nameField = new JTextField(15);
            nameField.setText(savedNames.get(i));

            JComboBox<PlayerColor> colorSelector =
                    new JComboBox<>(availableColors);

            colorSelector.setSelectedItem(savedColors.get(i));

            nameFields.add(nameField);
            colorSelectors.add(colorSelector);

            playersPanel.add(playerLabel);
            playersPanel.add(nameField);
            playersPanel.add(colorSelector);
        }

        playersPanel.revalidate();
        playersPanel.repaint();
    }

    public int getSelectedPlayerCount() {
        return (Integer)
                playerCountComboBox.getSelectedItem();
    }

    public List<PlayerConfig> getPlayerConfigs() {

        List<PlayerConfig> players = new ArrayList<>();

        for (int i = 0; i < nameFields.size(); i++) {

            String name = nameFields.get(i).getText();

            PlayerColor color =
                    (PlayerColor) colorSelectors
                            .get(i).getSelectedItem();

            players.add(new PlayerConfig(name, color));
        }

        return players;
    }

    public Difficulty getSelectedDifficulty() {
        return (Difficulty)
                difficultyComboBox.getSelectedItem();
    }

    public void showValidationError(String message) {

        if (message == null || message.isBlank()) {
            message = "Please check the game settings.";
        }

        errorLabel.setText(message);
        errorLabel.setToolTipText(message);
    }

    public void clearValidationError() {
        errorLabel.setText(" ");
        errorLabel.setToolTipText(null);
    }

    public void setStartAction(Runnable action) {

        // Remove previous listeners to avoid duplicate actions.
        for (java.awt.event.ActionListener listener :
                startButton.getActionListeners()) {

            startButton.removeActionListener(listener);
        }

        if (action != null) {
            startButton.addActionListener(
                    e -> action.run());
        }
    }
}
