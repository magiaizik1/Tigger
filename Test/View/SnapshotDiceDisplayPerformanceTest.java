package View;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the snapshot game screen actually used by the packaged desktop app.
 * Each difficulty gets its own 100 accepted turn rolls and actual dice label
 * verification, including throws which immediately pass the turn. */
class SnapshotDiceDisplayPerformanceTest {
    @TempDir Path storage;

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void hundredAuthoritativeRollsReachGameView(Difficulty difficulty) throws Exception {
        List<Question> bank = new ArrayList<>();
        for (Difficulty level : Difficulty.values()) {
            for (int i = 0; i < 14; i++) {
                int id = bank.size() + 1;
                bank.add(new Question(id, "Question " + id, List.of("A", "B", "C", "D"), 0, level));
            }
        }
        QuestionRepository repository = new QuestionRepository() {
            @Override public List<Question> loadAll() { return bank; }
            @Override public void saveAll(List<Question> questions) { throw new AssertionError(); }
        };
        var factory = new EngineFactory(repository, Clock.systemUTC(), System::nanoTime,
                new LearningAnalyticsService(storage.resolve("learning.sqlite")));
        var spec = new SessionSpec(GameMode.LOCAL, difficulty, List.of(
                seat("Alice", PlayerColor.RED), seat("Bob", PlayerColor.BLUE)));
        boolean headless = GraphicsEnvironment.isHeadless();
        var view = edt(GameView::new);
        JFrame window = headless ? null : edt(() -> {
            JFrame frame = new JFrame("PR-01 snapshot game");
            frame.setContentPane(view);
            frame.setSize(1200, 850);
            frame.setVisible(true);
            return frame;
        });
        var buffer = headless ? new BufferedImage(1200, 850, BufferedImage.TYPE_INT_RGB) : null;
        int passed = 0, noMove = 0;
        try {
            GameEngine engine = factory.create(spec, 73);
            render(view, engine.snapshot(), List.of(), window);
            for (int i = 0; i < 100;) {
                if (engine.snapshot().phase() == TurnPhase.GAME_FINISHED) {
                    engine = factory.create(spec, 73L + i);
                    render(view, engine.snapshot(), List.of(), window);
                }
                GameEngine session = engine;
                GameSnapshot before = session.snapshot();
                CommandType type = next(before);
                Integer value = switch (type) {
                    case SELECT_TOKEN -> before.legalMoves().getFirst().tokenId();
                    case SELECT_OPPONENT_TOKEN -> before.pending().eligibleTokenIds().getFirst();
                    case ANSWER -> 0;
                    default -> null;
                };
                PlayerColor target = type == CommandType.SELECT_OPPONENT
                        ? before.pending().opponents().getFirst() : null;
                PlayerColor actor = before.pending() == null ? before.activePlayer() : before.pending().actor();
                Command command = new Command(UUID.randomUUID(), before.version(), actor, type, value, target);
                if (type != CommandType.ROLL && type != CommandType.SPECIAL_ROLL) {
                    // The event controls are owned by the question controller;
                    // advance them through the actual engine without simulating rules.
                    Result result = session.dispatch(command);
                    assertTrue(result.accepted(), result.message());
                    render(view, result.snapshot(), result.events(), window);
                    continue;
                }
                record Measured(Result result, long nanos) {}
                Measured measured = edt(() -> {
                    var accepted = new java.util.concurrent.atomic.AtomicReference<Result>();
                    view.setRollAction(() -> {
                        Result result = session.dispatch(command);
                        accepted.set(result);
                        view.renderSnapshot(result.snapshot(), result.events());
                    });
                    JButton roll = findButton(view, type == CommandType.ROLL ? "ROLL DICE" : "ROLL ULTRABOOST");
                    assertTrue(roll.isEnabled());
                    long start = System.nanoTime();
                    roll.doClick(0);
                    Result result = accepted.get();
                    assertNotNull(result);
                    assertTrue(result.accepted(), result.message());
                    layout(view, window);
                    LastRollDto evidence = result.snapshot().lastRoll();
                    assertNotNull(evidence);
                    assertEquals(command.type(), evidence.commandType());
                    assertTrue(result.events().stream().anyMatch(event -> event.kind() == EventKind.DICE
                            && event.eventId().equals(evidence.eventId())));
                    assertDiceValues(view, evidence);
                    if (window != null) view.paintImmediately(view.getVisibleRect());
                    else {
                        Graphics2D graphics = buffer.createGraphics();
                        try { view.printAll(graphics); } finally { graphics.dispose(); }
                    }
                    return new Measured(result, System.nanoTime() - start);
                });
                if (measured.nanos() <= 1_000_000_000L) passed++;
                if (measured.result().snapshot().roll() == null) noMove++;
                i++;
            }
            assertTrue(noMove > 0, "Exercise the regression when movement is unavailable");
            System.out.printf("PR-01 %s %s: %d/100 <= 1000 ms; %d rolls cleared from legal state%n",
                    difficulty, headless ? "offscreen (not physical display)" : "visible window", passed, noMove);
            assertTrue(passed >= 95, "Only " + passed + " of 100 in time for " + difficulty);
        } finally {
            edt(() -> {
                view.endGameDisplay();
                view.setVisible(false);
                if (window != null) window.dispose();
                return null;
            });
        }
    }

    private static PlayerSpec seat(String name, PlayerColor color) {
        return new PlayerSpec(UUID.randomUUID(),name,color,PlayerKind.HUMAN,null,List.of(),"default","default");
    }

    private static CommandType next(GameSnapshot state) {
        for (CommandType type : List.of(CommandType.ACK, CommandType.ANSWER,
                CommandType.SELECT_OPPONENT, CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN,
                CommandType.SELECT_TOKEN, CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
            if (state.allowedCommands().contains(type)) return type;
        }
        throw new AssertionError("No progress at " + state.version());
    }

    private static void render(GameView view, GameSnapshot state, List<GameEvent> events, JFrame window) throws Exception {
        edt(() -> { view.renderSnapshot(state, events); layout(view, window); return null; });
    }

    private static void layout(GameView view, JFrame window) {
        if (window != null) window.validate();
        else {
            view.setSize(1200,850);
            layoutTree(view);
            layoutTree(view);
        }
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) if (child instanceof Container nested) layoutTree(nested);
    }

    private static void assertDiceValues(GameView view, LastRollDto evidence) {
        RollDto roll = evidence.roll();
        assertVisible(view, "Regular die: " + roll.regular());
        assertVisible(view, "Common path: " + roll.commonSteps());
        assertVisible(view, "Home path: " + roll.homeSteps());
        if (roll.multiplier() != null) {
            String name = roll.kind() == RollKind.SPECIAL || evidence.diceDifficulty() == Difficulty.HARD
                    ? "UltraBoost" : "Boost";
            assertVisible(view, name + ": " + roll.multiplier());
        }
    }

    private static void assertVisible(Container root, String text) {
        JLabel label = findLabel(root, text);
        assertNotNull(label, text);
        assertTrue(label.getWidth() > 0 && label.getHeight() > 0, "Not laid out: " + text);
        for (Component c = label; c != root; c = c.getParent())
            assertTrue(c.isVisible(), "Hidden dice result: " + text);
        assertFalse(label.getVisibleRect().isEmpty(), "Clipped dice result: " + text);
    }

    private static JLabel findLabel(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JLabel label && text.equals(label.getText())) return label;
            if (c instanceof Container nested) {
                JLabel found = findLabel(nested,text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton button && text.equals(button.getText())) return button;
            if (c instanceof Container nested) {
                JButton found = findButton(nested,text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T> T edt(java.util.concurrent.Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
