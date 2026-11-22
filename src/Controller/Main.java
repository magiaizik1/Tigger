package Controller;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import Model.BlockService;
import Model.BoardGenerator;
import Model.CaptureService;
import Model.DefaultQuestionRepository;
import Model.Dice;
import Model.Difficulty;
import Model.Game;
import Model.GameStateListener;
import Model.GameStatePublisher;
import Model.LandingResolver;
import Model.MovementService;
import Model.Player;
import Model.QuestionService;
import Model.RouteResolver;
import Model.SurpriseService;
import Model.Token;
import View.GameSetupView;
import View.GameView;
import View.StartView;

/** Application composition root. Rules remain in Model; all Swing work is on EDT. */
public final class Main {
    private static final String START = "start";
    private static final String SETUP = "setup";
    private static final String GAME = "game";
    private static final Color BACKGROUND = new Color(22, 28, 46);

    private Main() { }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(Main::createAndShowApplication);
    }

    private static void createAndShowApplication() {
        Dice dice = new Dice();
        BoardGenerator generator = new BoardGenerator();
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        CaptureService captures = new CaptureService();
        MovementService movement = new MovementService(routes, blocks, captures);
        QuestionService questions = new QuestionService(
                DefaultQuestionRepository.getInstance(), new Random());
        SurpriseService surprises = new SurpriseService(new Random(), movement);
        LandingResolver landings = new LandingResolver(
                movement, questions, surprises, routes, blocks);

        GameController controller = new GameController(dice, generator, movement);
        controller.configureIteration2(movement, landings, questions);

        StartView startView = new StartView();
        GameSetupView setupView = new GameSetupView();
        GameView gameView = new GameView();
        GameSetupController setupController =
                new GameSetupController(setupView, controller);

        CardLayout cards = new CardLayout();
        JPanel screens = new JPanel(cards);
        screens.add(startView, START);
        screens.add(setupView, SETUP);

        JPanel eventHost = new JPanel(new BorderLayout());
        eventHost.setBackground(BACKGROUND);
        JPanel gameScreen = new JPanel(new BorderLayout());
        gameScreen.setBackground(BACKGROUND);
        gameScreen.add(gameView, BorderLayout.CENTER);
        gameScreen.add(eventHost, BorderLayout.SOUTH);
        screens.add(gameScreen, GAME);

        // Two independent Observer subscriptions: board content and game status.
        // GameView delegates board presentation to its existing BoardView.
        GameStateListener boardListener = current -> {
            List<Token> tokens = new ArrayList<>();
            for (Player player : current.getPlayers()) {
                tokens.addAll(player.getTokens());
            }
            gameView.setBoard(current.getBoard());
            gameView.setTokens(List.copyOf(tokens));
        };
        GameStateListener gameListener = current -> {
            gameView.setCurrentPlayer(current.getCurrentPlayer());
            gameView.updateElapsedTime(current.getElapsedSeconds());
            gameView.refreshGame();
        };
        GamePublication publication = new GamePublication(
                controller, boardListener, gameListener);
        controller.setStateChangedAction(publication::publish);

        QuestionController eventController = new QuestionController(
                landings,
                eventHost,
                () -> dice.roll(Difficulty.EASY).getRegularValue(),
                controller::handleResolutionProduced,
                controller::handleLandingResolution,
                controller::handleSpecialSelection,
                controller::handleEventError,
                () -> {
                    controller.abandonGame();
                    publication.detach();
                    setupView.clearValidationError();
                    cards.show(screens, SETUP);
                });
        controller.setQuestionController(eventController);
        controller.setGameView(gameView);

        startView.setNewGameAction(() -> {
            setupView.clearValidationError();
            cards.show(screens, SETUP);
        });
        setupController.setOnGameStarted(() -> cards.show(screens, GAME));

        JFrame frame = new JFrame("TIGGER - Ludo Game");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        JScrollPane scrolling = new JScrollPane(screens);
        scrolling.setBorder(null);
        scrolling.setHorizontalScrollBarPolicy(
                JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scrolling.setVerticalScrollBarPolicy(
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scrolling.getVerticalScrollBar().setUnitIncrement(20);
        scrolling.getHorizontalScrollBar().setUnitIncrement(20);
        frame.setContentPane(scrolling);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                eventController.reset();
                publication.detach();
                controller.setStateChangedAction(null);
                controller.setGameView(null);
            }
        });
        frame.pack();
        Rectangle area = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        Dimension preferred = frame.getSize();
        int width = Math.min(preferred.width, area.width);
        int height = Math.min(preferred.height, area.height);
        frame.setSize(width, height);
        frame.setLocation(
                area.x + (area.width - width) / 2,
                area.y + (area.height - height) / 2);
        cards.show(screens, START);
        frame.setVisible(true);
    }

    /** Creates a publisher for each game; subscriptions never cross games. */
    private static final class GamePublication {
        private final GameController controller;
        private final GameStateListener boardListener;
        private final GameStateListener gameListener;
        private Game activeGame;
        private GameStatePublisher publisher;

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
                publisher.publish(next);
            }
        }

        private void detach() {
            if (publisher != null) {
                publisher.removeListener(boardListener);
                publisher.removeListener(gameListener);
            }
            publisher = null;
            activeGame = null;
        }
    }
}
