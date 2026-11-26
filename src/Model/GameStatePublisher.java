
package Model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Notifies registered listeners when the game state changes.
 */
public final class GameStatePublisher {

    private static final Logger LOGGER =
            Logger.getLogger(GameStatePublisher.class.getName());

    private final List<GameStateListener> listeners = new ArrayList<>();

    public void addListener(GameStateListener listener) {
        Objects.requireNonNull(listener, "Listener is required");

        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(GameStateListener listener) {
        listeners.remove(listener);
    }

    public void publish(Game game) {
        publishWithFailures(game);
    }

    /** Notifies every registered listener and reports failures for display-only recovery. */
    public List<GameStateListener> publishWithFailures(Game game) {
        Objects.requireNonNull(game, "Game is required");
        List<GameStateListener> failed = new ArrayList<>();

        for (GameStateListener listener : List.copyOf(listeners)) {
            try {
                listener.onGameStateChanged(game);
            } catch (RuntimeException e) {
                failed.add(listener);
                LOGGER.log(Level.WARNING,
                        "Failed to notify listener: " + listener.getClass().getName(), e);
            }
        }
        return List.copyOf(failed);
    }
}
