
package Model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Holds a player's details and creates the four tokens owned by that player.
 *
 * Iteration 2:
 * Tracks pending skipped turns caused by special game events.
 */
public final class Player {

    public static final int TOKEN_COUNT = 4;

    private final String name;
    private final PlayerColor color;
    private final List<Token> tokens;

    // Iteration 2: Number of future turns this player must skip.
    private int skippedTurnCount;

    public Player(String name, PlayerColor color, int firstTokenId) {
        if (!PlayerConfig.hasVisibleName(name)) {
            throw new IllegalArgumentException("Player name is required");
        }

        // Reserve enough IDs for all four tokens without integer overflow.
        if (firstTokenId < 0
                || firstTokenId > Integer.MAX_VALUE - (TOKEN_COUNT - 1)) {
            throw new IllegalArgumentException("Invalid first token ID");
        }

        this.name = name.strip();
        this.color = Objects.requireNonNull(color, "color is required");

        List<Token> createdTokens = new ArrayList<>(TOKEN_COUNT);

        for (int i = 0; i < TOKEN_COUNT; i++) {
            createdTokens.add(new Token(firstTokenId + i, this));
        }

        this.tokens = List.copyOf(createdTokens);

        // Each new player starts without pending skipped turns.
        this.skippedTurnCount = 0;
    }

    public String getName() {
        return name;
    }

    public PlayerColor getColor() {
        return color;
    }

    public List<Token> getTokens() {
        return tokens;
    }

    // Returns null when this player does not have a token with the requested ID.
    public Token getTokenById(int tokenId) {
        for (Token token : tokens) {
            if (token.getId() == tokenId) {
                return token;
            }
        }

        return null;
    }

    public boolean ownsToken(Token token) {
        // A matching ID alone does not prove that the token belongs to this player.
        return token != null
                && token.getOwner() == this
                && tokens.contains(token);
    }

    public boolean hasTokenOutsideCastle() {
        return tokens.stream().anyMatch(token ->
                token.isOnCommonPath() || token.isOnHomePath());
    }

    public boolean isFinished() {
        return tokens.stream().allMatch(Token::isFinished);
    }

    /**
     * Schedules one additional skipped turn for this player.
     *
     * Called when a special event causes the player to lose
     * a future turn. Multiple events accumulate.
     */
    public void addSkippedTurn() {
        if (skippedTurnCount == Integer.MAX_VALUE) {
            throw new IllegalStateException(
                    "Skipped turn count cannot exceed the maximum value.");
        }

        skippedTurnCount++;
    }

    /**
     * Consumes exactly one pending skipped turn, if available.
     *
     * @return true if a skipped turn was consumed;
     *         false if no skipped turns are pending.
     */
    public boolean consumeSkippedTurn() {
        if (skippedTurnCount == 0) {
            return false;
        }

        skippedTurnCount--;
        return true;
    }
}

