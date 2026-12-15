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

                    Point region = tokenCenter(original, marker.getId());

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


    /**
     * I2-M3: a double block must have a distinct visual representation,
     * not merely two overlapping tokens. A protected mixed-color occupancy
     * provides a negative control with the same number of drawn tokens.
     *
     * This deliberately detects the missing indicator in older BoardView
     * implementations; it must not be weakened to a token-count assertion.
     */
    @Test
    void doubleBlockIndicatorAppearsAndDisappearsAfterTheBlockBreaks()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                Board board = TestBoards.create(level);
                BoardPosition safe = TestBoards.pos(
                        TestBoards.outer(level), 3);

                assertEquals(SquareType.SAFE, board.getSquare(safe).getType());

                Player red = new Player("Red", PlayerColor.RED, 1);
                Player blue = new Player("Blue", PlayerColor.BLUE, 5);
                Token first = red.getTokens().get(0);
                Token top = red.getTokens().get(1);
                Token foreign = blue.getTokens().get(0);

                first.enterCommonPath(safe);
                top.enterCommonPath(safe);
                foreign.enterCommonPath(safe);

                BoardView single = view(board, red, List.of(top));
                BoardView mixed = view(board, red, List.of(foreign, top));
                BoardView doubled = view(board, red, List.of(first, top));
                Point center = tokenCenter(single, top.getId());

                BufferedImage singleImage = render(single);
                BufferedImage mixedImage = render(mixed);
                BufferedImage doubleImage = render(doubled);

                assertTrue(
                        changedPixels(doubleImage, mixedImage, center, 22) > 12,
                        "A friendly double block needs a visible indicator "
                                + "distinct from an ordinary mixed-color stack: "
                                + level);

                // Remove one of the friendly tokens while leaving the top
                // token at exactly the same displayed square.
                first.enterCommonPath(
                        TestBoards.pos(TestBoards.outer(level), 10));
                doubled.refreshBoard();
                BufferedImage brokenImage = render(doubled);

                assertEquals(
                        0,
                        changedPixels(brokenImage, singleImage, center, 22),
                        "The double-block indicator must disappear when "
                                + "the second token moves away: " + level);
            }
        });
    }

    /**
     * I2-M3: visible square decorations are part of the View contract.
     * Swap a target special square with a normal square in a separate valid
     * board. This changes only public board data, not drawing internals.
     */
    @Test
    void safeSurpriseAndArrowsHaveVisibleMarkersAfterBoardReplacement()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                Board original = TestBoards.create(level);
                List<BoardPosition> targets = new ArrayList<>();
                targets.add(TestBoards.pos(TestBoards.outer(level), 3));
                if (level != Difficulty.EASY) {
                    targets.add(TestBoards.pos(TestBoards.outer(level), 7));
                }
                targets.addAll(TestBoards.arrows(level).keySet());

                for (BoardPosition target : targets) {
                    SquareType type = original.getSquare(target).getType();
                    assertTrue(type == SquareType.SAFE
                                    || type == SquareType.SURPRISE
                                    || type == SquareType.ARROW,
                            "Fixture precondition: " + target);

                    BoardPosition normal = TestBoards.pos(target.pathId(), 4);

                    assertEquals(
                            SquareType.NORMAL,
                            original.getSquare(normal).getType());

                    Board swapped = swapSquareContents(original, target, normal);
                    BoardView view = view(original, null, List.of());
                    Point center = squareCenter(original, target);
                    BufferedImage before = render(view);

                    view.setBoard(swapped);
                    view.refreshBoard();
                    BufferedImage after = render(view);

                    assertTrue(
                            changedPixels(before, after, center, 12) > 20,
                            type + " must have a visible marker at " + target
                                    + " on " + level);

                    assertTrue(
                            darkSymbolPixels(before, center, 7)
                                    > darkSymbolPixels(after, center, 7) + 2,
                            type + " must have an identifiable glyph or "
                                    + "symbol, not only a background tint: "
                                    + level + " / " + target);

                    view.setBoard(original);
                    view.refreshBoard();
                    BufferedImage restored = render(view);
                    assertEquals(
                            0,
                            changedPixels(before, restored, center, 12),
                            "Restoring the board must restore its marker: "
                                    + level + " / " + target);
                }
            }
        });
    }

    /**
     * An ARROW must visibly retain the owner's color. The assertions use
     * broad relative-channel relationships, not private paint constants.
     */
    @Test
    void arrowsUseTheirOwnersColorsInAllApplicableRings()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : Difficulty.values()) {
                Board board = TestBoards.create(level);
                BoardView view = view(board, null, List.of());
                BufferedImage image = render(view);

                for (var entry : TestBoards.arrows(level).entrySet()) {
                    BoardPosition position = entry.getKey();
                    PlayerColor owner = entry.getValue();

                    assertEquals(
                            SquareType.ARROW,
                            board.getSquare(position).getType());
                    assertEquals(owner, board.getSquare(position).getOwnerColor());

                    Point center = squareCenter(board, position);
                    int matching = ownerTintPixels(image, center, owner, 10);

                    assertTrue(
                            matching >= 22,
                            "ARROW must visibly show the owner color: "
                                    + level + " / " + owner + " / " + position
                                    + " (matching pixels=" + matching + ")");
                }
            }
        });
    }

    /**
     * On replacing the board or clearing the token list, no hit target from
     * the previous presentation should remain active after painting.
     */
    @Test
    void replacingBoardOrClearingTokensDoesNotKeepStaleTargets()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            BoardView view = new BoardView();
            Board board = TestBoards.create(Difficulty.EASY);
            Player owner = new Player("Red", PlayerColor.RED, 1);
            Token token = owner.getTokens().get(0);
            token.enterCommonPath(TestBoards.pos(BoardPath.COMMON_52, 41));

            view.setBoard(board);
            view.setCurrentPlayer(owner);
            view.setTokens(List.of(token));

            AtomicInteger selected = new AtomicInteger(-1);
            view.setTokenSelectionHandler(selected::set);
            render(view);
            Point old = findClickableToken(view, selected);

            view.setBoard(null);
            render(view);
            selected.set(-1);
            click(view, old);
            assertEquals(-1, selected.get());

            view.setBoard(board);
            view.setTokens(List.of());
            render(view);
            selected.set(-1);
            click(view, old);
            assertEquals(-1, selected.get());
        });
    }

    // A4: component-level checks; full GameView resizing is tested separately.
    private static final int[][] A4_BOARD_SIZES = {
        {680, 800}, {760, 900}, {760, 960}, {860, 1180}, {680, 800}
    };

    @Test
    void hardCrowdedTokensRemainSelectableAcrossBoardResizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Board board = TestBoards.create(Difficulty.HARD);
            Player red = new Player("Red", PlayerColor.RED, 1);
            BoardPosition position = TestBoards.pos(BoardPath.COMMON_72, 3);
            List<Token> tokens = red.getTokens();
            for (Token token : tokens) {
                token.enterCommonPath(position);
            }
            BoardView boardView = view(board, red, tokens);
            Set<Integer> selected = new HashSet<>();
            Set<Integer> expected = new HashSet<>();
            for (Token token : tokens) expected.add(token.getId());
            boardView.setTokenSelectionHandler(selected::add);

            for (int[] size : A4_BOARD_SIZES) {
                String context = size[0] + "x" + size[1];
                boardView.refreshBoard();
                render(boardView, size[0], size[1]);
                selected.clear();
                // Use a finer grid for the small targets of four stacked tokens.
                for (int y = 2; y < boardView.getHeight(); y += 4) {
                    for (int x = 2; x < boardView.getWidth(); x += 4) {
                        click(boardView, new Point(x, y));
                    }
                }
                assertEquals(expected, selected, context);
                selected.clear();
                click(boardView, new Point(-10, -10));
                assertTrue(selected.isEmpty(), context);
                for (Token token : tokens) {
                    assertEquals(position, token.getPosition(), context);
                    assertEquals(TokenState.COMMON_PATH, token.getState(), context);
                }
            }
        });
    }

    @Test
    void questionColorsFollowBoardReplacementAcrossResizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (Difficulty level : new Difficulty[] {Difficulty.MEDIUM, Difficulty.HARD}) {
                Board original = TestBoards.create(level);
                Board rotated = TestBoards.create(level, true);
                Player red = new Player("Red", PlayerColor.RED, 1);
                Token marker = red.getTokens().get(0);
                BoardView display = view(original, red, List.of());

                for (Difficulty questionLevel : Difficulty.values()) {
                    BoardPosition position = original.getCommonPaths().stream()
                            .flatMap(path -> path.getSquares().stream())
                            .filter(square -> square.getType() == SquareType.QUESTION
                                    && square.getQuestionDifficulty() == questionLevel)
                            .findFirst().orElseThrow().getPosition();
                    Difficulty changedLevel = switch (questionLevel) {
                        case EASY -> Difficulty.MEDIUM;
                        case MEDIUM -> Difficulty.HARD;
                        case HARD -> Difficulty.EASY;
                    };
                    assertEquals(changedLevel, rotated.getSquare(position).getQuestionDifficulty());
                    marker.enterCommonPath(position);
                    BoardView probe = view(original, red, List.of(marker));

                    for (int[] size : A4_BOARD_SIZES) {
                        Point center = tokenCenter(probe, marker.getId(), size[0], size[1]);
                        display.setBoard(original);
                        display.refreshBoard();
                        BufferedImage before = render(display, size[0], size[1]);
                        display.setBoard(rotated);
                        display.refreshBoard();
                        BufferedImage after = render(display, size[0], size[1]);
                        int matches = 0;
                        for (int y = Math.max(0, center.y - 8);
                                y <= Math.min(before.getHeight() - 1, center.y + 8); y++) {
                            for (int x = Math.max(0, center.x - 8);
                                    x <= Math.min(before.getWidth() - 1, center.x + 8); x++) {
                                if (before.getRGB(x, y) != after.getRGB(x, y)
                                        && questionHue(new Color(before.getRGB(x, y), true), questionLevel)
                                        && questionHue(new Color(after.getRGB(x, y), true), changedLevel)) {
                                    matches++;
                                }
                            }
                        }
                        String context = level + " / " + questionLevel + " / " + size[0] + "x" + size[1];
                        assertTrue(matches >= 3, "Question color transition missing: " + context);
                        display.setBoard(original);
                        display.refreshBoard();
                        BufferedImage restored = render(display, size[0], size[1]);
                        assertEquals(0, changedPixels(before, restored, center, 8), context);
                    }
                }
            }
        });
    }

    // -- Presentation probes. Only public Swing mouse/paint behavior is used. --

    private static Point squareCenter(Board board, BoardPosition position) {
        Player probeOwner = new Player("Probe", PlayerColor.RED, 400);
        Token marker = probeOwner.getTokens().get(0);
        marker.enterCommonPath(position);
        return tokenCenter(view(board, probeOwner, List.of(marker)), marker.getId());
    }

    private static Point tokenCenter(BoardView view, int expectedId) {
        return tokenCenter(view, expectedId, 640, 640);
    }

    private static Point tokenCenter(
            BoardView view, int expectedId, int width, int height) {
        AtomicInteger selected = new AtomicInteger(-1);
        view.setTokenSelectionHandler(selected::set);
        render(view, width, height);
        Point first = findClickableToken(view, selected);

        long sumX = 0;
        long sumY = 0;
        int hits = 0;

        for (int y = Math.max(0, first.y - 48);
                y <= Math.min(view.getHeight() - 1, first.y + 48); y += 3) {
            for (int x = Math.max(0, first.x - 48);
                    x <= Math.min(view.getWidth() - 1, first.x + 48); x += 3) {
                selected.set(-1);
                click(view, new Point(x, y));
                if (selected.get() == expectedId) {
                    sumX += x;
                    sumY += y;
                    hits++;
                }
            }
        }

        assertTrue(hits >= 10, "Cannot locate the displayed token center");
        return new Point((int) Math.round((double) sumX / hits),
                (int) Math.round((double) sumY / hits));
    }

    private static int changedPixels(
            BufferedImage a, BufferedImage b, Point center, int radius) {

        int changed = 0;
        for (int y = Math.max(0, center.y - radius);
                y <= Math.min(a.getHeight() - 1, center.y + radius); y++) {
            for (int x = Math.max(0, center.x - radius);
                    x <= Math.min(a.getWidth() - 1, center.x + radius); x++) {
                if (a.getRGB(x, y) != b.getRGB(x, y)) {
                    changed++;
                }
            }
        }
        return changed;
    }

    private static int darkSymbolPixels(
            BufferedImage image, Point center, int radius) {

        int count = 0;
        for (int y = Math.max(0, center.y - radius);
                y <= Math.min(image.getHeight() - 1, center.y + radius); y++) {
            for (int x = Math.max(0, center.x - radius);
                    x <= Math.min(image.getWidth() - 1, center.x + radius); x++) {
                Color c = new Color(image.getRGB(x, y), true);
                if (c.getRed() < 115
                        && c.getGreen() < 125
                        && c.getBlue() < 150) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int ownerTintPixels(
            BufferedImage image, Point center,
            PlayerColor owner, int radius) {

        int matches = 0;
        for (int y = Math.max(0, center.y - radius);
                y <= Math.min(image.getHeight() - 1, center.y + radius); y++) {
            for (int x = Math.max(0, center.x - radius);
                    x <= Math.min(image.getWidth() - 1, center.x + radius); x++) {
                Color c = new Color(image.getRGB(x, y), true);
                boolean correct = switch (owner) {
                    case RED -> c.getRed() > c.getGreen() + 18
                            && c.getRed() > c.getBlue() + 18;
                    case GREEN -> c.getGreen() > c.getRed() + 18
                            && c.getGreen() > c.getBlue() + 12;
                    case BLUE -> c.getBlue() > c.getRed() + 18
                            && c.getBlue() > c.getGreen() + 12;
                    case YELLOW -> c.getRed() > c.getBlue() + 25
                            && c.getGreen() > c.getBlue() + 25;
                };
                if (correct) {
                    matches++;
                }
            }
        }
        return matches;
    }

    private static Board swapSquareContents(
            Board source, BoardPosition a, BoardPosition b) {

        Square squareA = source.getSquare(a);
        Square squareB = source.getSquare(b);
        List<BoardPath> commons = new ArrayList<>();

        for (BoardPath path : source.getCommonPaths()) {
            List<Square> squares = new ArrayList<>();
            for (Square square : path.getSquares()) {
                BoardPosition current = square.getPosition();
                Square sourceSquare = current.equals(a) ? squareB
                        : current.equals(b) ? squareA : square;
                Square copy = new Square(
                        path.getId(), square.getIndex(), sourceSquare.getType());
                if (sourceSquare.getOwnerColor() != null) {
                    copy.setOwnerColor(sourceSquare.getOwnerColor());
                }
                if (sourceSquare.getQuestionDifficulty() != null) {
                    copy.setQuestionDifficulty(
                            sourceSquare.getQuestionDifficulty());
                }
                squares.add(copy);
            }
            commons.add(new BoardPath(path.getId(), squares, null));
        }

        java.util.Map<PlayerColor, BoardPath> homes =
                new java.util.EnumMap<>(PlayerColor.class);
        java.util.Map<PlayerColor, BoardPosition> starts =
                new java.util.EnumMap<>(PlayerColor.class);

        for (PlayerColor color : PlayerColor.values()) {
            BoardPath home = source.getHomePath(color);
            List<Square> copies = new ArrayList<>();
            for (Square square : home.getSquares()) {
                Square copy = new Square(
                        home.getId(), square.getIndex(), SquareType.HOME);
                copy.setOwnerColor(color);
                copies.add(copy);
            }
            homes.put(color, new BoardPath(home.getId(), copies, color));
            starts.put(color, source.getStartPosition(color));
        }

        return new Board(source.getDifficulty(), commons, homes, starts);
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
        return render(view, 640, 640);
    }

    private static BufferedImage render(BoardView view, int width, int height) {
        view.setSize(width, height);

        BufferedImage image = new BufferedImage(
                width, height, BufferedImage.TYPE_INT_ARGB);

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
        for (int y = 4; y < view.getHeight(); y += 8) {
            for (int x = 4; x < view.getWidth(); x += 8) {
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

        for (int y = 4; y < view.getHeight(); y += 8) {
            for (int x = 4; x < view.getWidth(); x += 8) {
                Point point = new Point(x, y);
                selected.set(-1);
                click(view, point);

                if (selected.get() >= 0) {
                    return point;
                }
            }
        }

        throw new AssertionError("No displayed token could be selected");
    }
}