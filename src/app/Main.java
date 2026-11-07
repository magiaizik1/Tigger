package app;

import java.awt.CardLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import Controller.GameController;
import Controller.GameSetupController;
import Model.BoardGenerator;
import Model.Dice;
import Model.MockMoveAvailability;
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

        // Iteration 1 uses simulated move availability.
        GameController gameController = new GameController(
                dice,
                boardGenerator,
                new MockMoveAvailability(true));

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
        screens.add(gameView, GAME_SCREEN);

        gameController.setGameView(gameView);

        startView.setNewGameAction(() -> {
            setupView.clearValidationError();
            cardLayout.show(screens, SETUP_SCREEN);
        });
        // Called only after the game has been initialized successfully.
        setupController.setOnGameStarted(() ->
                cardLayout.show(screens, GAME_SCREEN));

        JFrame frame = new JFrame("TIGGER - Ludo Game");

        frame.setDefaultCloseOperation(
                JFrame.DISPOSE_ON_CLOSE);

        frame.setContentPane(screens);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                gameController.setGameView(null);
            }
        });

        frame.pack();
        frame.setLocationRelativeTo(null);

        cardLayout.show(screens, START_SCREEN);
        frame.setVisible(true);
    }
}