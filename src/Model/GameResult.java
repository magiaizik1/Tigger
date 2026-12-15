
package Model;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Represents an immutable result of a completed game.
 * Player names are stored in their final ranking order.
 */
public final class GameResult {

    private final UUID gameId;
    private final String legacyGameId;
    private final Difficulty difficulty;
    private final Instant startedAt;
    private final List<String> rankedPlayerNames;
    private final Duration duration;

    /**
     * Creates a completed game result.
     *
     * @throws IllegalArgumentException if any result data is invalid
     */
    public GameResult(UUID gameId,
                      Difficulty difficulty,
                      Instant startedAt,
                      List<String> rankedPlayerNames,
                      Duration duration) {

        this(gameId, difficulty, startedAt, rankedPlayerNames, duration, null);
    }

    /** Restores a result with its original numeric identifier from CSV history. */
    GameResult(UUID gameId,
               Difficulty difficulty,
               Instant startedAt,
               List<String> rankedPlayerNames,
               Duration duration,
               String legacyGameId) {

        if (gameId == null || difficulty == null
                || startedAt == null
                || rankedPlayerNames == null
                || duration == null) {

            throw new IllegalArgumentException(
                "All game result fields are required."
            );
        }

        if (rankedPlayerNames.size() < 2
                || rankedPlayerNames.size() > 4) {

            throw new IllegalArgumentException(
                "The game must have between 2 and 4 players."
            );
        }

        for (String name : rankedPlayerNames) {
            if (!PlayerConfig.hasVisibleName(name)) {
                throw new IllegalArgumentException(
                    "Player name cannot be empty."
                );
            }
        }

        if (duration.isNegative()) {
            throw new IllegalArgumentException(
                "Game duration cannot be negative."
            );
        }

        this.gameId = gameId;
        this.legacyGameId = legacyGameId;
        this.difficulty = difficulty;
        this.startedAt = startedAt;
        this.rankedPlayerNames = List.copyOf(rankedPlayerNames);
        this.duration = duration;
    }

    public UUID getGameId() {
        return gameId;
    }

    /** Returns the identifier used in the history file and on the history screen. */
    public String getHistoryGameId() {
        return legacyGameId == null ? gameId.toString() : legacyGameId;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public List<String> getRankedPlayerNames() {
        return rankedPlayerNames;
    }

    public Duration getDuration() {
        return duration;
    }

    @Override
    public boolean equals(Object other) {

        if (this == other) {
            return true;
        }

        if (!(other instanceof GameResult result)) {
            return false;
        }

        return gameId.equals(result.gameId)
                && Objects.equals(legacyGameId, result.legacyGameId)
                && difficulty == result.difficulty
                && startedAt.equals(result.startedAt)
                && rankedPlayerNames.equals(result.rankedPlayerNames)
                && duration.equals(result.duration);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            gameId,
            legacyGameId,
            difficulty,
            startedAt,
            rankedPlayerNames,
            duration
        );
    }
}
