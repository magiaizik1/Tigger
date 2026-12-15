package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestionPersistenceGameplayTest {
    @TempDir Path directory;

    private static List<Question> bank() {
        List<Question> rows = new ArrayList<>();
        for (int id = 1; id <= 30; id++) {
            rows.add(new Question(id, "Original " + id, List.of("A", "B", "C", "D"),
                    1, Difficulty.values()[(id - 1) % 3]));
        }
        return rows;
    }

    private static final class LandingFixture {
        final MovementService movement = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        final Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.MEDIUM);
        final Game game = new Game(List.of(new Player("A", PlayerColor.RED, 0),
                new Player("B", PlayerColor.BLUE, 4)), board, Difficulty.MEDIUM, movement);
        final Token token = game.getCurrentPlayer().getTokens().get(0);
        final LandingResolver resolver;

        LandingFixture(QuestionService questions) {
            resolver = new LandingResolver(movement, questions,
                    new SurpriseService(new Random(2), movement));
        }

        MoveResult moveToQuestion(Difficulty difficulty) {
            DiceRollResult roll = new DiceRollResult(Difficulty.MEDIUM, 1, 2);
            for (BoardPath path : board.getCommonPaths()) {
                for (Square square : path.getSquares()) {
                    token.enterCommonPath(square.getPosition());
                    Move move = movement.getLegalMoves(game, roll).stream()
                            .filter(m -> m.getToken() == token)
                            .filter(m -> m.getPath().getDestinationPosition() != null)
                            .filter(m -> {
                                Square target = board.getSquare(m.getPath().getDestinationPosition());
                                return target.getType() == SquareType.QUESTION
                                        && target.getQuestionDifficulty() == difficulty;
                            }).findFirst().orElse(null);
                    if (move == null) continue;
                    assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                            game.getTurnManager().registerRoll(game, roll));
                    MoveResult completed = movement.executeMove(game, move);
                    game.getTurnManager().registerCompletedMovement(game, completed);
                    assertEquals(TurnPhase.RESOLVING, game.getTurnManager().getPhase());
                    return completed;
                }
            }
            throw new AssertionError("No legal move to question of level " + difficulty);
        }
    }

    private static QuestionService questions(QuestionRepository repository) {
        // Deterministically select the first question in the requested partition.
        return new QuestionService(repository, new Random(1) {
            @Override public int nextInt(int bound) { return 0; }
        });
    }

    @Test void adminEditPersistsAndOnlyNewGameSeesChangedQuestion() throws Exception {
        Path database = directory.resolve("questions.db");
        var repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(bank());

        QuestionService oldQuestions = questions(repository);
        var oldGame = new LandingFixture(oldQuestions);
        oldQuestions.setGameQuestions(oldQuestions.loadValidatedQuestionsForGame(oldGame.board));

        var authentication = auth();
        var session = authentication.authenticate(TEST_PASSWORD.toCharArray()).orElseThrow();
        try {
            var admin = new QuestionAdminService(new SqliteQuestionRepository(database), authentication);
            Question original = admin.getQuestions(session).stream()
                    .filter(q -> q.getId() == 1).findFirst().orElseThrow();
            Question edited = new Question(1, "Edited by administrator",
                    List.of("New A", "New B", "New C", "New D"), 3, Difficulty.EASY);
            admin.updateQuestion(session, original, edited);
        } finally {
            authentication.logout(session);
        }

        var reopened = new SqliteQuestionRepository(database);
        assertEquals("Edited by administrator", reopened.loadAll().get(0).getText());
        assertEquals(30, reopened.loadAll().size());

        var newQuestions = questions(reopened);
        var newGame = new LandingFixture(newQuestions);
        newQuestions.setGameQuestions(newQuestions.loadValidatedQuestionsForGame(newGame.board));

        LandingResolution oldLanding = oldGame.resolver.resolveMovement(oldGame.game,
                oldGame.moveToQuestion(Difficulty.EASY));
        LandingResolution newLanding = newGame.resolver.resolveMovement(newGame.game,
                newGame.moveToQuestion(Difficulty.EASY));
        assertEquals(LandingStatus.WAITING_FOR_INPUT, oldLanding.getStatus());
        assertEquals(LandingStatus.WAITING_FOR_INPUT, newLanding.getStatus());
        Question oldQuestion = oldLanding.getPendingEvent().getQuestion();
        Question newQuestion = newLanding.getPendingEvent().getQuestion();
        assertEquals(1, oldQuestion.getId());
        assertEquals(1, newQuestion.getId());
        assertEquals("Original 1", oldQuestion.getText());
        assertEquals(List.of("A", "B", "C", "D"), oldQuestion.getOptions());
        assertEquals(1, oldQuestion.getCorrectOptionIndex());
        assertEquals("Edited by administrator", newQuestion.getText());
        assertEquals(List.of("New A", "New B", "New C", "New D"), newQuestion.getOptions());
        assertEquals(3, newQuestion.getCorrectOptionIndex());
        assertTrue(newQuestions.checkAnswer(newQuestion, 3).isCorrect());
        assertFalse(oldQuestions.checkAnswer(oldQuestion, 3).isCorrect());
    }

    @Test void readFailureAtQuestionLandingDoesNotApplyBonusOrPenalty() {
        QuestionRepository failing = new QuestionRepository() {
            @Override public List<Question> loadAll() {
                throw new StorageException("Simulated read failure");
            }
            @Override public void saveAll(List<Question> questions) {
                throw new AssertionError("Gameplay must not write questions");
            }
        };
        // Deliberately omit a validated snapshot to exercise the FR-33 fallback.
        var fixture = new LandingFixture(questions(failing));
        MoveResult movement = fixture.moveToQuestion(Difficulty.EASY);
        BoardPosition position = fixture.token.getPosition();
        TokenState state = fixture.token.getState();
        LandingResolution result = fixture.resolver.resolveMovement(fixture.game, movement);
        assertEquals(LandingStatus.CHAIN_COMPLETED, result.getStatus());
        assertFalse(fixture.resolver.hasPendingEvent());
        assertNull(result.getAnswerResult());
        assertTrue(result.getMoveResults().isEmpty());
        assertEquals(position, fixture.token.getPosition());
        assertEquals(state, fixture.token.getState());
        assertTrue(result.getNotices().stream().anyMatch(n -> n.contains("No question bonus or penalty")));
    }
}
