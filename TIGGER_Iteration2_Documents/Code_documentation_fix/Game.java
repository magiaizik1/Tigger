package Model;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Represents the current state of a Ludo game.
 * Build 2 - game state management.
 */


/**
 * Represents the current state of a Ludo game.
 *
 * Responsibilities:
 * - Stores the players, board, difficulty and current dice roll.
 * - Creates and maintains a single TurnManager instance.
 * - Provides access to the current player and game state.
 * - Tracks elapsed game time.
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
 * Game performs basic constructor validation but does not duplicate
 * validation or game rules owned by other components.
 *
 * In Build 2, movement, captures and special-square effects are
 * executed by the dedicated model services; Game stores shared state.
 */

public class Game {

    private final List<Player> players;
    private final Board board;
    private final Difficulty difficulty;
    private final TurnManager turnManager;
    private final Instant startTime;

    private DiceRollResult currentRoll;

    /**
     * Creates a new game and initializes its turn manager.
     */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability) {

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

        Objects.requireNonNull(
                moveAvailability, "moveAvailability is required");

        this.turnManager = new TurnManager(
                this.players, moveAvailability);

        this.startTime = Instant.now();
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
        this.currentRoll = Objects.requireNonNull(
                result, "result is required");
    }

    public void clearCurrentRoll() {
        this.currentRoll = null;
    }

    /**
     * Returns the number of elapsed whole seconds.
     */
    public long getElapsedSeconds() {
        return Duration.between(
                startTime, Instant.now()).getSeconds();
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
