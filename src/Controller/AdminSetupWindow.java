package Controller;

import Model.AdminAuthConfig;
import Model.AdminAuthService;
import Model.StorageException;
import java.awt.Component;
import java.awt.GridLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import javax.swing.*;

/** Shared first-run dialog and standalone administrator setup entry point. */
public final class AdminSetupWindow {
    private AdminSetupWindow() {}

    public static void main(String[] args) {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            System.err.println("Run Model.AdminPasswordSetup from a system terminal.");
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (prompt(null).isPresent()) {
                report(null, "Setup complete. Restart TIGGER and open Question Management.", false);
            }
        });
    }

    // Called on the EDT. The parent is blocked by modal dialogs, not by hashing.
    static Optional<AdminAuthService> prompt(Component parent) {
        final Path path;
        try {
            path = AdminAuthConfig.getDefaultPath().toAbsolutePath();
            if (!Files.notExists(path)) {
                report(parent, "An existing or inaccessible configuration cannot be replaced.\n"
                        + "Restart TIGGER if setup just finished; otherwise check configuration and permissions.\n"
                        + path, true);
                return Optional.empty();
            }
        } catch (IllegalArgumentException | SecurityException e) {
            report(parent, "Check tigger.dataDir and the folder permissions.", true);
            return Optional.empty();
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
            int choice = JOptionPane.showConfirmDialog(parent, form, "TIGGER | Administrator setup",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            char[] first = password.getPassword();
            char[] second = confirm.getPassword();
            password.setText("");
            confirm.setText("");
            char[] secret;
            try {
                if (choice != JOptionPane.OK_OPTION) return Optional.empty();
                if (first.length == 0 || !Arrays.equals(first, second)) {
                    report(parent, "Enter the same non-empty password twice.", true);
                    continue;
                }
                secret = first.clone();
            } finally {
                Arrays.fill(first, '\0');
                Arrays.fill(second, '\0');
            }
            return save(parent, path, secret);
        }
    }

    private static Optional<AdminAuthService> save(Component parent, Path path, char[] secret) {
        // No buttons or close action: prevent navigation or a second setup while saving.
        JOptionPane progress = new JOptionPane("Creating administrator configuration...",
                JOptionPane.INFORMATION_MESSAGE, JOptionPane.DEFAULT_OPTION,
                null, new Object[0]);
        JDialog dialog = progress.createDialog(parent, "TIGGER | Administrator setup");
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        SwingWorker<Optional<AdminAuthService>, Void> task = new SwingWorker<>() {
            @Override protected Optional<AdminAuthService> doInBackground() {
                try {
                    AdminAuthConfig.initialize(path, secret);
                    return AdminAuthConfig.load(path);
                } catch (StorageException | IllegalArgumentException | SecurityException e) {
                    return Optional.empty();
                } finally {
                    Arrays.fill(secret, '\0');
                }
            }

            @Override protected void done() {
                dialog.dispose();
            }
        };
        task.execute();
        dialog.setVisible(true);

        Optional<AdminAuthService> auth = Optional.empty();
        try {
            // The modal dialog only closes when the worker is done.
            if (task.isDone()) auth = task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            // Never expose credential material in a dialog.
        }
        if (auth.isEmpty()) {
            report(parent, "Cannot initialize access. Check configuration and permissions:\n"
                    + path, true);
        }
        return auth;
    }

    private static void report(Component parent, String message, boolean error) {
        JOptionPane.showMessageDialog(parent, message, "TIGGER | Administrator setup",
                error ? JOptionPane.ERROR_MESSAGE : JOptionPane.INFORMATION_MESSAGE);
    }
}
