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