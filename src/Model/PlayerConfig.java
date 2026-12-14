package Model;

public class PlayerConfig {

    private final String name;
    private final PlayerColor color;

    public PlayerConfig(String name, PlayerColor color) {

        if (!hasVisibleName(name)) {
            throw new IllegalArgumentException(
                "Player name cannot be empty."
            );
        }

        if (color == null) {
            throw new IllegalArgumentException(
                "Player color cannot be null."
            );
        }

        this.name = name.trim();
        this.color = color;
    }

    // Shared by setup validation and the domain player constructor.
    static boolean hasVisibleName(String name) {
        return name != null && name.trim().codePoints().anyMatch(
                ch -> !Character.isWhitespace(ch) && !Character.isSpaceChar(ch));
    }

    public String getName() {
        return name;
    }

    public PlayerColor getColor() {
        return color;
    }
}
