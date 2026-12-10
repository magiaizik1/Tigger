package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import Model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Maggie - genuine BoardGenerator integration (not the scripted board input).
 * A null supplied board makes Fixture delegate directly to super.createBoard(...).
 */
@Tag("system")
@Tag("iteration2")
class RealBoardGenerationSystemTest {
    @ParameterizedTest
    @CsvSource({
        "EASY,1,4,4,0,0,0",
        "MEDIUM,2,8,8,2,6,2",
        "HARD,3,12,12,3,9,3"
    })
    void actualGeneratorCreatesAValidCompleteBoardForEachDifficulty(
            Difficulty level, int pathCount, int safeCount, int arrowCount,
            int questionsPerLevel, int totalQuestions, int surprises) {
        try (Fixture f = new Fixture(level, null)) {
            f.start(4);
            Board board = f.game().getBoard();
            assertNotNull(board);
            assertEquals(level, board.getDifficulty());
            assertEquals(pathCount, board.getCommonPaths().size());

            List<Square> shared = board.getCommonPaths().stream()
                .flatMap(p -> p.getSquares().stream()).toList();
            assertEquals(safeCount, count(shared, SquareType.SAFE));
            assertEquals(arrowCount, count(shared, SquareType.ARROW));
            assertEquals(4, count(shared, SquareType.START));
            assertEquals(totalQuestions, count(shared, SquareType.QUESTION));
            assertEquals(surprises, count(shared, SquareType.SURPRISE));
            for (Difficulty questionLevel : Difficulty.values()) {
                assertEquals(questionsPerLevel, shared.stream().filter(s ->
                    s.getType() == SquareType.QUESTION &&
                    questionLevel == s.getQuestionDifficulty()).count());
            }

            Map<String, Integer> requiredLengths = switch (level) {
                case EASY -> Map.of(BoardPath.COMMON_52, 52);
                case MEDIUM -> Map.of(BoardPath.COMMON_52, 52, BoardPath.COMMON_64, 64);
                case HARD -> Map.of(BoardPath.COMMON_52, 52,
                    BoardPath.COMMON_64, 64, BoardPath.COMMON_72, 72);
            };
            for (BoardPath path : board.getCommonPaths()) {
                assertEquals(requiredLengths.get(path.getId()), Integer.valueOf(path.getSquares().size()));
            }
            for (PlayerColor color : PlayerColor.values()) {
                BoardPath home = board.getHomePath(color);
                assertNotNull(home);
                assertEquals(6, home.getSquares().size());
                assertTrue(home.getSquares().stream().allMatch(s -> s.getType() == SquareType.HOME));
                BoardPosition expectedStart = SystemTestBoards.starts(level).get(color);
                assertEquals(expectedStart, board.getStartPosition(color));
                assertEquals(SquareType.START, board.getSquare(expectedStart).getType());
            }
            // Unlike a fixture-only test, these assertions inspect real generated positions.
            SystemTestBoards.arrows(level).forEach((position, color) -> {
                Square arrow = board.getSquare(position);
                assertEquals(SquareType.ARROW, arrow.getType());
                assertEquals(color, arrow.getOwnerColor());
            });
            assertEquals(4, f.game().getPlayers().size());
            for (Player player : f.game().getPlayers()) {
                assertEquals(4, player.getTokens().size());
                assertTrue(player.getTokens().stream().allMatch(Token::isInCastle));
            }
            f.assertRedTurn();
            f.assertHealthy();
        }
    }

    @ParameterizedTest
    @CsvSource({"EASY,52", "MEDIUM,116", "HARD,188"})
    void unionOfPlayerRoutesCoversEveryCommonSquare(
            Difficulty level, int expectedCount) {
        try (Fixture f = new Fixture(level, null)) {
            f.start(4);
            Board board = f.game().getBoard();
            Set<BoardPosition> expected = new HashSet<>();
            for (BoardPath path : board.getCommonPaths()) {
                for (Square square : path.getSquares()) {
                    expected.add(square.getPosition());
                }
            }
            assertEquals(expectedCount, expected.size());
            Set<BoardPosition> reached = new HashSet<>();
            RouteResolver resolver = new RouteResolver();
            for (PlayerColor color : PlayerColor.values()) {
                Token token = f.game().getPlayers().stream()
                        .filter(player -> player.getColor() == color)
                        .findFirst().orElseThrow().getTokens().get(0);
                BoardPosition start = board.getStartPosition(color);
                token.enterCommonPath(start);
                reached.add(start);
                MovePath route = resolver.resolveForward(board, token,
                        resolver.stepsToFinish(board, token));
                for (BoardPosition position : route.getTraversedPositions()) {
                    if (!board.getPath(position.pathId()).isHomePath()) {
                        reached.add(position);
                    }
                }
            }
            assertEquals(expected, reached,
                    "Every common square must be reachable for at least one color");
        }
    }

    private static long count(List<Square> squares, SquareType type) {
        return squares.stream().filter(s -> s.getType() == type).count();
    }
}
