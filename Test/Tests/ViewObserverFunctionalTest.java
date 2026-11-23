package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;
import View.GameView;

/**
 * Real Publisher-to-View integration.
 * No test adapter hides a missing listener implementation in production.
 */
class ViewObserverFunctionalTest {

    @Test
    void boardViewReceivesPublishedGamesAndStopsReceivingAfterRemoval()
            throws Exception {

        BoardView view = onEdt(BoardView::new);

        GameStateListener listener = assertInstanceOf(
                GameStateListener.class,
                view,
                "I2-M3: BoardView must itself implement the shared listener contract");

        GameStatePublisher publisher = new GameStatePublisher();

        Game first = game("First", PlayerColor.RED, 101);
        Game second = game("Second", PlayerColor.GREEN, 201);
        Game third = game("Third", PlayerColor.BLUE, 301);

        AtomicInteger selected = new AtomicInteger(-1);

        onEdt(() -> {
            view.setTokenSelectionHandler(selected::set);
            publisher.addListener(listener);
            publisher.publish(first);
            return null;
        });

        assertEquals(
                Set.of(101),
                onEdt(() -> selectableIds(view, selected)));

        onEdt(() -> {
            publisher.publish(second);
            return null;
        });

        assertEquals(
                Set.of(201),
                onEdt(() -> selectableIds(view, selected)),
                "Publication must replace the old board/token snapshot");

        onEdt(() -> {
            publisher.removeListener(listener);
            publisher.publish(third);
            return null;
        });

        assertEquals(
                Set.of(201),
                onEdt(() -> selectableIds(view, selected)),
                "A removed view must not receive a later game");
    }

    @Test
    void gameViewIndependentlyReceivesPlayerAndDiceAndCanBeRemoved()
            throws Exception {

        GameView view = onEdt(GameView::new);

        GameStateListener listener = assertInstanceOf(
                GameStateListener.class,
                view,
                "I2-M4: GameView must be a separate listener, not just its BoardView");

        GameStatePublisher publisher = new GameStatePublisher();

        Game first = game("First", PlayerColor.RED, 101);
        Game second = game("Second", PlayerColor.GREEN, 201);

        first.setCurrentRoll(
                new DiceRollResult(Difficulty.EASY, 2, null));

        second.setCurrentRoll(
                new DiceRollResult(Difficulty.EASY, 4, null));

        onEdt(() -> {
            publisher.addListener(listener);
            publisher.publish(first);
            return null;
        });

        assertTrue(
                onEdt(() -> labelTexts(view))
                        .contains("First's turn"));

        assertTrue(
                onEdt(() -> labelTexts(view))
                        .contains("Regular die: 2"));

        onEdt(() -> {
            publisher.publish(second);
            return null;
        });

        assertTrue(
                onEdt(() -> labelTexts(view))
                        .contains("Second's turn"));

        assertTrue(
                onEdt(() -> labelTexts(view))
                        .contains("Regular die: 4"));

        assertFalse(
                onEdt(() -> labelTexts(view))
                        .contains("First's turn"));

        onEdt(() -> {
            publisher.removeListener(listener);
            publisher.publish(first);
            return null;
        });

        assertTrue(
                onEdt(() -> labelTexts(view))
                        .contains("Second's turn"));

        assertTrue(
                onEdt(() -> labelTexts(view))
                        .contains("Regular die: 4"));
    }

    @Test
    void onePublisherUpdatesBothRealViewsAfterCaptureAndStopsUpdatingRemovedViews()
            throws Exception {

        BoardView board = onEdt(BoardView::new);
        GameView gameView = onEdt(GameView::new);
        BoardView embedded = onEdt(() -> findBoard(gameView));

        GameStateListener boardListener = assertInstanceOf(
                GameStateListener.class,
                board,
                "I2-M3 real listener required");

        GameStateListener gameListener = assertInstanceOf(
                GameStateListener.class,
                gameView,
                "I2-M4 real listener required");

        GameStateListener embeddedBoardListener = assertInstanceOf(
                GameStateListener.class,
                embedded,
                "I2-M3 embedded BoardView real listener required");

        GameStatePublisher publisher = new GameStatePublisher();

        MovementService movement = new MovementService(
                new RouteResolver(),
                new BlockService(),
                new CaptureService());

        Player red = new Player("Red", PlayerColor.RED, 1);
        Player blue = new Player("Blue", PlayerColor.BLUE, 5);

        Token mover = red.getTokens().get(0);
        Token victim = blue.getTokens().get(0);

        red.getTokens().subList(1, 4).forEach(Token::finish);
        blue.getTokens().subList(1, 4).forEach(Token::finish);

        mover.enterCommonPath(
                TestBoards.pos(BoardPath.COMMON_52, 41));

        victim.enterCommonPath(
                TestBoards.pos(BoardPath.COMMON_52, 44));

        Game current = new Game(
                List.of(red, blue),
                TestBoards.create(Difficulty.EASY),
                Difficulty.EASY,
                movement);

        java.awt.Point oldPoint = onEdt(
                () -> probePoint(
                        current.getBoard(), red, mover));

        java.awt.Point destination = onEdt(
                () -> probePoint(
                        current.getBoard(), blue, victim));

        Player castleProbeOwner =
                new Player("Castle probe", PlayerColor.BLUE, 501);

        java.awt.Point castle = onEdt(
                () -> probePoint(
                        current.getBoard(),
                        castleProbeOwner,
                        castleProbeOwner.getTokens().get(0)));

        AtomicInteger selected = new AtomicInteger(-1);
        AtomicInteger embeddedSelected = new AtomicInteger(-1);

        onEdt(() -> {
            board.setTokenSelectionHandler(selected::set);

            gameView.setTokenSelectionAction(
                    embeddedSelected::set);

            publisher.addListener(boardListener);
            publisher.addListener(gameListener);
            publisher.addListener(embeddedBoardListener);
            publisher.publish(current);

            gameView.setTokenSelectionEnabled(true);
            return null;
        });

        assertEquals(
                Set.of(mover.getId(), victim.getId()),
                onEdt(() -> selectableIds(board, selected)));

        assertEquals(
                Set.of(mover.getId(), victim.getId()),
                onEdt(() -> selectableIds(
                        embedded, embeddedSelected)));

        assertTrue(
                onEdt(() -> labelTexts(gameView))
                        .contains("Red's turn"));

        onEdt(() -> {
            DiceRollResult roll =
                    new DiceRollResult(Difficulty.EASY, 3, null);

            current.getTurnManager().registerRoll(current, roll);

            Move move = movement.getLegalMoves(current, roll)
                    .stream()
                    .filter(candidate ->
                            candidate.getToken() == mover)
                    .findFirst()
                    .orElseThrow();

            MoveResult result =
                    movement.executeMove(current, move);

            assertEquals(
                    List.of(victim),
                    result.getCapturedTokens());

            current.getTurnManager()
                    .registerCompletedMovement(current, result);

            current.getTurnManager()
                    .completeSpecialEvents(current);

            publisher.publish(current);
            gameView.setTokenSelectionEnabled(true);

            return null;
        });

        assertTrue(victim.isInCastle());

        assertEquals(
                TestBoards.pos(BoardPath.COMMON_52, 44),
                mover.getPosition());

        assertEquals(
                Set.of(mover.getId(), victim.getId()),
                onEdt(() -> selectableIds(board, selected)));

        assertEquals(
                Set.of(mover.getId(), victim.getId()),
                onEdt(() -> selectableIds(
                        embedded, embeddedSelected)));

        assertTrue(
                onEdt(() -> labelTexts(gameView))
                        .contains("Blue's turn"));

        onEdt(() -> {
            assertClick(board, selected, oldPoint, -1);
            assertClick(embedded, embeddedSelected, oldPoint, -1);

            assertClick(
                    board,
                    selected,
                    destination,
                    mover.getId());

            assertClick(
                    embedded,
                    embeddedSelected,
                    destination,
                    mover.getId());

            assertClick(
                    board,
                    selected,
                    castle,
                    victim.getId());

            assertClick(
                    embedded,
                    embeddedSelected,
                    castle,
                    victim.getId());

            return null;
        });

        Game replacement =
                game("Replacement", PlayerColor.GREEN, 201);

        onEdt(() -> {
            publisher.removeListener(boardListener);
            publisher.removeListener(gameListener);
            publisher.removeListener(embeddedBoardListener);
            publisher.publish(replacement);
            return null;
        });

        assertEquals(
                Set.of(mover.getId(), victim.getId()),
                onEdt(() -> selectableIds(board, selected)));

        // Verify the embedded board, not only GameView's player label.
        assertEquals(
                Set.of(mover.getId(), victim.getId()),
                onEdt(() -> selectableIds(
                        embedded, embeddedSelected)),
                "The removed GameView must retain its previous board tokens");

        onEdt(() -> {
            // Retain the previous destination, castle and cleared origin.
            assertClick(
                    embedded,
                    embeddedSelected,
                    oldPoint,
                    -1);

            assertClick(
                    embedded,
                    embeddedSelected,
                    destination,
                    mover.getId());

            assertClick(
                    embedded,
                    embeddedSelected,
                    castle,
                    victim.getId());

            return null;
        });

        assertTrue(
                onEdt(() -> labelTexts(gameView))
                        .contains("Blue's turn"));

        assertFalse(
                onEdt(() -> labelTexts(gameView))
                        .contains("Replacement's turn"));
    }

    @Test
    void removingOneListenerStopsItsUpdatesWithoutAffectingRemainingListeners()
            throws Exception {

        BoardView board = onEdt(BoardView::new);
        GameView gameView = onEdt(GameView::new);
        BoardView embedded = onEdt(() -> findBoard(gameView));

        GameStatePublisher publisher = new GameStatePublisher();

        Game first = game("First", PlayerColor.RED, 101);
        Game second = game("Second", PlayerColor.GREEN, 201);

        AtomicInteger standaloneSelected = new AtomicInteger(-1);
        AtomicInteger embeddedSelected = new AtomicInteger(-1);

        onEdt(() -> {
            board.setTokenSelectionHandler(standaloneSelected::set);
            gameView.setTokenSelectionAction(embeddedSelected::set);
            publisher.addListener(board);
            publisher.addListener(gameView);
            publisher.addListener(embedded);
            publisher.publish(first);
            gameView.setTokenSelectionEnabled(true);
            return null;
        });

        assertEquals(Set.of(101), onEdt(() -> selectableIds(board, standaloneSelected)));
        assertEquals(Set.of(101), onEdt(() -> selectableIds(embedded, embeddedSelected)));
        assertTrue(onEdt(() -> labelTexts(gameView)).contains("First's turn"));

        onEdt(() -> {
            publisher.removeListener(board);
            publisher.publish(second);
            return null;
        });

        // Standalone board was removed and retains the old state.
        assertEquals(Set.of(101), onEdt(() -> selectableIds(board, standaloneSelected)));

        // Remaining listeners continue receiving the new game state.
        assertEquals(Set.of(201), onEdt(() -> selectableIds(embedded, embeddedSelected)));
        assertTrue(onEdt(() -> labelTexts(gameView)).contains("Second's turn"));
        assertFalse(onEdt(() -> labelTexts(gameView)).contains("First's turn"));
    }

    private static java.awt.Point probePoint(
            Board model,
            Player owner,
            Token token) {

        BoardView probe = new BoardView();
        probe.setBoard(model);
        probe.setTokens(List.of(token));
        probe.setCurrentPlayer(owner);

        AtomicInteger selected = new AtomicInteger(-1);
        probe.setTokenSelectionHandler(selected::set);

        selectableIds(probe, selected);

        for (int y = 4; y < 640; y += 8) {
            for (int x = 4; x < 640; x += 8) {
                selected.set(-1);

                probe.dispatchEvent(
                        new MouseEvent(
                                probe,
                                MouseEvent.MOUSE_CLICKED,
                                0, 0,
                                x, y,
                                1, false,
                                MouseEvent.BUTTON1));

                if (selected.get() == token.getId()) {
                    return new java.awt.Point(x, y);
                }
            }
        }

        throw new AssertionError("Probe token is not selectable");
    }

    private static void assertClick(
            BoardView view,
            AtomicInteger selected,
            java.awt.Point point,
            int expected) {

        selected.set(-1);

        view.dispatchEvent(
                new MouseEvent(
                        view,
                        MouseEvent.MOUSE_CLICKED,
                        0, 0,
                        point.x, point.y,
                        1, false,
                        MouseEvent.BUTTON1));

        assertEquals(expected, selected.get());
    }

    private static BoardView findBoard(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof BoardView board) {
                return board;
            }

            if (child instanceof Container nested) {
                BoardView found = findBoard(nested);

                if (found != null) {
                    return found;
                }
            }
        }

        return null;
    }

    // Separate EDT turns allow ordinary invokeLater refreshes to complete.
    private static <T> T onEdt(Supplier<T> operation)
            throws Exception {

        AtomicReference<T> result = new AtomicReference<>();

        SwingUtilities.invokeAndWait(
                () -> result.set(operation.get()));

        return result.get();
    }

    private static Game game(
            String name,
            PlayerColor color,
            int firstId) {

        Player owner = new Player(name, color, firstId);

        Player opponent = new Player(
                "Opponent",
                color == PlayerColor.BLUE
                        ? PlayerColor.YELLOW : PlayerColor.BLUE,
                firstId + 4);

        // One displayed token keeps stale/new identities unambiguous.
        for (int i = 1; i < owner.getTokens().size(); i++) {
            owner.getTokens().get(i).finish();
        }

        opponent.getTokens().forEach(Token::finish);

        return new Game(
                List.of(owner, opponent),
                TestBoards.create(Difficulty.EASY),
                Difficulty.EASY,
                (game, roll) -> true);
    }

    private static Set<Integer> selectableIds(
            BoardView view,
            AtomicInteger selected) {

        view.setSize(640, 640);

        BufferedImage image = new BufferedImage(
                640, 640, BufferedImage.TYPE_INT_ARGB);

        Graphics2D graphics = image.createGraphics();

        try {
            view.paint(graphics);
        } finally {
            graphics.dispose();
        }

        Set<Integer> ids = new HashSet<>();

        for (int y = 4; y < 640; y += 8) {
            for (int x = 4; x < 640; x += 8) {
                selected.set(-1);

                view.dispatchEvent(
                        new MouseEvent(
                                view,
                                MouseEvent.MOUSE_CLICKED,
                                0, 0,
                                x, y,
                                1, false,
                                MouseEvent.BUTTON1));

                if (selected.get() >= 0) {
                    ids.add(selected.get());
                }
            }
        }

        return ids;
    }

    private static List<String> labelTexts(Container parent) {
        List<String> texts = new ArrayList<>();

        for (Component child : parent.getComponents()) {
            if (child instanceof JLabel label
                    && label.getText() != null) {

                texts.add(
                        label.getText()
                                .replaceAll("\\s+", " ")
                                .trim());
            }

            if (child instanceof Container nested) {
                texts.addAll(labelTexts(nested));
            }
        }

        return texts;
    }
}