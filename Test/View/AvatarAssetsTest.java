package View;

import org.junit.jupiter.api.Test;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.*;
import Model.AccessProfile;
import static org.junit.jupiter.api.Assertions.*;

class AvatarAssetsTest {
    private static final List<String> IDS = List.of("default","tiger","fox","owl","panda","rabbit","koala","cat");

    @Test void packagedOriginalsAreTransparentCachedAndDistinct() throws Exception {
        for (String id : IDS) {
            var image = AvatarAssets.original(id);
            assertSame(image, AvatarAssets.original(id));
            assertEquals(192, image.getWidth());
            assertEquals(192, image.getHeight());
            assertTrue(image.getColorModel().hasAlpha());
            assertEquals(0, image.getRGB(0,0) >>> 24);
            assertNotNull(getClass().getResource("/Web/static/avatars/" + id + ".png"));
            if (!id.equals("default")) assertNotSame(AvatarAssets.original("default"), image);
        }
        assertSame(AvatarAssets.original("default"), AvatarAssets.original(null));
        assertSame(AvatarAssets.original("default"), AvatarAssets.original("../fox"));
        var icon = AvatarAssets.icon("cat",48,true);
        var target = new BufferedImage(48,48,BufferedImage.TYPE_INT_ARGB);
        var graphics = target.createGraphics();
        try { icon.paintIcon(null,graphics,0,0); } finally { graphics.dispose(); }
        assertEquals(0xffffffff, target.getRGB(1,1));
    }

    @Test void allProfileChoicesScaleWithoutStackingOrChangingSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new ProfilePanel(IDS,List.of("default","star"));
            var large = AccessProfile.defaults().withTextPercent(200);
            panel.setAccessProfile(large);
            panel.setAccessProfile(large);
            for (String id : IDS) {
                var choice = find(panel, "avatar:" + id);
                assertNotNull(choice);
                assertEquals(64, choice.getIcon().getIconWidth());
                assertEquals(id.equals("default"), choice.isSelected());
                assertTrue(choice.isFocusable());
            }
            panel.setAccessProfile(AccessProfile.defaults());
            assertEquals(32, find(panel,"avatar:fox").getIcon().getIconHeight());
        });
    }

    private static JToggleButton find(java.awt.Container root,String name) {
        for (var component : root.getComponents()) {
            if (component instanceof JToggleButton b && name.equals(b.getName())) return b;
            if (component instanceof java.awt.Container child) {
                var found = find(child,name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
