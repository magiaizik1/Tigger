
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import Model.Difficulty;
import Model.GameSettings;
import Model.PlayerColor;
import Model.PlayerConfig;

class GameSetupTest {

    private PlayerConfig player(String name, PlayerColor color) {
        return new PlayerConfig(name, color);
    }

    @Test
    void rejectsOnePlayer() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                List.of(player("Adi", PlayerColor.RED)),
                Difficulty.EASY
            )
        );
    }

    @Test
    void acceptsTwoPlayers() {
        GameSettings settings = new GameSettings(
            List.of(
                player("Adi", PlayerColor.RED),
                player("Roni", PlayerColor.BLUE)
            ),
            Difficulty.EASY
        );

        assertEquals(2, settings.getPlayers().size());
        assertEquals(Difficulty.EASY, settings.getDifficulty());
    }

    @Test
    void acceptsThreePlayers() {
        GameSettings settings = new GameSettings(
            List.of(
                player("Adi", PlayerColor.RED),
                player("Roni", PlayerColor.BLUE),
                player("Magi", PlayerColor.GREEN)
            ),
            Difficulty.MEDIUM
        );

        assertEquals(3, settings.getPlayers().size());
    }

    @Test
    void acceptsFourPlayers() {
        GameSettings settings = new GameSettings(
            List.of(
                player("Adi", PlayerColor.RED),
                player("Roni", PlayerColor.BLUE),
                player("Magi", PlayerColor.GREEN),
                player("Ofri", PlayerColor.YELLOW)
            ),
            Difficulty.HARD
        );

        assertEquals(4, settings.getPlayers().size());
    }

    @Test
    void rejectsEmptyName() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                List.of(
                    player("", PlayerColor.RED),
                    player("Roni", PlayerColor.BLUE)
                ),
                Difficulty.EASY
            )
        );
    }

    @Test
    void rejectsBlankName() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                List.of(
                    player("   ", PlayerColor.RED),
                    player("Roni", PlayerColor.BLUE)
                ),
                Difficulty.EASY
            )
        );
    }

    @Test
    void acceptsDuplicateNamesWithDifferentColors() {
        GameSettings settings = new GameSettings(
            List.of(
                player("Adi", PlayerColor.RED),
                player("Adi", PlayerColor.BLUE)
            ),
            Difficulty.EASY
        );

        assertEquals(2, settings.getPlayers().size());
        assertEquals(
            settings.getPlayers().get(0).getName(),
            settings.getPlayers().get(1).getName()
        );
    }

    @Test
    void rejectsDuplicateColors() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                List.of(
                    player("Adi", PlayerColor.RED),
                    player("Roni", PlayerColor.RED)
                ),
                Difficulty.EASY
            )
        );
    }

    @Test
    void rejectsNullDifficulty() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                List.of(
                    player("Adi", PlayerColor.RED),
                    player("Roni", PlayerColor.BLUE)
                ),
                null
            )
        );
    }

    @Test
    void acceptsEveryDifficulty() {
        for (Difficulty difficulty : Difficulty.values()) {
            GameSettings settings = new GameSettings(
                List.of(
                    player("Adi", PlayerColor.RED),
                    player("Roni", PlayerColor.BLUE)
                ),
                difficulty
            );

            assertEquals(difficulty, settings.getDifficulty());
        }
    }
}
