package Model;

import java.util.List;
import java.util.Objects;

/**
 * Manages the active player, dice-roll eligibility, and turn progression.
 *
 * <p>Iteration 1 behavior is preserved for normal rolls, the third-six rule,
 * token selection, and the simulated-move compatibility method.</p>
 *
 * <p>Iteration 2 adds the ability to wait for landing-event chains, queue
 * special UltraBoost turns, and skip future player turns. Dice rules remain
 * in the model; moving tokens and resolving landing events belong to their
 * respective services.</p>
 *
 * <p>Iteration 3 introduces a terminal game phase and prevents finished
 * players from receiving additional rolls after the completion boundary.</p>
 */
public final class TurnManager {

    // ============================================================
    // Iteration 1 state - retained
    // ============================================================

    private final List<Player> players;
    private final MoveAvailability moveAvailability;

    private int currentPlayerIndex;
    private int consecutiveSixes;
    private TurnPhase phase;
    private boolean extraRollPending;

    // ============================================================
    // Iteration 2 state
    // ============================================================

    /** Special turns are counted so nested surprise effects are not lost. */
    private int pendingSpecialTurnCount;
    private boolean specialTurnActive;

    /**
     * Creates a turn manager for the players of one game.
     *
     * @param players 2-4 players in turn order
     * @param moveAvailability model component that checks legal moves
     */
    public TurnManager(List<Player> players, MoveAvailability moveAvailability) {
        Objects.requireNonNull(players, "players is required");

        if (players.size() < 2 || players.size() > 4) {
            throw new IllegalArgumentException("A game requires 2 to 4 players");
        }

        this.players = List.copyOf(players);
        this.moveAvailability = Objects.requireNonNull(
                moveAvailability, "moveAvailability is required");

        resetTurnState();
    }

    // ============================================================
    // State access
    // ============================================================

    public Player getCurrentPlayer() {
        return players.get(currentPlayerIndex);
    }

    public TurnPhase getPhase() {
        return phase;
    }

    /** @return whether turn processing has permanently ended */
    public boolean isGameFinished() {
        return phase == TurnPhase.GAME_FINISHED;
    }

    /**
     * Ends turn processing once the final ranking can be determined.
     * Repeated calls for the same game are harmless.
     *
     * @param game the game owned by this turn manager
     * @throws IllegalStateException if the game is not ready to finish
     */
    public void markGameFinished(Game game) {
        requireOwnedGame(game);
        if (isGameFinished()) {
            return;
        }
        // Validate and freeze the result before mutating turn state.
        game.finishGame();
        game.clearCurrentRoll();
        consecutiveSixes = 0;
        extraRollPending = false;
        pendingSpecialTurnCount = 0;
        specialTurnActive = false;
        phase = TurnPhase.GAME_FINISHED;
    }

    private void requireOwnedGame(Game game) {
        Objects.requireNonNull(game, "game is required");
        if (game.getTurnManager() != this) {
            throw new IllegalArgumentException("Game does not belong to this turn manager");
        }
    }

    private void requireActiveTurn() {
        if (isGameFinished()) {
            throw new IllegalStateException("The game has already finished");
        }
    }

    public int getConsecutiveSixes() {
        return consecutiveSixes;
    }

    public boolean canRoll() {
        return phase == TurnPhase.WAITING_FOR_ROLL
                && !getCurrentPlayer().isFinished();
    }

    public boolean hasExtraRoll() {
        return extraRollPending;
    }

    /** @return whether the active roll is a special UltraBoost turn */
    public boolean isSpecialTurnActive() {
        return specialTurnActive;
    }

    /** @return whether at least one additional special turn is queued */
    public boolean isSpecialTurnPending() {
        return pendingSpecialTurnCount > 0;
    }

    // ============================================================
    // Dice and selection
    // ============================================================

    /**
     * Registers a dice roll and decides whether token selection is possible.
     *
     * <p>Only normal rolls affect the consecutive-sixes counter and normal
     * extra-roll entitlement. A third normal six cancels the move. Special
     * rolls preserve both values, even when their regular die shows six.</p>
     *
     * @param game game being played
     * @param result result of the normal or special dice procedure
     * @return the immediate turn outcome
     */
    public TurnOutcome registerRoll(Game game, DiceRollResult result) {
        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(result, "result is required");

        // Reject rolls for another game or difficulty before mutating turn state.
        if (game.getTurnManager() != this
                || result.getDifficulty() != game.getDifficulty()) {
            throw new IllegalArgumentException(
                    "Roll does not belong to this game");
        }

        if (game.isFinished() || game.isReadyToFinish() || !canRoll()) {
            throw new IllegalStateException(
                    "Cannot roll outside an active roll phase");
        }
        if (result.isSpecialRoll() != specialTurnActive) {
            throw new IllegalStateException(
                    "Dice roll type does not match the active turn");
        }

        if (!specialTurnActive) {
            consecutiveSixes = result.isSix() ? consecutiveSixes + 1 : 0;

            // Preserve the Iteration 1 third-six rule.
            if (consecutiveSixes == 3) {
                game.clearCurrentRoll();
                advanceToNextPlayer();
                return TurnOutcome.THIRD_SIX_CANCELLED;
            }

            extraRollPending = result.isSix();
        }

        game.setCurrentRoll(result);

        // Preserve the Iteration 1 preliminary token-selection check.
        // MovementService performs full move validation in Iteration 2.
        boolean hasSelectableToken = getCurrentPlayer().getTokens()
                .stream()
                .anyMatch(token -> !token.isFinished()
                        && (!token.isInCastle() || result.canExitCastle()));

        boolean selectable = moveAvailability.hasLegalMove(game, result)
                && hasSelectableToken;

        if (selectable) {
            phase = TurnPhase.WAITING_FOR_SELECTION;
            return TurnOutcome.WAIT_FOR_SELECTION;
        }

        // The resolver must close the pending SPECIAL_TURN event first.
        // Retain the roll for that operation and block further user input.
        if (specialTurnActive) {
            phase = TurnPhase.WAITING_FOR_EVENT;
            return TurnOutcome.WAIT_FOR_EVENT;
        }

        game.clearCurrentRoll();

        // FR-15: a normal six grants another roll even without a legal move.
        if (extraRollPending) {
            extraRollPending = false;
            phase = TurnPhase.WAITING_FOR_ROLL;
            return TurnOutcome.EXTRA_ROLL;
        }

        advanceToNextPlayer();
        return TurnOutcome.NEXT_PLAYER;
    }

    /**
     * Checks the basic selection rules of the active player.
     * Full movement rules are verified by MovementService.
     */
    public boolean canSelectToken(Game game, Token token) {
        Objects.requireNonNull(game, "game is required");

        if (game.getTurnManager() != this || game.isFinished()
                || game.isReadyToFinish()
                || phase != TurnPhase.WAITING_FOR_SELECTION
                || getCurrentPlayer().isFinished()
                || token == null
                || token.isFinished()
                || !getCurrentPlayer().ownsToken(token)) {
            return false;
        }

        DiceRollResult roll = game.getCurrentRoll();
        return roll != null && (!token.isInCastle() || roll.canExitCastle());
    }

    // ============================================================
    // Iteration 1 compatibility
    // ============================================================

    /**
     * Completes the Iteration 1 simulated move without moving a token.
     * Kept unchanged in behavior for regression tests; real Iteration 2
     * movement must not call this method.
     */
    public TurnOutcome completeMockMove(Game game) {
        Objects.requireNonNull(game, "game is required");

        requireOwnedGame(game);
        if (game.isFinished() || game.isReadyToFinish()
                || phase != TurnPhase.WAITING_FOR_SELECTION
                || game.getCurrentRoll() == null
                || specialTurnActive) {
            throw new IllegalStateException(
                    "Cannot complete a mock move without an active normal selection");
        }

        phase = TurnPhase.RESOLVING;
        game.clearCurrentRoll();

        if (extraRollPending) {
            extraRollPending = false;
            phase = TurnPhase.WAITING_FOR_ROLL;
            return TurnOutcome.EXTRA_ROLL;
        }

        advanceToNextPlayer();
        return TurnOutcome.MOCK_MOVE_COMPLETED;
    }

    // ============================================================
    // Completed real movements and landing events - Iteration 2
    // ============================================================

    /**
     * Registers a successful player-selected movement.
     *
     * <p>MovementService has already changed the token position. A direct
     * surprise effect is not a player-selected move and is not registered
     * here. The controller must resolve landing events before requesting
     * the next turn outcome.</p>
     *
     * @param game current game
     * @param result completed player-selected move
     */
    public void registerCompletedMovement(Game game, MoveResult result) {
        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(result, "result is required");

        requireOwnedGame(game);
        if (game.isFinished() || game.isReadyToFinish()
                || phase != TurnPhase.WAITING_FOR_SELECTION
                || game.getCurrentRoll() == null) {
            throw new IllegalStateException(
                    "Cannot complete movement without an active selection");
        }

        Move move = result.getMove();
        if (move == null || !getCurrentPlayer().ownsToken(move.getToken())) {
            throw new IllegalArgumentException(
                    "Completed movement must belong to the current player");
        }

        // Record completion at the actual player-selected move boundary.
        // LandingResolver will register completion caused by direct effects.
        if (getCurrentPlayer().isFinished()) {
            game.registerFinishedPlayer(getCurrentPlayer());
        }
        game.clearCurrentRoll();
        phase = TurnPhase.RESOLVING;
    }

    /**
     * Blocks further user rolls and token selections while a landing-event
     * chain awaits input or resolves additional effects.
     */
    public void beginSpecialEvent() {
        if (phase != TurnPhase.RESOLVING
                && phase != TurnPhase.WAITING_FOR_EVENT) {
            throw new IllegalStateException(
                    "Cannot begin landing events outside movement resolution");
        }
        phase = TurnPhase.WAITING_FOR_EVENT;
    }

    /**
     * Decides what happens after the *entire* landing-event chain finishes.
     *
     * <p>Queued special turns take priority over any normal extra roll.
     * The controller must call this only once all pending landing events
     * have been completed by LandingResolver.</p>
     *
     * @param game current game
     * @return EXTRA_ROLL when either kind of roll is available, otherwise
     *         NEXT_PLAYER, or GAME_FINISHED when the game is over.
     *         Use isSpecialTurnActive() to identify the kind of extra roll.
     */
    public TurnOutcome completeSpecialEvents(Game game) {
        requireOwnedGame(game);

        if (phase != TurnPhase.RESOLVING
                && phase != TurnPhase.WAITING_FOR_EVENT) {
            throw new IllegalStateException(
                    "Cannot complete events outside movement resolution");
        }
        if (specialTurnActive) {
            throw new IllegalStateException(
                    "Finish the active special turn before advancing");
        }

        // Final completion takes precedence over both kinds of extra roll.
        // This also handles a direct landing effect that finishes the actor.
        if (!game.isFinished() && getCurrentPlayer().isFinished()) {
            game.registerFinishedPlayer(getCurrentPlayer());
        }
        if (game.isFinished() || game.isReadyToFinish()) {
            markGameFinished(game);
            return TurnOutcome.GAME_FINISHED;
        }

        if (pendingSpecialTurnCount > 0 && !getCurrentPlayer().isFinished()) {
            beginSpecialTurn();
            return TurnOutcome.EXTRA_ROLL;
        }

        // A finished player cannot use pending rolls.
        if (getCurrentPlayer().isFinished()) {
            pendingSpecialTurnCount = 0;
            extraRollPending = false;
        }

        if (extraRollPending) {
            extraRollPending = false;
            phase = TurnPhase.WAITING_FOR_ROLL;
            return TurnOutcome.EXTRA_ROLL;
        }

        advanceToNextPlayer();
        return TurnOutcome.NEXT_PLAYER;
    }

    /**
     * Schedules one skipped *future* turn for a player in this game.
     * Losing a turn also cancels the active player's pending normal
     * extra roll, without discarding already queued special turns.
     */
    public void scheduleSkipNextTurn(Player player) {
        Objects.requireNonNull(player, "player is required");
        requireActiveTurn();

        if (!players.contains(player)) {
            throw new IllegalArgumentException(
                    "Player does not belong to this game");
        }

        player.addSkippedTurn();
        if (player == getCurrentPlayer()) {
            extraRollPending = false;
        }
    }

    // ============================================================
    // Special UltraBoost turns - Iteration 2
    // ============================================================

    /** Adds one special turn even if another special turn is in progress. */
    public void scheduleSpecialTurn() {
        if (phase != TurnPhase.RESOLVING
                && phase != TurnPhase.WAITING_FOR_EVENT) {
            throw new IllegalStateException(
                    "Special turns can be queued only while resolving an event");
        }
        if (pendingSpecialTurnCount == Integer.MAX_VALUE) {
            throw new IllegalStateException("Too many pending special turns");
        }
        pendingSpecialTurnCount++;
    }

    /**
     * Consumes exactly one queued special turn without changing
     * consecutiveSixes or extraRollPending.
     */
    public void beginSpecialTurn() {
        if (specialTurnActive || pendingSpecialTurnCount == 0) {
            throw new IllegalStateException("No special turn is available to begin");
        }
        if (phase != TurnPhase.RESOLVING
                && phase != TurnPhase.WAITING_FOR_EVENT) {
            throw new IllegalStateException(
                    "Cannot begin a special turn before resolving landing events");
        }
        if (getCurrentPlayer().isFinished()) {
            throw new IllegalStateException(
                    "A finished player cannot begin a special turn");
        }

        pendingSpecialTurnCount--;
        specialTurnActive = true;
        phase = TurnPhase.WAITING_FOR_ROLL;
    }

    /**
     * Marks an active special turn as finished after its movement and
     * landing effects resolve. Does not itself advance the active player.
     *
     * For a special roll without a legal move, call only after the
     * resolver has consumed the pending event. The retained roll is then
     * cleared here. This method never advances the player.
     *
     * @param game current game
     */
    public void completeSpecialTurn(Game game) {
        requireOwnedGame(game);

        if (!specialTurnActive
                || (phase != TurnPhase.RESOLVING
                    && phase != TurnPhase.WAITING_FOR_EVENT)
                || (game.getCurrentRoll() != null
                    && (phase != TurnPhase.WAITING_FOR_EVENT
                        || !game.getCurrentRoll().isSpecialRoll()))) {
            throw new IllegalStateException(
                    "Cannot finish a special turn before resolving its movement");
        }

        game.clearCurrentRoll();
        specialTurnActive = false;
    }

    // ============================================================
    // Player progression - Iteration 1 API, extended for skips
    // ============================================================

    /**
     * Advances to the next eligible player.
     *
     * <p>A finished player is ignored. Each pending skipped turn is
     * consumed exactly once when its player's turn is reached. If all
     * unfinished players owe skips, their skipped turns are consumed
     * before another turn is offered.</p>
     */
    public void advanceToNextPlayer() {
        requireActiveTurn();
        if (players.stream().allMatch(Player::isFinished)) {
            throw new IllegalStateException("No unfinished players remain");
        }

        // Each complete scan consumes at least one finite skipped turn,
        // or finds an eligible player. This includes the current player
        // when everyone else's turn is unavailable.
        while (true) {
            for (int offset = 1; offset <= players.size(); offset++) {
                int nextIndex = (currentPlayerIndex + offset) % players.size();
                Player candidate = players.get(nextIndex);

                if (candidate.isFinished() || candidate.consumeSkippedTurn()) {
                    continue;
                }

                currentPlayerIndex = nextIndex;
                resetTurnState();
                return;
            }
        }
    }

    /**
     * Resets only the current-turn state.
     * A player's accumulated future skipped turns are preserved.
     */
    public void resetTurnState() {
        requireActiveTurn();
        consecutiveSixes = 0;
        extraRollPending = false;
        pendingSpecialTurnCount = 0;
        specialTurnActive = false;
        phase = TurnPhase.WAITING_FOR_ROLL;
    }
}
