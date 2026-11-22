package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Model.*;
import View.BoardView;

/** Public rendering and mouse interaction without private hit-area access. */
class BoardViewFunctionalTest {

    @Test
    void finishingATokenRemovesItsOldHitTargetWithoutRemovingOtherTokens()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                for (PlayerColor color : PlayerColor.values()) {
                    Board board = TestBoards.create(level);
                    Player owner = new Player(color.name(), color, 100);

                    Token finishing = owner.getTokens().get(0);
                    Token other = owner.getTokens().get(1);

                    finishing.enterHomePath(
                            new BoardPosition(BoardPath.homeId(color), 4));

                    other.enterCommonPath(board.getStartPosition(color));

                    BoardView view =
                            view(board, owner, List.of(finishing));

                    AtomicInteger selected = new AtomicInteger(-1);
                    view.setTokenSelectionHandler(selected::set);

                    paint(view);
                    Point oldPoint = findClickableToken(view, selected);

                    finishing.finish();
                    view.setTokens(List.of(finishing, other));
                    view.refreshBoard();
                    paint(view);

                    selected.set(-1);
                    click(view, oldPoint);

                    assertEquals(
                            -1,
                            selected.get(),
                            "A finished token must not leave an active board target");

                    findClickableToken(view, selected);
                    assertEquals(other.getId(), selected.get());
                }
            }
        });
    }

    @Test
    void actualCaptureRefreshMakesTheCapturedTokenSelectableInItsCastle()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            Board board = TestBoards.create(Difficulty.EASY);
            Player red = new Player("Red", PlayerColor.RED, 1);
            Player blue = new Player("Blue", PlayerColor.BLUE, 5);

            Token mover = red.getTokens().get(0);
            Token captured = blue.getTokens().get(0);

            BoardView castleProbe =
                    view(board, blue, List.of(captured));

            AtomicInteger castleSelection = new AtomicInteger(-1);
            castleProbe.setTokenSelectionHandler(castleSelection::set);
            paint(castleProbe);

            Point castlePoint =
                    findClickableToken(castleProbe, castleSelection);

            mover.enterCommonPath(
                    new BoardPosition(BoardPath.COMMON_52, 41));

            captured.enterCommonPath(
                    new BoardPosition(BoardPath.COMMON_52, 44));

            MovementService movement = new MovementService(
                    new RouteResolver(),
                    new BlockService(),
                    new CaptureService());

            Game game = new Game(
                    List.of(red, blue), board, Difficulty.EASY, movement);

            BoardView targetProbe =
                    view(board, blue, List.of(captured));

            AtomicInteger targetSelection = new AtomicInteger(-1);
            targetProbe.setTokenSelectionHandler(targetSelection::set);
            paint(targetProbe);

            Point targetPoint =
                    findClickableToken(targetProbe, targetSelection);

            BoardView view =
                    view(board, red, List.of(mover, captured));

            AtomicInteger selected = new AtomicInteger(-1);
            view.setTokenSelectionHandler(selected::set);
            paint(view);

            game.getTurnManager().registerRoll(
                    game,
                    new DiceRollResult(Difficulty.EASY, 3, null));

            Move move = movement.getLegalMoves(
                            game, game.getCurrentRoll())
                    .stream()
                    .filter(candidate -> candidate.getToken() == mover)
                    .findFirst()
                    .orElseThrow();

            MoveResult result = movement.executeMove(game, move);

            assertEquals(List.of(captured), result.getCapturedTokens());

            view.refreshBoard();
            paint(view);

            click(view, castlePoint);
            assertEquals(captured.getId(), selected.get());

            click(view, targetPoint);
            assertEquals(mover.getId(), selected.get());
        });
    }

    @Test
    void individualCastleCommonAndHomeTokensReportTheirExactIdsInEveryDifficulty()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                Board board = TestBoards.create(level);

                for (PlayerColor color : PlayerColor.values()) {
                    Player owner = new Player(
                            color.name(),
                            color,
                            100 + color.ordinal() * 4);

                    Token token = owner.getTokens().get(2);
                    List<BoardPosition> places = new ArrayList<>();
                    places.add(null);

                    for (BoardPath path : board.getCommonPaths()) {
                        places.add(new BoardPosition(path.getId(), 4));
                    }

                    places.add(
                            new BoardPosition(BoardPath.homeId(color), 2));

                    for (BoardPosition position : places) {
                        if (position == null) {
                            token.returnToCastle();
                        } else if (position.pathId().equals(
                                BoardPath.homeId(color))) {

                            token.enterHomePath(position);
                        } else {
                            token.enterCommonPath(position);
                        }

                        BoardView view =
                                view(board, owner, List.of(token));

                        AtomicInteger selected = new AtomicInteger(-1);
                        AtomicInteger calls = new AtomicInteger();

                        view.setTokenSelectionHandler(id -> {
                            selected.set(id);
                            calls.incrementAndGet();
                        });

                        paint(view);
                        Point point = findClickableToken(view, selected);

                        assertEquals(token.getId(), selected.get());

                        calls.set(0);
                        click(view, point);

                        assertEquals(1, calls.get());
                        assertEquals(token.getId(), selected.get());

                        calls.set(0);
                        click(view, new Point(-10, -10));

                        assertEquals(0, calls.get());
                    }
                }
            }
        });
    }

    @Test
    void refreshingAMovedTokenRemovesItsOldHitAreaAndKeepsOtherTokensSelectable()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            Board board = TestBoards.create(Difficulty.EASY);
            Player red = new Player("Red", PlayerColor.RED, 1);
            Player blue = new Player("Blue", PlayerColor.BLUE, 5);

            Token moving = red.getTokens().get(0);
            Token other = blue.getTokens().get(0);

            moving.enterCommonPath(
                    new BoardPosition(BoardPath.COMMON_52, 41));

            other.enterCommonPath(
                    board.getStartPosition(PlayerColor.BLUE));

            AtomicInteger selected = new AtomicInteger(-1);
            BoardView view = view(board, red, List.of(moving));
            view.setTokenSelectionHandler(selected::set);

            paint(view);
            Point oldPoint = findClickableToken(view, selected);

            moving.enterCommonPath(
                    new BoardPosition(BoardPath.COMMON_52, 44));

            view.refreshBoard();
            paint(view);
            selected.set(-1);

            Point newPoint = findClickableToken(view, selected);
            assertNotEquals(oldPoint, newPoint);

            selected.set(-1);
            click(view, oldPoint);
            assertEquals(-1, selected.get());

            BoardView otherProbe =
                    view(board, blue, List.of(other));

            AtomicInteger otherId = new AtomicInteger(-1);
            otherProbe.setTokenSelectionHandler(otherId::set);
            paint(otherProbe);

            Point otherPoint =
                    findClickableToken(otherProbe, otherId);

            view.setTokens(List.of(moving, other));
            view.refreshBoard();
            paint(view);

            click(view, newPoint);
            assertEquals(moving.getId(), selected.get());

            click(view, otherPoint);
            assertEquals(other.getId(), selected.get());
        });
    }

    @Test
    void sameSquareTokensRemainIndividuallySelectableAfterRefresh()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            Board board = TestBoards.create(Difficulty.EASY);
            Player red = new Player("Red", PlayerColor.RED, 1);

            Token first = red.getTokens().get(0);
            Token second = red.getTokens().get(1);

            first.enterCommonPath(
                    TestBoards.pos(BoardPath.COMMON_52, 41));

            second.enterCommonPath(first.getPosition());

            BoardView view =
                    view(board, red, List.of(first, second));

            Set<Integer> selected = new HashSet<>();
            view.setTokenSelectionHandler(selected::add);

            paint(view);
            scanClicks(view);

            Set<Integer> before = Set.copyOf(selected);
            selected.clear();

            view.refreshBoard();
            paint(view);
            scanClicks(view);

            Set<Integer> after = Set.copyOf(selected);
            Set<Integer> expected =
                    Set.of(first.getId(), second.getId());

            assertAll(
                    "Each shared-square token is selectable before and after refresh",
                    () -> assertEquals(expected, before, "Before refresh"),
                    () -> assertEquals(expected, after, "After refresh"));
        });
    }

    @Test
    void questionDifficultyColorsRemainGreenYellowAndRedAfterRefresh()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : new Difficulty[] {
                    Difficulty.MEDIUM, Difficulty.HARD}) {

                Board board = TestBoards.create(level);
                Board rotated = TestBoards.create(level, true);

                Player red = new Player("Red", PlayerColor.RED, 1);
                Token marker = red.getTokens().get(0);

                for (Difficulty questionLevel : Difficulty.values()) {
                    BoardPosition position = board.getCommonPaths().stream()
                            .flatMap(path -> path.getSquares().stream())
                            .filter(square ->
                                    square.getType() == SquareType.QUESTION
                                            && square.getQuestionDifficulty()
                                                    == questionLevel)
                            .findFirst()
                            .orElseThrow()
                            .getPosition();

                    Difficulty changedLevel = switch (questionLevel) {
                        case EASY -> Difficulty.MEDIUM;
                        case MEDIUM -> Difficulty.HARD;
                        case HARD -> Difficulty.EASY;
                    };

                    assertEquals(
                            changedLevel,
                            rotated.getSquare(position)
                                    .getQuestionDifficulty());

                    marker.enterCommonPath(position);

                    BoardView original =
                            view(board, red, List.of(marker));

                    AtomicInteger chosen = new AtomicInteger(-1);
                    original.setTokenSelectionHandler(chosen::set);
                    paint(original);

                    Point region = findClickableToken(original, chosen);

                    original.setTokens(List.of());
                    BoardView changed = view(rotated, red, List.of());

                    for (int refresh = 0; refresh < 3; refresh++) {
                        original.refreshBoard();
                        changed.refreshBoard();

                        BufferedImage a = render(original);
                        BufferedImage b = render(changed);

                        int matchingChangedPixels = 0;

                        for (int dy = -8; dy <= 8; dy++) {
                            for (int dx = -8; dx <= 8; dx++) {
                                int x = region.x + dx;
                                int y = region.y + dy;

                                if (x < 0 || x >= 640
                                        || y < 0 || y >= 640) {
                                    continue;
                                }

                                if (a.getRGB(x, y) != b.getRGB(x, y)
                                        && questionHue(
                                                new Color(a.getRGB(x, y), true),
                                                questionLevel)
                                        && questionHue(
                                                new Color(b.getRGB(x, y), true),
                                                changedLevel)) {

                                    matchingChangedPixels++;
                                }
                            }
                        }

                        // Unchanged decorations cannot satisfy this assertion.
                        assertTrue(
                                matchingChangedPixels >= 3,
                                "Question-specific color transition missing: "
                                        + level + " / " + questionLevel);
                    }
                }
            }
        });
    }

    @Test
    void paintingEveryDifficultyDoesNotChangeTokenPositionsOrStates()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                Board board = new BoardGenerator(
                        new Random(42)).createBoard(level);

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
                        player.getTokens().subList(1, 4).stream()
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

            Board board = new BoardGenerator(
                    new Random(42)).createBoard(Difficulty.EASY);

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

            Board board = new BoardGenerator(
                    new Random(42)).createBoard(Difficulty.EASY);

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

            Board board = new BoardGenerator(
                    new Random(42)).createBoard(Difficulty.EASY);

            List<Token> input =
                    new ArrayList<>(player.getTokens());

            BoardView view = view(board, player, input);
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

    private static boolean questionHue(Color color, Difficulty level) {
        return switch (level) {
            case EASY ->
                color.getGreen() > color.getRed() + 20
                        && color.getGreen() > color.getBlue() + 20;

            case MEDIUM ->
                color.getRed() > 170
                        && color.getGreen() > 140
                        && color.getBlue() < color.getRed() - 30
                        && color.getBlue() < color.getGreen() - 30;

            case HARD ->
                color.getRed() > color.getGreen() + 50
                        && color.getRed() > color.getBlue() + 50;
        };
    }

    private static BufferedImage render(BoardView view) {
        view.setSize(640, 640);

        BufferedImage image = new BufferedImage(
                640, 640, BufferedImage.TYPE_INT_ARGB);

        Graphics2D graphics = image.createGraphics();

        try {
            view.paint(graphics);
        } finally {
            graphics.dispose();
        }

        return image;
    }

    private static void paint(BoardView view) {
        render(view);
    }

    private static void scanClicks(BoardView view) {
        for (int y = 4; y < 640; y += 8) {
            for (int x = 4; x < 640; x += 8) {
                click(view, new Point(x, y));
            }
        }
    }

    private static void click(BoardView view, Point point) {
        view.dispatchEvent(
                new MouseEvent(
                        view,
                        MouseEvent.MOUSE_CLICKED,
                        0, 0,
                        point.x, point.y,
                        1, false,
                        MouseEvent.BUTTON1));
    }

    private static BoardView view(
            Board board, Player player, List<Token> tokens) {

        BoardView view = new BoardView();
        view.setBoard(board);
        view.setTokens(tokens);
        view.setCurrentPlayer(player);
        return view;
    }

    private static Point findClickableToken(
            BoardView view, AtomicInteger selected) {

        for (int y = 4; y < 640; y += 8) {
            for (int x = 4; x < 640; x += 8) {
                Point point = new Point(x, y);
                click(view, point);

                if (selected.get() >= 0) {
                    return point;
                }
            }
        }

        throw new AssertionError("No displayed token could be selected");
    }
}