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