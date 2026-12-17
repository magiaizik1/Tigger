package Tests;

import Model.PlayerColor;
import View.GameSetupView;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class PlayerColorLayoutTest {
    @Test void everyColorPickerFitsTheViewportIncludingWithFourPlayers() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameSetupView view = new GameSetupView();
            var boxes = new ArrayList<JComboBox<?>>();
            layout(view, boxes);
            var count = boxes.stream().filter(box -> box.getSelectedItem() instanceof Integer)
                    .findFirst().orElseThrow();
            for (int width : new int[]{660, 760, 1180}) {
                view.setSize(width, 680);
                for (int players : new int[]{2, 3, 4}) {
                    count.setSelectedItem(players);
                    for (int pass = 0; pass < 4; pass++) {
                        boxes.clear();
                        layout(view, boxes);
                    }
                    int checked = 0;
                    for (var box : boxes) {
                        if (!(box.getSelectedItem() instanceof PlayerColor)) continue;
                        var viewport = SwingUtilities.getAncestorOfClass(JViewport.class, box);
                        assertNotNull(viewport);
                        Rectangle bounds = SwingUtilities.convertRectangle(box.getParent(), box.getBounds(), viewport);
                        assertTrue(bounds.width >= 145 && bounds.x >= 0 &&
                                bounds.x + bounds.width <= viewport.getWidth(), bounds.toString());
                        checked++;
                    }
                    assertEquals(players, checked);
                }
            }
        });
    }

    private static void layout(Container parent, java.util.List<JComboBox<?>> boxes) {
        parent.doLayout();
        for (Component child : parent.getComponents()) {
            if (child instanceof JComboBox<?> box) boxes.add(box);
            else if (child instanceof Container container) layout(container, boxes);
        }
    }
}
