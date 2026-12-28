package View;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Color;
import java.awt.event.ActionListener;
import static org.junit.jupiter.api.Assertions.*;

class UiThemeTest {
    @Test void gameActionsRetainKeyboardBindingsAndLegibleStates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Roll dice");
            var clicks = new java.util.concurrent.atomic.AtomicInteger();
            button.addActionListener(event -> clicks.incrementAndGet());
            UiTheme.styleGameButton(button);
            UiTheme.gameButtonColors(button,true,false);
            assertEquals(UiTheme.ACTION_GOLD,button.getBackground());
            assertEquals(UiTheme.PLUM,button.getForeground());
            assertTrue(button.getPreferredSize().height >= UiTheme.ACTION_HEIGHT);
            assertNotNull(button.getInputMap().get(KeyStroke.getKeyStroke("pressed SPACE")));
            button.doClick(0);
            assertEquals(1,clicks.get());
            button.setEnabled(false);
            UiTheme.gameButtonColors(button,true,false);
            assertEquals(UiTheme.DARK_MUTED,button.getForeground());
            button.doClick(0);
            assertEquals(1,clicks.get());
            UiTheme.gameButtonColors(button,true,true);
            assertEquals(Color.BLACK,button.getBackground());
            assertEquals(Color.WHITE,button.getForeground());
            button.setEnabled(true);
            UiTheme.gameButtonColors(button,false,false);
            assertEquals(UiTheme.ROYAL_BLUE,button.getBackground());
        });
    }

    @Test void baseColorsAndNavigationPreserveActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(new Color(0x302347), GameGuidePanel.BACKGROUND);
            assertEquals(new Color(0xFFF7E7), UiTheme.CREAM);
            assertEquals(new Color(0x245B82), UiTheme.ROYAL_BLUE);
            assertEquals(new Color(0xF5C35E), UiTheme.ACTION_GOLD);
            assertSame(UiTheme.GOLD, GameGuidePanel.GOLD);
            assertSame(UiTheme.SURFACE, GameGuidePanel.SURFACE);
            JButton back = new JButton("Back");
            ActionListener handler = e -> fail("Styling must not trigger navigation");
            back.addActionListener(handler);
            back.setActionCommand("return");
            back.setEnabled(false);
            NavigationButtonStyle.apply(back);
            NavigationButtonStyle.apply(back);
            assertArrayEquals(new ActionListener[]{handler}, back.getActionListeners());
            assertEquals("return", back.getActionCommand());
            assertFalse(back.isEnabled());
            assertEquals(UiTheme.SURFACE, back.getBackground());
            assertTrue(back.getPreferredSize().height >= 44);
        });
    }
}
