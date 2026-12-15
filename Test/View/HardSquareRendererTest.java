package View;

import Model.*;
import org.junit.jupiter.api.Test;
import java.awt.*;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class HardSquareRendererTest {
    private final Color paper = new Color(248,243,231);
    private final Color ink = new Color(35,44,58);
    private final Color gold = new Color(238,185,94);
    private final HardSquareRenderer renderer = new HardSquareRenderer(paper, ink, gold, new Color(63,72,94));

    private Color owner(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(202,55,65);
            case GREEN -> new Color(35,150,83);
            case YELLOW -> new Color(224,177,24);
            case BLUE -> new Color(49,99,202);
        };
    }

    private BufferedImage paint(Square square, String arrow) {
        BufferedImage image = new BufferedImage(60,60,BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setFont(new Font(Font.DIALOG, Font.BOLD, 20));
            assertTrue(renderer.paint(g, square, new Point2D.Double(30,30), 50,
                    square.getOwnerColor() == null ? ink : owner(square.getOwnerColor()), arrow));
        } finally { g.dispose(); }
        return image;
    }

    @Test void allTwelveArrowsUseOwnerColorsAndFourStartsRetainOwnership() {
        Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.HARD);
        HardBoardLayout layout = new HardBoardLayout();
        assertEquals(12, layout.getArrowPositions().size());
        layout.getArrowPositions().forEach((position, color) -> {
            Square square = board.getSquare(position);
            assertEquals(SquareType.ARROW, square.getType());
            assertEquals(color, square.getOwnerColor());
            String arrow = switch (color) {
                case RED -> "→"; case GREEN -> "↓"; case YELLOW -> "←"; case BLUE -> "↑";
            };
            BufferedImage image = paint(square, arrow);
            assertEquals(owner(color).getRGB(), image.getRGB(30,30));
            assertEquals(paper.getRGB(), image.getRGB(9,9));
            // A point inside the wide arrowhead, and its reflected point
            // outside the narrow shaft. These distinguish all four rotations.
            int dx = switch (color) {
                case RED -> 1; case GREEN -> 0; case YELLOW -> -1; case BLUE -> 0;
            };
            int dy = switch (color) {
                case RED -> 0; case GREEN -> 1; case YELLOW -> 0; case BLUE -> -1;
            };
            int acrossX = -dy * 9, acrossY = dx * 9;
            assertEquals(owner(color).getRGB(),
                    image.getRGB(30 + dx * 3 + acrossX, 30 + dy * 3 + acrossY),
                    "Arrowhead direction at " + position);
            assertEquals(paper.getRGB(),
                    image.getRGB(30 - dx * 3 + acrossX, 30 - dy * 3 + acrossY),
                    "Arrow shaft direction at " + position);
        });
        assertEquals(4, layout.getStartPositions().size());
        layout.getStartPositions().forEach((color, position) -> {
            Square square = board.getSquare(position);
            assertEquals(SquareType.START, square.getType());
            assertEquals(color, square.getOwnerColor());
            assertEquals(owner(color).getRGB(), paint(square, "").getRGB(9,9));
        });
    }

    @Test void safeAndGiftSymbolsArePaintedWithoutEmojiFonts() {
        Square safe = new Square(BoardPath.COMMON_52, 1, SquareType.SAFE);
        Square surprise = new Square(BoardPath.COMMON_52, 2, SquareType.SURPRISE);
        BufferedImage star = paint(safe, "");
        BufferedImage gift = paint(surprise, "");
        assertEquals(paper.getRGB(), star.getRGB(9,9));
        assertEquals(gold.getRGB(), star.getRGB(30,30));
        assertEquals(ink.getRGB(), gift.getRGB(23,35));
        assertEquals(gold.getRGB(), gift.getRGB(30,35));
    }
}
