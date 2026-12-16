
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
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
        assertEquals(Difficulty.MEDIUM, settings.getDifficulty());

        assertEquals("Adi", settings.getPlayers().get(0).getName());
        assertEquals(PlayerColor.RED, settings.getPlayers().get(0).getColor());

        assertEquals("Roni", settings.getPlayers().get(1).getName());
        assertEquals(PlayerColor.BLUE, settings.getPlayers().get(1).getColor());

        assertEquals("Magi", settings.getPlayers().get(2).getName());
        assertEquals(PlayerColor.GREEN, settings.getPlayers().get(2).getColor());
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
        assertEquals(Difficulty.HARD, settings.getDifficulty());

        assertEquals("Adi", settings.getPlayers().get(0).getName());
        assertEquals(PlayerColor.RED, settings.getPlayers().get(0).getColor());

        assertEquals("Roni", settings.getPlayers().get(1).getName());
        assertEquals(PlayerColor.BLUE, settings.getPlayers().get(1).getColor());

        assertEquals("Magi", settings.getPlayers().get(2).getName());
        assertEquals(PlayerColor.GREEN, settings.getPlayers().get(2).getColor());

        assertEquals("Ofri", settings.getPlayers().get(3).getName());
        assertEquals(PlayerColor.YELLOW, settings.getPlayers().get(3).getColor());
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

    @Test
    void rejectsNullPlayerList() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(null, Difficulty.EASY)
        );
    }

    @Test
    void rejectsNullPlayerEntry() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                Arrays.asList(
                    player("A", PlayerColor.RED),
                    null
                ),
                Difficulty.EASY
            )
        );
    }


    @Test
    void rejectsFivePlayers() {
        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> new GameSettings(
                List.of(
                    player("A", PlayerColor.RED),
                    player("B", PlayerColor.BLUE),
                    player("C", PlayerColor.GREEN),
                    player("D", PlayerColor.YELLOW),
                    player("E", PlayerColor.RED)
                ),
                Difficulty.EASY
            )
        );

        assertEquals(
            "The game must have between 2 and 4 players.",
            exception.getMessage()
        );
    }

    @Test
    void trimsNamesAndPreservesColors() {
        PlayerConfig config =
            player("  Adi  ", PlayerColor.RED);

        assertEquals("Adi", config.getName());
        assertEquals(PlayerColor.RED, config.getColor());
    }

    @Test
    void rejectsNullPlayerConfigColor() {
        assertThrows(IllegalArgumentException.class, () ->
            player("Adi", null)
        );
    }

    @Test
    void settingsDefensivelyCopyPlayers() {
        ArrayList<PlayerConfig> input =
            new ArrayList<>(List.of(
                player("A", PlayerColor.RED),
                player("B", PlayerColor.BLUE)
            ));

        GameSettings settings =
            new GameSettings(input, Difficulty.EASY);

        input.clear();

        assertEquals(2, settings.getPlayers().size());

        assertThrows(UnsupportedOperationException.class, () ->
            settings.getPlayers().clear()
        );
    }

    @Test
    void rejectsNullPlayerName() {
        assertThrows(IllegalArgumentException.class, () ->
            new PlayerConfig(null, PlayerColor.RED)
        );
    }

    @Test
    void rejectsEmptyPlayerList() {
        assertThrows(IllegalArgumentException.class, () ->
            new GameSettings(
                List.of(),
                Difficulty.EASY
            )
        );
    }

    @Test
    void validSettingsPassExplicitValidation() {
        for (Difficulty difficulty : Difficulty.values()) {
            GameSettings settings = new GameSettings(
                List.of(
                    player("Adi", PlayerColor.RED),
                    player("Roni", PlayerColor.BLUE)
                ),
                difficulty
            );

            assertDoesNotThrow(settings::validate);
            assertEquals(2, settings.getPlayers().size());
            assertEquals(difficulty, settings.getDifficulty());
        }
    }
    @Test
    void onlyRepeatedColorsInvalidateSameNamePairs() {
        String name = "דנה";
        String otherName = "רוני";

        for (PlayerColor first : PlayerColor.values()) {
            for (PlayerColor second : PlayerColor.values()) {

                String context = first + " / " + second;

                List<PlayerConfig> sameNames = List.of(
                        player(name, first),
                        player(name, second));

                if (first == second) {
                    assertThrows(IllegalArgumentException.class,
                            () -> new GameSettings(
                                    sameNames, Difficulty.EASY),
                            context + ": same names");

                    List<PlayerConfig> differentNames = List.of(
                            player(name, first),
                            player(otherName, second));

                    assertThrows(IllegalArgumentException.class,
                            () -> new GameSettings(
                                    differentNames, Difficulty.EASY),
                            context + ": different names");

                } else {
                    GameSettings settings = assertDoesNotThrow(
                            () -> new GameSettings(
                                    sameNames, Difficulty.EASY),
                            context);

                    assertDoesNotThrow(settings::validate, context);

                    assertEquals(2,
                            settings.getPlayers().size(), context);

                    assertEquals(List.of(name, name),
                            settings.getPlayers().stream()
                                    .map(PlayerConfig::getName)
                                    .toList(), context);

                    assertEquals(List.of(first, second),
                            settings.getPlayers().stream()
                                    .map(PlayerConfig::getColor)
                                    .toList(), context);
                }
            }
        }
    }
}
