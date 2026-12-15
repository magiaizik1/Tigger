package Tests;

import Model.*;
import View.BoardView;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** A4: integrated rendering and public mouse behavior of the HARD board. */
class HardBoardAcceptanceTest {
    private static final int[][] SIZES = {
        {640, 640}, {680, 800}, {760, 900}, {760, 960}, {860, 1180}
    };
    private static final PlayerColor[] COLORS = {
        PlayerColor.RED, PlayerColor.GREEN, PlayerColor.YELLOW, PlayerColor.BLUE
    };
    private static final Color PAPER = new Color(248, 243, 231);
    private static final Color INK = new Color(35, 44, 58);
    private static final Color GOLD = new Color(238, 185, 94);

    @Test
    void allTwelveHardArrowsHaveCorrectPositionColorAndDirection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String[] paths = {BoardPath.COMMON_72, BoardPath.COMMON_64, BoardPath.COMMON_52};
            int[][] indices = {{65,57,51},{11,9,12},{29,25,25},{47,41,38}};
            // Independent grid coordinates for the specified HARD layout.
            int[][][] cells = {
                {{-2,5},{-1,6},{0,7}}, {{9,-2},{8,-1},{7,0}},
                {{16,9},{15,8},{14,7}}, {{5,16},{6,15},{7,14}}
            };
            for (Board board : boards()) {
                BoardView view = new BoardView();
                view.setBoard(board);
                for (int[] size : SIZES) {
                    BufferedImage image = paint(view, size);
                    double cell = cell(size);
                    for (int c = 0; c < COLORS.length; c++) {
                        PlayerColor color = COLORS[c];
                        int dx = dx(color), dy = dy(color);
                        for (int ring = 0; ring < paths.length; ring++) {
                            BoardPosition pos = new BoardPosition(paths[ring], indices[c][ring]);
                            String context = color + " / " + pos + " / " + size[0] + "x" + size[1];
                            assertEquals(SquareType.ARROW, board.getSquare(pos).getType(), context);
                            assertEquals(color, board.getSquare(pos).getOwnerColor(), context);
                            Point p = grid(size, cells[c][ring][0], cells[c][ring][1]);
                            assertColor(image, p, 0, 0, owner(color), context + " center");
                            assertColor(image, p, cell * .41, cell * .41, PAPER, context + " neutral background");
                            // Wide arrowhead versus narrow shaft, testing actual BoardView output.
                            int head = 0, shaft = 0;
                            for (int along = 1; along <= Math.ceil(cell * .14); along++) {
                                for (int across = (int)Math.ceil(cell * .16); across <= cell * .24; across++) {
                                    for (int side : new int[] {-1, 1}) {
                                        int ax = -dy * across * side, ay = dx * across * side;
                                        if (nearColor(image.getRGB(p.x + dx * along + ax, p.y + dy * along + ay), owner(color))) head++;
                                        if (nearColor(image.getRGB(p.x - dx * along + ax, p.y - dy * along + ay), owner(color))) shaft++;
                                    }
                                }
                            }
                            assertTrue(head >= 2 && head > shaft * 2, context + " direction: head=" + head + ", shaft=" + shaft);
                        }
                    }
                }
            }
        });
    }

    @Test
    void hardStartsAndSpecialSymbolsRemainDistinctAcrossResizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Board board = TestBoards.create(Difficulty.HARD);
            BoardView view = new BoardView();
            view.setBoard(board);
            int[][] starts = {{-2,-2},{16,-2},{16,16},{-2,16}};
            for (int[] size : SIZES) {
                BufferedImage image = paint(view, size);
                double cell = cell(size);
                for (int i = 0; i < COLORS.length; i++) {
                    PlayerColor color = COLORS[i];
                    Point p = grid(size, starts[i][0], starts[i][1]);
                    assertColor(image, p, cell * .4, cell * .4, owner(color), color + " start background");
                    assertTrue(countColor(image, p, cell * .25,
                            color == PlayerColor.YELLOW ? INK : Color.WHITE) >= 3,
                            color + " start must have a contrasting glyph");
                }
                // Fixed fixture: outer index 3 SAFE and index 7 SURPRISE.
                assertEquals(SquareType.SAFE, board.getSquare(new BoardPosition(BoardPath.COMMON_72, 3)).getType());
                assertEquals(SquareType.SURPRISE, board.getSquare(new BoardPosition(BoardPath.COMMON_72, 7)).getType());
                Point star = grid(size, 1, -2);
                Point gift = grid(size, 5, -2);
                assertColor(image, star, 0, 0, GOLD, "star center");
                assertColor(image, star, cell * .4, cell * .4, PAPER, "star neutral background");
                assertTrue(countColor(image, star, cell * .30, INK) >= 3, "star outline");
                assertColor(image, gift, cell * -.14, cell * .10, INK, "gift body");
                int ribbon = 0;
                for (int y = gift.y; y <= gift.y + cell * .20; y++) {
                    for (int x = gift.x - 2; x <= gift.x + 2; x++) {
                        if (nearColor(image.getRGB(x, y), GOLD)) ribbon++;
                    }
                }
                assertTrue(ribbon >= 3, "gift ribbon");
                assertColor(image, gift, cell * .4, cell * .4, new Color(209,178,242), "gift background");
            }
        });
    }

    @Test
    void finishedTokensAreVisibleAndNotClickableWhileFifthHomeTokensRemainSelectable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Board board = new BoardGenerator(new Random(18)).createBoard(Difficulty.HARD);
            BoardView view = new BoardView();
            view.setBoard(board);
            List<Token> all = new ArrayList<>();
            List<Token> active = new ArrayList<>();
            for (int i = 0; i < COLORS.length; i++) {
                Player player = new Player(COLORS[i].name(), COLORS[i], 1 + i * 4);
                all.addAll(player.getTokens());
                active.add(player.getTokens().get(3));
            }
            AtomicInteger chosen = new AtomicInteger(-1);
            view.setTokenSelectionHandler(chosen::set);
            for (int[] size : SIZES) {
                double cell = cell(size);
                for (Token token : all) token.finish();
                view.setTokens(List.of());
                BufferedImage empty = paint(view, size);
                view.setTokens(all);
                BufferedImage finished = paint(view, size);
                for (PlayerColor color : COLORS) {
                    for (int slot = 0; slot < 4; slot++) {
                        Point p = finishPoint(size, color, slot);
                        String context = color + " finish " + slot + " / " + size[0] + "x" + size[1];
                        assertTrue(changedPixels(empty, finished, p, cell * .18) >= 8, context + " visible");
                        assertTrue(countColor(finished, p, cell * .25, Color.WHITE) >= 3, context + " token outline");
                        click(view, p, chosen);
                        assertEquals(-1, chosen.get(), context + " not selectable");
                    }
                }
                for (Token token : active) {
                    PlayerColor color = token.getOwner().getColor();
                    token.enterHomePath(new BoardPosition(BoardPath.homeId(color), 4));
                }
                view.setTokens(all);
                BufferedImage mixed = paint(view, size);
                for (Token token : active) {
                    PlayerColor color = token.getOwner().getColor();
                    Point p = offset(size, color, 2 * cell, 0);
                    assertTrue(changedPixels(finished, mixed, p, cell * .30) >= 10, color + " fifth home visible");
                    click(view, p, chosen);
                    assertEquals(token.getId(), chosen.get(), color + " fifth home selectable");
                    assertEquals(new BoardPosition(BoardPath.homeId(color), 4), token.getPosition());
                    assertEquals(TokenState.HOME_PATH, token.getState());
                    for (int slot = 0; slot < 3; slot++) {
                        click(view, finishPoint(size, color, slot), chosen);
                        assertEquals(-1, chosen.get(), color + " finished token must remain non-clickable");
                    }
                }
            }
        });
    }

    private static List<Board> boards() {
        return List.of(TestBoards.create(Difficulty.HARD),
                new BoardGenerator(new Random(18)).createBoard(Difficulty.HARD));
    }

    private static BufferedImage paint(BoardView view, int[] size) {
        view.setSize(size[0], size[1]);
        BufferedImage image = new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try { view.paint(g); } finally { g.dispose(); }
        return image;
    }

    private static double cell(int[] size) { return (Math.min(size[0], size[1]) - 30.0) / 19; }
    private static Point grid(int[] size, int x, int y) {
        return new Point((int) Math.round(size[0] / 2.0 + (x - 7) * cell(size)),
                (int) Math.round(size[1] / 2.0 + (y - 7) * cell(size)));
    }
    private static int dx(PlayerColor color) { return switch (color) { case RED -> 1; case YELLOW -> -1; default -> 0; }; }
    private static int dy(PlayerColor color) { return switch (color) { case GREEN -> 1; case BLUE -> -1; default -> 0; }; }
    private static Point offset(int[] size, PlayerColor color, double depth, double lateral) {
        return new Point((int) Math.round(size[0] / 2.0 - dx(color) * depth - dy(color) * lateral),
                (int) Math.round(size[1] / 2.0 - dy(color) * depth + dx(color) * lateral));
    }
    private static Point finishPoint(int[] size, PlayerColor color, int slot) {
        return offset(size, color, cell(size) * (slot < 3 ? 1.14 : .66),
                cell(size) * (slot < 3 ? (slot - 1) * .58 : 0));
    }
    private static Color owner(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(202,55,65); case GREEN -> new Color(35,150,83);
            case YELLOW -> new Color(224,177,24); case BLUE -> new Color(49,99,202);
        };
    }
    private static void assertColor(BufferedImage image, Point p, double x, double y, Color expected, String context) {
        assertEquals(expected.getRGB(), image.getRGB((int)Math.round(p.x+x), (int)Math.round(p.y+y)), context);
    }
    private static boolean nearColor(int rgb, Color expected) {
        Color actual = new Color(rgb);
        return Math.abs(actual.getRed()-expected.getRed())
                + Math.abs(actual.getGreen()-expected.getGreen())
                + Math.abs(actual.getBlue()-expected.getBlue()) <= 55;
    }
    private static int countColor(BufferedImage image, Point p, double radius, Color color) {
        int r = (int)Math.ceil(radius), count = 0;
        for (int y=p.y-r; y<=p.y+r; y++) for (int x=p.x-r; x<=p.x+r; x++)
            if (image.getRGB(x,y)==color.getRGB()) count++;
        return count;
    }
    private static int changedPixels(BufferedImage a, BufferedImage b, Point p, double radius) {
        int r = (int)Math.ceil(radius), count = 0;
        for (int y=p.y-r; y<=p.y+r; y++) for (int x=p.x-r; x<=p.x+r; x++)
            if (a.getRGB(x,y)!=b.getRGB(x,y)) count++;
        return count;
    }
    private static void click(BoardView view, Point p, AtomicInteger chosen) {
        chosen.set(-1);
        view.dispatchEvent(new MouseEvent(view, MouseEvent.MOUSE_CLICKED, 0, 0, p.x, p.y, 1, false, MouseEvent.BUTTON1));
    }
}
