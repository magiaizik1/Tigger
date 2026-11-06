
package Model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Represents an ordered path on the Ludo board.
 * A common path has no owner, while a home path belongs to one color.
 */
public class BoardPath {

    public static final String COMMON_52 = "COMMON_52";
    public static final String COMMON_64 = "COMMON_64";
    public static final String COMMON_72 = "COMMON_72";

    private final String id;
    private final List<Square> squares;
    private final PlayerColor homeOwner;

    public static String homeId(PlayerColor color) {
        Objects.requireNonNull(color, "color is required");
        return "HOME_" + color.name();
    }

    public BoardPath(String id, List<Square> squares, PlayerColor homeOwner) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Path ID is required");
        }

        if (squares == null || squares.isEmpty()) {
            throw new IllegalArgumentException("A path must contain squares");
        }

        if (homeOwner == null) {
            if (!id.equals(COMMON_52)
                    && !id.equals(COMMON_64)
                    && !id.equals(COMMON_72)) {
                throw new IllegalArgumentException(
                        "Unknown common path ID: " + id);
            }
        } else if (!id.equals(homeId(homeOwner))) {
            throw new IllegalArgumentException(
                    "Home path ID does not match its owner");
        }

        List<Square> copy = new ArrayList<>(squares.size());

        for (int i = 0; i < squares.size(); i++) {
            Square square = squares.get(i);

            if (square == null) {
                throw new IllegalArgumentException(
                        "Null square at index " + i);
            }

            if (!id.equals(square.getPathId())
                    || square.getIndex() != i) {
                throw new IllegalArgumentException(
                        "Square position does not match path "
                                + id + " at index " + i);
            }

            copy.add(square);
        }

        this.id = id;
        this.squares = List.copyOf(copy);
        this.homeOwner = homeOwner;
    }

    public String getId() {
        return id;
    }

    public List<Square> getSquares() {
        return squares;
    }

    public Square getSquare(int index) {
        return squares.get(index);
    }

    public int size() {
        return squares.size();
    }

    public boolean isHomePath() {
        return homeOwner != null;
    }
}
