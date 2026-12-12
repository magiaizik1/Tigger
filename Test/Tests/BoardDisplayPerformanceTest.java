package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.util.Arrays;
import javax.swing.JFrame;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;
import View.GameView;

/**
 * Measures movement rendering and turn updates in a visible
 * Swing window after a legal move has been calculated.
 *
 * Reports the average, maximum and 95th percentile rendering
 * times across 100 legal movements.
 */
class BoardDisplayPerformanceTest {

    private static final int TOTAL_MOVES = 100;
    private static final int REQUIRED_SUCCESSFUL_MOVES = 95;

    private static final long TIME_LIMIT_NANOS =
            TimeUnit.SECONDS.toNanos(1);
    private enum MovementScenario {
        NORMAL,
        CAPTURE,
        HOME_ENTRY
    }

    @Test
    void PR02_atLeast95Of100LegalMovesRenderedWithinOneSecond()
            throws Exception {

        assumeFalse(
                GraphicsEnvironment.isHeadless(),
                "Requires a visible desktop.");

        AtomicInteger successfulMoves = new AtomicInteger();
        AtomicLong totalDuration = new AtomicLong();
        AtomicLong maximumDuration = new AtomicLong();

        long[] durations = new long[TOTAL_MOVES];

        for (int index = 0; index < TOTAL_MOVES; index++) {

            Difficulty difficulty =
                    Difficulty.values()[
                            index % Difficulty.values().length];

            MovementScenario scenario =
                    MovementScenario.values()[
                            (index / Difficulty.values().length)
                            % MovementScenario.values().length];

            long duration = measureLegalMove(difficulty, scenario);

            durations[index] = duration;

            totalDuration.addAndGet(duration);

            maximumDuration.accumulateAndGet(duration, Math::max);

            if (duration <= TIME_LIMIT_NANOS) {
                successfulMoves.incrementAndGet();
            }
        }

        Arrays.sort(durations);

        int percentileIndex =
                (int) Math.ceil(0.95 * TOTAL_MOVES) - 1;

        double p95Millis =
                durations[percentileIndex] / 1_000_000.0;

        double averageMillis =
                totalDuration.get()
                / (double) TOTAL_MOVES / 1_000_000;

        double maximumMillis =
                maximumDuration.get() / 1_000_000.0;

        System.out.printf(
                "PR-02: %d/%d moves rendered within one second%n",
                successfulMoves.get(), TOTAL_MOVES);

        System.out.printf(
                "Average rendering time: %.3f ms%n",
                averageMillis);

        System.out.printf(
                "P95 rendering time: %.3f ms%n",
                p95Millis);

        System.out.printf(
                "Maximum rendering time: %.3f ms%n",
                maximumMillis);

        assertTrue(
                successfulMoves.get() >= REQUIRED_SUCCESSFUL_MOVES,
                "Expected at least 95 of 100 moves within one second, but got "
                        + successfulMoves.get());

        assertTrue(
                durations[percentileIndex] <= TIME_LIMIT_NANOS,
                "P95 rendering time exceeded one second.");
    }
    private long measureLegalMove(
            Difficulty difficulty,
            MovementScenario scenario)
            throws Exception {

        AtomicLong startTime = new AtomicLong();
        AtomicLong endTime = new AtomicLong();

        MovementService movement = new MovementService(
                new RouteResolver(),
                new BlockService(),
                new CaptureService());

        Player red = new Player("Red", PlayerColor.RED, 1);
        Player blue = new Player("Blue", PlayerColor.BLUE, 5);

        Board board = TestBoards.create(difficulty);


        Token mover = red.getTokens().get(0);
        Token opponent = blue.getTokens().get(0);

        BoardPosition expectedDestination;

        switch (scenario) {

            case NORMAL -> {

                mover.enterCommonPath(
                        TestBoards.pos(
                                TestBoards.outer(difficulty), 40));

                expectedDestination = TestBoards.pos(
                        TestBoards.outer(difficulty), 42);
            }

            case CAPTURE -> {

                mover.enterCommonPath(
                        TestBoards.pos(
                                TestBoards.outer(difficulty), 40));

                expectedDestination = TestBoards.pos(
                        TestBoards.outer(difficulty), 42);

                opponent.enterCommonPath(expectedDestination);
            }

            case HOME_ENTRY -> {

                int arrowIndex =
                        difficulty == Difficulty.EASY ? 38 : 51;

                mover.enterCommonPath(
                        TestBoards.pos(
                                BoardPath.COMMON_52, arrowIndex));

                expectedDestination = TestBoards.pos(
                        BoardPath.homeId(PlayerColor.RED), 1);
            }

            default -> throw new IllegalStateException(
                    "Unsupported movement scenario");
        }

        BoardPosition originalPosition = mover.getPosition();

        Game game = new Game(
                List.of(red, blue),
                board,
                difficulty,
                movement);

        SwingUtilities.invokeAndWait(() -> {

            GameView view = new GameView();

            BoardView boardView = view.getBoardView();
            AtomicInteger selectedToken = new AtomicInteger(-1);

            GameStatePublisher publisher = new GameStatePublisher();

            publisher.addListener(boardView);
            publisher.addListener(view);

            JFrame frame = new JFrame("PR-02 Board Performance");

            frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            frame.setContentPane(view);
            frame.setSize(1200, 800);
            frame.setLocationRelativeTo(null);

            try {

            	publisher.publish(game);

            	frame.setVisible(true);
            	frame.validate();

            	layoutComponents(view);

            	assertTrue(frame.isShowing());
            	assertTrue(view.isShowing());
            	assertTrue(boardView.isShowing());

            	view.paintImmediately(view.getVisibleRect());
            	Toolkit.getDefaultToolkit().sync();

                assertTrue(containsLabel(view, "Red's turn"));
                boardView.setEnabled(true);
                boardView.setTokenSelectionHandler(selectedToken::set);

                Point originalPoint = findRenderedToken(
                        boardView, selectedToken, mover.getId());

                assertNotNull(originalPoint,
                        "The token must be rendered at its original position.");

                DiceRollResult roll = new DiceRollResult(
                        difficulty,
                        2,
                        difficulty == Difficulty.EASY ? null : 2);

                game.getTurnManager().registerRoll(game, roll);

                Move move = movement.getLegalMoves(game, roll)
                        .stream()
                        .filter(candidate ->
                                candidate.getToken() == mover)
                        .findFirst()
                        .orElseThrow();

                MoveResult result = movement.executeMove(game, move);

                startTime.set(System.nanoTime());

                game.getTurnManager()
                        .registerCompletedMovement(game, result);

                game.getTurnManager()
                        .completeSpecialEvents(game);

                publisher.publish(game);

                layoutComponents(view);

                view.paintImmediately(view.getVisibleRect());
                Toolkit.getDefaultToolkit().sync();

                endTime.set(System.nanoTime());
                assertEquals(
                        expectedDestination,
                        mover.getPosition());

                if (scenario == MovementScenario.CAPTURE) {

                    assertEquals(
                            List.of(opponent),
                            result.getCapturedTokens());

                    assertTrue(opponent.isInCastle());

                } else {

                    assertTrue(result.getCapturedTokens().isEmpty());
                }

                if (scenario == MovementScenario.HOME_ENTRY) {

                    assertTrue(mover.isOnHomePath());
                }

                assertNotEquals(
                        originalPosition,
                        mover.getPosition());
                boardView.setEnabled(true);
                boardView.setTokenSelectionHandler(selectedToken::set);

                Point expectedPoint = findExpectedTokenPosition(
                        boardView, board, red, mover.getPosition());

                assertNotNull(expectedPoint,
                        "The expected destination must be visible.");

                assertNotEquals(originalPoint, expectedPoint,
                        "The rendered token position must change.");

                assertEquals(
                        mover.getId(),
                        clickToken(boardView, selectedToken, expectedPoint),
                        "The token must be rendered at its expected destination.");

                assertNotEquals(
                        mover.getId(),
                        clickToken(boardView, selectedToken, originalPoint),
                        "The token must no longer be rendered at its original position.");

                assertTrue(
                        containsLabel(view, "Blue's turn"));

                assertFalse(
                        containsLabel(view, "Red's turn"));

                assertTrue(boardView.getWidth() > 0);
                assertTrue(boardView.getHeight() > 0);

            } finally {

                publisher.removeListener(boardView);
                publisher.removeListener(view);

                view.stopDisplayTimer();

                frame.dispose();
            }
        });

        assertTrue(startTime.get() > 0);
        assertTrue(endTime.get() >= startTime.get());

        return endTime.get() - startTime.get();
    }

   

    private void layoutComponents(Container container) {

        container.doLayout();

        for (Component child : container.getComponents()) {

            if (child instanceof Container nested) {
                layoutComponents(nested);
            }
        }
    }

    private boolean containsLabel(
            Container container,
            String expectedText) {

        for (Component child : container.getComponents()) {

            if (child instanceof JLabel label
                    && expectedText.equals(label.getText())) {

                return true;
            }

            if (child instanceof Container nested
                    && containsLabel(nested, expectedText)) {

                return true;
            }
        }

        return false;
    }
    private Point findRenderedToken(
            BoardView view,
            AtomicInteger selectedToken,
            int expectedId) {

        for (int y = 0; y < view.getHeight(); y += 2) {

            for (int x = 0; x < view.getWidth(); x += 2) {

                Point point = new Point(x, y);

                if (clickToken(view, selectedToken, point)
                        == expectedId) {

                    return point;
                }
            }
        }

        return null;
    }

    private Point findExpectedTokenPosition(
            BoardView actualView,
            Board board,
            Player owner,
            BoardPosition position) {

        BoardView probe = new BoardView();

        Player probeOwner = new Player(
                owner.getName(), owner.getColor(), 1001);

        Token probeToken = probeOwner.getTokens().get(0);

        if (position.pathId().equals(
                BoardPath.homeId(owner.getColor()))) {

            probeToken.enterHomePath(position);

        } else {

            probeToken.enterCommonPath(position);
        }

        AtomicInteger selectedToken = new AtomicInteger(-1);

        probe.setSize(
                actualView.getWidth(),
                actualView.getHeight());

        probe.setBoard(board);
        probe.setTokens(List.of(probeToken));
        probe.setCurrentPlayer(probeOwner);
        probe.setTokenSelectionHandler(selectedToken::set);

        BufferedImage image = new BufferedImage(
                probe.getWidth(),
                probe.getHeight(),
                BufferedImage.TYPE_INT_ARGB);

        Graphics2D graphics = image.createGraphics();

        try {

            probe.paint(graphics);

            return findRenderedToken(
                    probe, selectedToken, probeToken.getId());

        } finally {

            graphics.dispose();
            image.flush();
        }
    }

    private int clickToken(
            BoardView view,
            AtomicInteger selectedToken,
            Point point) {

        selectedToken.set(-1);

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

        return selectedToken.get();
    }
}