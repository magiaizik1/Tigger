package Controller;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class BotTurnRunnerTest {
    @TempDir Path dir;

    private GameEngine game(PlayerKind first, PlayerKind second) {
        var seats = new ArrayList<PlayerSpec>();
        for (int i = 0; i < 2; i++) {
            PlayerKind kind = i == 0 ? first : second;
            seats.add(new PlayerSpec(UUID.randomUUID(), "Player " + i, i == 0 ? PlayerColor.RED : PlayerColor.BLUE,
                    kind, kind == PlayerKind.BOT ? BotLevel.EASY : null, List.of(), "default", "default"));
        }
        var repo = new QuestionRepository() {
            public List<Question> loadAll() {
                List<Question> values = new ArrayList<>();
                for (Difficulty d : Difficulty.values()) for (int j = 0; j < 14; j++)
                    values.add(new Question(values.size()+1, "Fixture " + values.size(),
                            List.of("A","B","C","D"), j%4, d));
                return values;
            }
            public void saveAll(List<Question> q) { throw new AssertionError(); }
        };
        return new EngineFactory(repo, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), () -> 0,
                new LearningAnalyticsService(dir.resolve("bot.db"))).create(new SessionSpec(GameMode.LOCAL,
                Difficulty.HARD, seats), 17);
    }

    private static Command control(GameEngine engine, CommandType type) {
        return new Command(UUID.randomUUID(), engine.snapshot().version(), null, type, null, null);
    }
    private static void await(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(5, TimeUnit.SECONDS), "Expected scheduled computer action");
    }

    @Test void botActsAutomaticallyAndHumanTurnDoesNot() throws Exception {
        var engine = game(PlayerKind.BOT, PlayerKind.HUMAN);
        var executor = Executors.newSingleThreadScheduledExecutor();
        var runner = new BotTurnRunner(executor, Map.of(BotLevel.EASY, new EasyBotPolicy()), new Random(1), 0);
        CountDownLatch action = new CountDownLatch(1);
        engine.addListener(r -> action.countDown());
        try {
            runner.start(engine);
            runner.start(engine);
            await(action);
            assertTrue(engine.snapshot().version() > 0);
        } finally { runner.stop(); executor.shutdownNow(); }
    }

    @Test void pausePreventsSchedulingAndResumeRestartsBot() throws Exception {
        var engine = game(PlayerKind.BOT, PlayerKind.BOT);
        engine.dispatch(control(engine, CommandType.PAUSE));
        var executor = Executors.newSingleThreadScheduledExecutor();
        var runner = new BotTurnRunner(executor, Map.of(), new Random(2), 0);
        CountDownLatch action = new CountDownLatch(1);
        engine.addListener(r -> { if (r.snapshot().version() > 2) action.countDown(); });
        try {
            runner.start(engine);
            assertFalse(action.await(120, TimeUnit.MILLISECONDS));
            assertEquals(1, engine.snapshot().version());
            engine.dispatch(control(engine, CommandType.RESUME));
            await(action);
        } finally { runner.stop(); executor.shutdownNow(); }
    }

    @Test void stopCancelsScheduledAction() throws Exception {
        var engine = game(PlayerKind.BOT, PlayerKind.BOT);
        var executor = Executors.newSingleThreadScheduledExecutor();
        var runner = new BotTurnRunner(executor, Map.of(), new Random(2), 150);
        CountDownLatch action = new CountDownLatch(1);
        engine.addListener(r -> action.countDown());
        try {
            runner.start(engine);
            runner.stop();
            assertFalse(runner.isRunning());
            assertFalse(action.await(400, TimeUnit.MILLISECONDS));
            assertEquals(0, engine.snapshot().version());
        } finally { runner.stop(); executor.shutdownNow(); }
    }

    @Test void illegalPolicyProposalFallsBackToLegalAction() throws Exception {
        var engine = game(PlayerKind.BOT, PlayerKind.HUMAN);
        var executor = Executors.newSingleThreadScheduledExecutor();
        BotPolicy illegal = (state, actor, random) -> new Command(UUID.randomUUID(), state.version(),
                actor, CommandType.ANSWER, 0, null);
        var runner = new BotTurnRunner(executor, Map.of(BotLevel.EASY, illegal), new Random(3), 0);
        CountDownLatch action = new CountDownLatch(1);
        engine.addListener(r -> action.countDown());
        try { runner.start(engine); await(action); assertTrue(engine.snapshot().version() >= 1); }
        finally { runner.stop(); executor.shutdownNow(); }
    }

    @Test void switchingSessionCancelsOldBotTask() throws Exception {
        var first = game(PlayerKind.BOT, PlayerKind.BOT);
        var second = game(PlayerKind.HUMAN, PlayerKind.HUMAN);
        var executor = Executors.newSingleThreadScheduledExecutor();
        var runner = new BotTurnRunner(executor, Map.of(), new Random(2), 150);
        var action = new CountDownLatch(1);
        first.addListener(r -> action.countDown());
        try {
            runner.start(first);
            runner.start(second);
            assertFalse(action.await(400, TimeUnit.MILLISECONDS));
            assertEquals(0, first.snapshot().version());
            assertEquals(0, second.snapshot().version());
        } finally { runner.stop(); executor.shutdownNow(); }
    }
}
