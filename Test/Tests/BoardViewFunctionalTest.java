package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;

/**
 * Public mouse interaction and rendering tests.
 * No access to private hit areas or layout formulas.
 */
class BoardViewFunctionalTest {

    private static void paint(BoardView view) {
        view.setSize(640, 640);

        BufferedImage image = new BufferedImage(
                640,
                640,
                BufferedImage.TYPE_INT_ARGB);

        Graphics2D graphics = image.createGraphics();

        try {
            view.paint(graphics);
        } finally {
            graphics.dispose();
        }
    }

    private static void click(BoardView view, Point point) {
        view.dispatchEvent(new MouseEvent(
                view,
                MouseEvent.MOUSE_CLICKED,
                0,
                0,
                point.x,
                point.y,
                1,
                false,
                MouseEvent.BUTTON1));
    }

    private static BoardView view(
            Board board,
            Player player,
            List<Token> tokens) {

        BoardView view = new BoardView();

        view.setBoard(board);
        view.setTokens(tokens);
        view.setCurrentPlayer(player);

        return view;
    }

    private static Point findClickableToken(
            BoardView view,
            AtomicInteger selected) {

        /*
         * Probe public UI coordinates after rendering.
         * The test does not inspect internal hit areas.
         */
        for (int y = 4; y < 640; y += 8) {
            for (int x = 4; x < 640; x += 8) {
                Point point = new Point(x, y);
                click(view, point);

                if (selected.get() >= 0) {
                    return point;
                }
            }
        }

        throw new AssertionError(
                "No displayed token could be selected");
    }

    @Test
    void paintingEveryDifficultyDoesNotChangeTokenPositionsOrStates()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                Board board = new BoardGenerator(new Random(42))
                        .createBoard(level);

                Player player =
                        new Player("Red", PlayerColor.RED, 1);

                Token token = player.getTokens().get(0);

                token.enterCommonPath(
                        board.getStartPosition(PlayerColor.RED));

                BoardPosition before = token.getPosition();

                BoardView view =
                        view(board, player, player.getTokens());

                paint(view);
                view.refreshBoard();
                paint(view);

                assertEquals(before, token.getPosition());
                assertEquals(TokenState.COMMON_PATH, token.getState());

                assertTrue(
                        player.getTokens().subList(1, 4)
                                .stream()
                                .allMatch(Token::isInCastle));
            }
        });
    }

    @Test
    void clickingADisplayedTokenReportsItsIdWithoutMovingIt()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            Player player =
                    new Player("Red", PlayerColor.RED, 1);

            Board board = new BoardGenerator(new Random(42))
                    .createBoard(Difficulty.EASY);

            BoardView view =
                    view(board, player, player.getTokens());

            AtomicInteger selected = new AtomicInteger(-1);

            view.setTokenSelectionHandler(selected::set);

            paint(view);
            findClickableToken(view, selected);

            assertNotNull(player.getTokenById(selected.get()));

            assertTrue(
                    player.getTokens().stream()
                            .allMatch(Token::isInCastle));
        });
    }

    @Test
    void disabledSelectionAndDetachedHandlerDoNotSubmitClicks()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            Player player =
                    new Player("Red", PlayerColor.RED, 1);

            Board board = new BoardGenerator(new Random(42))
                    .createBoard(Difficulty.EASY);

            BoardView view =
                    view(board, player, player.getTokens());

            AtomicInteger selected = new AtomicInteger(-1);

            view.setTokenSelectionHandler(selected::set);
            paint(view);

            Point tokenPoint = findClickableToken(view, selected);

            selected.set(-1);

            view.setEnabled(false);
            click(view, tokenPoint);

            assertEquals(-1, selected.get());

            view.setEnabled(true);
            view.setTokenSelectionHandler(null);
            click(view, tokenPoint);

            assertEquals(-1, selected.get());
        });
    }

    @Test
    void replacingTokensRemovesOldClickableTokensAndCopiesTheInputList()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            Player player =
                    new Player("Red", PlayerColor.RED, 1);

            Board board = new BoardGenerator(new Random(42))
                    .createBoard(Difficulty.EASY);

            List<Token> input =
                    new ArrayList<>(player.getTokens());

            BoardView view = view(board, player, input);

            // Changing the caller's list must not remove displayed tokens.
            input.clear();

            AtomicInteger selected = new AtomicInteger(-1);

            view.setTokenSelectionHandler(selected::set);
            paint(view);

            Point oldPoint = findClickableToken(view, selected);

            view.setTokens(List.of());
            paint(view);

            selected.set(-1);
            click(view, oldPoint);

            assertEquals(-1, selected.get());
        });
    }

    @Test
    void clearingTheBoardCanBeRenderedWithoutSubmittingInput()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            BoardView view = new BoardView();
            AtomicInteger submissions = new AtomicInteger();

            view.setTokenSelectionHandler(
                    id -> submissions.incrementAndGet());

            view.setBoard(null);
            view.setTokens(List.of());

            paint(view);
            click(view, new Point(320, 320));

            assertEquals(0, submissions.get());
        });
    }
}