package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.*;

/** FR-28, FR-30–33: stateful acceptance tests of landing/event coordination. */
class LandingResolverTest {
    private static final class Fixture {
        final MovementService movement = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        final Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.MEDIUM);
        final Game game = new Game(List.of(
                new Player("A", PlayerColor.RED, 0),
                new Player("B", PlayerColor.BLUE, 4)), board, Difficulty.MEDIUM, movement);
        final Token token = game.getPlayers().get(0).getTokens().get(0);
        final LandingResolver resolver;

        Fixture() { this(questionBank()); }
        Fixture(List<Question> questions) {
            QuestionRepository repository = new QuestionRepository() {
                @Override public List<Question> loadAll() { return List.copyOf(questions); }
                @Override public void saveAll(List<Question> items) { throw new UnsupportedOperationException(); }
            };
            QuestionService questionsService = new QuestionService(repository, new Random(4));
            SurpriseService surpriseService = new SurpriseService(new Random(2), movement);
            resolver = new LandingResolver(movement, questionsService, surpriseService);
        }

        MoveResult completedMove;

        void putOn(SquareType type) {
            DiceRollResult roll = new DiceRollResult(Difficulty.MEDIUM, 1, 2);
            for (BoardPath path : board.getCommonPaths()) {
                for (Square square : path.getSquares()) {
                    token.enterCommonPath(square.getPosition());
                    Move move = movement.getLegalMoves(game, roll).stream()
                            .filter(m -> m.getToken() == token)
                            .filter(m -> m.getPath().getDestinationPosition() != null)
                            .filter(m -> board.getSquare(m.getPath().getDestinationPosition())
                                    .getType() == type)
                            .findFirst().orElse(null);
                    if (move != null) {
                        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                                game.getTurnManager().registerRoll(game, roll));
                        completedMove = movement.executeMove(game, move);
                        game.getTurnManager().registerCompletedMovement(game, completedMove);
                        assertEquals(TurnPhase.RESOLVING, game.getTurnManager().getPhase());
                        return;
                    }
                }
            }
            fail("No legal movement to a " + type + " square in MEDIUM");
        }

        LandingResolution resolve() {
            return resolver.resolveMovement(game, completedMove);
        }

    }
    private static List<Question> questionBank() {
        List<Question> bank = new ArrayList<>();
        int id = 1;
        for (Difficulty level : Difficulty.values()) {
            for (int i = 0; i < 10; i++) {
                bank.add(new Question(id++, "Question " + id,
                        List.of("A", "B", "C", "D"), 1, level));
            }
        }
        return bank;
    }

    @Test
    void ordinarySquareDoesNotStartAnEventOrMoveTheToken() {
        Fixture f = new Fixture();
        f.putOn(SquareType.NORMAL);
        BoardPosition before = f.token.getPosition();
        LandingResolution outcome = f.resolve();
        assertEquals(LandingStatus.NO_EVENT, outcome.getStatus());
        assertFalse(f.resolver.hasPendingEvent());
        assertEquals(before, f.token.getPosition());
    }

    @Test
    void questionSquarePausesForExactlyOneAnswerOfTheCorrectDifficulty() {
        Fixture f = new Fixture();
        f.putOn(SquareType.QUESTION);
        Square square = f.board.getSquare(f.token.getPosition());
        BoardPosition before = f.token.getPosition();
        LandingResolution outcome = f.resolve();
        assertEquals(LandingStatus.WAITING_FOR_INPUT, outcome.getStatus());
        assertTrue(f.resolver.hasPendingEvent());
        PendingEvent event = outcome.getPendingEvent();
        assertNotNull(event);
        assertEquals(PendingEventType.QUESTION, event.getEventType());
        assertEquals(square.getQuestionDifficulty(), event.getQuestion().getDifficulty());
        assertEquals(before, f.token.getPosition(), "Displaying question must never move a token");
    }

    @Test
    void validQuestionAnswerResolvesEventAndCannotBeSubmittedTwice() {
        Fixture f = new Fixture();
        f.putOn(SquareType.QUESTION);
        LandingResolution waiting = f.resolve();
        assertEquals(LandingStatus.WAITING_FOR_INPUT, waiting.getStatus());
        int correctIndex = waiting.getPendingEvent().getQuestion().getCorrectOptionIndex();
        LandingResolution done = f.resolver.submitAnswer(f.game, correctIndex);
        assertNotNull(done.getAnswerResult(), "Answer feedback must be returned to the View");
        assertTrue(done.getAnswerResult().isCorrect());
        BoardPosition after = f.token.getPosition();
        assertThrows(RuntimeException.class, () -> f.resolver.submitAnswer(f.game, correctIndex),
                "The same answer cannot be applied twice");
        assertEquals(after, f.token.getPosition());
    }

    @Test
    void wrongAnswerReturnsIncorrectFeedbackAndNegativeDelta() {
        Fixture f = new Fixture();
        f.putOn(SquareType.QUESTION);
        PendingEvent event = f.resolve().getPendingEvent();
        int wrong = (event.getQuestion().getCorrectOptionIndex() + 1) % 4;
        LandingResolution done = f.resolver.submitAnswer(f.game, wrong);
        assertFalse(done.getAnswerResult().isCorrect());
        assertEquals(-switch(event.getQuestion().getDifficulty()) {
            case EASY -> 1; case MEDIUM -> 2; case HARD -> 3;
        }, done.getAnswerResult().getMovementDelta());
    }
    @Test
    void answerWithoutQuestionAndInvalidAnswerCannotMutateGame() {
        Fixture f = new Fixture();
        BoardPosition before = f.token.getPosition();
        assertThrows(RuntimeException.class, () -> f.resolver.submitAnswer(f.game, 0));
        assertEquals(before, f.token.getPosition());

        f.putOn(SquareType.QUESTION);
        f.resolve();
        for (int invalid : new int[]{-1, 4, 999}) {
            BoardPosition current = f.token.getPosition();
            assertThrows(RuntimeException.class, () -> f.resolver.submitAnswer(f.game, invalid));
            assertEquals(current, f.token.getPosition());
            assertTrue(f.resolver.hasPendingEvent(), "Invalid input must not consume the question");
        }
    }

    @Test
    void repeatedLandingRequestDoesNotReplaceAnOpenQuestion() {
        Fixture f = new Fixture();
        f.putOn(SquareType.QUESTION);
        LandingResolution first = f.resolve();
        Question opened = first.getPendingEvent().getQuestion();
        // Implementation may reject duplicate invocation or return the same pending event.
        try {
            LandingResolution second = f.resolve();
            if (second.getPendingEvent() != null) {
                assertSame(opened, second.getPendingEvent().getQuestion());
            }
        } catch (IllegalStateException expected) {
            // A clear rejection also satisfies the no-duplicate contract.
        }
        assertTrue(f.resolver.hasPendingEvent());
        assertEquals(PendingEventType.QUESTION, first.getPendingEvent().getEventType());
        assertSame(first.getPendingEvent(), f.resolver.getPendingEvent().orElseThrow());
    }
    @Test
    void resetDropsPendingEventAndDoesNotMoveAnyToken() {
        Fixture f = new Fixture();
        f.putOn(SquareType.QUESTION);
        BoardPosition before = f.token.getPosition();
        f.resolve();
        assertTrue(f.resolver.hasPendingEvent());
        f.resolver.reset();
        assertFalse(f.resolver.hasPendingEvent());
        assertEquals(before, f.token.getPosition());
        assertThrows(RuntimeException.class, () -> f.resolver.submitAnswer(f.game, 1));
    }

    @Test
    void missingRequiredQuestionLevelDoesNotMoveTokenOrOfferWrongLevel() {
        Fixture f = new Fixture(List.of());
        f.putOn(SquareType.QUESTION);
        BoardPosition before = f.token.getPosition();
        LandingResolution result = f.resolve();
        assertFalse(f.resolver.hasPendingEvent());
        assertNotEquals(LandingStatus.WAITING_FOR_INPUT, result.getStatus());
        assertEquals(before, f.token.getPosition());
        assertFalse(result.getNotices().isEmpty(), "Missing question needs user-visible feedback");
    }

    @Test
    void foreignTokenCannotStartAnEventInAnotherGame() {
        Fixture f = new Fixture();
        Fixture other = new Fixture();
        f.putOn(SquareType.QUESTION);
        BoardPosition before = f.token.getPosition();
        assertThrows(RuntimeException.class, () -> other.resolver.resolveLanding(other.game, f.token));
        assertEquals(before, f.token.getPosition());
        assertFalse(other.resolver.hasPendingEvent());
    }

    @Test
    void unregisteredMovementCannotStartLandingEvent() {
        Fixture f = new Fixture();
        f.token.enterCommonPath(f.board.getStartPosition(PlayerColor.RED));
        DiceRollResult roll = new DiceRollResult(Difficulty.MEDIUM, 1, 2);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                f.game.getTurnManager().registerRoll(f.game, roll));
        Move move = f.movement.getLegalMoves(f.game, roll).stream()
                .filter(m -> m.getToken() == f.token).findFirst().orElseThrow();
        MoveResult result = f.movement.executeMove(f.game, move);
        BoardPosition before = f.token.getPosition();
        assertThrows(IllegalStateException.class,
                () -> f.resolver.resolveMovement(f.game, result));
        assertThrows(IllegalStateException.class,
                () -> f.resolver.resolveLanding(f.game, f.token));
        assertEquals(before, f.token.getPosition());
        assertFalse(f.resolver.hasPendingEvent());
        assertEquals(TurnPhase.WAITING_FOR_SELECTION, f.game.getTurnManager().getPhase());
    }

    @Test
    void nullGameAndTokenCannotOpenAnEvent() {
        Fixture f = new Fixture();
        assertThrows(RuntimeException.class, () -> f.resolver.resolveLanding(null, f.token));
        assertThrows(RuntimeException.class, () -> f.resolver.resolveLanding(f.game, null));
    }
}

