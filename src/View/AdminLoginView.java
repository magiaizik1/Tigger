
package View;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextArea;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagLayout;

import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Displays the administrator login screen.
 *
 * Collects password input and delegates authentication
 * and navigation to the controller.
 *
 * Construct and access this component on the Swing EDT.
 */
public class AdminLoginView extends JPanel {

    private static final Color BACKGROUND =
            new Color(22, 28, 46);

    private static final Color CARD =
            new Color(35, 44, 65);

    private static final Color FIELD =
            new Color(247, 242, 229);

    private static final Color GOLD =
            new Color(238, 185, 94);

    private static final Color TEXT =
            new Color(250, 245, 232);

    private static final Color MUTED =
            new Color(185, 195, 213);

    private static final Color ERROR =
            new Color(255, 165, 165);

    private final JPasswordField passwordField =
            new JPasswordField(20);

    private final JButton loginButton =
            new JButton("LOGIN");

    private final JButton cancelButton =
            new JButton("CANCEL");

    private final JLabel statusLabel =
            new JLabel(" ");

    private Consumer<char[]> loginAction;
    private Runnable cancelAction;

    private boolean busy;

    public AdminLoginView() {
        initializeComponents();
    }

    private void initializeComponents() {

        setLayout(new GridBagLayout());
        setBackground(BACKGROUND);
        setPreferredSize(new Dimension(760, 540));

        setBorder(BorderFactory.createEmptyBorder(
                24, 24, 24, 24));

        JPanel content = new JPanel();
        content.setOpaque(false);

        content.setLayout(
                new BoxLayout(content, BoxLayout.Y_AXIS));

        JLabel title = createLabel(
                "TIGGER", 44, Font.BOLD, GOLD);

        JLabel subtitle = createLabel(
                "ADMIN LOGIN", 20, Font.BOLD, TEXT);

        JLabel description = createLabel(
                "Sign in to manage the question repository.",
                13, Font.PLAIN, MUTED);

        content.add(title);
        content.add(Box.createVerticalStrut(6));
        content.add(subtitle);
        content.add(Box.createVerticalStrut(10));
        content.add(description);
        content.add(Box.createVerticalStrut(24));

        content.add(createLoginForm());

        add(content);

        // Both Enter and Login use the same submission logic.
        loginButton.addActionListener(
                event -> submitLogin());

        passwordField.addActionListener(
                event -> submitLogin());

        cancelButton.addActionListener(
                event -> cancelLogin());

        updateControls();
    }

    private JPanel createLoginForm() {

        JPanel form = new JPanel();
        form.setBackground(CARD);

        form.setLayout(
                new BoxLayout(form, BoxLayout.Y_AXIS));

        form.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(GOLD),
                        BorderFactory.createEmptyBorder(
                                24, 28, 24, 28)));

        form.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel passwordLabel = createLabel(
                "PASSWORD", 12, Font.BOLD, MUTED);

        passwordLabel.setLabelFor(passwordField);

        passwordField.setFont(
                new Font(Font.SANS_SERIF, Font.PLAIN, 16));

        passwordField.setBackground(FIELD);
        passwordField.setForeground(
                new Color(35, 44, 58));

        passwordField.setCaretColor(
                new Color(35, 44, 58));

        passwordField.setEchoChar('\u2022');

        passwordField.setAlignmentX(
                Component.CENTER_ALIGNMENT);

        passwordField.setPreferredSize(
                new Dimension(300, 40));

        passwordField.setMaximumSize(
                new Dimension(300, 40));

        passwordField.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(
                                new Color(199, 179, 143)),
                        BorderFactory.createEmptyBorder(
                                7, 10, 7, 10)));

        passwordField.getAccessibleContext()
                .setAccessibleName("Administrator password");

        styleButton(loginButton, true);
        styleButton(cancelButton, false);

        loginButton.setMnemonic('L');
        cancelButton.setMnemonic('C');

        statusLabel.setFont(
                new Font(Font.SANS_SERIF, Font.PLAIN, 13));

        statusLabel.setForeground(ERROR);

        statusLabel.setAlignmentX(
                Component.CENTER_ALIGNMENT);

        statusLabel.getAccessibleContext()
                .setAccessibleName("Login status");

        statusLabel.putClientProperty(
                "html.disable", Boolean.TRUE);

        JPanel actions = new JPanel(
                new FlowLayout(FlowLayout.CENTER, 12, 0));

        actions.setOpaque(false);
        actions.add(loginButton);
        actions.add(cancelButton);

        form.add(passwordLabel);
        form.add(Box.createVerticalStrut(8));
        form.add(passwordField);
        form.add(Box.createVerticalStrut(18));
        form.add(actions);
        form.add(Box.createVerticalStrut(12));
        form.add(statusLabel);

        return form;
    }

    private static JLabel createLabel(
            String text, int size, int style, Color color) {

        JLabel label = new JLabel(text);

        label.setFont(
                new Font(Font.SANS_SERIF, style, size));

        label.setForeground(color);

        label.setAlignmentX(
                Component.CENTER_ALIGNMENT);

        return label;
    }

    private static void styleButton(
            JButton button, boolean primary) {

        button.setFont(
                new Font(Font.SANS_SERIF, Font.BOLD, 15));

        button.setPreferredSize(
                new Dimension(140, 44));

        button.setOpaque(true);
        button.setFocusPainted(true);

        if (primary) {

            button.setBackground(GOLD);

            button.setForeground(
                    new Color(55, 32, 17));

            button.setBorder(
                    BorderFactory.createCompoundBorder(
                            BorderFactory.createLineBorder(
                                    new Color(255, 219, 153), 2),
                            BorderFactory.createEmptyBorder(
                                    8, 16, 8, 16)));

        } else {

            button.setBackground(CARD);
            button.setForeground(MUTED);

            button.setBorder(
                    BorderFactory.createCompoundBorder(
                            BorderFactory.createLineBorder(
                                    new Color(91, 100, 120)),
                            BorderFactory.createEmptyBorder(
                                    8, 16, 8, 16)));
        }
    }

    /**
     * Replaces the login callback without registering
     * additional Swing listeners.
     */
    public void setLoginAction(Consumer<char[]> action) {

        loginAction = action;
        updateControls();
    }

    /**
     * Replaces the cancellation callback.
     */
    public void setCancelAction(Runnable action) {

        cancelAction = action;
        updateControls();
    }

    /**
     * Passes password input to the controller.
     *
     * The controller owns the submitted password array
     * and must clear it when authentication completes.
     */
    private void submitLogin() {

        if (busy || loginAction == null) {
            return;
        }

        char[] password = passwordField.getPassword();

        clearPassword();

        setBusy(true);

        try {

            loginAction.accept(password);

        } catch (RuntimeException exception) {

            Arrays.fill(password, '\0');

            showError(
                    "Unable to complete login. Please try again.");
        }
    }

    /**
     * Clears sensitive input and delegates navigation.
     * Cancellation remains available during authentication.
     */
    private void cancelLogin() {

        clearPassword();

        if (cancelAction != null) {
            cancelAction.run();
        }
    }

    /**
     * Displays authentication or storage feedback
     * received from the controller.
     */
    public void showError(String message) {

        clearPassword();
        setBusy(false);

        if (message == null || message.isBlank()) {
            message = "Login failed. Please try again.";
        }

        statusLabel.setForeground(ERROR);
        statusLabel.setText(message);
        statusLabel.setToolTipText(message);
    }

    /**
     * Prevents repeated login requests while authentication
     * is running outside the EDT.
     */
    public void setBusy(boolean busy) {

        this.busy = busy;

        if (busy) {

            clearPassword();

            statusLabel.setForeground(MUTED);
            statusLabel.setText("Signing in...");
            statusLabel.setToolTipText(null);

        } else {

            statusLabel.setText(" ");
            statusLabel.setToolTipText(null);
        }

        updateControls();

        if (!busy) {
            passwordField.requestFocusInWindow();
        }
    }

    /**
     * Removes password input from the visible form.
     */
    public void clearPassword() {
        passwordField.setText("");
    }

    private void updateControls() {

        passwordField.setEnabled(!busy);

        loginButton.setEnabled(
                !busy && loginAction != null);

        cancelButton.setEnabled(
                cancelAction != null);
    }
}
