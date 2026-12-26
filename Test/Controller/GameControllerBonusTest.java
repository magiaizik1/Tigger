package Controller;

import Model.*;
import Model.BonusContracts.*;
import View.GameView;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.InvocationTargetException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
    private GameHistoryRepository history;
    private JPanel eventHost;
    private final AtomicBoolean failTournament = new AtomicBoolean();
    private final AtomicInteger tournamentDeliveries = new AtomicInteger();
    private final AtomicInteger replayClicks = new AtomicInteger();
    private final List<UUID> presentedGames = new ArrayList<>();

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
        history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var coordinator = new SessionEventCoordinator(learning, achievements, history, saves, (id, ranking) -> {
            tournamentDeliveries.incrementAndGet();
            if (failTournament.get()) throw new StorageException("Injected final effect failure");
        }, io);
        edt(() -> {
            var movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
            var questions = new QuestionService(repository, new Random(1));
            var resolver = new LandingResolver(movement, questions, new SurpriseService(new Random(2), movement));
            controller = new GameController(new Dice(), new BoardGenerator(), movement);
            eventHost = new JPanel();
            view = new GameView(eventHost);
            view.setReplayAction(replayClicks::incrementAndGet);
            var events = new QuestionController(resolver, eventHost, () -> 1,
                    result -> {}, result -> {}, pending -> {}, failure -> {}, () -> {});
            controller.setQuestionController(events);
            controller.setGameView(view);
            controller.configureBonus(factory, bots, coordinator,
                    result -> presentedGames.add(result.snapshot().gameId()));
            return null;
        });
    }

    @AfterEach void stop() throws Exception {
        if (bots != null) bots.stop();
        if (controller != null) edt(() -> { view.endGameDisplay(); controller.setGameView(null); return null; });
        if (botExecutor != null) {
            botExecutor.shutdownNow();
            assertTrue(botExecutor.awaitTermination(10, TimeUnit.SECONDS));
        }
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
        await(() -> confirmedVersion(engine) == paused && !view.isSavePending());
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
        await(() -> confirmedVersion(old) == old.snapshot().version() && !view.isSavePending());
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

    @Test void olderSuccessDoesNotConfirmNewerPendingVersion() throws Exception {
        var engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        installAndWait(engine);
        var gate = blockStorage();
        try {
            edt(() -> {
                controller.handleDiceRoll();
                assertEquals(1, engine.snapshot().version());
                deliverSave(engine.snapshot().gameId(), 0, SessionEventCoordinator.Status.SAVED);
                assertTrue(view.isSavePending(), "Only the current version may show success");
                assertFalse(hasSaveStatus("Game saved."));
                return null;
            });
        } finally { gate.countDown(); }
        await(() -> confirmedVersion(engine) == 1 && hasSaveStatus("Game saved."));
    }

    @Test void futureSuccessCannotAuthorizeAnUnpersistedVersion() throws Exception {
        var engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        installAndWait(engine);
        var gate = blockStorage();
        try {
            edt(() -> {
                deliverSave(engine.snapshot().gameId(), 1, SessionEventCoordinator.Status.SAVED);
                controller.handleDiceRoll();
                controller.requestBonusSave();
                assertEquals(0, confirmedVersion(engine));
                assertTrue(view.isSavePending(), "A future confirmation must not certify a subsequent turn");
                assertFalse(hasSaveStatus("Game saved."));
                return null;
            });
        } finally { gate.countDown(); }
        await(() -> confirmedVersion(engine) == 1 && hasSaveStatus("Game saved."));
    }

    @Test void failureForAlreadyConfirmedPrefixCannotInvalidateCurrentSave() throws Exception {
        var engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        installAndWait(engine);
        edt(() -> { controller.handleDiceRoll(); return null; });
        await(() -> confirmedVersion(engine) == 1 && hasSaveStatus("Game saved."));
        edt(() -> {
            deliverSave(engine.snapshot().gameId(), 0, SessionEventCoordinator.Status.FAILED);
            assertTrue(hasSaveStatus("Game saved."), "A superseded failure must not discredit a confirmed later version");
            assertFalse(view.isSavePending());
            return null;
        });
    }

    @Test void delayedPendingOrFailureCannotUndoConfirmationOfSameVersion() throws Exception {
        var engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        installAndWait(engine);
        edt(() -> {
            UUID id = engine.snapshot().gameId();
            deliverSave(id, 0, SessionEventCoordinator.Status.PENDING);
            assertTrue(hasSaveStatus("Game saved."), "A delayed PENDING cannot reopen a confirmed version");
            deliverSave(id, 0, SessionEventCoordinator.Status.FAILED);
            assertTrue(hasSaveStatus("Game saved."), "A delayed FAILED cannot reopen a confirmed version");
            assertFalse(view.isSavePending());
            return null;
        });
    }

    @Test void foreignGameStatusesNeverChangeCurrentSavePresentation() throws Exception {
        var engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        installAndWait(engine);
        var gate = blockStorage();
        try {
            edt(() -> {
                controller.handleDiceRoll();
                UUID foreign = UUID.randomUUID();
                deliverSave(foreign, 1, SessionEventCoordinator.Status.SAVED);
                deliverSave(foreign, 1, SessionEventCoordinator.Status.FAILED);
                assertTrue(view.isSavePending());
                assertFalse(hasSaveStatus("Game saved."));
                assertFalse(hasSaveError());
                return null;
            });
        } finally { gate.countDown(); }
        await(() -> confirmedVersion(engine) == 1 && hasSaveStatus("Game saved."));
    }

    @Test void failedInitialSaveBlocksExitAndRetryPersistsNewerPauseWithoutDuplicateCommand() throws Exception {
        // A real filesystem error; no mock can accidentally report success.
        var blocked = root.resolve("saves");
        Files.createFile(blocked);
        var engine = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 42);
        edt(() -> { controller.installBonusGame(engine); return null; });
        await(this::hasSaveError);
        edt(() -> {
            controller.handleDiceRoll();
            assertTrue(hasSaveError(), "The failed earlier batch must block the newer checkpoint");
            assertFalse(controller.tryAbandonGame(), "Pause and save before navigating");
            assertTrue(engine.snapshot().paused());
            assertTrue(hasSaveError());
            return null;
        });
        long pausedVersion = engine.snapshot().version();
        var entries = engine.journal().entries();
        Files.delete(blocked);
        edt(() -> { controller.requestBonusSave(); return null; });
        await(() -> confirmedVersion(engine) == pausedVersion && hasSaveStatus("Game saved."));
        assertEquals(entries, saves.load(engine.snapshot().gameId()).orElseThrow().entries());
        edt(() -> {
            assertTrue(controller.tryAbandonGame());
            assertNull(controller.bonusSnapshot());
            return null;
        });
    }

    @Test void terminalReplayStaysDisabledUntilEveryEffectIsConfirmedAndRetrySucceeds() throws Exception {
        var completed = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 7);
        var random = new Random(7);
        for (int i = 0; i < 5000 && completed.snapshot().phase() != TurnPhase.GAME_FINISHED; i++)
            advance(completed, random);
        assertEquals(TurnPhase.GAME_FINISHED, completed.snapshot().phase());
        var journal = completed.journal();
        var lastCommand = journal.entries().getLast().command();
        var engine = factory.restore(journal.copyThrough(journal.entries().size() - 1));
        installAndWait(engine);
        long previous = engine.snapshot().version();

        failTournament.set(true);
        var gate = blockStorage();
        try {
            edt(() -> {
                assertTrue(engine.dispatch(lastCommand).accepted());
                assertEquals(TurnPhase.GAME_FINISHED, controller.bonusSnapshot().phase());
                assertTrue(view.isSavePending());
                var replay = button(view, "Replay");
                assertNotNull(replay);
                assertFalse(replay.isEnabled(), "The end screen must wait for final persistence");
                replay.doClick(0);
                assertEquals(0, replayClicks.get());
                assertEquals(previous, confirmedVersion(engine));
                return null;
            });
        } finally { gate.countDown(); }
        await(this::hasSaveError);
        assertTrue(saves.load(engine.snapshot().gameId()).orElseThrow().isFinished());
        assertEquals(previous, confirmedVersion(engine));
        assertEquals(1, history.loadAll().size());
        edt(() -> {
            assertFalse(button(view, "Replay").isEnabled());
            assertFalse(controller.tryAbandonGame(), "A finished journal alone is not a saved result");
            return null;
        });
        // Let the failed leave-triggered retry settle before allowing success,
        // so the next request tests the real, explicit retry path.
        await(this::hasSaveError);
        failTournament.set(false);
        edt(() -> { controller.requestBonusSave(); return null; });
        await(() -> confirmedVersion(engine) == previous + 1 && hasSaveStatus("Game saved."));
        edt(() -> {
            assertTrue(button(view, "Replay").isEnabled());
            button(view, "Replay").doClick(0);
            assertEquals(1, replayClicks.get());
            assertTrue(controller.tryAbandonGame());
            assertNull(controller.bonusSnapshot());
            return null;
        });
        assertEquals(1, history.loadAll().size());
        assertTrue(tournamentDeliveries.get() >= 2);
        assertEquals(journal.entries().size(), engine.journal().entries().size());
    }

    @Test void detachingClearsQuestionHostAndPresentationCannotReviveOldGame() throws Exception {
        var old = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 15);
        installAndWait(old);
        edt(() -> {
            assertFalse(controller.tryAbandonGame());
            return null;
        });
        long paused = old.snapshot().version();
        await(() -> confirmedVersion(old) == paused && hasSaveStatus("Game saved."));
        int oldPresentations = edt(presentedGames::size);
        edt(() -> {
            assertTrue(controller.tryAbandonGame());
            assertEquals(0, eventHost.getComponentCount(), "Leaving clears question/tutor presentation");
            assertNull(controller.bonusSnapshot());
            return null;
        });
        var next = factory.create(spec(PlayerKind.HUMAN, PlayerKind.HUMAN), 16);
        installAndWait(next);
        assertTrue(old.dispatch(new Command(UUID.randomUUID(), paused, null, CommandType.RESUME, null, null)).accepted());
        edt(() -> {
            assertEquals(oldPresentations + 1, presentedGames.size());
            assertEquals(next.snapshot().gameId(), presentedGames.getLast());
            assertEquals(next.snapshot().gameId(), controller.bonusSnapshot().gameId());
            assertEquals(0, controller.bonusSnapshot().version());
            return null;
        });
    }

    /** Pause the actual storage executor instead of relying on timing races. */
    private CountDownLatch blockStorage() throws InterruptedException {
        var entered = new CountDownLatch(1);
        var gate = new CountDownLatch(1);
        io.execute(() -> {
            entered.countDown();
            try { gate.await(); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        if (!entered.await(10, TimeUnit.SECONDS)) {
            gate.countDown();
            fail("Storage executor did not enter the test gate");
        }
        return gate;
    }

    private void installAndWait(GameEngine engine) throws Exception {
        edt(() -> { controller.installBonusGame(engine); return null; });
        await(() -> confirmedVersion(engine) == engine.snapshot().version() && hasSaveStatus("Game saved."));
    }

    /** Inject at the coordinator's existing EDT callback boundary, without
     *  mutating controller state or creating a second persistence writer. */
    private void deliverSave(UUID id, long version, SessionEventCoordinator.Status status) throws Exception {
        var callback = GameController.class.getDeclaredMethod("onBonusSave", SessionEventCoordinator.Update.class);
        callback.setAccessible(true);
        var error = status == SessionEventCoordinator.Status.FAILED ? new StorageException("Delayed failure") : null;
        try {
            callback.invoke(controller, new SessionEventCoordinator.Update(id, version, status, error));
        } catch (InvocationTargetException failure) {
            throw new AssertionError("Save callback failed", failure.getCause());
        }
    }

    private boolean hasSaveStatus(String expected) {
        return labels(view).stream().anyMatch(label -> expected.equals(label.getText()));
    }

    private boolean hasSaveError() {
        return labels(view).stream().anyMatch(label -> label.getText().startsWith("Game not saved:"));
    }

    private static List<JLabel> labels(Container parent) {
        var result = new ArrayList<JLabel>();
        for (Component child : parent.getComponents()) {
            if (child instanceof JLabel label) result.add(label);
            if (child instanceof Container container) result.addAll(labels(container));
        }
        return result;
    }

    private static JButton button(Container parent, String text) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JButton found && text.equals(found.getText())) return found;
            if (child instanceof Container container) {
                var found = button(container, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Drive the genuine engine through public legal choices to the final command. */
    private static void advance(GameEngine engine, Random random) {
        var frame = engine.snapshot();
        var actor = frame.pending() == null ? frame.activePlayer() : frame.pending().actor();
        for (var type : List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
            if (!frame.allowedCommands().contains(type)) continue;
            Integer value = switch (type) {
                case ANSWER -> random.nextInt(4);
                case SELECT_TOKEN -> frame.legalMoves().get(random.nextInt(frame.legalMoves().size())).tokenId();
                case SELECT_OPPONENT_TOKEN -> frame.pending().eligibleTokenIds().getFirst();
                default -> null;
            };
            var target = type == CommandType.SELECT_OPPONENT ? frame.pending().opponents().getFirst() : null;
            var result = engine.dispatch(new Command(UUID.randomUUID(), frame.version(), actor, type, value, target));
            assertTrue(result.accepted(), result::message);
            return;
        }
        throw new AssertionError("No legal gameplay action at version " + frame.version());
    }

    private int confirmedVersion(GameEngine engine) {
        return saves.load(engine.snapshot().gameId()).map(GameJournal::effectsConfirmedThrough).orElse(-1);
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
