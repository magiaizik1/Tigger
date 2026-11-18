    public void scheduleSkipNextTurn(Player player) {
        Objects.requireNonNull(player, "player is required");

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
     * @param game current game, whose active roll must already be cleared
     */
    public void completeSpecialTurn(Game game) {
        Objects.requireNonNull(game, "game is required");

        if (!specialTurnActive
                || (phase != TurnPhase.RESOLVING
                    && phase != TurnPhase.WAITING_FOR_EVENT)
                || game.getCurrentRoll() != null) {
            throw new IllegalStateException(
                    "Cannot finish a special turn before resolving its movement");
        }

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
        consecutiveSixes = 0;
        extraRollPending = false;
        pendingSpecialTurnCount = 0;
        specialTurnActive = false;
        phase = TurnPhase.WAITING_FOR_ROLL;
    }
}
