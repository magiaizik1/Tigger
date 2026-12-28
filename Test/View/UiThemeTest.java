package View;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Color;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;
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
            assertEquals(UiTheme.CONTRAST_DISABLED,button.getForeground());
            button.setEnabled(true);
            UiTheme.gameButtonColors(button,false,false);
            assertEquals(UiTheme.ROYAL_BLUE,button.getBackground());
        });
    }

    @Test void highContrastDistinguishesAvailableActionsAndRestoresDefaultPaint() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean primary : new boolean[]{true, false}) {
                JButton button = new JButton("Action");
                UiTheme.styleGameButton(button);
                button.setSize(150, 44);
                UiTheme.gameButtonColors(button, primary, false);
                BufferedImage normalEnabled = paint(button);
                button.setEnabled(false);
                UiTheme.gameButtonColors(button, primary, false);
                BufferedImage normalDisabled = paint(button);

                UiTheme.gameButtonColors(button, primary, true);
                assertEquals(Color.BLACK, button.getBackground());
                assertEquals(UiTheme.CONTRAST_DISABLED, button.getForeground());
                BufferedImage contrastDisabled = paint(button);
                button.setEnabled(true);
                UiTheme.gameButtonColors(button, primary, true);
                assertEquals(Color.WHITE, button.getForeground());
                BufferedImage contrastEnabled = paint(button);

                // At the straight top edge, enabled has a continuous line;
                // disabled has visible gaps in its dashed border.
                boolean hasGap = false;
                for (int x = 20; x < 130; x++) {
                    if ((contrastDisabled.getRGB(x, 0) & 0xffffff) == 0
                            && (contrastEnabled.getRGB(x, 0) & 0xffffff) != 0) {
                        hasGap = true;
                    }
                }
                assertTrue(hasGap, "Unavailable action must have a visibly different outline");

                UiTheme.gameButtonColors(button, primary, false);
                assertSamePixels(normalEnabled, paint(button));
                button.setEnabled(false);
                UiTheme.gameButtonColors(button, primary, false);
                assertSamePixels(normalDisabled, paint(button));
            }
        });
    }

    @Test void customKeyboardFocusOutlineRemainsVisibleInBothPalettes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var focused = new java.util.concurrent.atomic.AtomicBoolean();
            JButton button = new JButton("Roll dice") {
                @Override public boolean isFocusOwner() { return focused.get(); }
            };
            UiTheme.styleGameButton(button);
            button.setSize(150, 44);
            assertTrue(button.isFocusPainted());
            for (boolean contrast : new boolean[]{false, true}) {
                for (boolean primary : new boolean[]{false, true}) {
                    UiTheme.gameButtonColors(button, primary, contrast);
                    focused.set(false);
                    BufferedImage unfocused = paint(button);
                    focused.set(true);
                    BufferedImage outline = paint(button);
                    // The inner outline adds a distinct line at y=2, outside the text.
                    assertNotEquals(unfocused.getRGB(75, 2), outline.getRGB(75, 2));
                    button.setFocusPainted(false);
                    assertSamePixels(unfocused, paint(button));
                    button.setFocusPainted(true);
                }
            }
        });
    }

    private static BufferedImage paint(JButton button) {
        BufferedImage image = new BufferedImage(button.getWidth(), button.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { button.paint(graphics); } finally { graphics.dispose(); }
        return image;
    }

    private static void assertSamePixels(BufferedImage before, BufferedImage after) {
        int width = before.getWidth(), height = before.getHeight();
        assertArrayEquals(before.getRGB(0, 0, width, height, null, 0, width),
                after.getRGB(0, 0, width, height, null, 0, width));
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
