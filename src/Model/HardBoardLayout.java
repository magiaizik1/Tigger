package Model;

import java.util.List;
import java.util.Map;

public final class HardBoardLayout implements BoardLayout {

    @Override
    public List<Integer> getCommonPathLengths() {
        return List.of(52, 64, 72);
    }

    @Override
    public Map<PlayerColor, BoardPosition> getStartPositions() {
        return Map.of(
                PlayerColor.RED,
                new BoardPosition(BoardPath.COMMON_72, 0),

                PlayerColor.GREEN,
                new BoardPosition(BoardPath.COMMON_72, 18),

                PlayerColor.YELLOW,
                new BoardPosition(BoardPath.COMMON_72, 36),

                PlayerColor.BLUE,
                new BoardPosition(BoardPath.COMMON_72, 54));
    }

    @Override
    public Map<BoardPosition, PlayerColor> getArrowPositions() {
        return Map.ofEntries(
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 51),
                        PlayerColor.RED),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 12),
                        PlayerColor.GREEN),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 25),
                        PlayerColor.YELLOW),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 38),
                        PlayerColor.BLUE),

                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 8),
                        PlayerColor.GREEN),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 24),
                        PlayerColor.YELLOW),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 40),
                        PlayerColor.BLUE),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 56),
                        PlayerColor.RED),

                Map.entry(
                        new BoardPosition(BoardPath.COMMON_72, 9),
                        PlayerColor.GREEN),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_72, 27),
                        PlayerColor.YELLOW),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_72, 45),
                        PlayerColor.BLUE),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_72, 63),
                        PlayerColor.RED));
    }

    @Override
    public int getSafeSquareCount() {
        return 12;
    }

    @Override
    public int getQuestionsPerDifficulty() {
        return 3;
    }

    @Override
    public int getSurpriseSquareCount() {
        return 3;
    }
}