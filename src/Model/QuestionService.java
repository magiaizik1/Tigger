package Model;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * Selects questions by square difficulty and evaluates player answers.
 */
public final class QuestionService {

    private final QuestionRepository repository;
    private final Random random;

    public QuestionService(QuestionRepository repository, Random random) {
        this.repository = Objects.requireNonNull(repository, "Repository is required.");
        this.random = Objects.requireNonNull(random, "Random is required.");
    }

    /**
     * Selects a question from the requested level. An empty result means that
     * the caller should report an unavailable question and finish the event.
     */
    public Optional<Question> selectQuestion(Difficulty difficulty) {
        Objects.requireNonNull(difficulty, "Question difficulty is required.");

        List<Question> candidates = repository.loadAll().stream()
                .filter(question -> question.getDifficulty() == difficulty)
                .toList();

        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(candidates.get(random.nextInt(candidates.size())));
    }

    public QuestionAnswerResult checkAnswer(Question question, int selectedOption) {
        Objects.requireNonNull(question, "Question is required.");

        boolean correct = question.isCorrect(selectedOption);
        int movementDelta = calculateMovementDelta(question.getDifficulty(), correct);

        return new QuestionAnswerResult(correct, movementDelta);
    }

    public int calculateMovementDelta(Difficulty difficulty, boolean correct) {
        int steps = switch (difficulty) {
            case EASY -> 1;
            case MEDIUM -> 2;
            case HARD -> 3;
        };

        return correct ? steps : -steps;
    }

    /**
     * Validates the levels required by the standard board for this difficulty.
     */
    public void validateRepositoryForGame(Difficulty gameDifficulty) {
        Objects.requireNonNull(gameDifficulty, "Game difficulty is required.");

        // According to FR-06–08, Easy has no question squares and both
        // Medium and Hard contain question squares at all three levels.
        EnumSet<Difficulty> requiredLevels = switch (gameDifficulty) {
            case EASY -> EnumSet.noneOf(Difficulty.class);
            case MEDIUM, HARD -> EnumSet.allOf(Difficulty.class);
        };

        validateRequiredLevels(requiredLevels);
    }

    /**
     * Validates the levels actually used by the generated board.
     */
    public void validateRepositoryForGame(Board board) {
        Objects.requireNonNull(board, "Board is required.");

        EnumSet<Difficulty> requiredLevels = EnumSet.noneOf(Difficulty.class);

        for (BoardPath path : board.getCommonPaths()) {
            for (Square square : path.getSquares()) {
                if (square.getType() == SquareType.QUESTION) {
                    requiredLevels.add(square.getQuestionDifficulty());
                }
            }
        }

        validateRequiredLevels(requiredLevels);
    }

    private void validateRequiredLevels(EnumSet<Difficulty> requiredLevels) {
        // A board without question squares can start without reading the bank.
        if (requiredLevels.isEmpty()) {
            return;
        }

        List<Question> questions = repository.loadAll();
        int minimumQuestionCount = 30;

        if (questions.size() < minimumQuestionCount) {
            throw new StorageException(
                    "Question bank must contain at least " + minimumQuestionCount
                            + " questions. Found: " + questions.size());
        }

        EnumSet<Difficulty> missingLevels = requiredLevels.clone();

        for (Question question : questions) {
            missingLevels.remove(question.getDifficulty());
        }

        if (!missingLevels.isEmpty()) {
            throw new StorageException(
                    "Question bank is missing required levels: " + missingLevels);
        }
    }
}