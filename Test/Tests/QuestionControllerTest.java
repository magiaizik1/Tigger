package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import Controller.QuestionController;
import Model.*;
import View.QuestionView;

/** Functional tests of the current QuestionController contract via its public UI. */
class QuestionControllerTest {

    private static final class Fixture {
        final MovementService movement = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        final Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.MEDIUM);
        final Player red = new Player("Red", PlayerColor.RED, 1);
        final Player blue = new Player("Blue", PlayerColor.BLUE, 5);
        final Game game = new Game(List.of(red, blue), board, Difficulty.MEDIUM, movement);
        final Token token = red.getTokens().get(0);
        final JPanel host = new JPanel();
        final AtomicInteger published = new AtomicInteger();
        final AtomicInteger chainCompleted = new AtomicInteger();
        final AtomicInteger errors = new AtomicInteger();
        final LandingResolver resolver;
        final QuestionController controller;

        Fixture() {
            List<Question> questions = new ArrayList<>();
            int id = 1;
            for (Difficulty difficulty : Difficulty.values()) {
                for (int i = 0; i < 10; i++) {
                    questions.add(new Question(id++, "Question", List.of("A", "B", "C", "D"),
                            1, difficulty));
                }
            }
            QuestionRepository repository = new QuestionRepository() {
                @Override public List<Question> loadAll() { return List.copyOf(questions); }
                @Override public void saveAll(List<Question> items) {
                    throw new UnsupportedOperationException();
                }
            };
            resolver = new LandingResolver(movement,
                    new QuestionService(repository, new Random(4)),
                    new SurpriseService(new Random(2), movement));
            controller = new QuestionController(
                    resolver, host, () -> 3,
                    resolution -> published.incrementAndGet(),
                    resolution -> chainCompleted.incrementAndGet(),
                    event -> {},
                    failure -> errors.incrementAndGet(),
                    () -> {});
        }

        QuestionView showQuestion() {
            // Establish a genuine RESOLVING turn before opening a landing event.
            token.enterCommonPath(board.getStartPosition(PlayerColor.RED));
            DiceRollResult roll = new DiceRollResult(Difficulty.MEDIUM, 1, 2);
            assertEquals(TurnOutcome.WAIT_FOR_SELECTION,
                    game.getTurnManager().registerRoll(game, roll));
            Move move = movement.getLegalMoves(game, game.getCurrentRoll()).stream()
                    .filter(item -> item.getToken() == token)
                    .findFirst().orElseThrow();
            MoveResult result = movement.executeMove(game, move);
            game.getTurnManager().registerCompletedMovement(game, result);

            // Arrange a question landing without relying on a particular random layout index.
            BoardPosition question = board.getCommonPaths().stream()
                    .flatMap(path -> path.getSquares().stream())
                    .filter(square -> square.getType() == SquareType.QUESTION)
                    .map(Square::getPosition)
                    .findFirst().orElseThrow();
            token.enterCommonPath(question);
            LandingResolution waiting = resolver.resolveLanding(game, token);
            assertEquals(LandingStatus.WAITING_FOR_INPUT, waiting.getStatus());
            controller.present(game, waiting);
            assertEquals(1, host.getComponentCount());
            return (QuestionView) host.getComponent(0);
        }
    }

    private static List<JButton> buttons(Container container) {
        List<JButton> found = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (child instanceof JButton button) found.add(button);
            if (child instanceof Container nested) found.addAll(buttons(nested));
        }
        return found;
    }

    private static JButton button(QuestionView view, String text) {
        return buttons(view).stream()
                .filter(candidate -> text.equals(candidate.getText()))
                .findFirst().orElseThrow();
    }

    @Test
    void selectingAnAnswerAppliesItOnlyOnceAndWaitsForFeedbackAcknowledgement()
            throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Fixture f = new Fixture();
            QuestionView view = f.showQuestion();
            assertEquals(1, f.published.get());
            JButton answer = button(view, "B");
            assertTrue(answer.isEnabled());
            answer.doClick();
            assertFalse(answer.isEnabled());
            assertEquals(2, f.published.get());
            assertEquals(0, f.chainCompleted.get(),
                    "Feedback must be acknowledged before completing the chain");
            LandingResolution result = f.resolver.getCurrentResolution(f.game).orElseThrow();
            assertNotNull(result.getAnswerResult());
            assertTrue(result.getAnswerResult().isCorrect());
            answer.doClick();
            assertSame(result, f.resolver.getCurrentResolution(f.game).orElseThrow(),
                    "A duplicate click must not create another resolution");
            assertEquals(2, f.published.get());
            assertEquals(0, f.errors.get());
        });
    }

    @Test
    void resetInvalidatesButtonsBelongingToThePreviousGame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Fixture f = new Fixture();
            QuestionView oldView = f.showQuestion();
            JButton oldAnswer = button(oldView, "B");
            f.controller.reset();
            assertEquals(0, f.host.getComponentCount());
            oldAnswer.doClick();
            assertEquals(1, f.published.get());
            assertEquals(0, f.chainCompleted.get());
            assertEquals(0, f.errors.get());
        });
    }

    @Test
    void onlyTheFourPresentedOptionsAreAnswerChoices() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Fixture f = new Fixture();
            QuestionView view = f.showQuestion();
            for (String answer : List.of("A", "B", "C", "D")) {
                assertTrue(button(view, answer).isEnabled());
            }
            assertFalse(button(view, "Continue").isVisible(),
                    "Continue must be unavailable before answering");
            assertEquals(1, f.published.get());
            assertEquals(0, f.errors.get());
        });
    }
}
