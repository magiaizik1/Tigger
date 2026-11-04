package Model;

import java.util.List;
import java.util.Objects;

// Manages player order and the state of the current turn.
public final class TurnManager {

    private final List<Player> players;
    private final MoveAvailability moveAvailability;

    private int currentPlayerIndex;
    private int consecutiveSixes;
    private TurnPhase phase;
    private boolean extraRollPending;

    public TurnManager(
            List<Player> players,
            MoveAvailability moveAvailability) {

        Objects.requireNonNull(players, "players is required");

        if (players.size() < 2 || players.size() > 4) {
            throw new IllegalArgumentException(
                    "A game requires 2 to 4 players");
        }

        this.players = List.copyOf(players);
        this.moveAvailability = Objects.requireNonNull(
                moveAvailability, "moveAvailability is required");

        resetTurnState();
    }

    public Player getCurrentPlayer() {
        return players.get(currentPlayerIndex);
    }

    public TurnPhase getPhase() {
        return phase;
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

    public TurnOutcome registerRoll(
            Game game,
            DiceRollResult result) {

        Objects.requireNonNull(game, "game is required");
        Objects.requireNonNull(result, "result is required");

        if (!canRoll()) {
            throw new IllegalStateException(
                    "Cannot roll outside an active roll phase");
        }

        boolean six = result.isSix();
        consecutiveSixes = six ? consecutiveSixes + 1 : 0;

        // Cancel the third consecutive six and advance exactly once.
        if (consecutiveSixes == 3) {
            game.clearCurrentRoll();
            advanceToNextPlayer();
            return TurnOutcome.THIRD_SIX_CANCELLED;
        }

        game.setCurrentRoll(result);
        extraRollPending = six;

        // Minimum selection rules for the iteration 1 mock.
        boolean hasSelectableToken = getCurrentPlayer().getTokens()
                .stream()
                .anyMatch(token ->
                        !token.isFinished()
                        && (!token.isInCastle()
                            || result.canExitCastle()));

        boolean selectable =
                moveAvailability.hasLegalMove(game, result)
                && hasSelectableToken;

        if (selectable) {
            phase = TurnPhase.WAITING_FOR_SELECTION;
            return TurnOutcome.WAIT_FOR_SELECTION;
        }

        game.clearCurrentRoll();

        if (extraRollPending) {
            extraRollPending = false;
            phase = TurnPhase.WAITING_FOR_ROLL;
            return TurnOutcome.EXTRA_ROLL;
        }

        advanceToNextPlayer();
        return TurnOutcome.NEXT_PLAYER;
    }

    public boolean canSelectToken(Game game, Token token) {
        Objects.requireNonNull(game, "game is required");

        if (phase != TurnPhase.WAITING_FOR_SELECTION) {
            return false;
        }

        if (token == null || token.isFinished()) {
            return false;
        }

        if (!getCurrentPlayer().ownsToken(token)) {
            return false;
        }

        DiceRollResult roll = game.getCurrentRoll();

        if (roll == null) {
            return false;
        }

        return !token.isInCastle() || roll.canExitCastle();
    }

    // The controller must approve the selected token before this call.
    public TurnOutcome completeMockMove(Game game) {
        Objects.requireNonNull(game, "game is required");

        if (phase != TurnPhase.WAITING_FOR_SELECTION
                || game.getCurrentRoll() == null) {
            throw new IllegalStateException(
                    "Cannot complete a mock move without an active selection");
        }

        phase = TurnPhase.RESOLVING;

        // Mock completion does not move or change any token.
        game.clearCurrentRoll();

        if (extraRollPending) {
            extraRollPending = false;
            phase = TurnPhase.WAITING_FOR_ROLL;

            // Preserve the sixes count during the same player's turn.
            return TurnOutcome.EXTRA_ROLL;
        }

        advanceToNextPlayer();
        return TurnOutcome.MOCK_MOVE_COMPLETED;
    }

    public void advanceToNextPlayer() {
        // Search at most one full cycle, including the current player.
        for (int offset = 1; offset <= players.size(); offset++) {
            int nextIndex =
                    (currentPlayerIndex + offset) % players.size();

            if (!players.get(nextIndex).isFinished()) {
                currentPlayerIndex = nextIndex;
                resetTurnState();
                return;
            }
        }

        throw new IllegalStateException(
                "No unfinished players remain");
    }

    public void resetTurnState() {
        consecutiveSixes = 0;
        extraRollPending = false;
        phase = TurnPhase.WAITING_FOR_ROLL;
    }
}