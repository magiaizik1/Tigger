package View;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/**
 * Displays candidates supplied by the controller.
 *
 * Eligibility rules and empty-selection recovery belong to the model
 * and controller, not to this view.
 */
public final class OpponentSelectionView extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final Color BACKGROUND =
            new Color(22, 28, 46);

    private static final Color CARD =
            new Color(35, 44, 65);

    private static final Color TEXT =
            new Color(250, 245, 232);

    private static final Color MUTED =
            new Color(185, 195, 213);

    private static final Color GOLD =
            new Color(238, 185, 94);

    private static final Color BORDER =
            new Color(139, 111, 66);

    private static final Color BUTTON_TEXT =
            new Color(55, 32, 17);

    private static final Color DISABLED =
            new Color(65, 74, 94);

    /**
     * Compatibility constructor for a guaranteed non-empty list.
     */
    public <T> OpponentSelectionView(
            String title,
            List<T> choices,
            Function<T, String> label,
            Consumer<T> onChoice) {

        this(
                title,
                requireChoices(choices),
                label,
                onChoice,
                null);
    }

    /**
     * Includes a recovery callback for an empty choice list.
     */
    public <T> OpponentSelectionView(
            String title,
            List<T> choices,
            Function<T, String> label,
            Consumer<T> onChoice,
            Runnable onEmpty) {

        super(new BorderLayout(0, 12));

        List<T> snapshot = List.copyOf(
                Objects.requireNonNull(choices));

        Objects.requireNonNull(
                label, "Label function is required.");

        Objects.requireNonNull(
                onChoice, "Choice callback is required.");

        if (snapshot.isEmpty()) {
            Objects.requireNonNull(
                    onEmpty,
                    "Empty choices require a recovery action.");
        }

        styleCard(this);

        add(
                message(
                        Objects.requireNonNull(title),
                        true),
                BorderLayout.NORTH);

        JPanel buttons =
                new JPanel(new GridLayout(0, 1, 6, 6));

        buttons.setOpaque(false);

        if (snapshot.isEmpty()) {

            buttons.add(
                    message(
                            "No valid choices are available.",
                            false));

            JButton recover =
                    choiceButton("Continue", true);

            recover.addActionListener(event -> {

                if (!recover.isEnabled()) {
                    return;
                }

                setButtonEnabled(recover, false, true);
                onEmpty.run();
            });

            buttons.add(recover);

        } else {

            for (T choice : snapshot) {

                JButton button = choiceButton(
                        label.apply(choice),
                        false);

                button.addActionListener(event -> {

                    if (!button.isEnabled()) {
                        return;
                    }

                    // Lock all choices before handing control back.
                    for (java.awt.Component component
                            : buttons.getComponents()) {

                        if (component instanceof JButton other) {
                            setButtonEnabled(
                                    other,
                                    false,
                                    false);
                        }
                    }

                    onChoice.accept(choice);
                });

                buttons.add(button);
            }
        }

        add(buttons, BorderLayout.CENTER);
    }

    private static void styleCard(JPanel panel) {

        panel.setBackground(CARD);

        panel.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(BORDER),
                        BorderFactory.createEmptyBorder(
                                12, 14, 12, 14)));
    }

    private static JTextArea message(
            String value,
            boolean heading) {

        JTextArea area = new JTextArea(value);

        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFocusable(false);
        area.setOpaque(false);

        area.setForeground(heading ? TEXT : MUTED);

        area.setFont(
                new Font(
                        Font.SANS_SERIF,
                        heading ? Font.BOLD : Font.PLAIN,
                        heading ? 16 : 14));

        return area;
    }

    private static JButton choiceButton(
            String label,
            boolean primary) {

        JButton button = new JButton(label);
        button.putClientProperty("html.disable", Boolean.TRUE);
        if (!primary) {
            // The color-first button may be clipped in a narrow event panel.
            // A wrapped tooltip preserves the complete, literal choice text.
            button.setToolTipText(wrappedTooltip(label));
            button.getAccessibleContext().setAccessibleDescription(label);
        }

        button.setOpaque(true);

        button.setFont(
                new Font(
                        Font.SANS_SERIF,
                        Font.BOLD,
                        14));

        button.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(BORDER),
                        BorderFactory.createEmptyBorder(
                                10, 14, 10, 14)));

        setButtonEnabled(button, true, primary);

        return button;
    }

    private static String wrappedTooltip(String label) {
        StringBuilder tooltip = new StringBuilder("<html>");
        int column = 0;
        for (int offset = 0; offset < label.length();) {
            int ch = label.codePointAt(offset);
            offset += Character.charCount(ch);
            // Prefer whitespace for wrapping, but also handle unbroken names.
            boolean space = Character.isWhitespace(ch) || Character.isSpaceChar(ch);
            if (column >= 24 || (space && column >= 20)) {
                tooltip.append("<br>");
                column = 0;
            }
            column++;
            switch (ch) {
                case '&' -> tooltip.append("&amp;");
                case '<' -> tooltip.append("&lt;");
                case '>' -> tooltip.append("&gt;");
                case '\n' -> tooltip.append("<br>");
                default -> tooltip.appendCodePoint(ch);
            }
        }
        return tooltip.append("</html>").toString();
    }

    private static void setButtonEnabled(
            JButton button,
            boolean enabled,
            boolean primary) {

        button.setEnabled(enabled);

        button.setBackground(
                !enabled
                        ? DISABLED
                        : primary ? GOLD : BACKGROUND);

        button.setForeground(
                !enabled
                        ? MUTED
                        : primary ? BUTTON_TEXT : TEXT);
    }

    private static <T> List<T> requireChoices(
            List<T> choices) {

        if (Objects.requireNonNull(choices).isEmpty()) {
            throw new IllegalArgumentException(
                    "Use the recovery constructor for empty choices.");
        }

        return choices;
    }
}
