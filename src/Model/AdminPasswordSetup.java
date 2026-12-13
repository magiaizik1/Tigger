package Model;

import java.io.Console;
import java.util.Arrays;

/**
 * Initializes the local administrator password configuration
 * through a system terminal without storing plaintext passwords.
 */
public final class AdminPasswordSetup {

    private AdminPasswordSetup() {
    }

    /**
     * Prompts for an administrator password and its confirmation,
     * then creates the local authentication configuration.
     *
     * @param args command-line arguments, not used
     */
    public static void main(String[] args) {

        Console console = System.console();

        if (console == null) {
            System.err.println(
                    "Run this tool from a system terminal.");
            return;
        }

        char[] password = null;
        char[] confirmation = null;

        try {
            password = console.readPassword(
                    "Enter administrator password: ");

            if (password == null || password.length == 0) {
                System.err.println("Password cannot be empty.");
                return;
            }

            confirmation = console.readPassword(
                    "Confirm administrator password: ");

            if (!Arrays.equals(password, confirmation)) {
                System.err.println("Passwords do not match.");
                return;
            }

            AdminAuthConfig.initialize(password);

            System.out.println(
                    "Administrator configuration created successfully.");

        } catch (StorageException | SecurityException | IllegalArgumentException failure) {

            System.err.println(
                    "Unable to create administrator configuration.");

        } finally {

            if (password != null) {
                Arrays.fill(password, '\0');
            }

            if (confirmation != null) {
                Arrays.fill(confirmation, '\0');
            }
        }
    }
}