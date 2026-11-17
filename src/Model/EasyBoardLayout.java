package Model;

import java.util.List;
import java.util.Map;

public final class EasyBoardLayout implements BoardLayout {

    @Override
    public List<Integer> getCommonPathLengths() {
        return List.of(52);
    }

    @Override
    public Map<PlayerColor, BoardPosition> getStartPositions() {
        return Map.of(
                PlayerColor.GREEN,
                new BoardPosition(BoardPath.COMMON_52, 1),

                PlayerColor.YELLOW,
                new BoardPosition(BoardPath.COMMON_52, 14),

                PlayerColor.BLUE,
                new BoardPosition(BoardPath.COMMON_52, 27),

                PlayerColor.RED,
                new BoardPosition(BoardPath.COMMON_52, 40));
    }

    @Override
    public Map<BoardPosition, PlayerColor> getArrowPositions() {
        return Map.ofEntries(
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 51),
                        PlayerColor.GREEN),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 12),
                        PlayerColor.YELLOW),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 25),
                        PlayerColor.BLUE),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_52, 38),
                        PlayerColor.RED));
    }

    @Override
    public int getSafeSquareCount() {
        return 4;
    }

    @Override
    public int getQuestionsPerDifficulty() {
        return 0;
    }

    @Override
    public int getSurpriseSquareCount() {
        return 0;
    }
}