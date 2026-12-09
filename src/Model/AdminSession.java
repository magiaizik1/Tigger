
package Model;

/**
 * Represents an administrator session issued after
 * successful authentication.
 * Once invalidated, the session cannot be reactivated.
 */
public final class AdminSession {

    private volatile boolean authenticated;

    /**
     * Creates an active administrator session.
     * Package-private to restrict session creation.
     */
    AdminSession() {
        this.authenticated = true;
    }

    /**
     * Returns whether the session is still authenticated.
     */
    public boolean isAuthenticated() {
        return authenticated;
    }

    /**
     * Verifies that the session is still authorized.
     *
     * @throws SecurityException if the session is invalid
     */
    public void requireAuthorized() {
        if (!authenticated) {
            throw new SecurityException(
                "Administrator session is not authorized."
            );
        }
    }

    /**
     * Permanently invalidates the session.
     */
    public void invalidate() {
        authenticated = false;
    }
}
