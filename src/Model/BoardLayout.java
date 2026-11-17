package Model;

import java.util.List;
import java.util.Map;

/** Immutable configuration used by BoardGenerator. */
public interface BoardLayout {

    List<Integer> getCommonPathLengths();

    Map<PlayerColor, BoardPosition> getStartPositions();

    Map<BoardPosition, PlayerColor> getArrowPositions();

    int getSafeSquareCount();

    int getQuestionsPerDifficulty();

    int getSurpriseSquareCount();
}