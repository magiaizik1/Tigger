package app;

import java.awt.CardLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.JFrame;
import javax.swing.JScrollPane;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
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

     // Allow the application to remain usable on smaller screens.
     // Scrolling affects presentation only and does not change game logic.
     JScrollPane screenScrollPane = new JScrollPane(screens);

     screenScrollPane.setBorder(null);

     screenScrollPane.setHorizontalScrollBarPolicy(
             JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);

     screenScrollPane.setVerticalScrollBarPolicy(
             JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);

     screenScrollPane.getVerticalScrollBar()
             .setUnitIncrement(20);

     screenScrollPane.getHorizontalScrollBar()
             .setUnitIncrement(20);

     frame.setContentPane(screenScrollPane);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                gameController.setGameView(null);
            }
        });

     // Calculate the window's preferred size.
        frame.pack();

        // Get the usable screen area, excluding the taskbar.
        Rectangle screenBounds = GraphicsEnvironment
                .getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();

        Dimension preferredSize = frame.getSize();

        // Never open the window larger than the usable screen.
        int windowWidth = Math.min(
                preferredSize.width,
                screenBounds.width);

        int windowHeight = Math.min(
                preferredSize.height,
                screenBounds.height);

        frame.setSize(windowWidth, windowHeight);

        // Center the window on the available screen.
        frame.setLocation(
                screenBounds.x + (screenBounds.width - windowWidth) / 2,
                screenBounds.y + (screenBounds.height - windowHeight) / 2);

        cardLayout.show(screens, START_SCREEN);
        frame.setVisible(true);
    }
}