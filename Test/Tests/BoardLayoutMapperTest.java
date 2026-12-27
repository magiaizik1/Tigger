package Tests;

import Model.Board;
import Model.BoardGenerator;
import Model.BoardPath;
import Model.BoardPosition;
import Model.Difficulty;
import Model.Player;
import Model.PlayerColor;
import Model.Square;
import Model.SquareType;
import Model.Token;
import Model.TokenState;
import Model.BoardLayoutMapper;
import Model.BonusContracts.CellDto;
import Model.BonusContracts.TokenDto;
import View.BoardView;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.*;

/** Tests public DTOs against the real model and desktop interaction geometry. */
class BoardLayoutMapperTest {

    private static final double EPSILON = 1e-9;
    private final BoardLayoutMapper mapper = new BoardLayoutMapper();

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void everyModelSquareIsMappedExactlyOnceWithItsActualMetadata(Difficulty difficulty) {
        for (long seed : List.of(8L, 30L, 194L)) {
            Board board = board(difficulty, seed);
            List<CellDto> mapped = mapper.cells(board);
            Map<BoardPosition, Square> expected = squares(board);
            Set<BoardPosition> visited = new HashSet<>();

            assertEquals(expected.size(), mapped.size());
            assertEquals(switch (difficulty) {
                case EASY -> 76;
                case MEDIUM -> 140;
                case HARD -> 212;
            }, mapped.size());

            for (CellDto dto : mapped) {
                BoardPosition location = position(dto);
                assertTrue(visited.add(location), "Duplicate logical cell: " + location);
                Square square = expected.get(location);
                assertNotNull(square, "Unexpected logical cell: " + location);
                assertEquals(square.getType(), dto.type());
                assertEquals(square.getOwnerColor(), dto.owner());
                assertEquals(square.getQuestionDifficulty(), dto.questionDifficulty());
                assertInBoard(dto.x(), dto.y());
                assertTrue(dto.w() > 0 && dto.h() > 0);
                assertTrue(dto.x() + dto.w() <= 1 + EPSILON);
                assertTrue(dto.y() + dto.h() <= 1 + EPSILON);
            }
            assertEquals(expected.keySet(), visited);
            for (PlayerColor color : PlayerColor.values()) {
                CellDto start = cell(mapped, board.getStartPosition(color));
                assertEquals(SquareType.START, start.type());
                assertEquals(color, start.owner());
                long ownedArrows = mapped.stream()
                        .filter(c -> c.type() == SquareType.ARROW && c.owner() == color).count();
                assertEquals(board.getCommonPaths().size(), ownedArrows);
                for (int index = 0; index < 6; index++) {
                    CellDto home = cell(mapped, new BoardPosition(BoardPath.homeId(color), index));
                    assertEquals(SquareType.HOME, home.type());
                    assertEquals(color, home.owner());
                }
            }
            assertEquals(mapped, mapper.cells(board));
        }
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void cellsOccupyDistinctGridSquaresAndCommonRoutesRemainContinuous(Difficulty difficulty) {
        Board board = board(difficulty, 18);
        List<CellDto> cells = mapper.cells(board);
        Set<String> gridSquares = new HashSet<>();
        double size = 1.0 / gridWidth(difficulty);
        for (CellDto cell : cells) {
            assertEquals(size, cell.w(), EPSILON);
            assertEquals(size, cell.h(), EPSILON);
            long column = Math.round(cell.x() / size);
            long row = Math.round(cell.y() / size);
            assertEquals(column * size, cell.x(), EPSILON);
            assertEquals(row * size, cell.y(), EPSILON);
            assertTrue(gridSquares.add(column + ":" + row),
                    "Different logical squares must not overlap: " + position(cell));
        }

        for (BoardPath path : board.getCommonPaths()) {
            for (int i = 0; i < path.size(); i++) {
                CellDto a = cell(cells, path.getSquare(i).getPosition());
                CellDto b = cell(cells, path.getSquare((i + 1) % path.size()).getPosition());
                double dx = Math.abs(a.x() - b.x());
                double dy = Math.abs(a.y() - b.y());
                assertTrue(dx <= size + EPSILON && dy <= size + EPSILON,
                        "Disconnected route segment: " + position(a) + " -> " + position(b));
                assertTrue(dx > EPSILON || dy > EPSILON);
                if (!path.getId().equals(BoardPath.COMMON_52)) {
                    assertEquals(size, dx + dy, EPSILON, "Outer rings follow the perimeter");
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void homePathsProgressTowardTheCorrectOwnerFinishRegion(Difficulty difficulty) {
        Board board = board(difficulty, 9);
        List<CellDto> cells = mapper.cells(board);
        for (PlayerColor color : PlayerColor.values()) {
            double previousDistance = Double.POSITIVE_INFINITY;
            for (Square square : board.getHomePath(color).getSquares()) {
                CellDto cell = cell(cells, square.getPosition());
                double x = cell.x() + cell.w() / 2;
                double y = cell.y() + cell.h() / 2;
                double distance = distanceFromCenter(x, y);
                assertTrue(distance < previousDistance);
                previousDistance = distance;
                assertOwnerSide(difficulty, color, x, y);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void castleSlotsAreDistinctAndHaveNoLogicalPath(Difficulty difficulty) {
        Board board = board(difficulty, 49);
        List<Player> players = players();
        List<TokenDto> tokens = mapper.tokens(board, players);
        assertEquals(16, tokens.size());
        for (Player player : players) {
            List<TokenDto> owned = tokens.stream().filter(t -> t.owner() == player.getColor()).toList();
            assertEquals(Player.TOKEN_COUNT, owned.size());
            assertFourDistinct(owned);
            for (TokenDto dto : owned) {
                assertEquals(TokenState.CASTLE, dto.state());
                assertNull(dto.pathId());
                assertNull(dto.index());
                assertInBoard(dto.x(), dto.y());
                assertCastleCorner(difficulty, dto);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void finishedTokensHaveSeparateVisualSlotsWithoutBecomingPathTokens(Difficulty difficulty) {
        Board board = board(difficulty, 14);
        List<Player> players = players();
        for (Player player : players) player.getTokens().forEach(Token::finish);

        List<TokenDto> dtos = mapper.tokens(board, players);
        assertEquals(16, dtos.size());
        assertEquals(16, dtos.stream().map(t -> t.x() + ":" + t.y()).distinct().count());
        for (PlayerColor color : PlayerColor.values()) {
            List<TokenDto> owned = dtos.stream().filter(t -> t.owner() == color).toList();
            assertFourDistinct(owned);
            for (TokenDto token : owned) {
                assertEquals(TokenState.FINISHED, token.state());
                assertNull(token.pathId());
                assertNull(token.index());
                assertInBoard(token.x(), token.y());
                assertOwnerSide(difficulty, color, token.x(), token.y());
                if (difficulty == Difficulty.HARD) {
                    double x = Math.abs(token.x() - 0.5) * gridWidth(difficulty);
                    double y = Math.abs(token.y() - 0.5) * gridWidth(difficulty);
                    double depth = color == PlayerColor.GREEN || color == PlayerColor.BLUE ? y : x;
                    double lateral = color == PlayerColor.GREEN || color == PlayerColor.BLUE ? x : y;
                    assertTrue(depth > lateral && depth < 1.5, "Inside the owner's HARD triangle");
                } else {
                    CellDto home = cell(mapper.cells(board), board.getHomePath(color).getSquare(5).getPosition());
                    assertInsideCell(token, home);
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void overlappingTokensKeepTheirRealIdsAndLogicalPosition(Difficulty difficulty) {
        Board board = board(difficulty, 12);
        List<Player> players = players();
        BoardPosition shared = board.getCommonPaths().getFirst().getSquare(7).getPosition();
        List<Token> original = allTokens(players);
        original.forEach(t -> t.enterCommonPath(shared));

        List<TokenDto> mapped = mapper.tokens(board, players);
        CellDto occupied = cell(mapper.cells(board), shared);
        assertEquals(16, mapped.size());
        assertEquals(16, mapped.stream().map(t -> t.x() + ":" + t.y()).distinct().count());
        for (int i = 0; i < original.size(); i++) {
            TokenDto dto = mapped.get(i);
            Token token = original.get(i);
            assertEquals(token.getId(), dto.tokenId());
            assertEquals(token.getOwner().getColor(), dto.owner());
            assertEquals(TokenState.COMMON_PATH, dto.state());
            assertEquals(shared, new BoardPosition(dto.pathId(), dto.index()));
            assertEquals(shared, token.getPosition());
            assertInsideCell(dto, occupied);
        }
        assertEquals(mapped, mapper.tokens(board, players));
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void previouslyReturnedDtosRemainImmutableWhenTheGameChanges(Difficulty difficulty) {
        Board board = board(difficulty, 15);
        List<Player> players = players();
        List<CellDto> cells = mapper.cells(board);
        List<TokenDto> before = mapper.tokens(board, players);
        Player player = players.getFirst();
        Token token = player.getTokens().getFirst();
        token.enterCommonPath(board.getStartPosition(player.getColor()));
        List<TokenDto> after = mapper.tokens(board, players);

        assertEquals(TokenState.CASTLE, before.getFirst().state());
        assertEquals(TokenState.COMMON_PATH, after.getFirst().state());
        assertNotEquals(before.getFirst(), after.getFirst());
        assertEquals(board.getStartPosition(player.getColor()),
                new BoardPosition(after.getFirst().pathId(), after.getFirst().index()));
        assertThrows(UnsupportedOperationException.class, () -> before.clear());
        assertThrows(UnsupportedOperationException.class, () -> cells.clear());
        assertEquals(cells, mapper.cells(board));
    }

    @Test
    void rejectsPositionsAbsentFromTheSuppliedBoardAndDuplicateIdentities() {
        Board board = board(Difficulty.EASY, 20);
        Player red = new Player("Red", PlayerColor.RED, 4);
        Player green = new Player("Green", PlayerColor.GREEN, 4);
        Player otherRed = new Player("Other red", PlayerColor.RED, 12);
        assertThrows(IllegalArgumentException.class, () -> mapper.tokens(board, List.of(red, green)));
        assertThrows(IllegalArgumentException.class, () -> mapper.tokens(board, List.of(red, otherRed)));
        Token token = red.getTokens().getFirst();
        token.enterCommonPath(new BoardPosition(BoardPath.COMMON_64, 0));
        assertThrows(IllegalArgumentException.class, () -> mapper.tokens(board, List.of(red)));
        token.enterCommonPath(new BoardPosition(BoardPath.COMMON_52, 52));
        assertThrows(IllegalArgumentException.class, () -> mapper.tokens(board, List.of(red)));
        token.enterHomePath(new BoardPosition(BoardPath.homeId(PlayerColor.RED), 6));
        assertThrows(IllegalArgumentException.class, () -> mapper.tokens(board, List.of(red)));
        assertTrue(mapper.tokens(board, List.of()).isEmpty());
        assertThrows(NullPointerException.class, () -> mapper.cells(null));
        assertThrows(NullPointerException.class, () -> mapper.tokens(board, null));
    }

    /**
     * The renderer and mapper must agree at every logical common square.
     * This compares actual public mouse selection, not private Swing fields or
     * another copy of the route formula.
     */
    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void allCommonRouteCoordinatesAgreeWithExistingDesktopClickTargets(Difficulty difficulty)
            throws Exception {
        Board board = board(difficulty, 31);
        List<Player> players = players();
        List<Token> tokens = allTokens(players);

        SwingUtilities.invokeAndWait(() -> {
            BoardView view = new BoardView();
            view.setSize(new Dimension(950, 680));
            view.setBoard(board);
            AtomicInteger selected = new AtomicInteger(-1);
            view.setTokenSelectionHandler(selected::set);

            for (BoardPath path : board.getCommonPaths()) {
                for (int offset = 0; offset < path.size(); offset += tokens.size()) {
                    tokens.forEach(Token::returnToCastle);
                    int count = Math.min(tokens.size(), path.size() - offset);
                    for (int i = 0; i < count; i++) {
                        tokens.get(i).enterCommonPath(path.getSquare(offset + i).getPosition());
                    }
                    view.setTokens(tokens);
                    paint(view);
                    assertDesktopClickTargets(view, mapper.tokens(board, players), selected);
                }
            }
        });
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void homeCastleAndGroupedTokenCoordinatesAgreeWithDesktopInteraction(Difficulty difficulty)
            throws Exception {
        Board board = board(difficulty, 42);
        List<Player> players = players();
        List<Token> tokens = allTokens(players);
        SwingUtilities.invokeAndWait(() -> {
            BoardView view = new BoardView();
            view.setSize(new Dimension(640, 640));
            view.setBoard(board);
            AtomicInteger selected = new AtomicInteger(-1);
            view.setTokenSelectionHandler(selected::set);

            for (int first = 0; first < 6; first += 4) {
                tokens.forEach(Token::returnToCastle);
                for (Player player : players) {
                    BoardPath home = board.getHomePath(player.getColor());
                    int count = Math.min(4, 6 - first);
                    for (int slot = 0; slot < count; slot++) {
                        player.getTokens().get(slot).enterHomePath(home.getSquare(first + slot).getPosition());
                    }
                }

                view.setTokens(tokens);
                paint(view);
                assertDesktopClickTargets(view, mapper.tokens(board, players), selected);
            }

            // Crowded square: every click must still refer to its own token ID.
            BoardPosition shared = board.getCommonPaths().getFirst().getSquare(3).getPosition();
            tokens.forEach(token -> token.enterCommonPath(shared));
            view.setTokens(tokens);
            paint(view);
            assertDesktopClickTargets(view, mapper.tokens(board, players), selected);

            tokens.forEach(Token::finish);
            view.setTokens(tokens);
            paint(view);
            for (TokenDto dto : mapper.tokens(board, players)) {
                selected.set(-1);
                click(view, dto);
                assertEquals(-1, selected.get(), "A finished token is never selectable");
            }
        });
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void allSupportedSeatCountsPreserveCastleHomeFinishAndClickGeometry(Difficulty difficulty)
            throws Exception {
        Board board = board(difficulty, 42);
        List<CellDto> cells = mapper.cells(board);
        List<Player> all = players();
        SwingUtilities.invokeAndWait(() -> {
            // The board stays the full authoritative topology even when seats are empty.
            for (int mask = 1; mask < (1 << all.size()); mask++) {
                if (Integer.bitCount(mask) < 2) continue;
                List<Player> active = new ArrayList<>();
                for (int index = 0; index < all.size(); index++)
                    if ((mask & (1 << index)) != 0) active.add(all.get(index));
                List<Token> tokens = allTokens(active);
                tokens.forEach(Token::returnToCastle);
                BoardView view = new BoardView();
                view.setSize(new Dimension(800, 650));
                view.setBoard(board);
                AtomicInteger selected = new AtomicInteger(-1);
                view.setTokenSelectionHandler(selected::set);
                view.setTokens(tokens);
                paint(view);
                var castles = mapper.tokens(board, active);
                assertEquals(active.size() * 4, castles.size());
                assertEquals(active.size() * 4L, castles.stream().map(t -> t.x() + ":" + t.y()).distinct().count());
                for (TokenDto token : castles) assertCastleCorner(difficulty, token);
                assertDesktopClickTargets(view, castles, selected);

                for (Player player : active) {
                    BoardPath path = board.getHomePath(player.getColor());
                    for (int i = 0; i < 4; i++)
                        player.getTokens().get(i).enterHomePath(path.getSquare(i).getPosition());
                }
                view.setTokens(tokens);
                paint(view);
                var homes = mapper.tokens(board, active);
                for (TokenDto token : homes)
                    assertInsideCell(token, cell(cells, new BoardPosition(token.pathId(), token.index())));
                assertDesktopClickTargets(view, homes, selected);

                tokens.forEach(Token::finish);
                view.setTokens(tokens);
                paint(view);
                var finished = mapper.tokens(board, active);
                assertEquals(active.size() * 4L, finished.stream().map(t -> t.x() + ":" + t.y()).distinct().count());
                for (TokenDto token : finished) {
                    assertOwnerSide(difficulty, token.owner(), token.x(), token.y());
                    assertNull(token.pathId());
                    assertNull(token.index());
                    selected.set(-1);
                    click(view, token);
                    assertEquals(-1, selected.get(), "Finished tokens cannot be selected");
                }
                assertEquals(cells, mapper.cells(board));
            }
        });
    }

    private static void assertDesktopClickTargets(BoardView view, List<TokenDto> dtos,
                                                   AtomicInteger selected) {
        for (TokenDto dto : dtos) {
            if (dto.state() == TokenState.FINISHED) continue;
            selected.set(-1);
            click(view, dto);
            assertEquals(dto.tokenId(), selected.get(),
                    "Desktop target differs from DTO: " + dto);
        }
    }

    private static void click(BoardView view, TokenDto dto) {
        // BoardView reserves 15 pixels on each side of the square board.
        double side = Math.min(view.getWidth(), view.getHeight()) - 30.0;
        int x = (int) Math.round((view.getWidth() - side) / 2 + dto.x() * side);
        int y = (int) Math.round((view.getHeight() - side) / 2 + dto.y() * side);
        view.dispatchEvent(new MouseEvent(view, MouseEvent.MOUSE_CLICKED,
                0, 0, x, y, 1, false, MouseEvent.BUTTON1));
    }

    private static void paint(BoardView view) {
        BufferedImage image = new BufferedImage(view.getWidth(), view.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            view.paint(graphics);
        } finally {
            graphics.dispose();
        }
    }

    private static Board board(Difficulty level, long seed) {
        return new BoardGenerator(new Random(seed)).createBoard(level);
    }

    private static List<Player> players() {
        List<Player> players = new ArrayList<>();
        int id = 17;
        for (PlayerColor color : PlayerColor.values()) {
            players.add(new Player(color.name(), color, id));
            id += 10;
        }
        return List.copyOf(players);
    }

    private static List<Token> allTokens(List<Player> players) {
        return players.stream().flatMap(player -> player.getTokens().stream()).toList();
    }

    private static Map<BoardPosition, Square> squares(Board board) {
        Map<BoardPosition, Square> result = new HashMap<>();
        List<BoardPath> paths = new ArrayList<>(board.getCommonPaths());
        for (PlayerColor color : PlayerColor.values()) paths.add(board.getHomePath(color));
        for (BoardPath path : paths) {
            for (Square square : path.getSquares()) {
                assertNull(result.put(square.getPosition(), square));
            }
        }
        return result;
    }

    private static CellDto cell(List<CellDto> cells, BoardPosition position) {
        return cells.stream().filter(c -> position(c).equals(position)).findFirst().orElseThrow();
    }

    private static BoardPosition position(CellDto cell) {
        return new BoardPosition(cell.pathId(), cell.index());
    }

    private static int gridWidth(Difficulty level) {
        return switch (level) {
            case EASY -> 15;
            case MEDIUM -> 17;
            case HARD -> 19;
        };
    }

    private static void assertInBoard(double x, double y) {
        assertTrue(Double.isFinite(x) && x >= 0 && x <= 1, "x = " + x);
        assertTrue(Double.isFinite(y) && y >= 0 && y <= 1, "y = " + y);
    }

    private static void assertInsideCell(TokenDto token, CellDto cell) {
        assertTrue(token.x() >= cell.x() - EPSILON && token.x() <= cell.x() + cell.w() + EPSILON);
        assertTrue(token.y() >= cell.y() - EPSILON && token.y() <= cell.y() + cell.h() + EPSILON);
    }

    private static double distanceFromCenter(double x, double y) {
        return Math.hypot(x - 0.5, y - 0.5);
    }

    private static void assertFourDistinct(List<TokenDto> tokens) {
        assertEquals(4, tokens.size());
        assertEquals(4, tokens.stream().map(t -> t.x() + ":" + t.y()).distinct().count());
    }

    private static void assertOwnerSide(Difficulty level, PlayerColor owner, double x, double y) {
        boolean correct = level == Difficulty.EASY
                ? switch (owner) {
                    case RED -> y > 0.5;
                    case GREEN -> x < 0.5;
                    case YELLOW -> y < 0.5;
                    case BLUE -> x > 0.5;
                }
                : switch (owner) {
                    case RED -> x < 0.5;
                    case GREEN -> y < 0.5;
                    case YELLOW -> x > 0.5;
                    case BLUE -> y > 0.5;
                };
        assertTrue(correct, "Position lies on the wrong owner side: " + owner);
    }

    private static void assertCastleCorner(Difficulty level, TokenDto token) {
        boolean left = token.x() < 0.5;
        boolean top = token.y() < 0.5;
        boolean correct = level == Difficulty.EASY
                ? switch (token.owner()) {
                    case RED -> left && !top;
                    case GREEN -> left && top;
                    case YELLOW -> !left && top;
                    case BLUE -> !left && !top;
                }
                : switch (token.owner()) {
                    case RED -> left && top;
                    case GREEN -> !left && top;
                    case YELLOW -> !left && !top;
                    case BLUE -> left && !top;
                };
        assertTrue(correct, "Castle maps to the wrong corner: " + token);
    }
}
