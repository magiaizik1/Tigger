package Tests;

import Model.*;
import View.BoardView;
import org.junit.jupiter.api.Test;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class HardFinishRenderingTest {

    @Test void finishTrianglesKeepOwnerOrientationAndLogicalHomes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.HARD);
            BoardView view = new BoardView();
            view.setSize(640, 640);
            view.setBoard(board);
            BufferedImage image = paint(view);
            int center = 320;
            assertEquals(new Color(35,150,83).getRGB(), image.getRGB(center, center - 30));
            assertEquals(new Color(224,177,24).getRGB(), image.getRGB(center + 30, center));
            assertEquals(new Color(49,99,202).getRGB(), image.getRGB(center, center + 30));
            assertEquals(new Color(202,55,65).getRGB(), image.getRGB(center - 30, center));
            for (PlayerColor color : PlayerColor.values()) {
                assertEquals(6, board.getHomePath(color).size());
            }
        });
    }

    @Test void finishedTokensHaveNoHitAreasAndFifthHomeRemainsSelectable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.HARD);
            BoardView view = new BoardView();
            view.setSize(640, 640);
            view.setBoard(board);
            List<Token> tokens = new ArrayList<>();
            PlayerColor[] colors = PlayerColor.values();
            for (int i = 0; i < colors.length; i++) {
                Player player = new Player(colors[i].name(), colors[i], i * 4);
                for (Token token : player.getTokens()) {
                    token.finish();
                    tokens.add(token);
                }
            }
            view.setTokens(tokens);
            paint(view);
            assertTrue(hitAreas(view).isEmpty());
            double cell = 610.0 / 19;
            for (PlayerColor color : colors) {
                List<Point2D> slots = new ArrayList<>();
                for (int slot = 0; slot < 4; slot++) {
                    Point2D point = finishCenter(view, color, slot);
                    double dx = (point.getX() - 320) / cell;
                    double dy = (point.getY() - 320) / cell;
                    double depth = switch (color) {
                        case GREEN -> -dy; case YELLOW -> dx;
                        case BLUE -> dy; case RED -> -dx;
                    };
                    double lateral = switch (color) {
                        case GREEN, BLUE -> Math.abs(dx);
                        case RED, YELLOW -> Math.abs(dy);
                    };
                    assertTrue(depth > lateral && depth < 1.5);
                    for (Point2D previous : slots)
                        assertTrue(previous.distance(point) > cell * 0.45);
                    slots.add(point);
                }
            }
            Token active = tokens.get(0);
            BoardPosition fifth = board.getHomePath(active.getOwner().getColor()).getSquare(4).getPosition();
            active.enterHomePath(fifth);
            view.setTokens(tokens);
            paint(view);
            assertEquals(1, hitAreas(view).size());
            assertTrue(hitAreas(view).containsKey(active.getId()));
            assertEquals(fifth, active.getPosition());
        });
    }

    @Test void easyAndMediumKeepSixLogicalHomeCells() {
        for (Difficulty difficulty : List.of(Difficulty.EASY, Difficulty.MEDIUM)) {
            Board board = new BoardGenerator(new Random(18)).createBoard(difficulty);
            for (PlayerColor color : PlayerColor.values())
                assertEquals(6, board.getHomePath(color).size());
        }
    }

    private static BufferedImage paint(BoardView view) {
        BufferedImage image = new BufferedImage(640, 640, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try { view.paint(graphics); } finally { graphics.dispose(); }
        return image;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, Shape> hitAreas(BoardView view) {
        try {
            Field field = BoardView.class.getDeclaredField("tokenHitAreas");
            field.setAccessible(true);
            return (Map<Integer, Shape>) field.get(view);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private static Point2D finishCenter(BoardView view, PlayerColor color, int slot) {
        try {
            Method method = BoardView.class.getDeclaredMethod("hardFinishCenter", PlayerColor.class, int.class);
            method.setAccessible(true);
            return (Point2D) method.invoke(view, color, slot);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }
}
