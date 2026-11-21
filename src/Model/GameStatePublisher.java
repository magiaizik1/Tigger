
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
        Objects.requireNonNull(game, "Game is required");

        for (GameStateListener listener : List.copyOf(listeners)) {
            try {
                listener.onGameStateChanged(game);
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING,
                        "Failed to notify listener: " + listener.getClass().getName(), e);
            }
        }
    }
}
