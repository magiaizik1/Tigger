package Model;

// Checks move availability without changing the game state.
public interface MoveAvailability {

    boolean hasLegalMove(Game game, DiceRollResult result);
}