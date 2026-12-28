package View;

import Model.AccessProfile;
import Model.Board;
import Model.BonusContracts.CellDto;
import Model.BonusContracts.CommandType;
import Model.BonusContracts.GameSnapshot;
import Model.BonusContracts.MoveDto;
import Model.BonusContracts.PlayerDto;
import Model.BonusContracts.TokenDto;
import Model.Game;
import Model.GameStateListener;
import Model.BoardPath;
import Model.BoardPosition;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;
import Model.Token;

import javax.swing.JPanel;
import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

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
import java.awt.event.HierarchyEvent;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Path2D;
import java.awt.geom.Line2D;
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
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * Renders the logical board using the game's dark-and-gold theme.
 *
 * Responsibilities:
 * - Translate logical positions into screen coordinates.
 * - Display squares, castles and numbered tokens.
 * - Highlight the active player's castle.
 * - Forward token clicks to the controller.
 *
 * This class never moves tokens or evaluates game rules.
 * Construct and access this component on the Swing EDT.
 */
public class BoardView extends JPanel implements GameStateListener {

    private Integer selectedTokenId;
    private GameSnapshot dtoSnapshot;
    private AccessProfile accessProfile = AccessProfile.defaults();
    private Integer previewTokenId;
    private boolean readOnly;

    private Set<Integer> highlightedTokenIds = Set.of();
    private Game observedGame;
    private final Model.BlockService blockService = new Model.BlockService();

    /** Called by the controller only after accepting a selection. */
    public void setSelectedToken(Integer tokenId) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setSelectedToken(tokenId));
            return;
        }
        selectedTokenId = tokenId;
        repaint();
    }

    void setHighlightedTokenIds(Set<Integer> ids) {
        if (!highlightedTokenIds.equals(ids)) {
            highlightedTokenIds = Set.copyOf(ids);
            repaint();
        }
    }

    @Override
    public void onGameStateChanged(Game game) {
        java.util.Objects.requireNonNull(game, "game is required");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> onGameStateChanged(game));
            return;
        }
        clearSnapshotMode();
        boolean gameChanged = observedGame != game;
        observedGame = game;
        board = game.getBoard();
        tokens = game.getPlayers().stream()
                .flatMap(player -> player.getTokens().stream())
                .toList();

        // Re-publishing the same game must not erase a still-valid selection.
        // A new game (even one reusing token IDs), a finished/removed token,
        // or a change of active player invalidates the previous highlight.
        if (gameChanged || (selectedTokenId != null
                && tokens.stream().noneMatch(token ->
                        token != null && !token.isFinished()
                        && token.getId() == selectedTokenId))) {
            selectedTokenId = null;
        }
        setCurrentPlayer(game.isFinished() ? null : game.getCurrentPlayer());
        tokenHitAreas.clear();
        refreshBoard();
    }

    private static final Color BACKGROUND = UiTheme.CREAM;
    private static final Color GOLD = new Color(238, 185, 94);
    private static final Color INK = new Color(35, 44, 58);
    private static final Color NORMAL_CELL = new Color(248, 243, 231);
    private static final Color CELL_BORDER = new Color(167, 176, 190);
    static final BasicStroke CELL_BORDER_STROKE = new BasicStroke(0.85f);

    private static final HardSquareRenderer HARD_SQUARES = new HardSquareRenderer(NORMAL_CELL, INK, GOLD, CELL_BORDER);

    private Board board;
    private List<Token> tokens = new ArrayList<>();
    private Player currentPlayer;
    private IntConsumer tokenSelectionHandler;

    // Hit areas are generated from the same geometry used to paint tokens.
    private final Map<Integer, Shape> tokenHitAreas = new HashMap<>();

    private double pulsePhase;

    // Presentation-only timer; it does not update model state.
    private final Timer activePlayerTimer = new Timer(60, event -> {
        pulsePhase += 0.16;
        repaint();
    });

    public BoardView() {
        setPreferredSize(new Dimension(640, 640));
        setBackground(BACKGROUND);
        setFocusable(true);
        getAccessibleContext().setAccessibleName("Game board");
        installSnapshotKeyboardNavigation();

        addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                if (dtoSnapshot != null && !readOnly && isEnabled())
                    setMovePreview(snapshotHit(event.getPoint()));
            }
        });
        addMouseListener(new MouseAdapter() {
            @Override public void mouseExited(MouseEvent event) {
                if (dtoSnapshot != null) setMovePreview(null);
            }
        });

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                handleBoardClick(event.getPoint());
            }
        });

        // Stop animation when the board is hidden or disposed.
        addHierarchyListener(event -> {
            long flags = event.getChangeFlags();

            if ((flags & (HierarchyEvent.SHOWING_CHANGED
                    | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0) {
                updateActivePlayerAnimation();
            }
        });
    }

    public void setBoard(Board board) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBoard(board));
            return;
        }

        clearSnapshotMode();
        if (this.board != board) {
            selectedTokenId = null;
            observedGame = null;
        }
        this.board = board;
        tokenHitAreas.clear();
        updateActivePlayerAnimation();
        refreshBoard();
    }

    /**
     * Copies the collection while retaining read-only access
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
        if (selectedTokenId != null && copy.stream().noneMatch(token ->
                token != null && !token.isFinished()
                        && token.getId() == selectedTokenId)) {
            selectedTokenId = null;
        }
        tokenHitAreas.clear();
        refreshBoard();
    }

    /**
     * Resets the pulse only when turn ownership changes.
     */
    public void setCurrentPlayer(Player player) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setCurrentPlayer(player));
            return;
        }

        if (currentPlayer != player) {
            pulsePhase = 0;
            selectedTokenId = null;
        }

        currentPlayer = player;
        updateActivePlayerAnimation();
        repaint();
    }

    private void updateActivePlayerAnimation() {
        boolean active = dtoSnapshot != null
                ? dtoSnapshot.activePlayer() != null && !dtoSnapshot.paused() && !dtoSnapshot.abandoned()
                        && dtoSnapshot.phase() != Model.TurnPhase.GAME_FINISHED
                : board != null && currentPlayer != null;
        if (isShowing() && active && !readOnly && !accessProfile.reducedMotion()) {
            if (!activePlayerTimer.isRunning()) {
                activePlayerTimer.start();
            }
        } else {
            activePlayerTimer.stop();
        }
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

            if (dtoSnapshot != null) {
                paintSnapshot(g);
                return;
            }
            if (board == null) {
                tokenHitAreas.clear();
                g.setColor(accessProfile.highContrast() ? Color.WHITE : UiTheme.GOLD_INK);
                g.drawString(
                        "Board will appear after game setup",
                        20,
                        30);
                return;
            }

            // Fill decorative gaps before painting logical board elements.
            if (board.getDifficulty() != Difficulty.HARD) drawCenterFillers(g);
            drawPaths(g);
            drawSquares(g);
            if (board.getDifficulty() == Difficulty.HARD) drawCenter(g);
            drawCastles(g);
            drawTokens(g);

        } finally {
            g.dispose();
        }
    }

    /**
     * Fills the four visual gaps between the board's arms.
     *
     * These rectangles are decorative background elements:
     * they have no logical position, route index or click handler.
     */
    private void drawCenterFillers(Graphics2D graphics) {
        double size = cellSize();

        int[][] corners = {
                {6, 6},
                {8, 6},
                {6, 8},
                {8, 8}
        };

        for (int[] corner : corners) {
            Point2D center = toPixels(
                    new Point(corner[0], corner[1]));

            Shape cell = new Rectangle2D.Double(
                    center.getX() - size / 2,
                    center.getY() - size / 2,
                    size,
                    size);

            graphics.setColor(NORMAL_CELL);
            graphics.fill(cell);

            graphics.setColor(CELL_BORDER);
            graphics.setStroke(CELL_BORDER_STROKE);
            graphics.draw(cell);
        }
    }

    private void drawPaths(Graphics2D graphics) {
        if (board.getDifficulty() != Difficulty.HARD) drawCenter(graphics);

        graphics.setStroke(new BasicStroke(1.25f));
        graphics.setColor(new Color(157, 173, 195));

        for (BoardPath path : getAllPaths()) {
            for (int index = 0; index < path.size() - 1; index++) {
                drawConnection(
                        graphics,
                        path.getSquare(index).getPosition(),
                        path.getSquare(index + 1).getPosition());
            }

            if (!path.isHomePath() && path.size() > 0) {
                drawConnection(
                        graphics,
                        path.getSquare(path.size() - 1).getPosition(),
                        path.getSquare(0).getPosition());
            }
        }
    }

    private void drawConnection(
            Graphics2D graphics,
            BoardPosition from,
            BoardPosition to) {

        Point2D a = getSquareCenter(from);
        Point2D b = getSquareCenter(to);

        if (a != null && b != null) {
            graphics.drawLine(
                    (int) a.getX(),
                    (int) a.getY(),
                    (int) b.getX(),
                    (int) b.getY());
        }
    }

    private void drawCenter(Graphics2D graphics) {
        int cx = getWidth() / 2;
        int cy = getHeight() / 2;
        int radius = (int) Math.round(cellSize() * (board.getDifficulty() == Difficulty.HARD ? 1.5 : 0.5));

        boolean easy = board.getDifficulty() == Difficulty.EASY;

        // Preserve the original color orientation for each difficulty.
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

    /**
     * Uses touching cells to create a continuous visual route.
     * Logical square positions and indices remain unchanged.
     */
    private void drawSquares(Graphics2D graphics) {
        double size = cellSize();
        Font originalFont = graphics.getFont();

        graphics.setFont(originalFont.deriveFont(
                Font.BOLD,
                (float) Math.max(10, size * 0.42)));

        for (BoardPath path : getAllPaths()) {
            for (Square square : path.getSquares()) {
                // The sixth logical home cell is represented by its finish triangle.
                if (board.getDifficulty() == Difficulty.HARD && path.isHomePath()
                        && square.getPosition().squareIndex() == path.size() - 1) continue;
                Point2D point = getSquareCenter(square.getPosition());

                if (point == null) {
                    continue;
                }

                paintSquare(graphics, square, point, size, board.getDifficulty());
            }
        }

        graphics.setFont(originalFont);
    }

    static final Color SAFE_TILE = new Color(183, 224, 188);
    static final Color SURPRISE_TILE = new Color(209, 178, 242);

    /** Shared by the board and its legend at their respective tile sizes. */
    static void paintSquare(Graphics2D graphics, Square square, Point2D point, double size,
                            Difficulty difficulty) {
        PlayerColor owner = square.getOwnerColor();
        String arrow = arrowSymbol(owner, difficulty);
        if (difficulty == Difficulty.HARD && HARD_SQUARES.paint(graphics, square, point, size,
                owner == null ? INK : darkColor(owner), arrow)) {
            return;
        }
        Shape cell = new Rectangle2D.Double(point.getX() - size / 2, point.getY() - size / 2, size, size);
        graphics.setColor(squareColor(square));
        graphics.fill(cell);
        graphics.setColor(CELL_BORDER);
        graphics.setStroke(CELL_BORDER_STROKE);
        graphics.draw(cell);
        String symbol = switch (square.getType()) {
            case START -> "#";
            case SAFE -> "★";
            case ARROW -> arrow;
            case QUESTION -> "?";
            case SURPRISE -> "!";
            default -> "";
        };
        if (!symbol.isEmpty()) {
            graphics.setColor(square.getType() == SquareType.QUESTION
                    && square.getQuestionDifficulty() == Difficulty.HARD ? Color.WHITE : INK);
            drawCenteredText(graphics, symbol, point);
        }
    }

    private static Color squareColor(Square square) {
        return switch (square.getType()) {
            case NORMAL -> NORMAL_CELL;

            case START, ARROW, HOME ->
                    lightColor(square.getOwnerColor());

            case SAFE -> SAFE_TILE;
            case SURPRISE -> SURPRISE_TILE;

            case QUESTION ->
                    questionColor(square.getQuestionDifficulty());
        };
    }

    static Color questionColor(Difficulty difficulty) {
        if (difficulty == null) {
            return new Color(225, 225, 225);
        }

        return switch (difficulty) {
            case EASY -> new Color(117, 217, 142);
            case MEDIUM -> new Color(255, 226, 113);
            case HARD -> new Color(223, 86, 86);
        };
    }

    private static String arrowSymbol(PlayerColor color, Difficulty difficulty) {
        if (color == null) {
            return "→";
        }

        if (difficulty == Difficulty.EASY) {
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
     * Combines a permanent turn caption with a smooth gold pulse.
     * Turn identity remains readable throughout the animation.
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
                double intensity = (Math.sin(pulsePhase) + 1) / 2;
                double gap = cell * (0.10 + intensity * 0.06);

                Shape outline = new Rectangle2D.Double(
                        center.getX() - size / 2 - gap,
                        center.getY() - size / 2 - gap,
                        size + gap * 2,
                        size + gap * 2);

                graphics.setColor(new Color(
                        238,
                        185,
                        94,
                        (int) (120 + intensity * 135)));

                graphics.setStroke(new BasicStroke(
                        (float) (2 + intensity * 2)));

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

            caption = fitText(
                    caption,
                    metrics,
                    Math.max(1, (int) (size - cell * 0.4)));

            graphics.setColor(INK);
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

    private String fitText(
            String text,
            FontMetrics metrics,
            int availableWidth) {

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

    /** Four non-overlapping presentation slots inside each HARD finish triangle. */
    private Point2D hardFinishCenter(PlayerColor color, int slot) {
        double cell = cellSize();
        double depth = slot < 3 ? 1.14 : 0.66;
        double lateral = slot < 3 ? (slot - 1) * 0.58 : 0;
        double x = getWidth() / 2.0, y = getHeight() / 2.0;
        return switch (color) {
            case GREEN -> new Point2D.Double(x + lateral * cell, y - depth * cell);
            case YELLOW -> new Point2D.Double(x + depth * cell, y + lateral * cell);
            case BLUE -> new Point2D.Double(x - lateral * cell, y + depth * cell);
            case RED -> new Point2D.Double(x - depth * cell, y - lateral * cell);
        };
    }

    private BoardPosition displayedPosition(Token token) {
        if (token.isFinished() && board != null) {
            BoardPath home = board.getHomePath(token.getOwner().getColor());
            return home.getSquare(home.size() - 1).getPosition();
        }
        return token.getPosition();
    }

    private void drawTokens(Graphics2D graphics) {
        tokenHitAreas.clear();

        Map<PlayerColor, Integer> castleSlots =
                new EnumMap<>(PlayerColor.class);

        Map<PlayerColor, Integer> finishSlots = new EnumMap<>(PlayerColor.class);
        Map<BoardPosition, List<Token>> occupants = new HashMap<>();
        for (Token token : tokens) {
            if (token != null && displayedPosition(token) != null
                    && !(board.getDifficulty() == Difficulty.HARD && token.isFinished())) {
                occupants.computeIfAbsent(displayedPosition(token), key -> new ArrayList<>()).add(token);
            }
        }
        // Block status belongs to the Model; painting only chooses its outline.
        for (Map.Entry<BoardPosition, List<Token>> entry : occupants.entrySet()) {
            if (hasDoubleBlockIndicator(entry.getKey(), entry.getValue())) {
                Point2D center = getSquareCenter(entry.getKey());
                if (center != null) {
                    double size = cellSize() * 0.94;
                    graphics.setColor(GOLD);
                    graphics.setStroke(new BasicStroke(3f));
                    graphics.draw(new Rectangle2D.Double(center.getX() - size / 2,
                            center.getY() - size / 2, size, size));
                }
            }
        }

        for (Token token : tokens) {
            if (token == null
                    || token.getOwner() == null) {
                continue;
            }

            PlayerColor color = token.getOwner().getColor();
            double diameter = cellSize() * 0.76;
            Point2D point;

            if (board.getDifficulty() == Difficulty.HARD && token.isFinished()) {
                int slot = finishSlots.getOrDefault(color, 0);
                finishSlots.put(color, slot + 1);
                point = hardFinishCenter(color, slot);
                diameter = cellSize() * 0.45;
            } else if (token.isInCastle()) {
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
                point = getSquareCenter(displayedPosition(token));
                List<Token> group = occupants.get(displayedPosition(token));
                if (point != null && group != null && group.size() > 1) {
                    int slot = group.indexOf(token);
                    int columns = (int) Math.ceil(Math.sqrt(group.size()));
                    int rows = (group.size() + columns - 1) / columns;
                    double spacing = cellSize() * 0.88 / columns;
                    diameter = spacing * 0.88;
                    point = new Point2D.Double(
                            point.getX() + (slot % columns - (columns - 1) / 2.0) * spacing,
                            point.getY() + (slot / columns - (rows - 1) / 2.0) * spacing);
                }
            }

            if (point == null) {
                continue;
            }

            Shape circle = new Ellipse2D.Double(
                    point.getX() - diameter / 2,
                    point.getY() - diameter / 2,
                    diameter,
                    diameter);

            // Decorative depth does not alter the token's click target.
            graphics.setColor(new Color(0, 0, 0, 85));
            graphics.fill(new Ellipse2D.Double(
                    point.getX() - diameter / 2 + cellSize() * 0.05,
                    point.getY() - diameter / 2 + cellSize() * 0.08,
                    diameter,
                    diameter));

            graphics.setColor(darkColor(color));
            graphics.fill(circle);

            graphics.setColor(new Color(255, 255, 255, 95));
            graphics.fill(new Ellipse2D.Double(
                    point.getX() - diameter * 0.24,
                    point.getY() - diameter * 0.30,
                    diameter * 0.35,
                    diameter * 0.18));

            graphics.setColor(Color.WHITE);
            graphics.setStroke(new BasicStroke(2f));
            graphics.draw(circle);

            boolean selected = selectedTokenId != null && selectedTokenId == token.getId();
            if (selected || highlightedTokenIds.contains(token.getId())) {
                graphics.setColor(GOLD);
                graphics.setStroke(new BasicStroke(selected ? 3f : 2.5f));
                graphics.draw(circle);
            }
            drawTokenNumber(graphics, token, point, color, diameter);

            // Controller callbacks always receive the real model ID.
            if (!token.isFinished()) {
                tokenHitAreas.put(token.getId(), circle);
            }
        }
    }

    /**
     * Uses the Model when a game has been published. Setter-based updates
     * also support standalone boards, so their indicator uses only the active
     * tokens supplied for display. This fallback never determines move legality.
     */
    private boolean hasDoubleBlockIndicator(
            BoardPosition position, List<Token> occupants) {

        if (observedGame != null && observedGame.getBoard() == board) {
            return blockService.isDoubleBlock(observedGame, position);
        }

        Map<Player, Integer> activeCounts = new HashMap<>();
        for (Token token : occupants) {
            if ((token.isOnCommonPath() || token.isOnHomePath())
                    && position.equals(token.getPosition())) {
                int count = activeCounts.merge(token.getOwner(), 1, Integer::sum);
                if (count >= 2) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Displays a stable number within the owner's token list.
     * The label does not replace the globally unique model ID.
     */
    private void drawTokenNumber(
            Graphics2D graphics,
            Token token,
            Point2D center,
            PlayerColor color, double diameter) {

        int index = token.getOwner().getTokens().indexOf(token);

        if (index < 0) {
            return;
        }

        Font originalFont = graphics.getFont();

        graphics.setFont(originalFont.deriveFont(
                Font.BOLD,
                (float) (board.getDifficulty() == Difficulty.HARD && token.isFinished()
                        ? Math.max(1, diameter * 0.62) : Math.max(10, cellSize() * 0.30))));

        graphics.setColor(
                color == PlayerColor.YELLOW ? INK : Color.WHITE);

        drawCenteredText(
                graphics,
                Integer.toString(index + 1),
                center);

        graphics.setFont(originalFont);
    }

    private static void drawCenteredText(
            Graphics2D graphics,
            String text,
            Point2D center) {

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
     * Preserves the original route-index mapping and color orientation.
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

            List<Point> route = outerRoute(
                    id.equals(BoardPath.COMMON_64) ? -1 : -2);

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
     * min = -1 creates 64 positions; min = -2 creates 72 positions.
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

    private static Color darkColor(PlayerColor color) {
        return switch (color) {
            case RED -> new Color(202, 55, 65);
            case GREEN -> new Color(35, 150, 83);
            case BLUE -> new Color(49, 99, 202);
            case YELLOW -> new Color(224, 177, 24);
        };
    }

    private static Color lightColor(PlayerColor color) {
        if (color == null) {
            return NORMAL_CELL;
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
     * Forwards token selection to the controller.
     * Selection legality remains in the model.
     */
    private void handleBoardClick(Point point) {
        if (!isEnabled() || tokenSelectionHandler == null) {
            return;
        }

        if (dtoSnapshot != null) {
            if (readOnly) return;
            Integer id = snapshotHit(point);
            if (id != null && snapshotEligibleIds().contains(id)) tokenSelectionHandler.accept(id);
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

    // Bonus DTO rendering. The legacy Board/Token API remains available for
    // the original controllers until they are connected to the shared engine.

    /** Displays authoritative geometry. Older versions are valid during replay. */
    public void renderSnapshot(GameSnapshot state) {
        Objects.requireNonNull(state, "Snapshot is required");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> renderSnapshot(state)); return;
        }
        if (dtoSnapshot == null || !dtoSnapshot.gameId().equals(state.gameId())
                || dtoSnapshot.version() != state.version()) {
            previewTokenId = null;
            selectedTokenId = null;
            pulsePhase = 0;
        }
        dtoSnapshot = state;
        observedGame = null;
        tokenHitAreas.clear();
        if (previewTokenId != null && !snapshotEligibleIds().contains(previewTokenId)) previewTokenId = null;
        describeSnapshot();
        updateActivePlayerAnimation();
        refreshBoard();
    }

    /** Read-only boards cannot forward token input, even if a frame contains legal moves. */
    public void setReadOnly(boolean value) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setReadOnly(value)); return;
        }
        readOnly = value;
        if (value) { previewTokenId = null; selectedTokenId = null; }
        updateActivePlayerAnimation();
        describeSnapshot();
        repaint();
    }

    public void setMovePreview(Integer tokenId) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setMovePreview(tokenId)); return;
        }
        previewTokenId = tokenId != null && !readOnly && isEnabled() && dtoSnapshot != null
                && snapshotEligibleIds().contains(tokenId)
                && dtoSnapshot.legalMoves().stream().anyMatch(move -> move.tokenId() == tokenId)
                ? tokenId : null;
        describeSnapshot();
        repaint();
    }

    public void setAccessProfile(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile is required");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setAccessProfile(profile)); return;
        }
        accessProfile = profile;
        int side = 640 * profile.boardPercent() / 100;
        setPreferredSize(new Dimension(side, side));
        setBackground(profile.highContrast() ? Color.BLACK : BACKGROUND);
        updateActivePlayerAnimation();
        refreshBoard();
    }

    private void clearSnapshotMode() {
        dtoSnapshot = null;
        previewTokenId = null;
        readOnly = false;
        getAccessibleContext().setAccessibleDescription(null);
    }

    private Set<Integer> snapshotEligibleIds() {
        if (dtoSnapshot == null || readOnly || dtoSnapshot.paused() || dtoSnapshot.abandoned()
                || dtoSnapshot.phase() == Model.TurnPhase.GAME_FINISHED) return Set.of();
        Set<Integer> ids = new LinkedHashSet<>();
        if (dtoSnapshot.allowedCommands().contains(CommandType.SELECT_TOKEN)) {
            for (MoveDto move : dtoSnapshot.legalMoves()) ids.add(move.tokenId());
        } else if (dtoSnapshot.allowedCommands().contains(CommandType.SELECT_OPPONENT_TOKEN)
                && dtoSnapshot.pending() != null) {
            ids.addAll(dtoSnapshot.pending().eligibleTokenIds());
        }
        ids.removeIf(id -> dtoSnapshot.tokens().stream().noneMatch(token ->
                token.tokenId() == id && token.state() != Model.TokenState.FINISHED));
        return ids;
    }

    private static String avatar(PlayerDto player) {
        if (player == null) return "default";
        return switch (player.avatarId()) {
            case "tiger", "fox", "owl", "panda", "rabbit", "koala", "cat" -> player.avatarId();
            default -> "default";
        };
    }

    private static String style(PlayerDto player) {
        if (player == null) return "default";
        return switch (player.tokenStyle()) {
            case "star", "diamond", "ring", "stripe", "shield" -> player.tokenStyle();
            default -> "default";
        };
    }

    private void describeSnapshot() {
        if (dtoSnapshot == null) return;
        String text = readOnly ? "Read-only replay board" : "Turn: " + dtoSnapshot.activePlayer();
        if (dtoSnapshot.paused()) text += ". Paused.";
        if (!readOnly && !snapshotEligibleIds().isEmpty()) {
            text += ". Legal token IDs: " + snapshotEligibleIds()
                    + ". Use left/right arrows and Enter to choose.";
            if (previewTokenId != null) text += " Preview token " + previewTokenId;
        }
        for (PlayerDto player : dtoSnapshot.players()) {
            text += ". " + player.name() + " (" + player.color() + "), avatar " + avatar(player)
                    + ", token style " + style(player);
        }
        getAccessibleContext().setAccessibleDescription(text);
        setToolTipText(text);
    }

    private void installSnapshotKeyboardNavigation() {
        getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "nextSnapshotToken");
        getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "previousSnapshotToken");
        getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "chooseSnapshotToken");
        getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "chooseSnapshotToken");
        getActionMap().put("nextSnapshotToken", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { cycleToken(1); }
        });
        getActionMap().put("previousSnapshotToken", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { cycleToken(-1); }
        });
        getActionMap().put("chooseSnapshotToken", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                if (dtoSnapshot != null && !readOnly && isEnabled() && tokenSelectionHandler != null
                        && selectedTokenId != null && snapshotEligibleIds().contains(selectedTokenId))
                    tokenSelectionHandler.accept(selectedTokenId);
            }
        });
    }

    private void cycleToken(int direction) {
        if (readOnly || !isEnabled()) return;
        List<Integer> ids = new ArrayList<>(snapshotEligibleIds());
        if (ids.isEmpty()) return;
        int index = selectedTokenId == null ? -1 : ids.indexOf(selectedTokenId);
        selectedTokenId = ids.get(index < 0 ? (direction > 0 ? 0 : ids.size() - 1)
                : Math.floorMod(index + direction, ids.size()));
        setMovePreview(selectedTokenId);
        repaint();
    }

    private Integer snapshotHit(Point point) {
        return tokenHitAreas.entrySet().stream().filter(entry -> entry.getValue().contains(point))
                .min(java.util.Comparator.<Map.Entry<Integer, Shape>>comparingDouble(entry -> {
                    Rectangle2D bounds = entry.getValue().getBounds2D();
                    return point.distanceSq(bounds.getCenterX(), bounds.getCenterY());
                }).thenComparingInt(Map.Entry::getKey)).map(Map.Entry::getKey).orElse(null);
    }

    private void paintSnapshot(Graphics2D g) {
        double side = Math.max(1, Math.min(getWidth(), getHeight()) - 20);
        double x0 = (getWidth() - side) / 2, y0 = (getHeight() - side) / 2;
        double grid = switch (dtoSnapshot.difficulty()) { case EASY -> 15; case MEDIUM -> 17; case HARD -> 19; };
        double unit = side / grid;
        tokenHitAreas.clear();
        Map<BoardPosition, Point2D> centers = new HashMap<>();
        Set<Integer> eligible = snapshotEligibleIds();
        Map<PlayerColor, PlayerDto> players = new EnumMap<>(PlayerColor.class);
        for (PlayerDto player : dtoSnapshot.players()) players.put(player.color(), player);
        for (PlayerColor color : PlayerColor.values()) {
            boolean easy = dtoSnapshot.difficulty() == Difficulty.EASY;
            boolean left = easy ? color == PlayerColor.RED || color == PlayerColor.GREEN
                    : color == PlayerColor.RED || color == PlayerColor.BLUE;
            boolean top = easy ? color == PlayerColor.GREEN || color == PlayerColor.YELLOW
                    : color == PlayerColor.RED || color == PlayerColor.GREEN;
            double cx = x0 + side / 2 + (left ? -5 : 5) * unit;
            double cy = y0 + side / 2 + (top ? -5 : 5) * unit;
            Rectangle2D castle = new Rectangle2D.Double(cx - 2.35 * unit, cy - 2.35 * unit, 4.7 * unit, 4.7 * unit);
            Color seat = accessibleColor(color);
            g.setColor(accessProfile.highContrast() ? Color.BLACK : seat); g.fill(castle);
            boolean active = !readOnly && !dtoSnapshot.paused() && !dtoSnapshot.abandoned()
                    && dtoSnapshot.phase() != Model.TurnPhase.GAME_FINISHED
                    && (dtoSnapshot.pending() == null ? dtoSnapshot.activePlayer() : dtoSnapshot.pending().actor()) == color;
            g.setColor(active ? GOLD : accessProfile.highContrast() ? Color.WHITE : darkColor(color));
            g.setStroke(new BasicStroke(active ? (float)(2.5 + (accessProfile.reducedMotion() ? 0 : .7 * Math.sin(pulsePhase))) : 1.5f));
            g.draw(castle);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(7, (int)(unit * .38))));
            g.setColor(accessProfile.highContrast() ? Color.WHITE : contrast(seat));
            PlayerDto player = players.get(color);
            String caption = (active && unit >= 20 ? "TURN: " : "") + color.name();
            drawCenteredText(g, caption, new Point2D.Double(cx, cy - 1.79 * unit));
            String name = player == null ? "Not playing" : player.name();
            while (g.getFontMetrics().stringWidth(name) > 4.15 * unit && name.length() > 2) {
                name = name.substring(0, name.offsetByCodePoints(0, name.codePointCount(0, name.length()) - 1));
            }
            drawCenteredText(g, name, new Point2D.Double(cx, cy + 1.48 * unit));
            if (unit >= 25 && player != null && !avatar(player).equals("default")) {
                drawCenteredText(g, avatar(player), new Point2D.Double(cx, cy + 1.94 * unit));
            }
            for (int slot = 0; slot < 4; slot++) {
                double sx = cx + (slot % 2 == 0 ? -.8 : .8) * unit;
                double sy = cy + (slot / 2 == 0 ? -.8 : .8) * unit;
                g.setColor(accessProfile.highContrast() ? Color.WHITE : contrast(seat));
                g.setStroke(new BasicStroke(1));
                g.draw(new Ellipse2D.Double(sx-.36*unit,sy-.36*unit,.72*unit,.72*unit));
            }
        }
        for (CellDto cell : dtoSnapshot.cells()) {
            Rectangle2D rect = new Rectangle2D.Double(x0 + cell.x() * side, y0 + cell.y() * side,
                    cell.w() * side, cell.h() * side);
            centers.put(new BoardPosition(cell.pathId(), cell.index()), new Point2D.Double(rect.getCenterX(), rect.getCenterY()));
            if (dtoSnapshot.difficulty() == Difficulty.HARD && cell.pathId().startsWith("HOME_") && cell.index() == 5) continue;
            Color fill = accessProfile.highContrast() ? new Color(32,32,32) : switch (cell.type()) {
                case QUESTION -> questionColor(cell.questionDifficulty());
                case SAFE -> SAFE_TILE;
                case SURPRISE -> SURPRISE_TILE;
                case START, ARROW, HOME -> cell.owner() == null ? NORMAL_CELL : accessibleColor(cell.owner());
                default -> NORMAL_CELL;
            };
            g.setColor(fill); g.fill(rect);
            g.setStroke(new BasicStroke(1));
            g.setColor(accessProfile.highContrast() ? Color.WHITE : CELL_BORDER); g.draw(rect);
            String mark = switch (cell.type()) {
                case QUESTION -> "?" + cell.questionDifficulty().name().charAt(0);
                case SAFE -> "★";
                case SURPRISE -> "!";
                case START -> cell.owner() == null ? "S" : cell.owner().name().substring(0,1);
                case ARROW -> cell.owner() == null ? "→" : arrowSymbol(cell.owner(), dtoSnapshot.difficulty());
                case HOME -> cell.owner() == null ? "" : cell.owner().name().substring(0,1);
                default -> "";
            };
            if (!mark.isEmpty()) {
                g.setColor(contrast(fill));
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(9, (int)(unit * .42))));
                drawCenteredText(g, mark, new Point2D.Double(rect.getCenterX(), rect.getCenterY()));
            }
        }
        if (dtoSnapshot.difficulty() == Difficulty.HARD) {
            double cx = x0 + side / 2, cy = y0 + side / 2, r = 1.5 * unit;
            PlayerColor[] order = {PlayerColor.GREEN, PlayerColor.YELLOW, PlayerColor.BLUE, PlayerColor.RED};
            double[] xs = {cx-r,cx+r,cx+r,cx-r}, ys = {cy-r,cy-r,cy+r,cy+r};
            for (int i = 0; i < 4; i++) {
                Path2D triangle = new Path2D.Double();
                triangle.moveTo(cx,cy); triangle.lineTo(xs[i],ys[i]); triangle.lineTo(xs[(i+1)%4],ys[(i+1)%4]); triangle.closePath();
                Color fill = accessProfile.highContrast() ? Color.BLACK : accessibleColor(order[i]);
                g.setColor(fill); g.fill(triangle); g.setColor(contrast(fill)); g.draw(triangle);
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(9, (int)(unit*.4))));
                drawCenteredText(g, order[i].name().substring(0,1), new Point2D.Double(
                        (cx+xs[i]+xs[(i+1)%4])/3, (cy+ys[i]+ys[(i+1)%4])/3));
            }
        }
        if (previewTokenId != null && eligible.contains(previewTokenId)) {
            dtoSnapshot.legalMoves().stream().filter(move -> move.tokenId() == previewTokenId).findFirst().ifPresent(move -> {
                Path2D line = new Path2D.Double();
                TokenDto moving = dtoSnapshot.tokens().stream().filter(token -> token.tokenId() == previewTokenId).findFirst().orElse(null);
                if (moving == null) return;
                line.moveTo(x0 + moving.x() * side, y0 + moving.y() * side);
                for (BoardPosition position : move.path()) {
                    Point2D center = centers.get(position);
                    if (center != null) line.lineTo(center.getX(), center.getY());
                }
                g.setStroke(new BasicStroke(Math.max(3f, (float)(unit*.14)), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(INK); g.draw(line);
                g.setStroke(new BasicStroke(Math.max(1.5f, (float)(unit*.07))));
                g.setColor(Color.WHITE); g.draw(line);
            });
        }
        Map<PlayerColor, Integer> numbering = new EnumMap<>(PlayerColor.class);
        for (TokenDto token : dtoSnapshot.tokens()) {
            int number = numbering.merge(token.owner(), 1, Integer::sum);
            double r = Math.max(6, unit * .31), cx = x0 + token.x() * side, cy = y0 + token.y() * side;
            Shape shape = tokenShape(token.owner(), cx, cy, r);
            Color color = accessibleColor(token.owner());
            g.setColor(color); g.fill(shape);
            drawSnapshotTokenStyle(g, shape, style(players.get(token.owner())), cx, cy, r, contrast(color));
            g.setStroke(new BasicStroke(eligible.contains(token.tokenId()) && isEnabled() ? 3 : 1.4f));
            g.setColor(eligible.contains(token.tokenId()) && isEnabled() ? GOLD : contrast(color)); g.draw(shape);
            if (Objects.equals(selectedTokenId, token.tokenId()) || Objects.equals(previewTokenId, token.tokenId())) {
                g.setColor(Color.WHITE); g.setStroke(new BasicStroke(2));
                g.draw(new Ellipse2D.Double(cx-r-3,cy-r-3,2*r+6,2*r+6));
            }
            g.setColor(contrast(color));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(8, (int)(unit*.25))));
            String label = token.owner().name().substring(0,1) + number;
            if (!style(players.get(token.owner())).equals("default")) {
                double labelWidth = g.getFontMetrics().stringWidth(label) + 2;
                Graphics2D labelBackground = (Graphics2D) g.create();
                try {
                    labelBackground.clip(shape);
                    labelBackground.setColor(color);
                    labelBackground.fill(new Rectangle2D.Double(cx-labelWidth/2,
                            cy-g.getFontMetrics().getHeight()/2.0,labelWidth,g.getFontMetrics().getHeight()));
                } finally { labelBackground.dispose(); }
                g.setColor(contrast(color));
            }
            drawCenteredText(g, label, new Point2D.Double(cx,cy));
            if (eligible.contains(token.tokenId()) && isEnabled() && !readOnly) tokenHitAreas.put(token.tokenId(), shape);
        }
    }

    private static void drawSnapshotTokenStyle(Graphics2D g, Shape shape, String style,
                                               double x, double y, double r, Color ink) {
        if (style.equals("default")) return;
        Graphics2D pattern = (Graphics2D) g.create();
        try {
            pattern.clip(shape);
            pattern.setColor(ink);
            pattern.setStroke(new BasicStroke(Math.max(1f, (float)(r*.13))));
            switch (style) {
                case "ring" -> pattern.draw(new Ellipse2D.Double(x-r*.75,y-r*.75,r*1.5,r*1.5));
                case "stripe" -> {
                    for (int i = -2; i <= 2; i++) {
                        double offset = i*r*.72;
                        pattern.draw(new Line2D.Double(x-r+offset,y+r,x+r+offset,y-r));
                    }
                }
                case "star", "diamond", "shield" -> {
                    Path2D mark = new Path2D.Double();
                    int points = style.equals("star") ? 10 : style.equals("diamond") ? 4 : 5;
                    for (int i = 0; i < points; i++) {
                        double angle = -Math.PI/2 + i*2*Math.PI/points;
                        double radius = r*.83*(style.equals("star") && i%2==1 ? .48 : 1);
                        double px = x+Math.cos(angle)*radius, py = y+Math.sin(angle)*radius;
                        if (i==0) mark.moveTo(px,py); else mark.lineTo(px,py);
                    }
                    mark.closePath();
                    pattern.draw(mark);
                }
                default -> { }
            }
        } finally { pattern.dispose(); }
    }

    private Shape tokenShape(PlayerColor color, double x, double y, double r) {
        if (accessProfile.colorMode() == AccessProfile.ColorMode.STANDARD || color == PlayerColor.RED)
            return new Ellipse2D.Double(x-r,y-r,2*r,2*r);
        if (color == PlayerColor.BLUE) return new Rectangle2D.Double(x-r,y-r,2*r,2*r);
        Path2D shape = new Path2D.Double();
        shape.moveTo(x,y-r);
        shape.lineTo(x+r,y+(color == PlayerColor.GREEN ? r : 0));
        if (color == PlayerColor.YELLOW) shape.lineTo(x,y+r);
        shape.lineTo(x-r,y+(color == PlayerColor.GREEN ? r : 0));
        shape.closePath();
        return shape;
    }

    /** The palette matches the accessibility settings preview. */
    private Color accessibleColor(PlayerColor color) {
        int index = switch (color) {
            case RED -> 0; case BLUE -> 1; case GREEN -> 2; case YELLOW -> 3;
        };
        int[] colors = switch (accessProfile.colorMode()) {
            case STANDARD -> null;
            case PROTAN -> new int[]{0xd55e00, 0x0072b2, 0x009e73, 0xf0e442};
            case DEUTAN -> new int[]{0xe69f00, 0x0072b2, 0xcc79a7, 0x56b4e9};
            case TRITAN -> new int[]{0xd55e00, 0x009e73, 0xcc79a7, 0xf0e442};
            case MONOCHROME -> new int[]{0x4b4b4b, 0x858585, 0xbdbdbd, 0xf2f2f2};
        };
        return colors == null ? lightColor(color) : new Color(colors[index]);
    }

    private static Color contrast(Color fill) {
        return .299*fill.getRed()+.587*fill.getGreen()+.114*fill.getBlue() > 140 ? Color.BLACK : Color.WHITE;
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


