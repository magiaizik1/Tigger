
package Model;

/**
 * Identifies the type of dice roll performed during the game.
 *
 * NORMAL represents a regular turn roll.
 * SPECIAL represents an additional roll triggered by a special event,
 * using the UltraBoost die regardless of the game's difficulty.
 */
public enum RollKind {
    NORMAL,
    SPECIAL
}
