
package Model;

import java.util.Objects;

/**
 * Represents a token movement in the game.
 */
public final class Move {

    private final Token token;
    private final MovePath path;
    private final MoveKind moveKind;

    public Move(Token token, MovePath path, MoveKind moveKind) {
        this.token = Objects.requireNonNull(token, "Token is required");
        this.path = Objects.requireNonNull(path, "Move path is required");
        this.moveKind = Objects.requireNonNull(moveKind, "Move kind is required");
    }

    public Token getToken() {
        return token;
    }

    public MovePath getPath() {
        return path;
    }

    public MoveKind getMoveKind() {
        return moveKind;
    }
}
v