package Tests;

import Model.Player;
import Model.PlayerColor;
import View.GameView;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class TurnAccessibilityTest {
    private static <T extends Component> T find(Container root, Class<T> type, Predicate<T> match) {
        for (Component item : root.getComponents()) {
            if (type.isInstance(item) && match.test(type.cast(item))) return type.cast(item);
            if (item instanceof Container child) {
                T found = find(child, type, match);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test void reducedMotionKeepsRollPermissionAndDoesNotQueueAnotherRoll() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView() {
                @Override public boolean isShowing() { return true; }
            };
            JCheckBox motion = find(view, JCheckBox.class, c -> "Reduce motion".equals(c.getText()));
            JButton roll = find(view, JButton.class, b -> "ROLL DICE".equals(b.getText()));
            assertNotNull(roll.getIcon());
            assertTrue(roll.isFocusPainted());
            motion.doClick(0);
            int[] calls = {0};
            view.setRollAction(() -> {
                calls[0]++;
                view.setRollEnabled(false);
            });
            view.setRollEnabled(false);
            roll.doClick(0);
            assertEquals(0, calls[0]);
            view.setRollEnabled(true);
            roll.doClick(0);
            roll.doClick(0);
            assertEquals(1, calls[0]);
            assertFalse(roll.isEnabled());
        });
    }

    @Test void turnAndInstructionRemainReadableWithoutColorOrAnimation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setCurrentPlayer(new Player("נועה", PlayerColor.BLUE, 1));
            JLabel turn = find(view, JLabel.class,
                    label -> "Current turn: נועה, BLUE".equals(label.getAccessibleContext().getAccessibleName()));
            assertNotNull(turn);
            view.setCurrentPlayer(new Player("Dana", PlayerColor.RED, 5));
            assertEquals("Current turn: Dana, RED", turn.getAccessibleContext().getAccessibleName());
            view.setActionInstruction("Choose an opponent");
            JLabel instruction = find(view, JLabel.class, l -> "Next action".equals(l.getAccessibleContext().getAccessibleName()));
            assertEquals("Choose an opponent", instruction.getAccessibleContext().getAccessibleDescription());
            assertEquals(instruction.getText(), instruction.getToolTipText());
            JTextArea updates = find(view, JTextArea.class, a -> "Game updates".equals(a.getAccessibleContext().getAccessibleName()));
            assertTrue(updates.isFocusable());
            assertFalse(updates.isEditable());
        });
    }
}
