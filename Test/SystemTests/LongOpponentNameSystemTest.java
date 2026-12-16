package SystemTests;

import Model.*;
import View.OpponentSelectionView;
import java.awt.Container;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JToolTip;
import javax.swing.plaf.basic.BasicHTML;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static SystemTests.SystemTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class LongOpponentNameSystemTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fullNamesRemainReadableAndChoiceMovesOnlyTheSelectedOpponent(boolean sharedLongPrefix) {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            String prefix = "שם ארוך מאוד ".repeat(14) + "א".repeat(80) + " <html>&";
            String blueName = prefix + " א";
            String greenName = sharedLongPrefix ? blueName + " ב" : prefix + " ב";
            edt(() -> {
                f.controller.startGame(new GameSettings(List.of(
                        new PlayerConfig("Dana", PlayerColor.RED),
                        new PlayerConfig(blueName, PlayerColor.BLUE),
                        new PlayerConfig(greenName, PlayerColor.GREEN)), Difficulty.MEDIUM));
                return null;
            });
            f.common(f.redToken(), 48);
            f.common(f.blueToken(), 60);
            Token green = f.game().getPlayers().get(2).getTokens().getFirst();
            f.common(green, 55);
            f.surprise(10);
            f.roll(1, 2);
            f.select(f.redToken());
            f.acknowledge();

            edt(() -> {
                OpponentSelectionView selection = components(f.eventHost, OpponentSelectionView.class)
                        .getFirst();
                selection.setSize(300, 300);
                layoutTree(selection);
                JButton blue = button(f.eventHost, "BLUE (" + blueName + ")");
                JButton other = button(f.eventHost, "GREEN (" + greenName + ")");
                for (JButton choice : List.of(blue, other)) {
                    assertTrue(choice.getWidth() < choice.getPreferredSize().width);
                    assertEquals(choice.getText(), choice.getAccessibleContext().getAccessibleName());
                    assertEquals(choice.getText(), choice.getAccessibleContext().getAccessibleDescription());
                    JToolTip tip = choice.createToolTip();
                    tip.setTipText(choice.getToolTipText());
                    var html = (javax.swing.text.View) tip.getClientProperty(BasicHTML.propertyKey);
                    assertNotNull(html, "The complete name should have a wrapped visual tooltip");
                    assertTrue(tip.getPreferredSize().width <= 300, () -> tip.getPreferredSize().toString());
                    assertTrue(tip.getPreferredSize().height > 30);
                    assertTrue(choice.getToolTipText().contains("&lt;"));
                    assertTrue(choice.getToolTipText().contains("&gt;"));
                    assertTrue(choice.getToolTipText().contains("&amp;"));
                }
                blue.doClick(0);
                other.doClick(0);
                return null;
            });
            f.acknowledge();
            f.opponentRoll = 1;
            f.click("Roll");
            f.acknowledge();
            f.click("Token 1 (" + blueName + ")");
            f.acknowledge();
            f.assertPosition(f.blueToken(), 59);
            f.assertPosition(green, 55);
            assertSame(f.blue(), f.game().getCurrentPlayer());
            assertTrue(f.labels().contains(blueName + "'s turn"));
            f.assertHealthy();
        }
    }

    private static void layoutTree(Container root) {
        root.doLayout();
        for (var child : root.getComponents()) {
            if (child instanceof Container nested) layoutTree(nested);
        }
    }
}
