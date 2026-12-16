package Model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class GameSettings {

    private static final Pattern NAME_EDGE_SPACES =
            Pattern.compile("\\A[\\p{javaWhitespace}\\p{Z}]+|[\\p{javaWhitespace}\\p{Z}]+\\z");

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
        Map<String, Integer> usedNames = new HashMap<>();

        for (int index = 0; index < players.size(); index++) {
            PlayerConfig player = players.get(index);

            if (player == null) {
                throw new IllegalArgumentException(
                    "Player cannot be null."
                );
            }

            String name = player.getName();
            if (!PlayerConfig.hasVisibleName(name)) {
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

            int playerNumber = index + 1;
            String nameKey = NAME_EDGE_SPACES.matcher(name).replaceAll("");
            Integer firstPlayer = usedNames.putIfAbsent(nameKey, playerNumber);
            if (firstPlayer != null) {
                throw new IllegalArgumentException(
                        "Players " + firstPlayer + " and " + playerNumber + " need different names.");
            }
        }
    }
}