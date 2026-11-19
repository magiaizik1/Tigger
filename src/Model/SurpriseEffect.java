package Model;

/**
 * Defines the behavior of a surprise-square effect.
 *
 * Each implementation applies one type of surprise and returns
 * its result to the caller.
 */
@FunctionalInterface
public interface SurpriseEffect {

    /**
     * Applies the surprise effect to the given game and token.
     *
     * @param game the current game
     * @param sourceToken the token that landed on the surprise square
     * @return the result of applying the effect
     */
    SurpriseResult apply(Game game, Token sourceToken);
}