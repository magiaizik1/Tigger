package Controller;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.IntConsumer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

import Model.BlockService;
import Model.BoardGenerator;
import Model.CaptureService;
import Model.DefaultQuestionRepository;
import Model.Dice;
import Model.Game;
import Model.LandingResolver;
import Model.MovementService;
import Model.PendingEvent;
import Model.PendingEventType;
import Model.Player;
import Model.QuestionService;
import Model.RouteResolver;
import Model.SurpriseService;
import Model.Token;
import View.GameSetupView;
import View.GameView;
import View.QuestionView;
import View.StartView;

/**
 * Entry point and composition root of the TIGGER application.
 *
 * <p>Preserves the Iteration 1 screen navigation and window behavior.
 * Iteration 2 wires the real movement, capture, block, question and
 * landing-event services without placing game rules in a Swing view.</p>
 *
 * <p>All view creation and interaction runs on the Swing EDT.</p>
 */
public final class Main {

    private static final String START_SCREEN = "start";
    private static final String SETUP_SCREEN = "setup";
    private static final String GAME_SCREEN = "game";

    // Identical to the colors used by the existing GameView/QuestionView.
    private static final Color BACKGROUND = new Color(22, 28, 46);
    private static final Color CARD = new Color(35, 44, 65);
    private static final Color TEXT = new Color(250, 245, 232);
    private static final Color GOLD = new Color(238, 185, 94);
    private static final Color BORDER = new Color(139, 111, 66);
    private static final Color BUTTON_TEXT = new Color(55, 32, 17);

    private Main() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(Main::createAndShowApplication);
    }

    private static void createAndShowApplication() {
        // One shared movement service is injected into Game and GameController.
        Dice dice = new Dice();
        BoardGenerator boardGenerator = new BoardGenerator();
        BlockService blockService = new BlockService();
        CaptureService captureService = new CaptureService();
        RouteResolver routeResolver = new RouteResolver();
        MovementService movementService = new MovementService(
                routeResolver, blockService, captureService);

        QuestionService questionService = new QuestionService(
                DefaultQuestionRepository.getInstance(), new Random());
        SurpriseService surpriseService = new SurpriseService(
                new Random(), movementService);
        LandingResolver landingResolver = new LandingResolver(
                movementService, questionService, surpriseService);

        GameController gameController = new GameController(
                dice, boardGenerator, movementService);
        gameController.configureIteration2(