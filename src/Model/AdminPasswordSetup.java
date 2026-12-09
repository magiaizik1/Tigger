package Model;

import java.io.Console;
import java.util.Arrays;

public final class AdminPasswordSetup {

    private AdminPasswordSetup() {
    }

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

        } catch (StorageException | SecurityException failure) {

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