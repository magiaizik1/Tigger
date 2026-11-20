package View;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * Displays choices supplied by the controller.
 * This view does not decide which choices are legal.
 */
public final class OpponentSelectionView extends JPanel {

    private static final long serialVersionUID = 1L;

    public <T> OpponentSelectionView(
            String title,
            List<T> choices,
            Function<T, String> label,
            Consumer<T> onChoice) {

        super(new BorderLayout(8, 8));

        Objects.requireNonNull(onChoice);

        add(
                new JLabel(Objects.requireNonNull(title)),
                BorderLayout.NORTH);

        JPanel buttons = new JPanel(
                new GridLayout(0, 1, 6, 6));

        for (T choice : List.copyOf(choices)) {
            JButton button = new JButton(label.apply(choice));

            button.addActionListener(event -> {
                if (!button.isEnabled()) {
                    return;
                }

                for (java.awt.Component component
                        : buttons.getComponents()) {

                    component.setEnabled(false);
                }

                onChoice.accept(choice);
            });

            buttons.add(button);
        }

        if (choices.isEmpty()) {
            buttons.add(new JLabel("No valid choices."));
        }

        add(buttons, BorderLayout.CENTER);
    }
}