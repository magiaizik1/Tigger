package Controller;

import java.awt.CardLayout;
import java.awt.BorderLayout;
import java.awt.Color;
import java.util.Random;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.JFrame;
import javax.swing.JScrollPane;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import Model.BoardGenerator;
import Model.Dice;
import Model.BlockService;
import Model.CaptureService;
import Model.DefaultQuestionRepository;
import Model.Game;
import Model.GameStateListener;
import Model.GameStatePublisher;
import Model.LandingResolver;
import Model.MovementService;
import Model.QuestionService;
import Model.RouteResolver;
import Model.SurpriseService;
import View.GameSetupView;
import View.GameView;
import View.StartView;

/**
 * Creates the application components and connects the screen navigation.
 */
public final class Main {

    private static final String START_SCREEN = "start";
    private static final String SETUP_SCREEN = "setup";
    private static final String GAME_SCREEN = "game";

    private Main() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(Main::createAndShowApplication);
    }

    private static void createAndShowApplication() {
        Dice dice = new Dice();
        BoardGenerator boardGenerator = new BoardGenerator();

        MovementService movementService = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        QuestionService questionService = new QuestionService(
                DefaultQuestionRepository.getInstance(), new Random());
        SurpriseService surpriseService = new SurpriseService(
                new Random(), movementService);
        LandingResolver landingResolver = new LandingResolver(
                movementService, questionService, surpriseService);

        GameController gameController = new GameController(
                dice, boardGenerator, movementService);
        gameController.configureIteration2(
                movementService, landingResolver, questionService);

        StartView startView = new StartView();
        GameSetupView setupView = new GameSetupView();
        GameView gameView = new GameView();

        GameSetupController setupController =
                new GameSetupController(
                        setupView,
                        gameController);

        CardLayout cardLayout = new CardLayout();
        JPanel screens = new JPanel(cardLayout);

        screens.add(startView, START_SCREEN);
        screens.add(setupView, SETUP_SCREEN);
        // The event controller exclusively owns the event presentation and continuation.
        JPanel eventHost = new JPanel(new BorderLayout());
        eventHost.setBackground(new Color(22, 28, 46));
        JPanel gameScreen = new JPanel(new BorderLayout());
        gameScreen.setBackground(new Color(22, 28, 46));
        gameScreen.add(gameView, BorderLayout.CENTER);
        gameScreen.add(eventHost, BorderLayout.SOUTH);
        screens.add(gameScreen, GAME_SCREEN);

        QuestionController questionController = new QuestionController(
                landingResolver, eventHost, new Random(),
                gameController::handleLandingResolution,
                gameController::handleSpecialRoll,
                gameController::handleEventError);
        // The two callbacks separate immediate model publication from the