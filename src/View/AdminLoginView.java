
package View;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;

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

    private static final Color BACKGROUND = NavigationButtonStyle.BACKGROUND;

    private static final Color CARD = NavigationButtonStyle.CARD;

    private static final Color FIELD = NavigationButtonStyle.INPUT;

    private static final Color GOLD = NavigationButtonStyle.GOLD;

    private static final Color TEXT = NavigationButtonStyle.TEXT;

    private static final Color MUTED = NavigationButtonStyle.MUTED;

    private static final Color ERROR = NavigationButtonStyle.ERROR;

    private final JPasswordField passwordField =
            new JPasswordField(20) {
                @Override public Dimension getPreferredSize() {
                    Dimension natural = super.getPreferredSize();
                    return new Dimension(Math.max(300, natural.width), Math.max(40, natural.height));
                }
                @Override public Dimension getMaximumSize() { return getPreferredSize(); }
            };

    private final JButton loginButton =
            new JButton("LOGIN");

    private final JButton cancelButton =
            new JButton("CANCEL");

    private final ContrastStatusLabel statusLabel =
            new ContrastStatusLabel();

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
                "TIGGER", 36, Font.BOLD, NavigationButtonStyle.PURPLE);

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

        JPanel centered = new JPanel(new GridBagLayout());
        centered.setOpaque(false);
        centered.add(content);
        javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(centered);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        setLayout(new java.awt.BorderLayout());
        add(scroll, java.awt.BorderLayout.CENTER);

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

        NavigationButtonStyle.field(passwordField);
        passwordField.setBackground(FIELD);
        passwordField.setForeground(
                TEXT);

        passwordField.setCaretColor(
                TEXT);

        passwordField.setEchoChar('\u2022');

        passwordField.setAlignmentX(
                Component.CENTER_ALIGNMENT);

        passwordField.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(
                                NavigationButtonStyle.FIELD_BORDER),
                        BorderFactory.createEmptyBorder(
                                7, 10, 7, 10)));

        passwordField.getAccessibleContext()
                .setAccessibleName("Administrator password");

        styleLoginButton(loginButton);
        NavigationButtonStyle.shell(cancelButton);

        loginButton.setMnemonic('L');
        cancelButton.setMnemonic('C');

        statusLabel.setFont(
                new Font(Font.SANS_SERIF, Font.PLAIN, 13));

        statusLabel.setStatusForeground(ERROR);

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

    private static void styleLoginButton(JButton button) {
        NavigationButtonStyle.primary(button);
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

        statusLabel.setStatusForeground(ERROR);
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

            statusLabel.setStatusForeground(MUTED);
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
