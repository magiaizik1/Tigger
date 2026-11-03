package Model;

import java.util.Objects;

// Keeps token state and position consistent; game logic decides whether a move is legal.
public final class Token {
    private final int id;
    private final Player owner;
    private TokenState state = TokenState.CASTLE;

    // Castle and finished tokens have no position on a board path.
    private BoardPosition position;

    public Token(int id, Player owner) {
        if (id < 0) {
            throw new IllegalArgumentException("Token ID must be non-negative");
        }

        this.id = id;
        this.owner = Objects.requireNonNull(owner, "owner is required");
    }

    public int getId() {
        return id;
    }

    public Player getOwner() {
        return owner;
    }

    public TokenState getState() {
        return state;
    }

    public BoardPosition getPosition() {
        return position;
    }

    public boolean isInCastle() {
        return state == TokenState.CASTLE;
    }

    public boolean isOnCommonPath() {
        return state == TokenState.COMMON_PATH;
    }

    public boolean isOnHomePath() {
        return state == TokenState.HOME_PATH;
    }

    public boolean isFinished() {
        return state == TokenState.FINISHED;
    }

    public void enterCommonPath(BoardPosition position) {
        Objects.requireNonNull(position, "position is required");

        if (!position.pathId().startsWith("COMMON_")) {
            throw new IllegalArgumentException("Expected a common path");
        }

        this.position = position;
        this.state = TokenState.COMMON_PATH;
    }

    public void enterHomePath(BoardPosition position) {
        Objects.requireNonNull(position, "position is required");

        if (!position.pathId().equals("HOME_" + owner.getColor().name())) {
            throw new IllegalArgumentException("Home path must belong to the owner");
        }

        this.position = position;
        this.state = TokenState.HOME_PATH;
    }

    public void returnToCastle() {
        this.position = null;
        this.state = TokenState.CASTLE;
    }

    public void finish() {
        this.position = null;
        this.state = TokenState.FINISHED;
    }
}