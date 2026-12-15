package Model;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * Selects questions by square difficulty and evaluates player answers.
 * An active game uses an immutable snapshot of the question repository.
 */
public final class QuestionService {

    private static final int MINIMUM_QUESTION_COUNT = QuestionBankImpact.MINIMUM_QUESTION_COUNT;

    private final QuestionRepository repository;
    private final Random random;

    private volatile List<Question> gameQuestions;

    public QuestionService(QuestionRepository repository, Random random) {
        this.repository = Objects.requireNonNull(
                repository, "Repository is required.");

        this.random = Objects.requireNonNull(
                random, "Random is required.");
    }

    /**
     * Loads and validates the questions required by the generated board.
     * Does not modify the active game snapshot.
     *
     * This method should be called outside the Swing EDT.
     */
    public List<Question> loadValidatedQuestionsForGame(Board board) {
        Objects.requireNonNull(board, "Board is required.");

        return loadValidatedQuestions(getRequiredLevels(board));
    }

    /**
     * Installs an immutable snapshot for the active game.
     */
    public void setGameQuestions(List<Question> snapshot) {
        Objects.requireNonNull(snapshot, "Question snapshot is required.");

        this.gameQuestions = List.copyOf(snapshot);
    }

    /**
     * Releases the snapshot when leaving the active game.
     */
    public void clearGameQuestions() {
        this.gameQuestions = null;
    }

    /**
     * Selects a question from the requested difficulty.
     * During an active game, selection uses only the game snapshot.
     */
    public Optional<Question> selectQuestion(Difficulty difficulty) {
        Objects.requireNonNull(
                difficulty, "Question difficulty is required.");

        List<Question> snapshot = gameQuestions;

        // Preserve compatibility with existing callers and tests
        // that select questions without starting a game.
        List<Question> questions = snapshot != null
                ? snapshot
                : repository.loadAll();

        List<Question> candidates = questions.stream()
                .filter(question ->
                        question.getDifficulty() == difficulty)
                .toList();

        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(
                candidates.get(random.nextInt(candidates.size())));
    }

    public QuestionAnswerResult checkAnswer(
            Question question, int selectedOption) {

        Objects.requireNonNull(question, "Question is required.");

        boolean correct = question.isCorrect(selectedOption);

        int movementDelta = calculateMovementDelta(
                question.getDifficulty(), correct);

        return new QuestionAnswerResult(correct, movementDelta);
    }

    public int calculateMovementDelta(
            Difficulty difficulty, boolean correct) {

        int steps = switch (difficulty) {
            case EASY -> 1;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        return correct ? steps : -steps;
    }

    /**
     * Validates the levels required by the standard board.
     */
    public void validateRepositoryForGame(Difficulty gameDifficulty) {
        Objects.requireNonNull(
                gameDifficulty, "Game difficulty is required.");

        EnumSet<Difficulty> requiredLevels = switch (gameDifficulty) {
            case EASY -> EnumSet.noneOf(Difficulty.class);
            case MEDIUM, HARD -> EnumSet.allOf(Difficulty.class);
        };

        loadValidatedQuestions(requiredLevels);
    }

    /**
     * Validates the levels actually used by the generated board.
     */
    public void validateRepositoryForGame(Board board) {
        loadValidatedQuestionsForGame(board);
    }

    private EnumSet<Difficulty> getRequiredLevels(Board board) {

        EnumSet<Difficulty> requiredLevels =
                EnumSet.noneOf(Difficulty.class);

        for (BoardPath path : board.getCommonPaths()) {
            for (Square square : path.getSquares()) {

                if (square.getType() == SquareType.QUESTION) {
                    requiredLevels.add(
                            square.getQuestionDifficulty());
                }
            }
        }

        return requiredLevels;
    }

    private List<Question> loadValidatedQuestions(
            EnumSet<Difficulty> requiredLevels) {

        // A board without question squares does not need the repository.
        if (requiredLevels.isEmpty()) {
            return List.of();
        }

        List<Question> questions = List.copyOf(repository.loadAll());

        if (questions.size() < MINIMUM_QUESTION_COUNT) {
            throw new StorageException(
                    "Question bank must contain at least "
                            + MINIMUM_QUESTION_COUNT
                            + " questions. Found: "
                            + questions.size());
        }

        EnumSet<Difficulty> missingLevels = requiredLevels.clone();

        for (Question question : questions) {
            missingLevels.remove(question.getDifficulty());
        }

        if (!missingLevels.isEmpty()) {
            throw new StorageException(
                    "Question bank is missing required levels: "
                            + missingLevels);
        }

        return questions;
    }
}