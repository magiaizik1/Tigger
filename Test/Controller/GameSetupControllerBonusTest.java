package Controller;

import Model.*;
import Model.BonusContracts.*;
import View.GameSetupView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** A real background setup must preserve full seat DTOs and ignore cancelled preparation. */
class GameSetupControllerBonusTest {
    @TempDir Path root;

    @Test void capturedSessionSpecPreservesBotLevelProfileAndRankedTopics() throws Exception {
        var human = new PlayerSpec(UUID.randomUUID(), "Human", PlayerColor.RED, PlayerKind.HUMAN, null,
                List.of(TopicId.REVIEWS, TopicId.UI_DESIGN), "fox", "ring");
        var bot = new PlayerSpec(UUID.randomUUID(), "Computer", PlayerColor.BLUE, PlayerKind.BOT, BotLevel.HARD,
                List.of(), "default", "default");
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(human, bot));
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var providers = new Main.DesktopBonus(questions, history, CourseCorpus.loadBundled(), root);
        var controller = createController(providers, questions);
        AtomicInteger navigation = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        try {
            GameControllerBonusTest.edt(() -> {
                // A valid SessionSpec must not be flattened into the old GameSettings path.
                GameSetupView setup = new GameSetupView() {
                    @Override public SessionSpec getSessionSpec() { return spec; }
                    @Override public List<PlayerConfig> getPlayerConfigs() { throw new AssertionError("Legacy setup was used"); }
                };
                var binder = new GameSetupController(setup, controller, true);
                binder.setOnGameStarted(() -> { navigation.incrementAndGet(); started.countDown(); });
                binder.handleStartGame();
                return null;
            });
            assertTrue(started.await(10, TimeUnit.SECONDS));
            GameControllerBonusTest.edt(() -> {
                var frame = controller.bonusSnapshot();
                assertEquals(human.profileId(), frame.players().getFirst().profileId());
                assertEquals("fox", frame.players().getFirst().avatarId());
                assertEquals(PlayerKind.BOT, frame.players().getLast().kind());
                assertNull(controller.getGame());
                return null;
            });
            assertEquals(1, navigation.get());
            UUID id = GameControllerBonusTest.edt(() -> controller.bonusSnapshot().gameId());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (providers.saves.load(id).isEmpty() && System.nanoTime() < deadline) Thread.sleep(20);
            assertEquals(spec, providers.saves.load(id).orElseThrow().spec());
        } finally {
            GameControllerBonusTest.edt(() -> { providers.close(); return null; });
        }
    }

    @Test void cancellationInvalidatesWorkerBeforeItCanInstallOrNavigate() throws Exception {
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var providers = new Main.DesktopBonus(questions, history, CourseCorpus.loadBundled(), root);
        var controller = createController(providers, questions);
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
                new PlayerSpec(UUID.randomUUID(), "A", PlayerColor.RED, PlayerKind.HUMAN, null, List.of(), "default", "default"),
                new PlayerSpec(UUID.randomUUID(), "B", PlayerColor.BLUE, PlayerKind.HUMAN, null, List.of(), "default", "default")));
        AtomicInteger navigation = new AtomicInteger();
        try {
            SwingWorker<GameEngine, Void> cancelled = GameControllerBonusTest.edt(() -> {
                var binder = new GameSetupController(new GameSetupView(), controller, true);
                binder.setOnGameStarted(navigation::incrementAndGet);
                var worker = binder.prepareBonusAsync(spec);
                binder.cancelPreparation();
                return worker;
            });
            cancelled.get(10, TimeUnit.SECONDS);
            // SwingWorker.done is queued by Swing after the background completion.
            CountDownLatch edtDrained = new CountDownLatch(1);
            GameControllerBonusTest.edt(() -> {
                var timer = new javax.swing.Timer(100, event -> edtDrained.countDown());
                timer.setRepeats(false); timer.start(); return null;
            });
            assertTrue(edtDrained.await(5, TimeUnit.SECONDS));
            assertNull(GameControllerBonusTest.edt(controller::bonusSnapshot));
            assertEquals(0, navigation.get());
            assertTrue(providers.saves.list().isEmpty());
        } finally {
            GameControllerBonusTest.edt(() -> { providers.close(); return null; });
        }
    }

    private static GameController createController(Main.DesktopBonus providers, QuestionRepository repository) throws Exception {
        return GameControllerBonusTest.edt(() -> {
            var movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
            var questions = new QuestionService(repository, new Random(1));
            var resolver = new LandingResolver(movement, questions, new SurpriseService(new Random(2), movement));
            var controller = new GameController(new Dice(), new BoardGenerator(), movement);
            controller.setQuestionController(new QuestionController(resolver, new JPanel(), () -> 1,
                    result -> {}, result -> {}, pending -> {}, failure -> {}, () -> {}));
            controller.configureBonus(providers.factory, providers.bots, providers.coordinator, result -> {});
            return controller;
        });
    }
}
