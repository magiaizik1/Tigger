package Model;

public class Square {

    private final String pathId;
    private final int index;
    private SquareType type;
    private PlayerColor ownerColor;
    private Difficulty questionDifficulty;

    private boolean frozen;

    public Square(String pathId, int index, SquareType type) {

        if (pathId == null || pathId.isBlank()) {
            throw new IllegalArgumentException("pathId is required");
        }

        if (index < 0) {
            throw new IllegalArgumentException("index must be non-negative");
        }

        if (type == null) {
            throw new IllegalArgumentException("type is required");
        }

        this.pathId = pathId;
        this.index = index;
        this.type = type;
        this.ownerColor = null;
        this.questionDifficulty = null;
        this.frozen = false;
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

        if (frozen) {
            throw new IllegalStateException(
                "Cannot change square type after board generation"
            );
        }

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

        if (type != SquareType.START
                && type != SquareType.ARROW
                && type != SquareType.HOME) {

            this.ownerColor = null;
        }
    }

    public void setOwnerColor(PlayerColor color) {

        if (frozen) {
            throw new IllegalStateException(
                "Cannot change owner color after board generation"
            );
        }

        if (color != null
                && type != SquareType.START
                && type != SquareType.ARROW
                && type != SquareType.HOME) {

            throw new IllegalStateException(
                "Owner color is not allowed for this square type"
            );
        }

        this.ownerColor = color;
    }

    public void setQuestionDifficulty(Difficulty difficulty) {

        if (frozen) {
            throw new IllegalStateException(
                "Cannot change question difficulty after board generation"
            );
        }

        if (difficulty != null && type != SquareType.QUESTION) {
            throw new IllegalStateException(
                "Question difficulty is allowed only for QUESTION squares"
            );
        }

        this.questionDifficulty = difficulty;
    }

    public boolean isSpecial() {
        return type == SquareType.START
                || type == SquareType.SAFE
                || type == SquareType.ARROW
                || type == SquareType.QUESTION
                || type == SquareType.SURPRISE;
    }

    public BoardPosition getPosition() {
        return new BoardPosition(pathId, index);
    }

    void freeze() {
        this.frozen = true;
    }
}