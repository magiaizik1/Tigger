package Controller;

/** Compatibility entry point; both desktop commands use the same setup window. */
public final class AdminSetupLauncher {
    private AdminSetupLauncher() {}

    public static void main(String[] args) {
        AdminSetupWindow.main(args);
    }
}
