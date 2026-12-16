package Tests;

import Model.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class PlayerNameValidationTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "\t",
            "\u00A0",
            "\u2003",
            " \u00A0\u2003 ",
            "\t \u00A0\u2003",
            "\u2003\t\u00A0 ",
            " \t\u2003\u00A0\t "
    })
    void allEntryPointsRejectBlankNames(String blank) {
        assertThrows(IllegalArgumentException.class, () -> new PlayerConfig(blank, PlayerColor.RED));
        assertThrows(IllegalArgumentException.class, () -> new Player(blank, PlayerColor.RED, 1));
        PlayerConfig invalid = new PlayerConfig("Valid", PlayerColor.RED) {
            @Override public String getName() { return blank; }
        };
        assertThrows(IllegalArgumentException.class, () -> new GameSettings(List.of(
                invalid, new PlayerConfig("Bob", PlayerColor.BLUE)), Difficulty.EASY));
    }

    @Test
    void literalNamesArePreservedAndNewGamesRequireDistinctNames() {
        for (String name : List.of("דנה", "<html>דנה", "שם עם רווח")) {
            PlayerConfig red = new PlayerConfig(name, PlayerColor.RED);
            PlayerConfig blue = new PlayerConfig("\u2003" + name + "\u00A0", PlayerColor.BLUE);
            assertThrows(IllegalArgumentException.class, () ->
                    new GameSettings(List.of(red, blue), Difficulty.EASY));
            assertEquals(name, new Player(red.getName(), red.getColor(), 1).getName());
            assertDoesNotThrow(() -> new GameSettings(
                    List.of(red, new PlayerConfig("רוני", PlayerColor.BLUE)), Difficulty.EASY));
        }
    }
    @Test
    void mixedWhitespaceDoesNotHideAValidHebrewName() {
        for (String name : List.of(
                "דנה\t \u00A0\u2003לוי",
                "\u00A0דנה\u2003",
                " \tד\u00A0\u2003\t ")) {

            PlayerConfig red = assertDoesNotThrow(
                    () -> new PlayerConfig(name, PlayerColor.RED));

            Player redPlayer = assertDoesNotThrow(
                    () -> new Player(name, PlayerColor.RED, 1));

            GameSettings settings = assertDoesNotThrow(
                    () -> new GameSettings(
                            List.of(red, new PlayerConfig("רוני", PlayerColor.BLUE)), Difficulty.EASY));

            assertDoesNotThrow(settings::validate);

            assertEquals(name.trim(), red.getName());
            assertEquals(name.strip(), redPlayer.getName());

            assertEquals(PlayerColor.RED, redPlayer.getColor());
        }
    }
}
