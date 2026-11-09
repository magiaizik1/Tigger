package View;

import Model.Board;
import Model.BoardPath;
import Model.BoardPosition;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;
import Model.Token;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Renders the board, castles and tokens using model positions.
 *
 * This class translates logical board coordinates into screen coordinates.
 * It never moves tokens, advances turns or executes special-square effects.
 *
 * Construct this component on the Swing EDT.
 */
public class BoardView extends JPanel {

    private Board board;
    private List<Token> tokens = new ArrayList<>();

    // Used only to emphasize the current player's castle.
    private Player currentPlayer;

    private IntConsumer tokenSelectionHandler;

    // Hit areas are rebuilt from the geometry used to paint each token.
    private final Map<Integer, Shape> tokenHitAreas =
            new HashMap<>();

    public BoardView() {
        setPreferredSize(new Dimension(760, 760));
        setBackground(new Color(247, 249, 252));

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                handleBoardClick(event.getPoint());
            }
        });
    }

    public void setBoard(Board board) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBoard(board));
            return;
        }

        this.board = board;

        // Previous hit areas must not be reused for a different board.
        tokenHitAreas.clear();
        refreshBoard();
    }

    /**
     * Copies the supplied list while retaining read-only access
     * to the model's token objects.
     */
    public void setTokens(List<Token> tokens) {
        List<Token> copy = tokens == null
                ? List.of()
                : new ArrayList<>(tokens);

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setTokens(copy));
            return;
        }

        this.tokens = copy;
        tokenHitAreas.clear();
        refreshBoard();
    }

    /**
     * Updates visual emphasis only.
     * The controller supplies turn ownership from the model.
     */
    public void setCurrentPlayer(Player player) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setCurrentPlayer(player));
            return;
        }

        currentPlayer = player;
        repaint();
    }

    public void setTokenSelectionHandler(IntConsumer handler) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> setTokenSelectionHandler(handler));
            return;
        }

        tokenSelectionHandler = handler;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);

        Graphics2D g = (Graphics2D) graphics.create();

        try {
            g.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);

            if (board == null) {
                tokenHitAreas.clear();
                g.setColor(Color.DARK_GRAY);
                g.drawString(
                        "Board will appear after game setup",
                        20,
                        30);
                return;
            }

            drawPaths(g);
            drawSquares(g);
            drawCastles(g);
            drawTokens(g);

        } finally {
            // Dispose only the graphics copy created by this component.
            g.dispose();
        }
    }

    private void drawPaths(Graphics2D graphics) {
        drawCenter(graphics);

        graphics.setStroke(new BasicStroke(2f));
        graphics.setColor(new Color(195, 202, 211));

        for (BoardPath path : getAllPaths()) {
            for (int index = 0; index < path.size() - 1; index++) {
                Point2D a = getSquareCenter(
                        path.getSquare(index).getPosition());

                Point2D b = getSquareCenter(
                        path.getSquare(index + 1).getPosition());

                if (a != null && b != null) {
                    graphics.drawLine(
                            (int) a.getX(),
                            (int) a.getY(),
                            (int) b.getX(),
                            (int) b.getY());
                }
            }

            if (!path.isHomePath() && path.size() > 0) {
                Point2D a = getSquareCenter(
                        path.getSquare(path.size() - 1).getPosition());

                Point2D b = getSquareCenter(
                        path.getSquare(0).getPosition());

                if (a != null && b != null) {
                    graphics.drawLine(
                            (int) a.getX(),
                            (int) a.getY(),
                            (int) b.getX(),
                            (int) b.getY());
                }
            }
        }
    }

    private void drawCenter(Graphics2D graphics) {
        int cx = getWidth() / 2;
        int cy = getHeight() / 2;
        int radius = (int) Math.round(cellSize() * 0.47);

        boolean easy = board.getDifficulty() == Difficulty.EASY;

        // Preserve the original color orientation for each board layout.
        PlayerColor top = easy
                ? PlayerColor.YELLOW : PlayerColor.GREEN;

        PlayerColor right = easy
                ? PlayerColor.BLUE : PlayerColor.YELLOW;

        PlayerColor bottom = easy
                ? PlayerColor.RED : PlayerColor.BLUE;

        PlayerColor left = easy
                ? PlayerColor.GREEN : PlayerColor.RED;

        graphics.setColor(darkColor(top));
        graphics.fillPolygon(
                new int[]{cx - radius, cx + radius, cx},
                new int[]{cy - radius, cy - radius, cy},
                3);

        graphics.setColor(darkColor(right));
        graphics.fillPolygon(
                new int[]{cx + radius, cx + radius, cx},
                new int[]{cy - radius, cy + radius, cy},
                3);

        graphics.setColor(darkColor(bottom));
        graphics.fillPolygon(
                new int[]{cx - radius, cx + radius, cx},
                new int[]{cy + radius, cy + radius, cy},
                3);

        graphics.setColor(darkColor(left));
        graphics.fillPolygon(
                new int[]{cx - radius, cx - radius, cx},
                new int[]{cy - radius, cy + radius, cy},
                3);
    }

    private void drawSquares(Graphics2D graphics) {
        int size = (int) Math.round(cellSize() * 0.90);
        Font originalFont = graphics.getFont();

        graphics.setFont(originalFont.deriveFont(
                Font.BOLD,
                (float) Math.max(10, cellSize() * 0.42)));

        for (BoardPath path : getAllPaths()) {
            for (Square square : path.getSquares()) {
                Point2D point = getSquareCenter(square.getPosition());

                if (point == null) {
                    continue;
                }

                Shape cell = new Rectangle2D.Double(
                        point.getX() - size / 2.0,
                        point.getY() - size / 2.0,
                        size,
                        size);

                graphics.setColor(squareColor(square));
                graphics.fill(cell);

                graphics.setColor(new Color(94, 106, 120));
                graphics.setStroke(new BasicStroke(1f));
                graphics.draw(cell);

                String symbol = switch (square.getType()) {
                    case START -> "#";
                    case SAFE -> "★";
                    case ARROW -> arrowSymbol(square.getOwnerColor());
                    case QUESTION -> "?";
                    case SURPRISE -> "!";
                    default -> "";
                };

                if (!symbol.isEmpty()) {
                    graphics.setColor(
                            square.getType() == SquareType.QUESTION
                                    && square.getQuestionDifficulty()
                                    == Difficulty.HARD
                                    ? Color.WHITE
                                    : new Color(35, 44, 58));

                    drawCenteredText(graphics, symbol, point);
                }
            }
        }

        graphics.setFont(originalFont);
    }

    private Color squareColor(Square square) {
        return switch (square.getType()) {
            case NORMAL -> Color.WHITE;

            case START, ARROW, HOME ->
                    lightColor(square.getOwnerColor());

            case SAFE -> new Color(183, 224, 188);
            case SURPRISE -> new Color(209, 178, 242);

            case QUESTION ->
                    questionColor(square.getQuestionDifficulty());
        };
    }

    private Color questionColor(Difficulty difficulty) {
        if (difficulty == null) {
            return new Color(225, 225, 225);
        }

        return switch (difficulty) {
            case EASY -> new Color(117, 217, 142);
            case MEDIUM -> new Color(255, 226, 113);
            case HARD -> new Color(223, 86, 86);
        };
    }

    private String arrowSymbol(PlayerColor color) {
        if (color == null) {
            return "→";
        }

        if (board != null
                && board.getDifficulty() == Difficulty.EASY) {
            return switch (color) {
                case RED -> "↑";
                case GREEN -> "→";
                case YELLOW -> "↓";
                case BLUE -> "←";
            };
        }

        return switch (color) {
            case RED -> "→";
            case GREEN -> "↓";
            case YELLOW -> "←";
            case BLUE -> "↑";
        };
    }

    /**
     * Adds player captions and an outline to the existing castle geometry.
     * Unused colors remain visible but are identified as not participating.
     */
    private void drawCastles(Graphics2D graphics) {
        double cell = cellSize();
        Font originalFont = graphics.getFont();

        for (PlayerColor color : PlayerColor.values()) {
            Point2D center = castleCenter(color);
            double size = cell * 4.7;

            Shape castle = new Rectangle2D.Double(
                    center.getX() - size / 2,
                    center.getY() - size / 2,
                    size,
                    size);

            graphics.setColor(lightColor(color));
            graphics.fill(castle);

            graphics.setColor(darkColor(color));
            graphics.setStroke(new BasicStroke(
                    Math.max(2f, (float) cell * 0.07f)));
            graphics.draw(castle);

            boolean active = currentPlayer != null
                    && currentPlayer.getColor() == color;

            if (active) {
                double gap = cell * 0.12;

                Shape outline = new Rectangle2D.Double(
                        center.getX() - size / 2 - gap,
                        center.getY() - size / 2 - gap,
                        size + gap * 2,
                        size + gap * 2);

                graphics.setColor(new Color(30, 41, 59));
                graphics.setStroke(new BasicStroke(
                        Math.max(2f, (float) cell * 0.06f)));
                graphics.draw(outline);
            }

            Player owner = findPlayerByColor(color);

            String caption = owner == null
                    ? color.name() + " - Not playing"
                    : owner.getName() + " - " + color.name();

            if (active) {
                caption = "TURN: " + caption;
            }

            graphics.setFont(originalFont.deriveFont(
                    Font.BOLD,
                    (float) Math.max(10, cell * 0.27)));

            FontMetrics metrics = graphics.getFontMetrics();

            int availableWidth = Math.max(
                    1,
                    (int) (size - cell * 0.4));

            caption = fitText(caption, metrics, availableWidth);

            graphics.setColor(new Color(30, 41, 59));
            graphics.drawString(
                    caption,
                    (float) (center.getX()
                            - metrics.stringWidth(caption) / 2.0),
                    (float) (center.getY()
                            - size / 2 + cell * 0.48));
        }

        graphics.setFont(originalFont);
    }

    private Player findPlayerByColor(PlayerColor color) {
        for (Token token : tokens) {
            if (token != null
                    && token.getOwner() != null
                    && token.getOwner().getColor() == color) {
                return token.getOwner();
            }
        }

        return null;
    }

    /**
     * Keeps captions inside their castle without changing player names.
     */
    private String fitText(
            String text, FontMetrics metrics, int availableWidth) {

        if (metrics.stringWidth(text) <= availableWidth) {
            return text;
        }

        String suffix = "...";

        if (metrics.stringWidth(suffix) > availableWidth) {
            return "";
        }

        String shortened = text;

        while (!shortened.isEmpty()
                && metrics.stringWidth(shortened + suffix)
                > availableWidth) {
            shortened = shortened.substring(
                    0, shortened.length() - 1);
        }

        return shortened + suffix;
    }

    private void drawTokens(Graphics2D graphics) {
        tokenHitAreas.clear();

        Map<PlayerColor, Integer> castleSlots =
                new EnumMap<>(PlayerColor.class);

        double diameter = cellSize() * 0.66;

        for (Token token : tokens) {
            if (token == null
                    || token.getOwner() == null
                    || token.isFinished()) {
                continue;
            }

            PlayerColor color = token.getOwner().getColor();
            Point2D point;

            if (token.isInCastle()) {
                int slot = castleSlots.getOrDefault(color, 0);
                castleSlots.put(color, slot + 1);

                Point2D castle = castleCenter(color);
                double offset = cellSize() * 0.80;

                point = new Point2D.Double(
                        castle.getX()
                                + (slot % 2 == 0 ? -offset : offset),
                        castle.getY()
                                + ((slot / 2) % 2 == 0
                                ? -offset : offset));
            } else {
                point = getSquareCenter(token.getPosition());
            }

            if (point == null) {
                continue;
            }

            Shape circle = new Ellipse2D.Double(
                    point.getX() - diameter / 2,
                    point.getY() - diameter / 2,
                    diameter,
                    diameter);

            graphics.setColor(darkColor(color));
            graphics.fill(circle);

            graphics.setColor(Color.WHITE);
            graphics.setStroke(new BasicStroke(2f));
            graphics.draw(circle);

            drawTokenNumber(graphics, token, point, color);

            // Keep the real model ID for controller callbacks.
            tokenHitAreas.put(token.getId(), circle);
        }
    }

    /**
     * Displays a stable number within the owner's token list.
     * The visible number does not replace the globally unique token ID.
     */
    private void drawTokenNumber(
            Graphics2D graphics,
            Token token,
            Point2D center,
            PlayerColor color) {

        int index = token.getOwner().getTokens().indexOf(token);

        if (index < 0) {
            return;
        }

        String number = Integer.toString(index + 1);
        Font originalFont = graphics.getFont();

        graphics.setFont(originalFont.deriveFont(
                Font.BOLD,
                (float) Math.max(10, cellSize() * 0.30)));

        // White text has insufficient contrast on yellow tokens.
        graphics.setColor(color == PlayerColor.YELLOW
                ? new Color(30, 41, 59)
                : Color.WHITE);

        drawCenteredText(graphics, number, center);
        graphics.setFont(originalFont);
    }

    private void drawCenteredText(
            Graphics2D graphics, String text, Point2D center) {

        FontMetrics metrics = graphics.getFontMetrics();

        graphics.drawString(
                text,
                (float) (center.getX()
                        - metrics.stringWidth(text) / 2.0),
                (float) (center.getY()
                        + (metrics.getAscent()
                        - metrics.getDescent()) / 2.0));
    }

    /**
     * Maps logical positions to the existing board layout.
     * Route indices and color orientation are preserved.
     */
    private Point2D getSquareCenter(BoardPosition position) {
        if (position == null || board == null) {
            return null;
        }

        String id = position.pathId();
        int index = position.squareIndex();

        if (index < 0) {
            return null;
        }

        if (id.equals(BoardPath.COMMON_52)) {
            List<Point> route = classicRoute();

            return index < route.size()
                    ? toPixels(route.get(index))
                    : null;
        }

        if (id.equals(BoardPath.COMMON_64)
                || id.equals(BoardPath.COMMON_72)) {

            int min = id.equals(BoardPath.COMMON_64) ? -1 : -2;
            List<Point> route = outerRoute(min);

            return index < route.size()
                    ? toPixels(route.get(index))
                    : null;
        }

        if (index >= 6) {
            return null;
        }

        for (PlayerColor color : PlayerColor.values()) {
            if (id.equals(BoardPath.homeId(color))) {
                Point point;

                if (board.getDifficulty() == Difficulty.EASY) {
                    point = switch (color) {
                        case RED -> new Point(7, 13 - index);
                        case GREEN -> new Point(1 + index, 7);
                        case YELLOW -> new Point(7, 1 + index);
                        case BLUE -> new Point(13 - index, 7);
                    };
                } else {
                    point = switch (color) {
                        case RED -> new Point(1 + index, 7);
                        case GREEN -> new Point(7, 1 + index);
                        case YELLOW -> new Point(13 - index, 7);
                        case BLUE -> new Point(7, 13 - index);
                    };
                }

                return toPixels(point);
            }
        }

        return null;
    }

    /**
     * Returns the original 52-square route in its original index order.
     */
    private List<Point> classicRoute() {
        List<Point> route = new ArrayList<>(52);

        route.add(new Point(0, 6));

        for (int x = 1; x <= 5; x++) {
            route.add(new Point(x, 6));
        }

        for (int y = 5; y >= 0; y--) {
            route.add(new Point(6, y));
        }

        route.add(new Point(7, 0));
        route.add(new Point(8, 0));

        for (int y = 1; y <= 5; y++) {
            route.add(new Point(8, y));
        }

        for (int x = 9; x <= 14; x++) {
            route.add(new Point(x, 6));
        }

        route.add(new Point(14, 7));
        route.add(new Point(14, 8));

        for (int x = 13; x >= 9; x--) {
            route.add(new Point(x, 8));
        }

        for (int y = 9; y <= 14; y++) {
            route.add(new Point(8, y));
        }

        route.add(new Point(7, 14));
        route.add(new Point(6, 14));

        for (int y = 13; y >= 9; y--) {
            route.add(new Point(6, y));
        }

        for (int x = 5; x >= 0; x--) {
            route.add(new Point(x, 8));
        }

        route.add(new Point(0, 7));

        return route;
    }

    /**
     * Builds the original outer ring:
     * min = -1 produces 64 positions; min = -2 produces 72.
     */
    private List<Point> outerRoute(int min) {
        int max = 14 - min;
        List<Point> route = new ArrayList<>();

        for (int x = min; x <= max; x++) {
            route.add(new Point(x, min));
        }

        for (int y = min + 1; y <= max; y++) {
            route.add(new Point(max, y));
        }

        for (int x = max - 1; x >= min; x--) {
            route.add(new Point(x, max));
        }

        for (int y = max - 1; y > min; y--) {
            route.add(new Point(min, y));
        }

        return route;
    }

    private Point2D castleCenter(PlayerColor color) {
        Point point;

        if (board != null
                && board.getDifficulty() == Difficulty.EASY) {
            point = switch (color) {
                case RED -> new Point(2, 12);
                case GREEN -> new Point(2, 2);
                case YELLOW -> new Point(12, 2);
                case BLUE -> new Point(12, 12);
            };
        } else {
            point = switch (color) {
                case RED -> new Point(2, 2);
                case GREEN -> new Point(12, 2);
                case YELLOW -> new Point(12, 12);
                case BLUE -> new Point(2, 12);
            };
        }

        return toPixels(point);
    }

    private Point2D toPixels(Point grid) {
        double cell = cellSize();

        return new Point2D.Double(
                getWidth() / 2.0 + (grid.x - 7) * cell,
                getHeight() / 2.0 + (grid.y - 7) * cell);
    }

    /**
     * Uses the smaller component dimension to preserve square cells.
     */
    private double cellSize() {
        int gridWidth = board != null
                && board.getDifficulty() == Difficulty.HARD
                ? 19
                : board != null
                && board.getDifficulty() == Difficulty.MEDIUM
                ? 17
                : 15;

        return Math.max(
                1,
                Math.min(
                        (getWidth() - 30.0) / gridWidth,
                        (getHeight() - 30.0) / gridWidth));
    }

    private Color darkColor(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(202, 55, 65);
            case GREEN -> new Color(35, 150, 83);
            case BLUE -> new Color(49, 99, 202);
            case YELLOW -> new Color(224, 177, 24);
        };
    }

    private Color lightColor(PlayerColor color) {
        if (color == null) {
            return Color.WHITE;
        }

        Color strong = darkColor(color);

        return new Color(
                (strong.getRed() + 255 * 2) / 3,
                (strong.getGreen() + 255 * 2) / 3,
                (strong.getBlue() + 255 * 2) / 3);
    }

    private List<BoardPath> getAllPaths() {
        List<BoardPath> paths =
                new ArrayList<>(board.getCommonPaths());

        for (PlayerColor color : PlayerColor.values()) {
            paths.add(board.getHomePath(color));
        }

        return paths;
    }

    /**
     * Forwards the clicked token ID without deciding move legality.
     * GameController and TurnManager validate the selection.
     */
    private void handleBoardClick(Point point) {
        if (!isEnabled() || tokenSelectionHandler == null) {
            return;
        }

        for (Map.Entry<Integer, Shape> entry
                : tokenHitAreas.entrySet()) {

            if (entry.getValue().contains(point)) {
                tokenSelectionHandler.accept(entry.getKey());
                return;
            }
        }
    }

    public void refreshBoard() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::refreshBoard);
            return;
        }

        revalidate();
        repaint();
    }
}