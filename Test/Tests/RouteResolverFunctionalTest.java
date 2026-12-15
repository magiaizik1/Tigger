package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import Model.*;

/**
 * Public-contract route tests with independently specified destinations.
 * Route calculations must never execute token movement.
 */
class RouteResolverFunctionalTest {

    private final RouteResolver resolver = new RouteResolver();

    @Test
    void everySharedHardSquareIsReachableByAtLeastOneColor() {
        Board board = new BoardGenerator(new Random(1)).createBoard(Difficulty.HARD);
        Set<BoardPosition> reachable = new HashSet<>();

        for (PlayerColor color : PlayerColor.values()) {
            Token token = token(color);
            BoardPosition start = board.getStartPosition(color);
            token.enterCommonPath(start);
            reachable.add(start);
            reachable.addAll(resolver.resolveForward(board, token,
                    resolver.stepsToFinish(board, token)).getTraversedPositions());
        }

        List<BoardPosition> shared = board.getCommonPaths().stream()
                .flatMap(path -> path.getSquares().stream())
                .map(Square::getPosition)
                .toList();
        assertEquals(188, shared.size());
        assertEquals(List.of(), shared.stream()
                .filter(position -> !reachable.contains(position)).toList(),
                "All generated shared squares must be reachable across the four routes");
    }

    @Test
    void backwardRingTransitionsMatchEveryOwnersIndependentRoute() {
        PlayerColor[] colors = {
            PlayerColor.GREEN, PlayerColor.YELLOW,
            PlayerColor.BLUE, PlayerColor.RED
        };

        int[] mediumEntry = {13, 26, 39, 0};
        int[] mediumArrow = {9, 25, 41, 57};
        int[] hardOuter = {11, 29, 47, 65};
        int[] hardMiddle = {9, 25, 41, 57};
        int[] hardInner = {12, 25, 38, 51};

        for (int i = 0; i < colors.length; i++) {
            Token token = token(colors[i]);

            BoardPosition origin =
                    TestBoards.pos(BoardPath.COMMON_52, mediumEntry[i]);

            token.enterCommonPath(origin);

            MovePath medium = resolver.resolveBackward(
                    board(Difficulty.MEDIUM), token, 2);

            List<BoardPosition> expected = List.of(
                    TestBoards.pos(BoardPath.COMMON_64, mediumArrow[i]),
                    TestBoards.pos(BoardPath.COMMON_64, mediumArrow[i] - 1));

            assertEquals(expected, medium.getTraversedPositions());
            assertEquals(expected.get(1), medium.getDestinationPosition());
            assertEquals(TokenState.COMMON_PATH, medium.getDestinationState());
            assertEquals(origin, token.getPosition());

            origin = TestBoards.pos(BoardPath.COMMON_52, (hardInner[i] + 1) % 52);
            token.enterCommonPath(origin);

            // One step back from an inner ring entry returns to the preceding ring arrow.
            Board hardBoard = board(Difficulty.HARD);
            MovePath hard = resolver.resolveBackward(hardBoard, token, 1);
            BoardPosition middleArrow = TestBoards.pos(BoardPath.COMMON_64, hardMiddle[i]);
            assertEquals(List.of(middleArrow), hard.getTraversedPositions());
            assertEquals(middleArrow, hard.getDestinationPosition());
            assertEquals(origin, token.getPosition());

            origin = TestBoards.pos(BoardPath.COMMON_64, (hardMiddle[i] + 1) % 64);
            token.enterCommonPath(origin);
            hard = resolver.resolveBackward(hardBoard, token, 1);
            BoardPosition outerArrow = TestBoards.pos(BoardPath.COMMON_72, hardOuter[i]);
            assertEquals(List.of(outerArrow), hard.getTraversedPositions());
            assertEquals(outerArrow, hard.getDestinationPosition());
            assertEquals(origin, token.getPosition());
        }
    }

    @Test
    void intermediateRingDistancesMatchFixedLayoutDistancesForEveryColor() {
        PlayerColor[] colors = {
            PlayerColor.GREEN, PlayerColor.YELLOW,
            PlayerColor.BLUE, PlayerColor.RED
        };

        int[] mediumArrow = {9, 25, 41, 57};
        int[] mediumEntry = {13, 26, 39, 0};
        int[] hardMiddle = {9, 25, 41, 57};
        int[] hardInner = {12, 25, 38, 51};

        for (int i = 0; i < colors.length; i++) {
            for (Difficulty level : Difficulty.values()) {
                Board board = board(level);
                Token token = token(colors[i]);
                BoardPosition start = TestBoards.starts(level).get(colors[i]);

                BoardPosition intermediate = new BoardPosition(
                        start.pathId(), start.squareIndex() + 2);

                token.enterCommonPath(intermediate);

                int expected = switch (level) {
                    case EASY -> 54;
                    case MEDIUM -> 113;
                    case HARD -> 185;
                };

                assertEquals(
                        expected,
                        resolver.stepsToFinish(board, token),
                        level + " / " + colors[i]);

                assertEquals(intermediate, token.getPosition());

                if (level == Difficulty.MEDIUM) {
                    token.enterCommonPath(
                            TestBoards.pos(
                                    BoardPath.COMMON_64, mediumArrow[i]));

                    assertEquals(58, resolver.stepsToFinish(board, token));

                    token.enterCommonPath(
                            TestBoards.pos(
                                    BoardPath.COMMON_52,
                                    (mediumEntry[i] + 2) % 52));

                    assertEquals(55, resolver.stepsToFinish(board, token));
                } else if (level == Difficulty.HARD) {
                    token.enterCommonPath(
                            TestBoards.pos(
                                    BoardPath.COMMON_64, hardMiddle[i]));

                    assertEquals(58, resolver.stepsToFinish(board, token));

                    token.enterCommonPath(
                            TestBoards.pos(
                                    BoardPath.COMMON_52, hardInner[i]));

                    assertEquals(6, resolver.stepsToFinish(board, token));
                }
            }
        }
    }

    @Test
    void multiRingFinishHasOneShortExactAndOvershootingBoundaries() {
        PlayerColor[] colors = {
            PlayerColor.GREEN, PlayerColor.YELLOW,
            PlayerColor.BLUE, PlayerColor.RED
        };

        int[] mediumArrow = {9, 25, 41, 57};
        int[] hardArrow = {11, 29, 47, 65};

        for (int i = 0; i < colors.length; i++) {
            for (Difficulty level : new Difficulty[] {
                    Difficulty.MEDIUM, Difficulty.HARD}) {

                Board board = board(level);
                Token token = token(colors[i]);

                BoardPosition origin = TestBoards.pos(
                        TestBoards.outer(level),
                        level == Difficulty.MEDIUM
                                ? mediumArrow[i] : hardArrow[i]);

                token.enterCommonPath(origin);

                // Check the last home square, exact finish, and overshoot from the outer arrow.
                int remaining = level == Difficulty.MEDIUM ? 58 : 122;

                MovePath shortMove =
                        resolver.resolveForward(board, token, remaining - 1);

                assertEquals(
                        home(colors[i], 4),
                        shortMove.getDestinationPosition());

                assertEquals(
                        TokenState.HOME_PATH,
                        shortMove.getDestinationState());

                MovePath exact =
                        resolver.resolveForward(board, token, remaining);

                assertEquals(TokenState.FINISHED, exact.getDestinationState());
                assertNull(exact.getDestinationPosition());
                assertEquals(remaining, exact.getTraversedPositions().size());

                assertEquals(
                        home(colors[i], 5),
                        exact.getTraversedPositions().get(remaining - 1));

                assertThrows(
                        IllegalArgumentException.class,
                        () -> resolver.resolveForward(
                                board, token, remaining + 1));

                assertEquals(origin, token.getPosition());
                assertEquals(TokenState.COMMON_PATH, token.getState());
            }
        }
    }

    @Test
    void exactArrowTransitionsForEveryColorIncludingStoppingOnTheArrow() {
        PlayerColor[] colors = {
            PlayerColor.GREEN, PlayerColor.YELLOW,
            PlayerColor.BLUE, PlayerColor.RED
        };

        int[] mediumOuter = {9, 25, 41, 57};
        int[] mediumInner = {13, 26, 39, 0};
        int[] hardOuter = {11, 29, 47, 65};
        int[] hardMiddle = {9, 25, 41, 57};

        for (int i = 0; i < colors.length; i++) {
            for (Difficulty level : new Difficulty[] {
                    Difficulty.MEDIUM, Difficulty.HARD}) {

                Board board = board(level);
                Token token = token(colors[i]);

                BoardPosition origin = new BoardPosition(
                        TestBoards.outer(level),
                        (level == Difficulty.MEDIUM
                                ? mediumOuter[i] : hardOuter[i]) - 1);

                token.enterCommonPath(origin);

                BoardPosition arrow = new BoardPosition(
                        origin.pathId(), origin.squareIndex() + 1);

                MovePath stopped = resolver.resolveForward(board, token, 1);

                assertEquals(arrow, stopped.getDestinationPosition());
                assertEquals(List.of(arrow), stopped.getTraversedPositions());

                if (level == Difficulty.MEDIUM) {
                    BoardPosition inner = new BoardPosition(
                            BoardPath.COMMON_52, mediumInner[i]);

                    BoardPosition after = new BoardPosition(
                            BoardPath.COMMON_52, mediumInner[i] + 1);

                    MovePath crossing =
                            resolver.resolveForward(board, token, 3);

                    assertEquals(after, crossing.getDestinationPosition());
                    assertEquals(
                            List.of(arrow, inner, after),
                            crossing.getTraversedPositions());
                } else {
                    // The outer arrow enters the middle ring one square past its arrow.
                    BoardPosition entry = TestBoards.pos(BoardPath.COMMON_64, (hardMiddle[i] + 1) % 64);
                    BoardPosition next = TestBoards.pos(BoardPath.COMMON_64, (hardMiddle[i] + 2) % 64);
                    BoardPosition last = TestBoards.pos(BoardPath.COMMON_64, (hardMiddle[i] + 3) % 64);

                    MovePath crossing = resolver.resolveForward(board, token, 4);

                    assertEquals(last, crossing.getDestinationPosition());
                    assertEquals(TokenState.COMMON_PATH, crossing.getDestinationState());
                    assertEquals(List.of(arrow, entry, next, last), crossing.getTraversedPositions());
                }

                assertEquals(origin, token.getPosition());
                assertEquals(TokenState.COMMON_PATH, token.getState());
            }
        }
    }

    @Test
    void foreignInnerArrowIsTraversedWithoutEnteringItsOwnersHome() {
        Board board = board(Difficulty.MEDIUM);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 11));

        MovePath result = resolver.resolveForward(board, token, 2);

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 13),
                result.getDestinationPosition());

        assertEquals(
                List.of(
                        new BoardPosition(BoardPath.COMMON_52, 12),
                        new BoardPosition(BoardPath.COMMON_52, 13)),
                result.getTraversedPositions());

        assertEquals(TokenState.COMMON_PATH, result.getDestinationState());

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 11),
                token.getPosition());
    }

    @Test
    void commonRingsWrapInBothDirectionsWhenTheStartBoundaryIsNotCrossed() {
        for (Difficulty level : new Difficulty[] {
                Difficulty.MEDIUM, Difficulty.HARD}) {

            Board board = board(level);
            int length = level == Difficulty.MEDIUM ? 64 : 72;
            Token token = token(PlayerColor.GREEN);

            token.enterCommonPath(
                    new BoardPosition(TestBoards.outer(level), length - 1));

            MovePath forward = resolver.resolveForward(board, token, 2);

            assertEquals(
                    new BoardPosition(TestBoards.outer(level), 1),
                    forward.getDestinationPosition());

            assertEquals(
                    List.of(
                            new BoardPosition(TestBoards.outer(level), 0),
                            new BoardPosition(TestBoards.outer(level), 1)),
                    forward.getTraversedPositions());

            token.enterCommonPath(
                    new BoardPosition(TestBoards.outer(level), 1));

            MovePath backward = resolver.resolveBackward(board, token, 2);

            assertEquals(
                    new BoardPosition(TestBoards.outer(level), length - 1),
                    backward.getDestinationPosition());

            assertEquals(
                    List.of(
                            new BoardPosition(TestBoards.outer(level), 0),
                            new BoardPosition(TestBoards.outer(level), length - 1)),
                    backward.getTraversedPositions());
        }
    }

    @Test
    void backwardHomeMovementStopsAtFirstHomeSquareForEveryColorAndDifficulty() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = board(difficulty);
            for (PlayerColor color : PlayerColor.values()) {
                Token token = token(color);
                token.enterHomePath(home(color, 2));

                MovePath inHome = resolver.resolveBackward(board, token, 1);
                assertEquals(home(color, 1), inHome.getDestinationPosition());
                assertEquals(TokenState.HOME_PATH, inHome.getDestinationState());
                assertEquals(List.of(home(color, 1)), inHome.getTraversedPositions());

                for (int steps : new int[] {2, 5, Integer.MAX_VALUE}) {
                    MovePath clamped = resolver.resolveBackward(board, token, steps);
                    assertEquals(home(color, 0), clamped.getDestinationPosition());
                    assertEquals(TokenState.HOME_PATH, clamped.getDestinationState());
                    assertEquals(List.of(home(color, 1), home(color, 0)),
                            clamped.getTraversedPositions());
                    assertEquals(home(color, 2), token.getPosition());
                }

                token.enterHomePath(home(color, 0));
                for (int steps : new int[] {0, 1, 3, Integer.MAX_VALUE}) {
                    MovePath unchanged = resolver.resolveBackward(board, token, steps);
                    assertEquals(home(color, 0), unchanged.getDestinationPosition());
                    assertEquals(TokenState.HOME_PATH, unchanged.getDestinationState());
                    assertTrue(unchanged.getTraversedPositions().isEmpty());
                    assertEquals(home(color, 0), token.getPosition());
                }
            }
        }
    }

    @Test
    void remainingDistanceFromStartAndInnerArrowMatchesTheIndependentLayoutTable() {
        for (Difficulty level : Difficulty.values()) {
            Board board = board(level);

            int expected = switch (level) {
                case EASY -> 56;
                case MEDIUM -> 115;
                case HARD -> 187;
            };

            for (PlayerColor color : PlayerColor.values()) {
                Token token = token(color);
                BoardPosition start = TestBoards.starts(level).get(color);
                token.enterCommonPath(start);

                assertEquals(
                        expected,
                        resolver.stepsToFinish(board, token),
                        level + " / " + color);

                MovePath full =
                        resolver.resolveForward(board, token, expected);

                assertEquals(TokenState.FINISHED, full.getDestinationState());
                assertNull(full.getDestinationPosition());
                assertEquals(expected, full.getTraversedPositions().size());
                assertEquals(start, token.getPosition());

                token.enterCommonPath(
                        ownArrow(board, BoardPath.COMMON_52, color));

                assertEquals(6, resolver.stepsToFinish(board, token));
            }
        }
    }

    @Test
    @Tag("api-contract")
    void nonexistentPathIsRejectedWithoutChangingTheToken() {
        Board board = board(Difficulty.MEDIUM);
        Token token = token(PlayerColor.RED);
        BoardPosition invalid = new BoardPosition("COMMON_MISSING", 0);

        token.enterCommonPath(invalid);
        TokenState state = token.getState();

        assertRejected(() -> resolver.resolveForward(board, token, 1));

        assertEquals(invalid, token.getPosition());
        assertEquals(state, token.getState());
    }

    @Test
    void castleExitTargetsOwnStartWithoutMovingToken() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);
                BoardPosition start = board.getStartPosition(color);

                MovePath result = resolver.resolveCastleExit(board, token);

                assertEquals(start, result.getDestinationPosition());
                assertEquals(
                        TokenState.COMMON_PATH,
                        result.getDestinationState());

                assertEquals(
                        List.of(start),
                        result.getTraversedPositions());

                assertTrue(
                        token.isInCastle(),
                        "Route calculation must not execute movement");

                assertNull(token.getPosition());
            }
        }
    }

    @Test
    void oneStepAdvancesOneSquareWithoutMutation() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);
                BoardPosition start = board.getStartPosition(color);

                token.enterCommonPath(start);

                BoardPosition expected = new BoardPosition(
                        start.pathId(), start.squareIndex() + 1);

                MovePath result = resolver.resolveForward(board, token, 1);

                assertEquals(expected, result.getDestinationPosition());
                assertEquals(
                        TokenState.COMMON_PATH,
                        result.getDestinationState());

                assertEquals(
                        List.of(expected),
                        result.getTraversedPositions());

                assertEquals(start, token.getPosition());
                assertEquals(TokenState.COMMON_PATH, token.getState());
            }
        }
    }

    @Test
    void zeroStepsPreserveLocation() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = board(difficulty);
            Token token = token(PlayerColor.RED);
            BoardPosition start = board.getStartPosition(PlayerColor.RED);

            token.enterCommonPath(start);

            for (MovePath result : List.of(
                    resolver.resolveForward(board, token, 0),
                    resolver.resolveBackward(board, token, 0))) {

                assertEquals(start, result.getDestinationPosition());
                assertEquals(
                        TokenState.COMMON_PATH,
                        result.getDestinationState());

                assertTrue(result.getTraversedPositions().isEmpty());
            }
        }
    }

    @Test
    void backwardMovementStopsAtOwnStart() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);
                BoardPosition start = board.getStartPosition(color);

                BoardPosition next = new BoardPosition(
                        start.pathId(), start.squareIndex() + 1);

                token.enterCommonPath(next);

                for (int steps : new int[] {1, 2, Integer.MAX_VALUE}) {
                    MovePath result =
                            resolver.resolveBackward(board, token, steps);

                    assertEquals(start, result.getDestinationPosition());
                    assertEquals(
                            TokenState.COMMON_PATH,
                            result.getDestinationState());

                    assertEquals(
                            List.of(start),
                            result.getTraversedPositions());

                    assertEquals(next, token.getPosition());
                }
            }
        }
    }

    @Test
    void backwardAtStartDoesNotEnterCastle() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = board(difficulty);
            Token token = token(PlayerColor.RED);

            token.enterCommonPath(
                    board.getStartPosition(PlayerColor.RED));

            BoardPosition original = token.getPosition();

            MovePath result = resolver.resolveBackward(board, token, 3);

            assertEquals(original, token.getPosition());
            assertEquals(original, result.getDestinationPosition());

            assertEquals(
                    TokenState.COMMON_PATH,
                    result.getDestinationState());

            assertTrue(result.getTraversedPositions().isEmpty());
        }
    }

    @Test
    void homeMovementHasOrderedIntermediateSquares() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);
                token.enterHomePath(home(color, 0));

                MovePath result = resolver.resolveForward(board, token, 2);

                assertEquals(
                        home(color, 2),
                        result.getDestinationPosition());

                assertEquals(
                        TokenState.HOME_PATH,
                        result.getDestinationState());

                assertEquals(
                        List.of(home(color, 1), home(color, 2)),
                        result.getTraversedPositions());

                assertEquals(home(color, 0), token.getPosition());
            }
        }
    }

    @Test
    void oneLessExactAndOneMoreThanFinish() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);
                token.enterHomePath(home(color, 3));

                MovePath shortMove =
                        resolver.resolveForward(board, token, 1);

                assertEquals(
                        home(color, 4),
                        shortMove.getDestinationPosition());

                assertEquals(
                        TokenState.HOME_PATH,
                        shortMove.getDestinationState());

                MovePath exactMove =
                        resolver.resolveForward(board, token, 2);

                assertEquals(
                        TokenState.FINISHED,
                        exactMove.getDestinationState());

                assertNull(exactMove.getDestinationPosition());

                assertEquals(
                        List.of(home(color, 4), home(color, 5)),
                        exactMove.getTraversedPositions());

                assertRejected(
                        () -> resolver.resolveForward(board, token, 3));

                assertEquals(home(color, 3), token.getPosition());
                assertEquals(TokenState.HOME_PATH, token.getState());
            }
        }
    }

    @Test
    void remainingStepsMatchKnownHomeDistances() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);

                for (int index = 0; index <= 4; index++) {
                    token.enterHomePath(home(color, index));

                    assertEquals(
                            5 - index,
                            resolver.stepsToFinish(board, token));

                    assertEquals(
                            home(color, index),
                            token.getPosition());
                }

                token.finish();
                assertEquals(0, resolver.stepsToFinish(board, token));
            }
        }
    }

    @Test
    void movingFromOwnInnerArrowEntersOwnHome() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);

                token.enterCommonPath(
                        ownArrow(board, BoardPath.COMMON_52, color));

                MovePath result =
                        resolver.resolveForward(board, token, 1);

                assertEquals(
                        home(color, 0),
                        result.getDestinationPosition());

                assertEquals(
                        TokenState.HOME_PATH,
                        result.getDestinationState());

                assertEquals(
                        List.of(home(color, 0)),
                        result.getTraversedPositions());
            }
        }
    }

    @Test
    void passingOwnInnerArrowUsesRemainingStepsInHome() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (PlayerColor color : PlayerColor.values()) {
                Board board = board(difficulty);
                Token token = token(color);

                BoardPosition arrow =
                        ownArrow(board, BoardPath.COMMON_52, color);

                BoardPosition before = new BoardPosition(
                        arrow.pathId(), Math.floorMod(arrow.squareIndex() - 1, 52));

                token.enterCommonPath(before);

                MovePath result =
                        resolver.resolveForward(board, token, 3);

                assertEquals(
                        home(color, 1),
                        result.getDestinationPosition());

                assertEquals(
                        List.of(arrow, home(color, 0), home(color, 1)),
                        result.getTraversedPositions());
            }
        }
    }

    @Test
    void passingForeignArrowKeepsCurrentPath() {
        for (Difficulty difficulty : Difficulty.values()) {
            Board board = board(difficulty);
            Token token = token(PlayerColor.RED);

            String path =
                    board.getStartPosition(PlayerColor.RED).pathId();

            PlayerColor foreign = difficulty == Difficulty.EASY
                    ? PlayerColor.YELLOW : PlayerColor.GREEN;

            BoardPosition arrow = ownArrow(board, path, foreign);

            token.enterCommonPath(
                    new BoardPosition(path, arrow.squareIndex() - 1));

            MovePath result =
                    resolver.resolveForward(board, token, 2);

            BoardPosition expected =
                    new BoardPosition(path, arrow.squareIndex() + 1);

            assertEquals(expected, result.getDestinationPosition());
            assertEquals(
                    TokenState.COMMON_PATH,
                    result.getDestinationState());

            assertEquals(
                    List.of(arrow, expected),
                    result.getTraversedPositions());
        }
    }

    @Test
    void ownOuterArrowLeadsInward() {
        for (Difficulty difficulty : new Difficulty[] {
                Difficulty.MEDIUM, Difficulty.HARD}) {

            Board board = board(difficulty);
            Token token = token(PlayerColor.RED);

            String outer = difficulty == Difficulty.MEDIUM
                    ? BoardPath.COMMON_64 : BoardPath.COMMON_72;

            String inner = difficulty == Difficulty.MEDIUM
                    ? BoardPath.COMMON_52 : BoardPath.COMMON_64;

            token.enterCommonPath(
                    ownArrow(board, outer, PlayerColor.RED));

            MovePath result =
                    resolver.resolveForward(board, token, 1);

            BoardPosition expected = new BoardPosition(
                    inner, difficulty == Difficulty.MEDIUM ? 0 : 58);

            assertEquals(expected, result.getDestinationPosition());
            assertEquals(
                    List.of(expected),
                    result.getTraversedPositions());

            assertEquals(
                    ownArrow(board, outer, PlayerColor.RED),
                    token.getPosition());

            assertEquals(
                    TokenState.COMMON_PATH,
                    result.getDestinationState());

            assertEquals(1, result.getTraversedPositions().size());
        }
    }

    @Test
    void commonPathWrapsWithoutEnteringAnotherPlayersHome() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 51));

        MovePath result = resolver.resolveForward(board, token, 2);

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 1),
                result.getDestinationPosition());

        assertEquals(
                List.of(
                        new BoardPosition(BoardPath.COMMON_52, 0),
                        new BoardPosition(BoardPath.COMMON_52, 1)),
                result.getTraversedPositions());
    }

    @Test
    void backwardTraversalPreservesOrderAndTokenState() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 45));

        MovePath result = resolver.resolveBackward(board, token, 3);

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 42),
                result.getDestinationPosition());

        assertEquals(
                List.of(
                        new BoardPosition(BoardPath.COMMON_52, 44),
                        new BoardPosition(BoardPath.COMMON_52, 43),
                        new BoardPosition(BoardPath.COMMON_52, 42)),
                result.getTraversedPositions());

        assertEquals(
                new BoardPosition(BoardPath.COMMON_52, 45),
                token.getPosition());
    }

    @Test
    @Tag("api-contract")
    void negativeStepsAreRejectedWithoutMutation() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(board.getStartPosition(PlayerColor.RED));
        BoardPosition before = token.getPosition();

        for (int steps : new int[] {-1, Integer.MIN_VALUE}) {
            assertRejected(
                    () -> resolver.resolveForward(board, token, steps));

            assertRejected(
                    () -> resolver.resolveBackward(board, token, steps));
        }

        assertEquals(before, token.getPosition());
    }

    @Test
    @Tag("api-contract")
    void castleAndFinishedTokensCannotUseBoardMovement() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        assertRejected(() -> resolver.resolveForward(board, token, 1));
        assertRejected(() -> resolver.resolveBackward(board, token, 1));
        assertRejected(() -> resolver.stepsToFinish(board, token));

        token.finish();

        assertRejected(() -> resolver.resolveForward(board, token, 1));
        assertRejected(() -> resolver.resolveBackward(board, token, 1));
        assertRejected(() -> resolver.resolveCastleExit(board, token));

        assertTrue(token.isFinished());
    }

    @Test
    @Tag("api-contract")
    void onBoardTokenCannotExitCastleAgain() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(board.getStartPosition(PlayerColor.RED));

        assertRejected(
                () -> resolver.resolveCastleExit(board, token));
    }

    @Test
    @Tag("api-contract")
    void positionOutsideBoardIsRejected() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        token.enterCommonPath(
                new BoardPosition(BoardPath.COMMON_52, 99));

        assertRejected(() -> resolver.resolveForward(board, token, 1));
        assertRejected(() -> resolver.resolveBackward(board, token, 1));
        assertRejected(() -> resolver.stepsToFinish(board, token));
    }

    @Test
    @Tag("api-contract")
    void nullInputsAreRejected() {
        Board board = board(Difficulty.EASY);
        Token token = token(PlayerColor.RED);

        assertMissingArgument(() -> resolver.resolveForward(null, token, 1));
        assertMissingArgument(() -> resolver.resolveForward(board, null, 1));
        assertMissingArgument(() -> resolver.resolveBackward(null, token, 1));
        assertMissingArgument(() -> resolver.resolveBackward(board, null, 1));
        assertMissingArgument(() -> resolver.resolveCastleExit(null, token));
        assertMissingArgument(() -> resolver.resolveCastleExit(board, null));
        assertMissingArgument(() -> resolver.stepsToFinish(null, token));
        assertMissingArgument(() -> resolver.stepsToFinish(board, null));
    }

    private Board board(Difficulty difficulty) {
        return TestBoards.create(difficulty);
    }

    private Token token(PlayerColor color) {
        return new Player("Player", color, 1).getTokens().get(0);
    }

    private BoardPosition home(PlayerColor color, int index) {
        return new BoardPosition(BoardPath.homeId(color), index);
    }

    private BoardPosition ownArrow(
            Board board, String pathId, PlayerColor color) {

        return board.getPath(pathId).getSquares().stream()
                .filter(square ->
                        square.getType() == SquareType.ARROW
                                && square.getOwnerColor() == color)
                .findFirst()
                .orElseThrow()
                .getPosition();
    }

    private static void assertRejected(Executable action) {
        RuntimeException failure =
                assertThrows(RuntimeException.class, action);

        assertTrue(
                failure instanceof IllegalArgumentException
                        || failure instanceof IllegalStateException,
                "Unexpected rejection type: "
                        + failure.getClass().getSimpleName());
    }

    private static void assertMissingArgument(Executable action) {
        RuntimeException failure =
                assertThrows(RuntimeException.class, action);

        assertTrue(
                failure instanceof NullPointerException
                        || failure instanceof IllegalArgumentException);
    }
    @Test
    void allTwelveHardArrowsRespectExactTransitionBoundaries() {
        Board board = board(Difficulty.HARD);

        PlayerColor[] colors = {
            PlayerColor.RED,
            PlayerColor.GREEN,
            PlayerColor.YELLOW,
            PlayerColor.BLUE
        };

        String[] paths = {
            BoardPath.COMMON_72,
            BoardPath.COMMON_64,
            BoardPath.COMMON_52
        };

        int[][] arrows = {
            {65, 57, 51},
            {11, 9, 12},
            {29, 25, 25},
            {47, 41, 38}
        };

        int[][] entries = {
            {58, 0, 0},
            {10, 13, 0},
            {26, 26, 0},
            {42, 39, 0}
        };

        for (int c = 0; c < colors.length; c++) {
            for (int ring = 0; ring < paths.length; ring++) {

                PlayerColor color = colors[c];
                Token token = token(color);

                String context = color + " / " + paths[ring];

                BoardPosition origin = new BoardPosition(
                    paths[ring], arrows[c][ring] - 1
                );

                BoardPosition arrow = new BoardPosition(
                    paths[ring], arrows[c][ring]
                );

                String destinationPath = ring < 2
                    ? paths[ring + 1]
                    : BoardPath.homeId(color);

                BoardPosition entry = new BoardPosition(
                    destinationPath, entries[c][ring]
                );

                BoardPosition next = new BoardPosition(
                    destinationPath, entries[c][ring] + 1
                );

                token.enterCommonPath(origin);

                MovePath stopped =
                    resolver.resolveForward(board, token, 1);

                assertEquals(arrow,
                    stopped.getDestinationPosition(), context);

                assertEquals(List.of(arrow),
                    stopped.getTraversedPositions(), context);

                assertEquals(TokenState.COMMON_PATH,
                    stopped.getDestinationState(), context);

                MovePath crossed =
                    resolver.resolveForward(board, token, 2);

                assertEquals(entry,
                    crossed.getDestinationPosition(), context);

                assertEquals(List.of(arrow, entry),
                    crossed.getTraversedPositions(), context);

                TokenState expectedState = ring == 2
                    ? TokenState.HOME_PATH
                    : TokenState.COMMON_PATH;

                assertEquals(expectedState,
                    crossed.getDestinationState(), context);

                MovePath continued =
                    resolver.resolveForward(board, token, 3);

                assertEquals(next,
                    continued.getDestinationPosition(), context);

                assertEquals(List.of(arrow, entry, next),
                    continued.getTraversedPositions(), context);

                assertEquals(expectedState,
                    continued.getDestinationState(), context);

                assertEquals(origin, token.getPosition(), context);

                assertEquals(TokenState.COMMON_PATH,
                    token.getState(), context);
            }
        }
    }
    @Test
    void allForeignHardArrowsKeepTokensOnTheirCurrentRing() {
        Board board = board(Difficulty.HARD);

        PlayerColor[] colors = {
            PlayerColor.RED,
            PlayerColor.GREEN,
            PlayerColor.YELLOW,
            PlayerColor.BLUE
        };

        String[] paths = {
            BoardPath.COMMON_72,
            BoardPath.COMMON_64,
            BoardPath.COMMON_52
        };

        int[][] arrows = {
            {65, 57, 51},
            {11, 9, 12},
            {29, 25, 25},
            {47, 41, 38}
        };

        int[] ringSizes = {72, 64, 52};

        for (int ring = 0; ring < paths.length; ring++) {
            for (int owner = 0; owner < colors.length; owner++) {
                for (PlayerColor movingColor : colors) {

                    if (movingColor == colors[owner]) {
                        continue;
                    }

                    Token token = token(movingColor);

                    int arrowIndex = arrows[owner][ring];

                    String context = movingColor
                        + " passing " + colors[owner]
                        + " arrow on " + paths[ring];

                    BoardPosition origin = new BoardPosition(
                        paths[ring], arrowIndex - 1
                    );

                    BoardPosition arrow = new BoardPosition(
                        paths[ring], arrowIndex
                    );

                    BoardPosition next = new BoardPosition(
                        paths[ring],
                        (arrowIndex + 1) % ringSizes[ring]
                    );

                    token.enterCommonPath(origin);

                    MovePath result =
                        resolver.resolveForward(board, token, 2);

                    assertEquals(next,
                        result.getDestinationPosition(), context);

                    assertEquals(List.of(arrow, next),
                        result.getTraversedPositions(), context);

                    assertEquals(TokenState.COMMON_PATH,
                        result.getDestinationState(), context);

                    assertEquals(origin,
                        token.getPosition(), context);

                    assertEquals(TokenState.COMMON_PATH,
                        token.getState(), context);
                }
            }
        }
    }
}