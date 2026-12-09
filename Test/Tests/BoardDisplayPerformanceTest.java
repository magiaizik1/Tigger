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

import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;
import View.GameView;

class BoardDisplayPerformanceTest {

    private static final int TOTAL_MOVES = 100;
    private static final int REQUIRED_SUCCESSFUL_MOVES = 95;

    private static final long TIME_LIMIT_NANOS =
            TimeUnit.SECONDS.toNanos(1);

    @Test
    void PR02_atLeast95Of100LegalMovesRenderedWithinOneSecond()
            throws Exception {

        AtomicInteger successfulMoves = new AtomicInteger();
        AtomicLong totalDuration = new AtomicLong();
        AtomicLong maximumDuration = new AtomicLong();

        for (int index = 0; index < TOTAL_MOVES; index++) {

            Difficulty difficulty =
                    Difficulty.values()[index % Difficulty.values().length];

            long duration = measureLegalMove(difficulty);

            totalDuration.addAndGet(duration);

            maximumDuration.accumulateAndGet(duration, Math::max);

            if (duration <= TIME_LIMIT_NANOS) {
                successfulMoves.incrementAndGet();
            }
        }

        double averageMillis =
                totalDuration.get() / (double) TOTAL_MOVES / 1_000_000;

        double maximumMillis =
                maximumDuration.get() / 1_000_000.0;

        System.out.printf(
                "PR-02: %d/%d moves rendered within one second%n",
                successfulMoves.get(), TOTAL_MOVES);

        System.out.printf(
                "Average rendering time: %.3f ms%n",
                averageMillis);

        System.out.printf(
                "Maximum rendering time: %.3f ms%n",
                maximumMillis);

        assertTrue(
                successfulMoves.get() >= REQUIRED_SUCCESSFUL_MOVES,
                "Expected at least 95 of 100 moves within one second, but got "
                        + successfulMoves.get());
    }

    private long measureLegalMove(Difficulty difficulty)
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

        mover.enterCommonPath(
                TestBoards.pos(TestBoards.outer(difficulty), 40));

        BoardPosition originalPosition = mover.getPosition();

        Game game = new Game(
                List.of(red, blue),
                board,
                difficulty,
                movement);

        SwingUtilities.invokeAndWait(() -> {

            GameView view = new GameView();

            BoardView boardView = view.getBoardView();

            GameStatePublisher publisher = new GameStatePublisher();

            publisher.addListener(boardView);
            publisher.addListener(view);

            BufferedImage image = new BufferedImage(
                    1200, 800, BufferedImage.TYPE_INT_ARGB);

            try {

                view.setSize(1200, 800);

                publisher.publish(game);

                layoutComponents(view);
                paintView(view, image);

                assertTrue(containsLabel(view, "Red's turn"));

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
                paintView(view, image);

                endTime.set(System.nanoTime());

                assertNotEquals(
                        originalPosition,
                        mover.getPosition());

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

                image.flush();
            }
        });

        assertTrue(startTime.get() > 0);
        assertTrue(endTime.get() >= startTime.get());

        return endTime.get() - startTime.get();
    }

    private void paintView(
            GameView view,
            BufferedImage image) {

        Graphics2D graphics = image.createGraphics();

        try {
            view.paint(graphics);
        } finally {
            graphics.dispose();
        }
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
}