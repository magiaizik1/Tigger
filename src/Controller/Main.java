package Controller;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import Model.AdminAuthConfig;
import Model.AdminAuthService;
import Model.BlockService;
import Model.BoardGenerator;
import Model.CaptureService;
import Model.CsvGameHistoryRepository;
import Model.DefaultQuestionRepository;
import Model.Dice;
import Model.Difficulty;
import Model.Game;
import Model.GameHistoryRepository;
import Model.GameStateListener;
import Model.GameStatePublisher;
import Model.LandingResolver;
import Model.MovementService;
import Model.QuestionAdminService;
import Model.Bonus.CourseCorpus;
import Model.Bonus.TopicCatalog;
import Model.StorageException;
import Model.QuestionRepository;
import Model.QuestionService;
import Model.RouteResolver;
import Model.SurpriseService;
import Model.TurnPhase;

import View.AdminLoginView;
import View.GameHistoryView;
import View.GameSetupView;
import View.GameView;
import View.QuestionAdminView;
import View.StartView;

/** Application composition root. Rules remain in Model; all Swing work is on EDT. */
public final class Main {
    private static final String START = "start";
    private static final String SETUP = "setup";
    private static final String GAME = "game";
    private static final String ADMIN_LOGIN = "adminLogin";
    private static final String ADMIN = "admin";
    private static final String HISTORY = "history";
    private static AdminAuthService configuredAuth;
    private static final int PREFERRED_WINDOW_WIDTH = 1180;
    private static final int PREFERRED_WINDOW_HEIGHT = 860;
    private static final Color BACKGROUND = new Color(22, 28, 46);

    private Main() { }

    public static void main(String[] args) {
        // Configuration I/O is deliberately outside the EDT.
        configuredAuth = loadAdminAuth();
        var catalog = loadCourseCatalog();
        SwingUtilities.invokeLater(() -> createAndShowApplication(catalog));
    }

    private static TopicCatalog loadCourseCatalog() {
        try {
            return CourseCorpus.loadBundled().catalog();
        } catch (StorageException unavailable) {
            System.getLogger(Main.class.getName()).log(System.Logger.Level.WARNING,
                    "Course sources unavailable. Question edits are disabled.", unavailable);
            return new TopicCatalog(java.util.Map.of(), java.util.Map.of());
        }
    }

    // Package-private for integration tests; configuration is validated by Model.
    static AdminAuthService loadAdminAuth() {
        return AdminAuthConfig.load().orElse(null);
    }

    private static void createAndShowApplication(TopicCatalog catalog) {
        openApplication(DefaultQuestionRepository.getInstance(),
                new CsvGameHistoryRepository(Path.of("Game.csv"), ZoneOffset.UTC),
                configuredAuth, new Dice(), catalog);
    }

    /** Composition entry used by desktop startup and integration tests.
     * Dependencies are supplied without changing production event listeners. */
    static ApplicationWindow openApplication(QuestionRepository repository,
            GameHistoryRepository history, AdminAuthService auth, Dice dice) {
        return openApplication(repository, history, auth, dice, null);
    }

    private static ApplicationWindow openApplication(QuestionRepository repository,
            GameHistoryRepository history, AdminAuthService auth, Dice dice, TopicCatalog catalog) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Application creation must run on the EDT");
        }
        BoardGenerator generator = new BoardGenerator();
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        CaptureService captures = new CaptureService();
        MovementService movement = new MovementService(routes, blocks, captures);
        QuestionService questions = new QuestionService(repository, new Random());
        // Preserve the existing history file and the agreed UTC CSV timestamps.
        // The game and history screen must share this exact repository instance.
        ZoneOffset zone = ZoneOffset.UTC;
        SurpriseService surprises = new SurpriseService(new Random(), movement);
        LandingResolver landings = new LandingResolver(
                movement, questions, surprises, routes, blocks);

        GameController controller = new GameController(dice, generator, movement);
        controller.configureIteration2(movement, landings, questions);
        controller.setGameHistoryRepository(history);

        StartView startView = new StartView();
        GameSetupView setupView = new GameSetupView();
        JPanel eventHost = new JPanel(new BorderLayout());
        eventHost.setBackground(BACKGROUND);
        GameView gameView = new GameView(eventHost);
        GameSetupController setupController =
                new GameSetupController(setupView, controller, true);
        CardLayout cards = new CardLayout();
        JPanel screens = new JPanel(cards);
        screens.add(startView, START);
        screens.add(setupView, SETUP);

        screens.add(gameView, GAME);
        AdminLoginView loginView = new AdminLoginView();
        QuestionAdminView adminView = new QuestionAdminView();
        GameHistoryView historyView = new GameHistoryView(zone);
        screens.add(loginView, ADMIN_LOGIN);
        screens.add(adminView, ADMIN);
        screens.add(historyView, HISTORY);

        GameHistoryController historyController = new GameHistoryController(history, historyView);
        // Keep one controller for this window; first-run setup can initialize it later.
        class AdminAccess {
            QuestionAdminController controller;

            void configure(AdminAuthService configured) {
                controller = new QuestionAdminController(
                        catalog == null ? new QuestionAdminService(repository, configured)
                                : new QuestionAdminService(repository, configured, catalog),
                        configured, loginView, adminView);
                controller.setNavigationActions(() -> cards.show(screens, ADMIN),
                        () -> cards.show(screens, START));
            }
        }
        AdminAccess adminAccess = new AdminAccess();
        if (auth != null) adminAccess.configure(auth);
        historyView.setBackAction(() -> {
            historyController.closeHistory();
            cards.show(screens, START);
        });
        startView.setHistoryAction(() -> {
            cards.show(screens, HISTORY);
            historyController.showHistory();
        });
        startView.setAdminAction(() -> {
            if (adminAccess.controller == null) {
                AdminSetupWindow.prompt(screens).ifPresent(adminAccess::configure);
                if (adminAccess.controller == null) return;
            }
            loginView.clearPassword();
            cards.show(screens, ADMIN_LOGIN);
        });
        setupView.setBackAction(() -> {
            setupController.cancelPreparation();
            cards.show(screens, START);
        });

        // Register the actual views as two independent observers.
        GamePublication publication = new GamePublication(
                controller, gameView.getBoardView(), gameView);
        controller.setStateChangedAction(publication::publish);

        QuestionController eventController = new QuestionController(
                landings,
                eventHost,
                () -> dice.roll(Difficulty.EASY).getRegularValue(),
                controller::handleResolutionProduced,
                controller::handleLandingResolution,
                controller::handleSpecialSelection,
                controller::handleEventError,
                () -> tryLeaveGame(controller, () -> {
                    gameView.endGameDisplay();
                    gameView.resetResultDisplay();
                    setupView.clearValidationError();
                    cards.show(screens, SETUP);
                }));
        controller.setQuestionController(eventController);
        controller.setGameView(gameView);

        startView.setNewGameAction(() -> {
            setupView.clearValidationError();
            cards.show(screens, SETUP);
        });
        setupController.setOnGameStarted(() -> cards.show(screens, GAME));
        gameView.setReturnToMenuAction(() -> {
            // Confirm only unfinished games. The controller owns the save guard.
            Game current = controller.getGame();
            if (current != null && !current.isFinished()
                    && JOptionPane.showConfirmDialog(screens,
                        "Leave this game? Unfinished games are not saved.",
                        "Return to menu", JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;

            // A modal confirmation can process EDT callbacks while it is open.
            // Never reset events or navigate before the controller allows leaving.
            tryLeaveGame(controller, () -> {
                gameView.endGameDisplay();
                gameView.resetResultDisplay();
                cards.show(screens, START);
            });
        });

        JFrame frame = new JFrame("TIGGER - Ludo Game");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setContentPane(screens);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                if (adminAccess.controller != null && adminAccess.controller.isStorageBusy()) {
                    JOptionPane.showMessageDialog(frame, "Please wait for the storage operation to finish.");
                    return;
                }
                Game current = controller.getGame();
                if (current != null && !current.isFinished()
                        && JOptionPane.showConfirmDialog(frame,
                            "Exit the unfinished game?", "Exit",
                            JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;

                // Recheck after modal confirmation; storage may have started.
                if (adminAccess.controller != null && adminAccess.controller.isStorageBusy()) {
                    JOptionPane.showMessageDialog(frame, "Please wait for the storage operation to finish.");
                    return;
                }
                // Also handles a finished game whose result has not yet been published.
                boolean left = tryLeaveGame(controller, () -> {
                    setupController.cancelPreparation();
                    historyController.closeHistory();
                    if (adminAccess.controller != null) adminAccess.controller.handleLogout();
                    eventController.reset();
                    gameView.endGameDisplay();
                    publication.detach();
                    controller.setStateChangedAction(null);
                    controller.setGameView(null);
                    frame.dispose();
                });
                if (!left && resultSaveInProgress(controller, gameView)) {
                    JOptionPane.showMessageDialog(frame, "Please wait for the game result to finish saving.");
                }
            }
        });
        Rectangle area = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        int width = Math.min(PREFERRED_WINDOW_WIDTH, area.width);
        int height = Math.min(PREFERRED_WINDOW_HEIGHT, area.height);
        frame.setMinimumSize(new Dimension(
                Math.min(660, area.width), Math.min(680, area.height)));
        frame.setSize(width, height);
        frame.setLocation(
                area.x + (area.width - width) / 2,
                area.y + (area.height - height) / 2);
        cards.show(screens, START);
        frame.setVisible(true);
        return new ApplicationWindow(frame, controller);
    }

    record ApplicationWindow(JFrame frame, GameController controller) {}

    /** Runs navigation or final cleanup only after the controller grants departure. */
    static boolean tryLeaveGame(GameController controller, Runnable afterExit) {
        if (!controller.tryAbandonGame()) {
            return false;
        }
        afterExit.run();
        return true;
    }

    // UI-only status helper for exit feedback; the controller authorizes departure.
    static boolean resultSaveInProgress(GameController controller, GameView view) {
        Game game = controller.getGame();
        return resultSaveInProgress(game == null ? null : game.getTurnManager().getPhase(),
                view.isResultDisplayed(), view.isSavePending());
    }

    static boolean resultSaveInProgress(TurnPhase phase, boolean displayed, boolean pending) {
        return pending || (phase == TurnPhase.GAME_FINISHED && !displayed);
    }

    /** Creates a publisher for each game; subscriptions never cross games. */
    private static final class GamePublication {
        private static final Logger LOGGER =
                Logger.getLogger(GamePublication.class.getName());

        private final GameController controller;
        private final GameStateListener boardListener;
        private final GameStateListener gameListener;
        private Game activeGame;
        private GameStatePublisher publisher;
        private long publicationVersion;

        private GamePublication(GameController controller,
                GameStateListener boardListener, GameStateListener gameListener) {
            this.controller = java.util.Objects.requireNonNull(controller);
            this.boardListener = java.util.Objects.requireNonNull(boardListener);
            this.gameListener = java.util.Objects.requireNonNull(gameListener);
            if (boardListener == gameListener) {
                throw new IllegalArgumentException("Listeners must be distinct");
            }
        }

        private void publish() {
            if (!SwingUtilities.isEventDispatchThread()) {
                throw new IllegalStateException("Game publication must run on EDT");
            }
            Game next = controller.getGame();
            if (next != activeGame) {
                detach();
                if (next != null) {
                    activeGame = next;
                    publisher = new GameStatePublisher();
                    publisher.addListener(boardListener);
                    publisher.addListener(gameListener);
                }
            }
            if (publisher != null) {
                GameStatePublisher currentPublisher = publisher;
                long version = ++publicationVersion;
                List<GameStateListener> failed =
                        currentPublisher.publishWithFailures(next);
                if (!failed.isEmpty()) {
                    // Retry only the failed views once, after the current EDT action.
                    SwingUtilities.invokeLater(() -> retryFailedListeners(
                            next, currentPublisher, version, failed));
                }
            }
        }

        private void retryFailedListeners(Game expectedGame,
                GameStatePublisher expectedPublisher, long expectedVersion,
                List<GameStateListener> failed) {
            for (GameStateListener listener : failed) {
                // A newer publication, new game or detach supersedes this retry.
                if (activeGame != expectedGame
                        || controller.getGame() != expectedGame
                        || publisher != expectedPublisher
                        || publicationVersion != expectedVersion) {
                    return;
                }
                try {
                    listener.onGameStateChanged(expectedGame);
                } catch (RuntimeException failure) {
                    // No further retry; never repeat the model operation.
                    LOGGER.log(Level.WARNING,
                            "Observer refresh retry failed: "
                                    + listener.getClass().getName(), failure);
                }
            }
        }

        private void detach() {
            ++publicationVersion;
            if (publisher != null) {
                publisher.removeListener(boardListener);
                publisher.removeListener(gameListener);
            }
            publisher = null;
            activeGame = null;
        }
    }
}
