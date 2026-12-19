package Controller;

import Model.AdminAuthConfig;
import Model.StorageException;
import java.awt.GridLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.swing.*;

/** Separate first-run tool for the installation administrator, including Eclipse users. */
public final class AdminSetupWindow {
    private AdminSetupWindow() {}

    public static void main(String[] args) {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            System.err.println("Run Model.AdminPasswordSetup from a system terminal.");
            return;
        }
        SwingUtilities.invokeLater(AdminSetupWindow::prompt);
    }

    private static void prompt() {
        final Path path;
        try {
            path = AdminAuthConfig.getDefaultPath().toAbsolutePath();
            if (!Files.notExists(path)) {
                report("An existing or inaccessible configuration cannot be replaced.\n" + path, true);
                return;
            }
        } catch (IllegalArgumentException | SecurityException e) {
            report("Check tigger.dataDir and the folder permissions.", true);
            return;
        }
        var password = new JPasswordField(24);
        var confirm = new JPasswordField(24);
        JPanel form = new JPanel(new GridLayout(0, 1, 0, 5));
        form.add(new JLabel("Create local administrator access for TIGGER"));
        form.add(new JLabel(path.toString()));
        for (var field : new JPasswordField[]{password, confirm}) {
            JLabel label = new JLabel(field == password ? "New password" : "Confirm password");
            label.setLabelFor(field);
            form.add(label);
            form.add(field);
        }
        while (true) {
            int choice = JOptionPane.showConfirmDialog(null, form, "TIGGER | Administrator setup",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            char[] first = password.getPassword();
            char[] second = confirm.getPassword();
            password.setText("");
            confirm.setText("");
            try {
                if (choice != JOptionPane.OK_OPTION) return;
                if (first.length == 0 || !Arrays.equals(first, second)) {
                    report("Enter the same non-empty password twice.", true);
                    continue;
                }
                save(path, first.clone());
                return;
            } finally {
                Arrays.fill(first, '\0');
                Arrays.fill(second, '\0');
            }
        }
    }

    private static void save(Path path, char[] secret) {
        SwingWorker<Boolean, Void> task = new SwingWorker<>() {
            @Override protected Boolean doInBackground() {
                try {
                    AdminAuthConfig.initialize(path, secret);
                    return AdminAuthConfig.load(path).isPresent();
                } catch (StorageException | IllegalArgumentException | SecurityException e) {
                    return false;
                } finally {
                    Arrays.fill(secret, '\0');
                }
            }

            @Override protected void done() {
                boolean success = false;
                try {
                    success = get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException e) {
                    // Never expose credential material in a dialog.
                }
                report(success ? "Setup complete. Restart TIGGER and open Question Management."
                        : "Cannot initialize access. Check configuration and permissions:\n" + path, !success);
            }
        };
        // Keep this standalone setup utility alive after the password dialog closes.
        Thread worker = new Thread(task, "Tigger-admin-setup");
        worker.setDaemon(false);
        worker.start();
    }

    private static void report(String message, boolean error) {
        JOptionPane.showMessageDialog(null, message, "TIGGER | Administrator setup",
                error ? JOptionPane.ERROR_MESSAGE : JOptionPane.INFORMATION_MESSAGE);
    }
}
