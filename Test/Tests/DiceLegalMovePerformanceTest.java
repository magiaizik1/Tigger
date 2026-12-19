package Tests;

import Controller.GameController;
import Controller.QuestionController;
import Model.*;
import View.GameView;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;

import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** PR-01 integration measurement with real legal moves and a visible Swing window. */
class DiceLegalMovePerformanceTest {
    private static final int SAMPLE_COUNT = 100;
    private static final long LIMIT_NANOS = 1_000_000_000L;

    @Test
    void PR01_atLeast95Of100RollsWithLegalMovesDisplayedWithinOneSecond()
            throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a visible desktop.");

        // Controlled roll inputs, not a mock movement engine: regular 2, multiplier 2.
        Dice dice = new Dice(new Random(8) {
            @Override public int nextInt(int bound) { return 1; }
        });
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        MovementService movement = new MovementService(routes, blocks, new CaptureService());
        List<Question> bank = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            bank.add(new Question(i + 1, "Performance question " + (i + 1),
                    List.of("A", "B", "C", "D"), 0, Difficulty.values()[i % 3]));
        }
        List<Question> snapshot = List.copyOf(bank);
        QuestionRepository repository = new QuestionRepository() {
            @Override public List<Question> loadAll() { return snapshot; }
            @Override public void saveAll(List<Question> questions) {
                throw new AssertionError("Performance test must not write questions");
            }
        };
        QuestionService questions = new QuestionService(repository, new Random(4));
        LandingResolver landings = new LandingResolver(movement, questions,
                new SurpriseService(new Random(5), movement), routes, blocks);
        BoardGenerator generator = new BoardGenerator(new Random(9)) {
            @Override public Board createBoard(Difficulty difficulty) {
                return TestBoards.create(difficulty);
            }
        };
        GameController controller = new GameController(dice, generator, movement);
        AtomicReference<DiceRollResult> rolled = new AtomicReference<>();
        AtomicReference<RuntimeException> eventError = new AtomicReference<>();
        JPanel host = edt(() -> { return new JPanel(); });
        GameView view = edt(() -> new GameView(host) {
            @Override public void showDiceResult(DiceRollResult result) {
                super.showDiceResult(result);
                if (result != null) rolled.set(result);
            }
        });
        GameStatePublisher publisher = new GameStatePublisher();
        JFrame frame = edt(() -> {
            controller.configureIteration2(movement, landings, questions);
            QuestionController events = new QuestionController(landings, host, () -> 3,
                    controller::handleResolutionProduced, controller::handleLandingResolution,
                    controller::handleSpecialSelection, eventError::set, controller::abandonGame);
            controller.setQuestionController(events);
            controller.setGameView(view);
            publisher.addListener(view.getBoardView());
            publisher.addListener(view);
            controller.setStateChangedAction(() -> {
                if (controller.getGame() != null) publisher.publish(controller.getGame());
            });
            JFrame f = new JFrame("PR-01 legal moves");
            f.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            f.setContentPane(view);
            f.setSize(1000, 760);
            f.setVisible(true);
            return f;
        });

        long[] samples = new long[SAMPLE_COUNT];
        int passed = 0;
        try {
            for (int i = 0; i < SAMPLE_COUNT; i++) {
                Difficulty level = Difficulty.values()[i % Difficulty.values().length];
                BoardPosition origin = TestBoards.pos(TestBoards.outer(level), 40);
                BoardPosition target = TestBoards.pos(TestBoards.outer(level), 42);
                // Set up a fresh reproducible legal move outside the measured interval.
                Token mover = edt(() -> {
                    controller.startGame(new GameSettings(List.of(
                            new PlayerConfig("Alice", PlayerColor.RED),
                            new PlayerConfig("Bob", PlayerColor.BLUE)), level));
                    Game game = controller.getGame();
                    assertEquals(SquareType.NORMAL, game.getBoard().getSquare(target).getType());
                    Token token = game.getCurrentPlayer().getTokens().get(0);
                    token.enterCommonPath(origin);
                    publisher.publish(game);
                    view.paintImmediately(view.getVisibleRect());
                    return token;
                });
                rolled.set(null);
                long start = edt(() -> {
                    assertTrue(controller.getGame().getTurnManager().canRoll());
                    JButton roll = button(view, "ROLL DICE");
                    assertTrue(roll.isEnabled());
                    long requestedAt = System.nanoTime();
                    roll.doClick(0);
                    return requestedAt;
                });
                AtomicLong paintedAt = new AtomicLong();
                await(() -> {
                    DiceRollResult result = rolled.get();
                    if (result == null || !view.isShowing()) return false;
                    if (!visibleLabel(view, "Regular die: " + result.getRegularValue())
                            || !visibleLabel(view, "Common: " + result.getCommonPathSteps()
                            + "    Home: " + result.getHomePathSteps())) return false;
                    if (result.getMultiplierValue() != null) {
                        String name = level == Difficulty.MEDIUM ? "Boost" : "UltraBoost";
                        if (!visibleLabel(view, name + ": " + result.getMultiplierValue())) return false;
                    }
                    view.paintImmediately(view.getVisibleRect());
                    paintedAt.set(System.nanoTime());
                    return true;
                });
                long elapsed = paintedAt.get() - start;
                samples[i] = elapsed;
                if (elapsed <= LIMIT_NANOS) passed++;
                // Verify the actual legal selection and movement after timing PR-01.
                edt(() -> {
                    Game game = controller.getGame();
                    assertEquals(2, rolled.get().getRegularValue());
                    assertEquals(TurnPhase.WAITING_FOR_SELECTION, game.getTurnManager().getPhase());
                    assertTrue(movement.getLegalMoves(game, game.getCurrentRoll()).stream()
                            .anyMatch(move -> move.getToken() == mover
                                    && target.equals(move.getPath().getDestinationPosition())));
                    controller.handleTokenSelection(mover.getId());
                    assertEquals(target, mover.getPosition());
                    assertEquals(PlayerColor.BLUE, game.getCurrentPlayer().getColor());
                    assertTrue(game.getTurnManager().canRoll());
                    assertNull(eventError.get());
                });
                System.out.printf(Locale.ROOT, "PR-01 legal roll %d (%s): %.2f ms%n",
                        i + 1, level, elapsed / 1_000_000.0);
            }
            long[] sorted = samples.clone();
            Arrays.sort(sorted);
            System.out.printf(Locale.ROOT,
                    "PR-01 LEGAL: %d/100 within 1000 ms; p95: %.2f ms%n",
                    passed, sorted[94] / 1_000_000.0);
            assertTrue(passed >= 95, "Only " + passed + "/100 within 1000 ms.");
        } finally {
            edt(() -> {
                controller.abandonGame();
                controller.setGameView(null);
                frame.dispose();
            });
        }
    }


    @Test
    void PR01_atLeast95Of100ConsecutiveRollsInOneRealGame() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a visible desktop.");
        Dice dice = new Dice(new Random(20261218));
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        MovementService movement = new MovementService(routes, blocks, new CaptureService());
        // EASY has no questions; production validation must not require a bank.
        QuestionRepository repository = new QuestionRepository() {
            public List<Question> loadAll() { return List.of(); }
            public void saveAll(List<Question> data) { fail("Gameplay cannot write questions"); }
        };
        QuestionService questions = new QuestionService(repository, new Random(4));
        LandingResolver landings = new LandingResolver(movement, questions,
                new SurpriseService(new Random(5), movement), routes, blocks);
        GameController controller = new GameController(dice, new BoardGenerator(new Random(9)), movement);
        AtomicReference<DiceRollResult> displayed = new AtomicReference<>();
        AtomicReference<RuntimeException> eventError = new AtomicReference<>();
        JPanel host = edt(() -> { return new JPanel(); });
        GameView view = edt(() -> new GameView(host) {
            @Override public void showDiceResult(DiceRollResult result) {
                super.showDiceResult(result);
                if (result != null) displayed.set(result);
            }
        });
        GameStatePublisher publisher = new GameStatePublisher();
        JFrame frame = edt(() -> {
            controller.configureIteration2(movement, landings, questions);
            controller.setQuestionController(new QuestionController(landings, host, () -> 3,
                    controller::handleResolutionProduced, controller::handleLandingResolution,
                    controller::handleSpecialSelection, eventError::set, controller::abandonGame));
            controller.setGameView(view);
            publisher.addListener(view.getBoardView());
            publisher.addListener(view);
            controller.setStateChangedAction(() -> {
                if (controller.getGame() != null) publisher.publish(controller.getGame());
            });
            JFrame f = new JFrame("PR-01 consecutive rolls");
            f.setContentPane(view);
            f.setSize(1000, 760);
            f.setVisible(true);
            controller.startGame(new GameSettings(List.of(
                    new PlayerConfig("Alice", PlayerColor.RED),
                    new PlayerConfig("Bob", PlayerColor.BLUE),
                    new PlayerConfig("Carol", PlayerColor.GREEN),
                    new PlayerConfig("Dana", PlayerColor.YELLOW)), Difficulty.EASY));
            return f;
        });
        try {
            Game original = edt(controller::getGame);
            int passed = 0;
            for (int i = 0; i < SAMPLE_COUNT; i++) {
                displayed.set(null);
                await(() -> controller.getGame() == original && original.getTurnManager().canRoll()
                        && button(view, "ROLL DICE").isEnabled());
                long requested = edt(() -> {
                    long start = System.nanoTime();
                    button(view, "ROLL DICE").doClick(0);
                    return start;
                });
                AtomicLong painted = new AtomicLong();
                await(() -> {
                    DiceRollResult result = displayed.get();
                    if (result == null || !visibleLabel(view, "Regular die: " + result.getRegularValue())
                            || !visibleLabel(view, "Common: " + result.getRegularValue()
                                    + "    Home: " + result.getRegularValue())) return false;
                    view.paintImmediately(view.getVisibleRect());
                    painted.set(System.nanoTime());
                    return true;
                });
                if (painted.get() - requested <= LIMIT_NANOS) passed++;
                edt(() -> {
                    if (original.getTurnManager().getPhase() == TurnPhase.WAITING_FOR_SELECTION) {
                        List<Move> legal = movement.getLegalMoves(original, original.getCurrentRoll());
                        assertFalse(legal.isEmpty());
                        controller.handleTokenSelection(legal.getFirst().getToken().getId());
                    }
                    assertNull(eventError.get());
                    assertSame(original, controller.getGame());
                });
            }
            assertTrue(passed >= 95, "Only " + passed + "/100 same-game rolls met PR-01");
        } finally {
            edt(() -> {
                controller.abandonGame();
                controller.setGameView(null);
                frame.dispose();
            });
        }
    }

    private static boolean visibleLabel(GameView view, String text) {
        return find(view, JLabel.class, label -> label.isShowing()
                && text.equals(label.getText())) != null;
    }
}
