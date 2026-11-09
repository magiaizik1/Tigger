
package Model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class GameSettings {

    private final List<PlayerConfig> players;
    private final Difficulty difficulty;

    public GameSettings(List<PlayerConfig> players,
                        Difficulty difficulty) {

        if (players == null) {
            throw new IllegalArgumentException(
                "Players list cannot be null."
            );
        }

        // Fixed a NullPointerException caused by using contains(null)
        // on immutable lists created with List.of().
        // Replaced it with a stream check to safely detect null players
        // and throw an IllegalArgumentException as expected.
        if (players.stream().anyMatch(player -> player == null)) {
            throw new IllegalArgumentException(
                "Player cannot be null."
            );
        }

        this.players = List.copyOf(new ArrayList<>(players));
        this.difficulty = difficulty;

        validate();
    }

    public List<PlayerConfig> getPlayers() {
        return players;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public void validate() {

        if (players.size() < 2 || players.size() > 4) {
            throw new IllegalArgumentException(
                "The game must have between 2 and 4 players."
            );
        }

        if (difficulty == null) {
            throw new IllegalArgumentException(
                "Difficulty must be selected."
            );
        }

        Set<PlayerColor> usedColors = new HashSet<>();

        for (PlayerConfig player : players) {

            if (player == null) {
                throw new IllegalArgumentException(
                    "Player cannot be null."
                );
            }

            if (player.getName() == null ||
                player.getName().trim().isEmpty()) {
                throw new IllegalArgumentException(
                    "Player name cannot be empty."
                );
            }

            if (player.getColor() == null) {
                throw new IllegalArgumentException(
                    "Player color cannot be null."
                );
            }

            if (!usedColors.add(player.getColor())) {
                throw new IllegalArgumentException(
                    "Each player must have a unique color."
                );
            }
        }
    }
}
