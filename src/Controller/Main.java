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
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.awt.Desktop;
import java.awt.Dialog;
import java.util.List;
import java.util.Random;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JDialog;
import javax.swing.SwingWorker;

import Model.AdminAuthConfig;
import Model.AdminAuthService;
import Model.BlockService;
import Model.BoardGenerator;
import Model.CaptureService;
import Model.CourseCorpus;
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
import Model.StorageException;
import Model.QuestionRepository;
import Model.QuestionService;
import Model.RouteResolver;
import Model.SurpriseService;
import Model.TopicCatalog;
import Model.TurnPhase;

import View.AdminLoginView;
import View.GameHistoryView;
import View.GameSetupView;
import View.GameView;
import View.QuestionAdminView;
import View.StartView;
import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.*;
import View.*;
import Web.WebLauncher;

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
        // Load repositories and initialize durable services away from the EDT.
        configuredAuth = loadAdminAuth();
        try {
            QuestionRepository questions = DefaultQuestionRepository.getInstance();
            GameHistoryRepository history = new CsvGameHistoryRepository(Path.of("Game.csv"), ZoneOffset.UTC);
            CourseCorpus corpus = CourseCorpus.loadBundled();
            DesktopBonus bonus = new DesktopBonus(questions, history, corpus,
                    Path.of(System.getProperty("user.home"), ".tigger", "desktop"));
            bonus.awaitInitialRecovery();
            SwingUtilities.invokeLater(() -> openApplication(questions, history, configuredAuth,
                    new Dice(), corpus.catalog(), bonus));
        } catch (RuntimeException failure) {
            System.getLogger(Main.class.getName()).log(System.Logger.Level.ERROR,
                    "Could not initialize TIGGER.", failure);
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null,
                    "Unable to initialize the game: " + failure.getMessage(), "TIGGER", JOptionPane.ERROR_MESSAGE));
        }
    }

    // Package-private for integration tests; configuration is validated by Model.
    static AdminAuthService loadAdminAuth() {
        return AdminAuthConfig.load().orElse(null);
    }

    /** Composition entry used by desktop startup and integration tests.
     * Dependencies are supplied without changing production event listeners. */
    static ApplicationWindow openApplication(QuestionRepository repository,
            GameHistoryRepository history, AdminAuthService auth, Dice dice) {
        return openApplication(repository, history, auth, dice, null, null);
    }

    /** Bonus integration tests exercise the very same composition root as Main.main. */
    static ApplicationWindow openBonusApplication(QuestionRepository repository, GameHistoryRepository history,
            AdminAuthService auth, DesktopBonus bonus) {
        return openApplication(repository, history, auth, new Dice(), bonus.corpus.catalog(), bonus);
    }

    private static ApplicationWindow openApplication(QuestionRepository repository,
            GameHistoryRepository history, AdminAuthService auth, Dice dice, TopicCatalog catalog, DesktopBonus bonus) {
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
        Consumer<String> navigate = card -> {
            if (bonus == null) cards.show(screens, card);
            else bonus.go(card);
        };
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
                if (bonus != null) controller.setSuggestionService(
                        new QuestionSuggestionService(bonus.corpus, repository, configured, bonus.learning));
                controller.setNavigationActions(() -> navigate.accept(ADMIN),
                        () -> navigate.accept(START));
            }
        }
        AdminAccess adminAccess = new AdminAccess();
        if (auth != null) adminAccess.configure(auth);
        historyView.setBackAction(() -> {
            historyController.closeHistory();
            navigate.accept(START);
        });
        startView.setHistoryAction(() -> {
            navigate.accept(HISTORY);
            if (bonus == null) historyController.showHistory();
            else bonus.work(() -> null, ignored -> historyController.showHistory(), bonus::error);
        });
        startView.setAdminAction(() -> {
            if (adminAccess.controller == null) {
                AdminSetupWindow.prompt(screens).ifPresent(adminAccess::configure);
                if (adminAccess.controller == null) return;
            }
            loginView.clearPassword();
            navigate.accept(ADMIN_LOGIN);
        });
        setupView.setBackAction(() -> {
            setupController.cancelPreparation();
            navigate.accept(START);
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
                    navigate.accept(SETUP);
                }));
        controller.setQuestionController(eventController);
        controller.setGameView(gameView);

        startView.setNewGameAction(() -> {
            setupView.clearValidationError();
            navigate.accept(SETUP);
        });
        setupController.setOnGameStarted(() -> navigate.accept(GAME));
        gameView.setReturnToMenuAction(() -> {
            if (bonus != null && controller.bonusSnapshot() != null) {
                bonus.returnFromGame();
                return;
            }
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
                navigate.accept(START);
            });
        });

        JFrame frame = new JFrame("TIGGER - Ludo Game");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setContentPane(screens);
        if (bonus != null) bonus.wire(frame, screens, cards, controller, eventController, eventHost,
                startView, setupView, gameView);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                if (adminAccess.controller != null && adminAccess.controller.isStorageBusy()) {
                    JOptionPane.showMessageDialog(frame, "Please wait for the storage operation to finish.");
                    return;
                }
                GameSnapshot currentBonus = controller.bonusSnapshot();
                if (currentBonus != null && currentBonus.phase() != TurnPhase.GAME_FINISHED
                        && JOptionPane.showConfirmDialog(frame,
                            "Pause and save the unfinished game before exiting?", "Exit",
                            JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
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
                    if (bonus != null) bonus.close();
                    frame.dispose();
                });
                if (!left && (currentBonus != null || resultSaveInProgress(controller, gameView))) {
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
        if (controller.bonusSnapshot() != null)
            return view.isSavePending() || controller.bonusSnapshot().phase() == TurnPhase.GAME_FINISHED && !view.isResultDisplayed();
        Game game = controller.getGame();
        return resultSaveInProgress(game == null ? null : game.getTurnManager().getPhase(),
                view.isResultDisplayed(), view.isSavePending());
    }

    static boolean resultSaveInProgress(TurnPhase phase, boolean displayed, boolean pending) {
        return pending || (phase == TurnPhase.GAME_FINISHED && !displayed);
    }

    /** Owns the desktop bonus services and all screen transitions. Model work and disk I/O
     * run off EDT; visible navigation and callback registration remain on EDT. */
    static final class DesktopBonus implements AutoCloseable {
        private final QuestionRepository questions;
        final CourseCorpus corpus;
        final LearningAnalyticsService learning;
        final AchievementService achievements;
        final PlayerProfileRepository profiles;
        final SavedGameRepository saves;
        final EngineFactory factory;
        final ReplayService replays;
        final TournamentService tournaments;
        final TutorService tutor;
        final AccessibilityPreferences preferences;
        final SpeechService speech = new SpeechService();
        final SoundService sound = new SoundService();
        final AccessibilityCoordinator access;
        final ExecutorService storage = Executors.newSingleThreadExecutor(task -> thread(task, "tigger-desktop-storage"));
        final ScheduledExecutorService botExecutor = Executors.newSingleThreadScheduledExecutor(task -> thread(task, "tigger-desktop-bots"));
        final BotTurnRunner bots;
        final SessionEventCoordinator coordinator;
        final WebLauncher web = new WebLauncher();
        private JFrame frame;
        private JPanel screens;
        private CardLayout cards;
        private GameController controller;
        private QuestionController questionController;
        private JPanel eventHost;
        private GameSetupView setup;
        private GameView game;
        private SavedGamesPanel savedPanel;
        private JLabel recoveryStatus;
        private JButton recoveryRetry;
        private final CompletableFuture<Void> initialRecovery;
        private ProfilePanel profilePanel;
        private PracticePanel practicePanel;
        private LearningReportPanel reportPanel;
        private TutorialPanel tutorialPanel;
        private TournamentPanel tournamentPanel;
        private TutorialController tutorial;
        private PracticeSession practice;
        private UUID profileId, practiceProfile, tournamentId;
        private Runnable reportBack = () -> {};
        private long navigation;
        private boolean working, closed;
        private JDialog tutorDialog;
        private GameTutorContext gameTutorContext;
        private SwingWorker<Model.LearningContracts.TutorReply, Void> practiceTutorJob;

        // An ANSWERED event can remain on later snapshots. The acknowledged question
        // occurrence (not just the answer ID) is the lifetime of the game tutor.
        private record GameTutorContext(UUID game, UUID occurrence, PlayerColor actor, UUID answer) {
            static GameTutorContext from(GameSnapshot snapshot) {
                if (snapshot == null || snapshot.paused() || snapshot.abandoned()
                        || snapshot.phase() == TurnPhase.GAME_FINISHED
                        || snapshot.lastAnswerEventId() == null || snapshot.lastAnswer() == null
                        || !snapshot.allowedCommands().contains(CommandType.ACK)) return null;
                PendingDto pending = snapshot.pending();
                if (pending == null || pending.type() != PendingEventType.QUESTION || !pending.requiresAck()
                        || pending.question() != null && pending.question().id() != snapshot.lastAnswer().questionId()
                        || snapshot.players().stream().noneMatch(player -> player.color() == pending.actor()
                                && player.kind() == PlayerKind.HUMAN)) return null;
                return new GameTutorContext(snapshot.gameId(), pending.eventId(), pending.actor(),
                        snapshot.lastAnswerEventId());
            }
        }

        DesktopBonus(QuestionRepository questions, GameHistoryRepository history, CourseCorpus corpus, Path root) {
            this(questions, history, corpus, root, new TutorService(new OfflineTutorProvider(corpus)));
        }

        DesktopBonus(QuestionRepository questions, GameHistoryRepository history, CourseCorpus corpus, Path root,
                     TutorService tutor) {
            this.questions = Objects.requireNonNull(questions);
            this.corpus = Objects.requireNonNull(corpus);
            Clock clock = Clock.systemUTC();
            learning = new LearningAnalyticsService(root.resolve("learning.sqlite"));
            achievements = new AchievementService(root.resolve("learning.sqlite"), clock);
            profiles = new PlayerProfileRepository(root.resolve("profiles"), clock);
            saves = new SavedGameRepository(root.resolve("saves"));
            factory = new EngineFactory(questions, clock, System::nanoTime, learning);
            replays = new ReplayService(factory, saves);
            tournaments = new TournamentService(root.resolve("tournaments"), factory, achievements);
            this.tutor = Objects.requireNonNull(tutor);
            preferences = new AccessibilityPreferences(root.resolve("access.properties"));
            preferences.load();
            access = new AccessibilityCoordinator(preferences, speech, sound);
            bots = new BotTurnRunner(botExecutor, Map.of(BotLevel.EASY, new EasyBotPolicy(),
                    BotLevel.MEDIUM, new TacticalBotPolicy(BotLevel.MEDIUM),
                    BotLevel.HARD, new TacticalBotPolicy(BotLevel.HARD)), new Random());
            coordinator = new SessionEventCoordinator(learning, achievements, history, saves,
                    (gameId, ranking) -> {
                        for (TournamentSnapshot tournament : tournaments.list()) {
                            for (TournamentMatch match : tournament.matches()) {
                                if (gameId.equals(match.gameId())) {
                                    tournaments.recordResult(tournament.tournamentId(), match.matchId(), gameId, ranking);
                                    return;
                                }
                            }
                        }
                    }, storage);
            initialRecovery = scheduleRecovery(false).exceptionally(failure -> {
                // A save-storage outage must not disable unrelated screens.
                // The saved-game page reports the error and offers an explicit retry.
                System.getLogger(Main.class.getName()).log(System.Logger.Level.WARNING,
                        "Saved-game startup recovery could not complete.", failure);
                return null;
            });
        }

        /**
         * Scan plus drain on the single desktop storage executor. A barrier
         * queued after recoverPending includes all the batches it scheduled.
         * Discovery and effects must not run on the EDT or the replay path.
         */
        private CompletableFuture<Void> scheduleRecovery(boolean retryFailures) {
            var completed = new CompletableFuture<Void>();
            try {
                storage.execute(() -> {
                    try {
                        coordinator.recoverPending();
                        if (retryFailures) {
                            for (var info : saves.listPendingEffects()) coordinator.retryPending(info.gameId());
                        }
                        storage.execute(() -> completed.complete(null));
                    } catch (RuntimeException failure) {
                        completed.completeExceptionally(failure);
                    }
                });
            } catch (RejectedExecutionException failure) {
                completed.completeExceptionally(failure);
            }
            return completed;
        }

        private void awaitInitialRecovery() {
            if (SwingUtilities.isEventDispatchThread())
                throw new IllegalStateException("Do not wait for recovery on the EDT.");
            initialRecovery.join();
        }

        private static Thread thread(Runnable task, String name) {
            Thread t = new Thread(task, name);
            t.setDaemon(true);
            return t;
        }

        private void wire(JFrame frame, JPanel screens, CardLayout cards, GameController controller,
                          QuestionController questionController, JPanel eventHost, StartView start,
                          GameSetupView setup, GameView game) {
            this.frame = frame; this.screens = screens; this.cards = cards; this.controller = controller;
            this.questionController = questionController; this.eventHost = eventHost; this.setup = setup; this.game = game;
            controller.configureBonus(factory, bots, coordinator, result -> {
                access.onGameSnapshot(result.snapshot(), result.events());
                access.applyQuestionScale(eventHost);
                if (gameTutorContext != null
                        && !gameTutorContext.equals(GameTutorContext.from(result.snapshot()))) closeTutorDialog();
            }, this::endGamePresentation);

            setup.enableSessions();
            for (int i = 0; i < 4; i++) {
                StudyTopicsPanel topics = new StudyTopicsPanel(corpus.catalog());
                setup.setTopicPanel(i, topics, topics::getPreferences, topics::setPreferences);
            }
            setup.setAccessibilityAction(this::openAccessibility);
            start.setNewGameAction(() -> {
                setup.clearValidationError();
                tournamentId = null;
                go(SETUP);
                setup.setBusy(true);
                work(profiles::listLocal, list -> { setup.setProfileOptions(list); setup.setBusy(false); },
                        message -> { setup.setBusy(false); setup.showValidationError(message); });
            });
            game.setAccessibilityAction(this::openAccessibility);
            questionController.setTutorAction(this::openGameTutor);

            savedPanel = new SavedGamesPanel();
            // Do not pass an unconfirmed entry to the panel as a playable or
            // deletable save. Keep it on disk and expose a separate retry action.
            var savedScreen = new JPanel(new BorderLayout(6, 6));
            var recoveryBar = new JPanel(new BorderLayout(6, 0));
            recoveryStatus = new JLabel(" ");
            recoveryStatus.setName("saveRecoveryStatus");
            recoveryStatus.setVisible(false);
            recoveryRetry = new JButton("Retry unfinished saves");
            recoveryRetry.setName("retrySaveRecovery");
            NavigationButtonStyle.apply(recoveryRetry);
            recoveryRetry.setVisible(false);
            recoveryRetry.addActionListener(event -> retrySavedEffects());
            recoveryBar.add(recoveryStatus, BorderLayout.CENTER);
            recoveryBar.add(recoveryRetry, BorderLayout.EAST);
            savedScreen.add(recoveryBar, BorderLayout.NORTH);
            savedScreen.add(savedPanel, BorderLayout.CENTER);
            screens.add(savedScreen, "saved");
            savedPanel.setReturnAction(() -> go(START));
            setSavedActionsEnabled(false);
            start.setResumeAction(this::openSaves);
            start.setReplayAction(this::openSaves);
            game.setReplayAction(() -> {
                GameSnapshot snapshot = controller.bonusSnapshot();
                if (snapshot == null || !controller.isBonusReplayAvailable()
                        || !tryLeaveGame(controller, () -> {})) return;
                go("saved");
                showSavedLoading();
                work(() -> new ReplayView(savedCatalog(), confirmedReplay(snapshot.gameId())), value -> {
                    renderSavedCatalog(value.catalog());
                    savedPanel.selectGame(snapshot.gameId());
                    savedPanel.showFrames(value.frames());
                }, this::savedActionFailed);
            });

            profilePanel = new ProfilePanel(profiles.allowedAvatars(), profiles.allowedTokenStyles());
            profilePanel.setAccessibilityAction(this::openAccessibility);
            StudyTopicsPanel profileTopics = new StudyTopicsPanel(corpus.catalog());
            profilePanel.setTopicEditor(profileTopics, profileTopics::setPreferences, profileTopics::getPreferences);
            screens.add(withBack(profilePanel, () -> go(START)), "profile");
            profilePanel.setSelectAction(this::showProfile);
            profilePanel.setCreateAction(() -> {
                String name = JOptionPane.showInputDialog(frame, "Profile name");
                if (name != null) work(() -> profiles.create(name, "default", "default"),
                        created -> refreshProfiles(created.profileId()), profilePanel::showError);
            });
            profilePanel.setSaveAction(edited -> work(() -> {
                profiles.update(edited); return edited;
            }, saved -> refreshProfiles(saved.profileId()), profilePanel::showError));
            profilePanel.setDeleteAction(() -> {
                UUID selected = profileId;
                if (selected != null) work(() -> { profiles.delete(selected); return profiles.listLocal(); }, list -> {
                    profileId = null; profilePanel.setProfiles(list); profilePanel.render(null, List.of());
                }, profilePanel::showError);
            });
            profilePanel.setReportAction(() -> { if (profileId != null) openReport(profileId, () -> openProfiles()); });
            start.setProfileAction(this::openProfiles);

            reportPanel = new LearningReportPanel();
            reportPanel.setTopicLabeler(corpus.catalog()::label);
            screens.add(withBack(reportPanel, () -> reportBack.run()), "report");
            reportPanel.setPracticeAction(topics -> openPractice(practiceProfile, topics));
            game.setReportAction(() -> {
                GameSnapshot snapshot = controller.bonusSnapshot();
                if (snapshot == null) return;
                List<PlayerDto> humans = snapshot.players().stream().filter(p -> p.kind() == PlayerKind.HUMAN).toList();
                if (humans.isEmpty()) { error("No human player report is available."); return; }
                String[] labels = humans.stream().map(p -> p.name() + " (" + p.color() + ")").toArray(String[]::new);
                Object selected = JOptionPane.showInputDialog(frame, "Choose the player to view their report", "Learning report",
                        JOptionPane.QUESTION_MESSAGE, null, labels, labels[0]);
                if (selected == null) return;
                int index = java.util.Arrays.asList(labels).indexOf(selected);
                if (index >= 0 && tryLeaveGame(controller, () -> {})) openReport(humans.get(index).profileId(), () -> go(START));
            });

            practicePanel = new PracticePanel(new StudyTopicsPanel(corpus.catalog()));
            practicePanel.setTopicLabeler(corpus.catalog()::label);
            practicePanel.setReadAloudAction(access::narrateText);
            screens.add(practicePanel, "practice");
            practicePanel.setReturnAction(() -> { practice = null; closeTutorDialog(); go(START); });
            practicePanel.setStartAction((topics, difficulty, count) -> {
                access.cancelNarration();
                UUID request = practicePanel.activeRequestId();
                UUID profile = practiceProfile;
                work(() -> new PracticeSession(profile, topics, difficulty, count, questions, new Random(), learning, achievements),
                        session -> { practice = session; practicePanel.render(request, session.snapshot()); },
                        message -> practicePanel.showError(request, message));
            });
            practicePanel.setAnswerAction(index -> practiceAction(session -> session.submit(index)));
            practicePanel.setNextAction(() -> practiceAction(PracticeSession::next));
            practicePanel.setTutorAction(this::openPracticeTutor);
            practicePanel.setReportAction(() -> openReport(practiceProfile, () -> openPractice(practiceProfile, List.of())));
            start.setPracticeAction(() -> chooseProfile(id -> openPractice(id, List.of())));

            tutorial = new TutorialController(factory);
            tutorialPanel = new TutorialPanel();
            screens.add(tutorialPanel, "tutorial");
            tutorialPanel.setAction(command -> tutorialAction(() -> tutorial.advance(command)));
            tutorialPanel.setBackAction(() -> tutorialAction(tutorial::back));
            tutorialPanel.setSkipAction(() -> tutorialAction(tutorial::skip));
            tutorialPanel.setReturnAction(() -> go(START));
            tutorialPanel.setReadAloudAction(access::narrateText);
            start.setTutorialAction(() -> { go("tutorial"); tutorialAction(tutorial::start); });

            tournamentPanel = new TournamentPanel();
            screens.add(tournamentPanel, "tournament");
            tournamentPanel.setReturnAction(() -> { tournamentId = null; go(START); });
            tournamentPanel.setCreateAction((entrants, difficulty) ->
                    work(() -> tournaments.create(entrants, difficulty), this::renderTournament, tournamentPanel::showError));
            tournamentPanel.setResumeAction(id -> work(() -> tournaments.get(id), this::renderTournament, tournamentPanel::showError));
            tournamentPanel.setSaveAction(id -> work(() -> { tournaments.save(id); return tournaments.get(id); },
                    this::renderTournament, tournamentPanel::showError));
            tournamentPanel.setPlayMatchAction(match -> {
                UUID id = tournamentId;
                if (id == null) return;
                work(() -> {
                    TournamentMatch pending = tournaments.nextMatch(id).orElseThrow();
                    if (!pending.matchId().equals(match)) throw new IllegalStateException("This match has changed.");
                    if (pending.gameId() != null) {
                        if (saves.load(pending.gameId()).isPresent()) return restore(pending.gameId());
                        tournaments.unbindGame(id, match, pending.gameId());
                    }
                    return new RestoredSession(tournaments.createMatchEngine(id, match), List.of());
                }, session -> { controller.installBonusGame(session.engine(), session.frames()); go(GAME); }, tournamentPanel::showError);
            });
            start.setTournamentAction(this::openTournaments);
            start.setAccessibilityAction(this::openAccessibility);
            start.setOnlineAction(this::openWeb);
            access.applyTo(screens, preferences.current());
            practicePanel.setAccessProfile(preferences.current());
            tutorialPanel.setAccessProfile(preferences.current());
            tournamentPanel.setAccessProfile(preferences.current());
        }

        private record RestoredSession(GameEngine engine, List<GameSnapshot> frames) {}
        private GameJournal requireConfirmedSave(UUID id) {
            var journal = saves.load(id).orElseThrow(() -> new IllegalArgumentException("Saved game does not exist."));
            if (journal.hasPendingEffects())
                throw new IllegalStateException("This game's save is not fully confirmed. Retry unfinished saves first.");
            return journal;
        }

        private RestoredSession restore(UUID id) {
            var journal = requireConfirmedSave(id);
            if (journal.isFinished()) throw new IllegalStateException("Completed games are replay-only.");
            // Internal replay frames preserve question occurrence identities.
            // The public Replay action is deliberately stricter.
            return new RestoredSession(replays.resume(id), replays.frames(id));
        }

        private List<GameSnapshot> confirmedReplay(UUID id) {
            if (!requireConfirmedSave(id).isFinished())
                throw new IllegalStateException("Finish the game before replaying it.");
            return replays.frames(id);
        }

        private record SavedCatalog(List<SavedGameRepository.SaveInfo> ready, int pending) {}
        private record ReplayView(SavedCatalog catalog, List<GameSnapshot> frames) {}
        private record ProfileView(Profile profile, List<Achievement> achievements) {}
        private record TournamentView(List<Profile> profiles, List<TournamentSnapshot> tournaments) {}
        private record TutorialView(TutorialState state, GameSnapshot snapshot) {}
        private record PracticeView(PracticeSnapshot snapshot, PracticeResult result) {}

        private JPanel withBack(JPanel content, Runnable action) {
            JPanel panel = new JPanel(new BorderLayout());
            JButton back = new JButton("Back");
            back.addActionListener(event -> action.run());
            panel.add(content, BorderLayout.CENTER); panel.add(back, BorderLayout.SOUTH);
            return panel;
        }

        private void endGamePresentation() {
            closeTutorDialog();
            access.resetGameTracking();
        }

        private void go(String card) {
            closeTutorDialog();
            // The initial gameplay snapshot is published before navigation to
            // GAME, so do not cancel its fresh narration on entry.
            if (!GAME.equals(card)) access.cancelNarration();
            navigation++;
            working = false;
            cards.show(screens, card);
            access.applyQuestionScale(screens);
        }

        private void error(String message) {
            JOptionPane.showMessageDialog(frame, message, "TIGGER", JOptionPane.ERROR_MESSAGE);
        }

        /** Ignore stale responses after leaving a page; do not run blocking persistence on EDT. */
        private <T> void work(Supplier<T> operation, Consumer<T> success, Consumer<String> failure) {
            if (working || closed) { failure.accept("Please wait for the current operation."); return; }
            long ticket = navigation;
            working = true;
            new SwingWorker<T, Void>() {
                @Override protected T doInBackground() {
                    awaitInitialRecovery();
                    return operation.get();
                }
                @Override protected void done() {
                    if (closed || ticket != navigation) return;
                    working = false;
                    try { success.accept(get()); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); failure.accept("Operation interrupted."); }
                    catch (ExecutionException problem) {
                        Throwable cause = problem.getCause();
                        failure.accept(cause == null || cause.getMessage() == null ? "Operation failed." : cause.getMessage());
                    } catch (RuntimeException problem) { failure.accept(problem.getMessage() == null ? "Operation failed." : problem.getMessage()); }
                }
            }.execute();
        }

        private SavedCatalog savedCatalog() {
            var all = saves.list();
            var pending = saves.listPendingEffects().stream()
                    .map(SavedGameRepository.SaveInfo::gameId).collect(java.util.stream.Collectors.toSet());
            return new SavedCatalog(all.stream().filter(info -> !pending.contains(info.gameId())).toList(),
                    pending.size());
        }

        private void setSavedActionsEnabled(boolean enabled) {
            if (!enabled) {
                savedPanel.setResumeAction(null);
                savedPanel.setReplayAction(null);
                savedPanel.setDeleteAction(null);
                return;
            }
            savedPanel.setResumeAction(id -> work(() -> restore(id), session -> {
                tournamentId = null;
                controller.installBonusGame(session.engine(), session.frames());
                go(GAME);
            }, this::savedActionFailed));
            savedPanel.setReplayAction(id -> work(() -> confirmedReplay(id), savedPanel::showFrames, this::savedActionFailed));
            savedPanel.setDeleteAction(id -> work(() -> {
                requireConfirmedSave(id);
                saves.delete(id);
                return savedCatalog();
            }, this::renderSavedCatalog, this::savedActionFailed));
        }

        private void showSavedLoading() {
            // Do not discard a still-valid UUID selection on refresh, but
            // disable actions until the current durable catalog is known.
            setSavedActionsEnabled(false);
            recoveryStatus.setText("Checking saved games...");
            recoveryStatus.setVisible(true);
            recoveryRetry.setVisible(false);
        }

        private void renderSavedCatalog(SavedCatalog catalog) {
            savedPanel.render(catalog.ready());
            setSavedActionsEnabled(true);
            recoveryStatus.setText(catalog.pending() == 0 ? " " : catalog.pending()
                    + " saved game(s) need recovery before they can be opened or deleted.");
            recoveryStatus.setVisible(catalog.pending() > 0);
            recoveryRetry.setVisible(catalog.pending() > 0);
            recoveryRetry.setEnabled(catalog.pending() > 0);
        }

        private void savedActionFailed(String message) {
            setSavedActionsEnabled(false);
            recoveryStatus.setText(message);
            recoveryStatus.setVisible(true);
            recoveryRetry.setVisible(true);
            recoveryRetry.setEnabled(true);
        }

        private void openSaves() {
            go("saved");
            showSavedLoading();
            work(this::savedCatalog, this::renderSavedCatalog, this::savedActionFailed);
        }

        private void retrySavedEffects() {
            if (working || closed) return;
            setSavedActionsEnabled(false);
            recoveryRetry.setEnabled(false);
            recoveryStatus.setText("Recovering unfinished saves...");
            // An explicit user retry, never a side effect of the Replay action.
            work(() -> {
                scheduleRecovery(true).join();
                return savedCatalog();
            }, this::renderSavedCatalog, this::savedActionFailed);
        }

        private void openProfiles() { go("profile"); refreshProfiles(profileId); }

        private void refreshProfiles(UUID preferred) {
            work(profiles::listLocal, list -> {
                profilePanel.setProfiles(list);
                UUID selected = list.stream().anyMatch(p -> p.profileId().equals(preferred)) ? preferred
                        : list.isEmpty() ? null : list.getFirst().profileId();
                if (selected == null) { profileId = null; profilePanel.render(null, List.of()); }
                else showProfile(selected);
            }, profilePanel::showError);
        }

        private void showProfile(UUID id) {
            if (id == null) { profileId = null; profilePanel.render(null, List.of()); return; }
            work(() -> new ProfileView(profiles.find(id).orElseThrow(), achievements.list(id)), value -> {
                profileId = value.profile().profileId();
                profilePanel.render(value.profile(), value.achievements());
            }, profilePanel::showError);
        }

        private void chooseProfile(Consumer<UUID> action) {
            work(profiles::listLocal, list -> {
                if (list.isEmpty()) { error("Create a player profile first."); openProfiles(); return; }
                String[] labels = list.stream().map(p -> p.name() + " · " + p.profileId().toString().substring(0, 8)).toArray(String[]::new);
                Object selected = JOptionPane.showInputDialog(frame, "Select a player profile", "Player profile",
                        JOptionPane.QUESTION_MESSAGE, null, labels, labels[0]);
                int index = java.util.Arrays.asList(labels).indexOf(selected);
                if (index >= 0) action.accept(list.get(index).profileId());
            }, this::error);
        }

        private void openReport(UUID id, Runnable back) {
            practiceProfile = id;
            reportBack = back;
            go("report");
            reportPanel.render(null);
            work(() -> learning.report(id), reportPanel::render, this::error);
        }

        private void openPractice(UUID id, List<TopicId> topics) {
            practice = null;
            practiceProfile = id;
            go("practice");
            practicePanel.showSetup(topics);
        }

        private void practiceAction(java.util.function.Function<PracticeSession, PracticeSnapshot> action) {
            UUID request = practicePanel.activeRequestId();
            PracticeSession session = practice;
            if (session == null) { practicePanel.showError(request, "Start a practice session first."); return; }
            // Next invalidates the current feedback immediately, not when the
            // background operation finishes. On failure the user can reopen it.
            closeTutorDialog();
            access.cancelNarration();
            work(() -> {
                PracticeSnapshot snapshot = action.apply(session);
                return new PracticeView(snapshot, snapshot.finished() ? session.result() : null);
            }, value -> {
                practicePanel.render(request, value.snapshot());
                if (value.result() != null) practicePanel.renderResult(request, value.result());
            }, message -> practicePanel.showError(request, message));
        }

        private static QuestionDto questionDto(Question q) {
            return new QuestionDto(q.getId(), q.getTopic(), q.getDifficulty(), q.getText(), q.getOptions());
        }

        private TutorPanel newTutor(UUID eventId, Question q) {
            closeTutorDialog();
            TutorPanel panel = new TutorPanel();
            tutorDialog = new JDialog(frame, "Ask Tutor", Dialog.ModalityType.MODELESS);
            tutorDialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
            tutorDialog.setContentPane(panel);
            tutorDialog.setSize(620, 530);
            tutorDialog.setLocationRelativeTo(frame);
            JDialog dialog = tutorDialog;
            panel.setCloseAction(this::closeTutorDialog);
            dialog.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    if (tutorDialog == dialog) closeTutorDialog();
                }
            });
            panel.open(eventId, questionDto(q));
            access.applyQuestionScale(panel);
            return panel;
        }

        private boolean currentGameTutor(JDialog dialog, GameTutorContext context) {
            return tutorDialog == dialog && context.equals(gameTutorContext)
                    && context.equals(GameTutorContext.from(controller.bonusSnapshot()));
        }

        private void openGameTutor(UUID eventId) {
            GameTutorContext context = GameTutorContext.from(controller.bonusSnapshot());
            if (context == null || !context.answer().equals(eventId)) return;
            var question = controller.bonusAnsweredQuestion(eventId);
            if (question.isEmpty()) { error("This answer is no longer available."); return; }
            TutorPanel panel = newTutor(eventId, question.get());
            JDialog dialog = tutorDialog;
            gameTutorContext = context;
            panel.setRequestAction((requestId, request) -> {
                if (!currentGameTutor(dialog, context)) return;
                questionController.askTutor(request, tutor, controller::bonusAnsweredQuestion,
                        reply -> { if (currentGameTutor(dialog, context)) panel.appendReply(requestId, reply); },
                        message -> { if (currentGameTutor(dialog, context)) panel.showRequestError(requestId, message); });
            });
            dialog.setVisible(true);
        }

        private boolean currentPracticeTutor(JDialog dialog, PracticeSession session, UUID eventId) {
            return tutorDialog == dialog && practice == session && !working
                    && eventId.equals(session.lastAnswerEventId());
        }

        private void openPracticeTutor(UUID eventId) {
            PracticeSession session = practice;
            if (session == null || working || closed || !eventId.equals(session.lastAnswerEventId())) return;
            Question q = session.answeredQuestion(eventId).orElseThrow();
            UUID user = practiceProfile;
            TutorPanel panel = newTutor(eventId, q);
            JDialog dialog = tutorDialog;
            panel.setRequestAction((requestId, request) -> {
                if (!currentPracticeTutor(dialog, session, eventId)) return;
                practiceTutorJob = new SwingWorker<>() {
                    @Override protected Model.LearningContracts.TutorReply doInBackground() {
                        return tutor.ask(user, q, request);
                    }
                    @Override protected void done() {
                        if (practiceTutorJob != this || isCancelled()) return;
                        practiceTutorJob = null;
                        if (!currentPracticeTutor(dialog, session, eventId)) return;
                        try { panel.appendReply(requestId, get()); }
                        catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt(); panel.showRequestError(requestId, "Interrupted.");
                        } catch (ExecutionException failure) {
                            panel.showRequestError(requestId, "Could not load the explanation.");
                        }
                    }
                };
                practiceTutorJob.execute();
            });
            dialog.setVisible(true);
        }

        private void closeTutorDialog() {
            if (questionController != null) questionController.closeTutor();
            var job = practiceTutorJob;
            practiceTutorJob = null;
            if (job != null) job.cancel(true);
            var dialog = tutorDialog;
            tutorDialog = null; gameTutorContext = null;
            if (dialog != null) {
                // Invalidate the panel's conversation and per-request ID even if
                // a non-interruptible service finishes after the window was closed.
                if (dialog.getContentPane() instanceof TutorPanel panel) panel.reset();
                dialog.dispose();
            }
        }

        private void tutorialAction(Supplier<TutorialState> action) {
            access.cancelNarration();
            work(() -> new TutorialView(action.get(), tutorial.demoSnapshot()),
                    value -> tutorialPanel.render(value.state(), value.snapshot()), tutorialPanel::showError);
        }

        private void openTournaments() {
            go("tournament");
            tournamentPanel.showSetup();
            work(() -> new TournamentView(profiles.listLocal(), tournaments.list()), value -> {
                tournamentPanel.setAvailableProfiles(value.profiles());
                tournamentPanel.setSavedTournaments(value.tournaments());
                if (tournamentId != null) value.tournaments().stream().filter(t -> t.tournamentId().equals(tournamentId))
                        .findFirst().ifPresent(this::renderTournament);
            }, tournamentPanel::showError);
        }

        private void renderTournament(TournamentSnapshot value) {
            tournamentId = value.tournamentId();
            tournamentPanel.render(value);
        }

        private void returnFromGame() {
            if (!tryLeaveGame(controller, () -> {})) return;
            if (tournamentId != null) openTournaments(); else go(START);
        }

        private void openAccessibility() {
            AccessibilityPanel panel = new AccessibilityPanel(preferences.current());
            JDialog dialog = new JDialog(frame, "Accessibility", Dialog.ModalityType.APPLICATION_MODAL);
            dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
            panel.setCancelAction(dialog::dispose);
            panel.setApplyAction(new Consumer<AccessProfile>() {
                @Override public void accept(AccessProfile value) {
                    // Cancel/close discards an unsubmitted draft. Once Apply is
                    // explicitly confirmed, prevent a misleading cancel while
                    // that atomic preferences write is in flight.
                    panel.setApplyAction(null);
                    panel.setCancelAction(null);
                    dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
                    work(() -> { preferences.save(value); return value; }, profile -> {
                        access.applyTo(screens, profile);
                        practicePanel.setAccessProfile(profile);
                        tutorialPanel.setAccessProfile(profile);
                        tournamentPanel.setAccessProfile(profile);
                        dialog.dispose();
                    }, message -> {
                        panel.setApplyAction(this);
                        panel.setCancelAction(dialog::dispose);
                        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
                        error(message);
                    });
                }
            });
            dialog.setContentPane(panel);
            dialog.pack();
            dialog.setLocationRelativeTo(frame);
            dialog.setVisible(true);
        }

        private void openWeb() {
            work(web::startLocal, address -> {
                try {
                    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                        Desktop.getDesktop().browse(address);
                        return;
                    }
                } catch (java.io.IOException unavailable) { /* Show the real address instead. */ }
                JOptionPane.showMessageDialog(frame, "Open this address in your browser:\n" + address);
            }, this::error);
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            navigation++;
            closeTutorDialog();
            bots.stop();
            botExecutor.shutdownNow();
            // Let a discovery task enqueue its recovery batches before stopping
            // submissions. Already queued effects remain eligible to complete.
            try { storage.execute(storage::shutdown); }
            catch (RejectedExecutionException alreadyClosed) { storage.shutdown(); }
            speech.close();
            sound.close();
            // Drain durable writes and web resources away from the EDT. The
            // non-daemon cleanup thread also keeps the JVM alive during shutdown.
            Thread cleanup = thread(() -> {
                try {
                    if (!storage.awaitTermination(30, TimeUnit.SECONDS))
                        System.getLogger(Main.class.getName()).log(System.Logger.Level.WARNING,
                                "Desktop save recovery remains pending at shutdown.");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally { web.close(); }
            }, "tigger-storage-shutdown");
            cleanup.setDaemon(false);
            cleanup.start();
        }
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
