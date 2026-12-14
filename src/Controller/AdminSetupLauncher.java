package Controller;

import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.FutureTask;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;

import Model.AdminAuthConfig;
import Model.StorageException;

/** Local administrator setup for desktop launches without a system console. */
public final class AdminSetupLauncher {
    private static final String TITLE = "Set up administrator access";

    private AdminSetupLauncher() { }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("Run Model.AdminPasswordSetup from a system terminal.");
            return;
        }

        Path config = AdminAuthConfig.getDefaultPath();
        FutureTask<char[]> prompt = new FutureTask<>(AdminSetupLauncher::promptForPassword);
        SwingUtilities.invokeAndWait(prompt);
        char[] password = prompt.get();
        if (password == null) {
            return;
        }

        try {
            AdminAuthConfig.initialize(config, password);
            showMessage("Administrator password saved. Restart TIGGER and open Question Management.",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (StorageException failure) {
            String message = failure.getCause() instanceof FileAlreadyExistsException
                    ? "An administrator configuration already exists. Use the existing password.\n"
                            + "If TIGGER cannot read it, see the README for the configuration location."
                    : "Unable to save administrator configuration to:\n" + config;
            showMessage(message, JOptionPane.ERROR_MESSAGE);
        } catch (SecurityException failure) {
            showMessage("Unable to access the administrator configuration location:\n" + config,
                    JOptionPane.ERROR_MESSAGE);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static char[] promptForPassword() {
        JPasswordField passwordField = new JPasswordField(24);
        JPasswordField confirmationField = new JPasswordField(24);
        JLabel passwordLabel = new JLabel("New administrator password");
        passwordLabel.setLabelFor(passwordField);
        JLabel confirmationLabel = new JLabel("Confirm administrator password");
        confirmationLabel.setLabelFor(confirmationField);
        JPanel fields = new JPanel(new GridLayout(0, 1, 0, 4));
        fields.add(passwordLabel);
        fields.add(passwordField);
        fields.add(confirmationLabel);
        fields.add(confirmationField);

        while (true) {
            int choice = JOptionPane.showConfirmDialog(null, fields, TITLE,
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            char[] password = passwordField.getPassword();
            char[] confirmation = confirmationField.getPassword();
            passwordField.setText("");
            confirmationField.setText("");

            boolean matches = Arrays.equals(password, confirmation);
            Arrays.fill(confirmation, '\0');
            if (choice == JOptionPane.OK_OPTION && password.length > 0 && matches) {
                return password;
            }

            String message = password.length == 0
                    ? "Enter an administrator password."
                    : "The passwords do not match.";
            Arrays.fill(password, '\0');
            if (choice != JOptionPane.OK_OPTION) {
                return null;
            }
            JOptionPane.showMessageDialog(null, message, TITLE, JOptionPane.ERROR_MESSAGE);
        }
    }

    private static void showMessage(String message, int type) throws Exception {
        SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(null, message, TITLE, type));
    }
}
