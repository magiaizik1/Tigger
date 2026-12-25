package Controller;

import Model.*;
import Model.BonusContracts.*;
import View.GameView;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** Real engine/controller persistence and UI boundaries; no mutable Game shortcuts. */
class GameControllerBonusTest {
    @TempDir Path root;
    private ExecutorService io;
    private ScheduledExecutorService botExecutor;
    private GameController controller;
    private SavedGameRepository saves;
    private EngineFactory factory;
    private GameView view;
    private BotTurnRunner bots;

    @BeforeEach void configure() throws Exception {
        QuestionRepository repository = new QuestionRepository() {
            public List<Question> loadAll() { return List.of(); }
            public void saveAll(List<Question> questions) { throw new AssertionError("Unexpected edit"); }
        };
        Clock wall = Clock.systemUTC();
        var learning = new LearningAnalyticsService(root.resolve("learning.sqlite"));
        var achievements = new AchievementService(root.resolve("learning.sqlite"), wall);
        saves = new SavedGameRepository(root.resolve("saves"));
        factory = new EngineFactory(repository, wall, System::nanoTime, learning);
        io = Executors.newSingleThreadExecutor();
        botExecutor = Executors.newSingleThreadScheduledExecutor();
        bots = new BotTurnRunner(botExecutor, Map.of(BotLevel.EASY, new EasyBotPolicy()), new Random(7), 100);
        var coordinator = new SessionEventCoordinator(learning, achievements,
                new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC), saves, (id, ranking) -> {}, io);
        edt(() -> {
            var movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
            var questions = new QuestionService(repository, new Random(1));
            var resolver = new LandingResolver(movement, questions, new SurpriseService(new Random(2), movement));
            controller = new GameController(new Dice(), new BoardGenerator(), movement);
            JPanel host = new JPanel();
            view = new GameView(host);
            var events = new QuestionController(resolver, host, () -> 1,
                    result -> {}, result -> {}, pending -> {}, failure -> {}, () -> {});
            controller.setQuestionController(events);
            controller.setGameView(view);
            controller.configureBonus(factory, bots, coordinator, result -> {});
            return null;
        });
    }

    @AfterEach void stop() throws Exception {
        if (bots != null) bots.stop();
        if (controller != null) edt(() -> { view.endGameDisplay(); controller.setGameView(null); return null; });
        if (botExecutor != null) botExecutor.shutdownNow();
        if (io != null) { io.shutdown(); assertTrue(io.awaitTermination(10, TimeUnit.SECONDS)); }
    }

    private SessionSpec spec(PlayerKind first, PlayerKind second) {
        return new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
                new PlayerSpec(UUID.randomUUID(), "Alice", PlayerColor.RED, first,
                        first == PlayerKind.BOT ? BotLevel.EASY : null, List.of(), "default", "default"),
                new PlayerSpec(UUID.randomUUID(), "Bob", PlayerColor.BLUE, second,
                        second == PlayerKind.BOT ? BotLevel.EASY : null, List.of(), "default", "default")));
    }

    @Test void localActionsCommitExactlyOnceAndLeavingPausesAndSaves() throws Exception {
        GameEngine engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        edt(() -> { controller.installBonusGame(engine); return null; });
        await(() -> savedVersion(engine) == 0 && !view.isSavePending());
        edt(() -> {
            assertNull(controller.getGame(), "Bonus flow must not mutate the legacy Game");
            assertEquals(0, controller.bonusSnapshot().version());
            controller.handleDiceRoll();
            assertEquals(1, engine.snapshot().version());
            assertEquals(engine.snapshot().version(), controller.bonusSnapshot().version());
            assertFalse(controller.tryAbandonGame(), "Do not exit before the pause checkpoint is saved");
            assertTrue(engine.snapshot().paused());
            return null;
        });
        long paused = engine.snapshot().version();
        await(() -> savedVersion(engine) == paused && !view.isSavePending());
        edt(() -> { assertTrue(controller.tryAbandonGame()); assertNull(controller.bonusSnapshot()); return null; });
        var restored = new ReplayService(factory, saves).resume(engine.snapshot().gameId());
        assertEquals(engine.snapshot().gameId(), restored.snapshot().gameId());
        assertEquals(paused, restored.snapshot().version());
        assertTrue(restored.snapshot().paused());
        edt(() -> { controller.installBonusGame(restored); return null; });
        await(() -> !view.isSavePending());
        edt(() -> {
            assertEquals(paused, controller.bonusSnapshot().version());
            assertTrue(controller.tryAbandonGame());
            return null;
        });
    }

    @Test void humanCallbacksCannotTakeABotTurnAndBotPublishesOnEdt() throws Exception {
        GameEngine engine = factory.create(spec(PlayerKind.BOT, PlayerKind.HUMAN), 71);
        edt(() -> {
            controller.installBonusGame(engine);
            controller.handleDiceRoll(); // the EDT callback must not impersonate RED
            assertEquals(0, engine.snapshot().version());
            return null;
        });
        await(() -> controller.bonusSnapshot().version() > 0);
        assertTrue(engine.snapshot().version() > 0);
        bots.stop();
    }

    @Test void oldEngineNotificationsCannotReplaceAnInstalledSession() throws Exception {
        GameEngine old = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 15);
        edt(() -> { controller.installBonusGame(old); controller.tryAbandonGame(); return null; });
        await(() -> savedVersion(old) == old.snapshot().version() && !view.isSavePending());
        edt(() -> { assertTrue(controller.tryAbandonGame()); return null; });
        GameEngine next = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 16);
        edt(() -> { controller.installBonusGame(next); return null; });
        var snapshot = old.snapshot();
        assertTrue(old.dispatch(new Command(UUID.randomUUID(), snapshot.version(), null, CommandType.RESUME, null, null)).accepted());
        edt(() -> {
            assertEquals(next.snapshot().gameId(), controller.bonusSnapshot().gameId());
            assertEquals(0, controller.bonusSnapshot().version());
            return null;
        });
    }

    private int savedVersion(GameEngine engine) {
        return saves.load(engine.snapshot().gameId()).map(j -> j.entries().size()).orElse(-1);
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            if (edt(condition::getAsBoolean)) return;
            Thread.sleep(20);
        }
        fail("Timed out waiting for session checkpoint or UI update.");
    }
    static <T> T edt(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}
