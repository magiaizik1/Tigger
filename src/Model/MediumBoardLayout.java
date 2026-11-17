package Model;

import java.util.List;
import java.util.Map;

public final class MediumBoardLayout implements BoardLayout {
    @Override
    public List<Integer> getCommonPathLengths() {
        return List.of(52, 64);
    }

    @Override
    public Map<PlayerColor, BoardPosition> getStartPositions() {
        return Map.of(
                PlayerColor.RED,
                new BoardPosition(BoardPath.COMMON_64, 0),

                PlayerColor.GREEN,
                new BoardPosition(BoardPath.COMMON_64, 16),

                PlayerColor.YELLOW,
                new BoardPosition(BoardPath.COMMON_64, 32),

                PlayerColor.BLUE,
                new BoardPosition(BoardPath.COMMON_64, 48));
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
                        new BoardPosition(BoardPath.COMMON_64, 9),
                        PlayerColor.GREEN),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 25),
                        PlayerColor.YELLOW),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 41),
                        PlayerColor.BLUE),
                Map.entry(
                        new BoardPosition(BoardPath.COMMON_64, 57),
                        PlayerColor.RED));
    }

    @Override
    public int getSafeSquareCount() {
        return 8;
    }

    @Override
    public int getQuestionsPerDifficulty() {
        return 2;
    }

    @Override
    public int getSurpriseSquareCount() {
        return 2;
    }
}