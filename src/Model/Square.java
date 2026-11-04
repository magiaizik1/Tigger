package Model;

public class Square {

    String pathId;
    int index;
    SquareType type;
    PlayerColor ownerColor;
    Difficulty questionDifficulty;

    public Square(String pathId, int index, SquareType type) {

        if (pathId == null || pathId.isBlank()) {
            throw new IllegalArgumentException("pathId is required");
        }

        if (index < 0) {
            throw new IllegalArgumentException(
                "index must be non-negative"
            );
        }

        if (type == null) {
            throw new IllegalArgumentException("type is required");
        }

        this.pathId = pathId;
        this.index = index;
        this.type = type;
        this.ownerColor = null;
        this.questionDifficulty = null;
    }

    public String getPathId() {
        return pathId;
    }

    public int getIndex() {
        return index;
    }

    public SquareType getType() {
        return type;
    }

    public PlayerColor getOwnerColor() {
        return ownerColor;
    }

    public Difficulty getQuestionDifficulty() {
        return questionDifficulty;
    }

    public void setType(SquareType type) {

        if (type == null) {
            throw new IllegalArgumentException("type is required");
        }

        if ((this.type == SquareType.START
                || this.type == SquareType.ARROW
                || this.type == SquareType.HOME)
                && this.type != type) {

            throw new IllegalStateException(
                "Cannot replace a fixed square"
            );
        }

        this.type = type;

        if (type != SquareType.QUESTION) {
            this.questionDifficulty = null;
        }
    }

    public void setOwnerColor(PlayerColor color) {
        this.ownerColor = color;
    }

    public void setQuestionDifficulty(Difficulty difficulty) {

        if (difficulty != null && type != SquareType.QUESTION) {
            throw new IllegalStateException(
                "Question difficulty is allowed only for QUESTION squares"
            );
        }

        this.questionDifficulty = difficulty;
    }

    public boolean isSpecial() {
        return type != SquareType.NORMAL;
    }

    public BoardPosition getPosition() {
        return new BoardPosition(pathId, index);
    }
}