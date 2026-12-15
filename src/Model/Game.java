package Model;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Represents the current state of a Ludo game.
 *
 * Responsibilities:
 * - Stores the players, board, difficulty and current dice roll.
 * - Creates and maintains a single TurnManager instance.
 * - Provides access to the current player and game state.
 * - Tracks elapsed game time.
 * - Records player completion order and freezes the final game duration.
 * - Provides a unique game ID for history records.
 * - Finds tokens by their unique IDs.
 *
 * Separation of responsibilities:
 * - Board structure and square validation are handled by Board.
 * - Board generation is handled by BoardGenerator.
 * - Turn rules, consecutive sixes and extra rolls are handled
 *   by TurnManager.
 * - Player configuration and unique color validation are handled
 *   by GameSettings.
 * - User interactions and game flow are handled by GameController.
 *
 * Game enforces aggregate invariants at construction (matching board
 * difficulty, unique player colors and unique token IDs), without
 * duplicating movement or turn rules owned by other components.
 *
 * Iteration 3 adds completion, ranking and timing without moving
 * turn management, movement, special effects or persistence into Game.
 */

public class Game {

    private final List<Player> players;
    private final Board board;
    private final Difficulty difficulty;
    private final TurnManager turnManager;
    private final Instant startTime;

    // Iteration 3: game identity, completion order and timing.
    private final UUID gameId;
    private final Clock clock;
    private final List<Player> finishedPlayers = new ArrayList<>();
    private Instant endTime;

    private DiceRollResult currentRoll;

    /**
     * Creates a new game and initializes its turn manager.
     */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability) {

        this(players, board, difficulty, moveAvailability, Clock.systemUTC());
    }

    /**
     * Creates a game using an injectable clock for deterministic time tests.
     * The game should be constructed when it is ready to become active.
     *
     * @param players the players in turn order
     * @param board the prepared board
     * @param difficulty the selected difficulty
     * @param moveAvailability the legal-move checker
     * @param clock the source of game timestamps
     */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability,
            Clock clock) {

        Objects.requireNonNull(players, "players is required");

        if (players.size() < 2 || players.size() > 4) {
            throw new IllegalArgumentException(
                    "A game requires 2 to 4 players");
        }

        if (players.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(
                    "players cannot contain null");
        }

        this.players = List.copyOf(players);
        this.board = Objects.requireNonNull(
                board, "board is required");
        this.difficulty = Objects.requireNonNull(
                difficulty, "difficulty is required");

        if (this.board.getDifficulty() != this.difficulty) {
            throw new IllegalArgumentException(
                    "Board difficulty must match game difficulty");
        }
        Set<PlayerColor> colors = new HashSet<>();
        Set<Integer> tokenIds = new HashSet<>();
        for (Player player : this.players) {
            if (!colors.add(player.getColor())) {
                throw new IllegalArgumentException(
                        "Player colors must be unique");
            }
            for (Token token : player.getTokens()) {
                if (!tokenIds.add(token.getId())) {
                    throw new IllegalArgumentException(
                            "Token IDs must be unique in a game");
                }
            }
        }

        Objects.requireNonNull(
                moveAvailability, "moveAvailability is required");

        this.clock = Objects.requireNonNull(
                clock, "clock is required");

        this.turnManager = new TurnManager(
                this.players, moveAvailability);

        this.gameId = UUID.randomUUID();
        this.startTime = clock.instant();
        this.currentRoll = null;
    }

    public List<Player> getPlayers() {
        return players;
    }

    public Board getBoard() {
        return board;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public TurnManager getTurnManager() {
        return turnManager;
    }

    public Player getCurrentPlayer() {
        return turnManager.getCurrentPlayer();
    }

    public DiceRollResult getCurrentRoll() {
        return currentRoll;
    }

    public void setCurrentRoll(DiceRollResult result) {
        if (isFinished()) {
            throw new IllegalStateException(
                    "Cannot set a roll after game completion");
        }

        this.currentRoll = Objects.requireNonNull(
                result, "result is required");
    }

    public void clearCurrentRoll() {
        this.currentRoll = null;
    }

    public UUID getGameId() {
        return gameId;
    }

    public Instant getStartTime() {
        return startTime;
    }

    /** @return the completion timestamp, or null while the game is active */
    public Instant getEndTime() {
        return endTime;
    }

    /**
     * Records a player's completion at the time the fourth token finishes.
     * Repeated registration of the same player is harmless.
     *
     * @param player the actual player instance belonging to this game
     * @throws IllegalArgumentException for a foreign or unfinished player
     * @throws IllegalStateException if a new registration would change a
     *         completed ranking or include the last remaining player
     */
    public void registerFinishedPlayer(Player player) {
        if (player == null || players.stream().noneMatch(p -> p == player)) {
            throw new IllegalArgumentException("Player does not belong to this game");
        }
        if (!player.isFinished()) {
            throw new IllegalArgumentException("All four tokens must be finished");
        }
        if (finishedPlayers.stream().anyMatch(p -> p == player)) {
            return;
        }
        if (isFinished() || isReadyToFinish()) {
            throw new IllegalStateException("The completion order is already complete");
        }
        finishedPlayers.add(player);
    }

    /** @return an immutable snapshot in actual completion order */
    public List<Player> getFinishedPlayers() {
        return List.copyOf(finishedPlayers);
    }

    /** FR-41: the game ends as soon as only one player remains. */
    public boolean isReadyToFinish() {
        return finishedPlayers.size() == players.size() - 1;
    }

    public boolean isFinished() {
        return endTime != null;
    }

    /**
     * Freezes the game duration once the required players have finished.
     * Repeated calls do not modify the original completion timestamp.
     *
     * @throws IllegalStateException if more than one player still remains
     */
    public void finishGame() {
        if (isFinished()) {
            return;
        }
        if (!isReadyToFinish()) {
            throw new IllegalStateException("The game is not ready to finish");
        }
        Instant now = clock.instant();
        endTime = now.isBefore(startTime) ? startTime : now;
    }

    /**
     * Returns the immutable final ranking, including the remaining player last.
     *
     * @throws IllegalStateException if the game has not finished
     */
    public List<Player> getFinalRanking() {
        if (!isFinished()) {
            throw new IllegalStateException("Final ranking is not available yet");
        }
        List<Player> ranking = new ArrayList<>(finishedPlayers);
        for (Player player : players) {
            if (finishedPlayers.stream().noneMatch(p -> p == player)) {
                ranking.add(player);
            }
        }
        return List.copyOf(ranking);
    }

    /** Returns elapsed time, frozen at completion and never negative. */
    public Duration getDuration() {
        Instant stop = isFinished() ? endTime : clock.instant();
        Duration duration = Duration.between(startTime, stop);
        return duration.isNegative() ? Duration.ZERO : duration;
    }

    /**
     * Returns the number of elapsed whole seconds.
     * The value remains fixed after game completion.
     */
    public long getElapsedSeconds() {
        return getDuration().getSeconds();
    }

    /**
     * Finds a token by its unique ID.
     *
     * @return the matching token, or null if not found
     */
    public Token findTokenById(int tokenId) {
        for (Player player : players) {
            Token token = player.getTokenById(tokenId);

            if (token != null) {
                return token;
            }
        }

        return null;
    }
}
