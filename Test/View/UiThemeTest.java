package View;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Color;
import java.awt.event.ActionListener;
import static org.junit.jupiter.api.Assertions.*;

class UiThemeTest {
    @Test void baseColorsAndNavigationPreserveActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(new Color(0x111727), GameGuidePanel.BACKGROUND);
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
