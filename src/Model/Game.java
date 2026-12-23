package Model;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Aggregate for one independent Ludo session.
 *
 * The game owns its identity, board, participants, current roll, turn manager
 * and completion order. Movement, question effects and turn rules remain in
 * their existing services. A clock supplied by the session measures active
 * gameplay; Game does not manage the pause controls or the saved-game journal.
 */
public class Game {

    private final List<Player> players;
    private final Board board;
    private final Difficulty difficulty;
    private final TurnManager turnManager;
    private final UUID gameId;
    private final Clock clock;
    private final Instant startTime;
    private final List<Player> finishedPlayers;

    private Instant endTime;
    private DiceRollResult currentRoll;

    /** Creates a new game with a fresh identity and the system UTC clock. */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability) {
        this(players, board, difficulty, moveAvailability, Clock.systemUTC());
    }

    /** Creates a new game with an injected clock and a fresh identity. */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability,
            Clock clock) {
        this(players, board, difficulty, moveAvailability, clock, UUID.randomUUID());
    }

    /**
     * Creates or reconstructs a game with a previously assigned identity.
     * The clock is sampled once to establish the start of gameplay. A replay
     * that begins from zero elapsed time can use this constructor and apply
     * its recorded commands and clock updates afterwards.
     *
     * @param gameId the session identifier to preserve throughout its lifetime
     */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability,
            Clock clock,
            UUID gameId) {
        this(players, board, difficulty, moveAvailability, clock, gameId, Optional.empty());
    }

    /**
     * Reconstructs a game using its original start timestamp. This overload
     * also supports clocks that have already been restored to a nonzero
     * elapsed duration, so previously played time is not discarded.
     *
     * Completion order, token positions and turns still have to be rebuilt
     * by the caller using the recorded game actions.
     *
     * @param gameId the original persisted session identifier
     * @param startedAt the original persisted start timestamp
     */
    public Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability,
            Clock clock,
            UUID gameId,
            Instant startedAt) {
        this(players, board, difficulty, moveAvailability, clock, gameId,
                Optional.of(Objects.requireNonNull(startedAt, "startedAt is required")));
    }

    /**
     * Common construction path. Legacy and restored games are subject to
     * exactly the same board, player and token invariants.
     */
    private Game(
            List<Player> players,
            Board board,
            Difficulty difficulty,
            MoveAvailability moveAvailability,
            Clock clock,
            UUID gameId,
            Optional<Instant> originalStart) {

        this.players = snapshotPlayers(players);
        this.board = Objects.requireNonNull(board, "board is required");
        this.difficulty = Objects.requireNonNull(difficulty, "difficulty is required");

        if (this.board.getDifficulty() != this.difficulty) {
            throw new IllegalArgumentException("Board difficulty must match game difficulty");
        }
        validatePlayerIdentities(this.players);

        Objects.requireNonNull(moveAvailability, "moveAvailability is required");
        this.clock = Objects.requireNonNull(clock, "clock is required");
        this.gameId = Objects.requireNonNull(gameId, "gameId is required");
        this.turnManager = new TurnManager(this.players, moveAvailability);
        this.startTime = originalStart.orElseGet(this.clock::instant);
        this.finishedPlayers = new ArrayList<>();
    }

    private static List<Player> snapshotPlayers(List<Player> players) {
        Objects.requireNonNull(players, "players is required");
        if (players.size() < 2 || players.size() > 4) {
            throw new IllegalArgumentException("A game requires 2 to 4 players");
        }
        if (players.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("players cannot contain null");
        }
        return List.copyOf(players);
    }

    private static void validatePlayerIdentities(List<Player> players) {
        Set<PlayerColor> colors = new HashSet<>();
        Set<Integer> tokenIds = new HashSet<>();
        for (Player player : players) {
            if (!colors.add(player.getColor())) {
                throw new IllegalArgumentException("Player colors must be unique");
            }
            for (Token token : player.getTokens()) {
                if (!tokenIds.add(token.getId())) {
                    throw new IllegalArgumentException("Token IDs must be unique in a game");
                }
            }
        }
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
            throw new IllegalStateException("Cannot set a roll after game completion");
        }
        currentRoll = Objects.requireNonNull(result, "result is required");
    }

    public void clearCurrentRoll() {
        currentRoll = null;
    }

    public UUID getGameId() {
        return gameId;
    }

    /** Original session start, which remains stable after reconstructions. */
    public Instant getStartTime() {
        return startTime;
    }

    /** Completion on the active game clock, or null before completion. */
    public Instant getEndTime() {
        return endTime;
    }

    /**
     * Registers a player when all four tokens finish.
     * Membership and repetition are checked by object identity, not name
     * or color; duplicate player names remain supported.
     *
     * @throws IllegalArgumentException if the player is foreign or unfinished
     * @throws IllegalStateException if a new registration would change
     *         a completed ranking or include the last remaining player
     */
    public void registerFinishedPlayer(Player player) {
        if (player == null || !containsPlayer(players, player)) {
            throw new IllegalArgumentException("Player does not belong to this game");
        }
        if (!player.isFinished()) {
            throw new IllegalArgumentException("All four tokens must be finished");
        }
        if (containsPlayer(finishedPlayers, player)) {
            return;
        }
        if (isFinished() || isReadyToFinish()) {
            throw new IllegalStateException("The completion order is already complete");
        }
        finishedPlayers.add(player);
    }

    private static boolean containsPlayer(List<Player> candidates, Player player) {
        return candidates.stream().anyMatch(candidate -> candidate == player);
    }

    /** Immutable snapshot of the players in their actual completion order. */
    public List<Player> getFinishedPlayers() {
        return List.copyOf(finishedPlayers);
    }

    /** FR-41: only one remaining unfinished player ends the game. */
    public boolean isReadyToFinish() {
        return finishedPlayers.size() == players.size() - 1;
    }

    public boolean isFinished() {
        return endTime != null;
    }

    /**
     * Completes the session and freezes the active duration. Repeated calls
     * leave the original completion time intact.
     */
    public void finishGame() {
        if (isFinished()) {
            return;
        }
        if (!isReadyToFinish()) {
            throw new IllegalStateException("The game is not ready to finish");
        }
        endTime = nonNegativeStop(clock.instant());
    }

    /**
     * Returns an immutable final ranking: actual finish order followed by
     * the remaining player. Ranking is unavailable before game completion.
     */
    public List<Player> getFinalRanking() {
        if (!isFinished()) {
            throw new IllegalStateException("Final ranking is not available yet");
        }
        List<Player> ranking = new ArrayList<>(finishedPlayers);
        for (Player player : players) {
            if (!containsPlayer(finishedPlayers, player)) {
                ranking.add(player);
            }
        }
        return List.copyOf(ranking);
    }

    /**
     * An ordinary injected wall clock may move backwards. A restored or
     * completed session must never report a duration below zero.
     */
    private Instant nonNegativeStop(Instant stop) {
        return stop.isBefore(startTime) ? startTime : stop;
    }

    /** Active playing duration, frozen once the game finishes. */
    public Duration getDuration() {
        Instant stop = isFinished() ? endTime : clock.instant();
        return Duration.between(startTime, nonNegativeStop(stop));
    }

    /** Number of complete seconds of active gameplay. */
    public long getElapsedSeconds() {
        return getDuration().getSeconds();
    }

    /** Finds a token by its unique in-game ID, or returns null if unknown. */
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
