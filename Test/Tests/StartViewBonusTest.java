package Tests;

import View.StartView;

import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Acceptance tests for start-screen navigation, keyboard access and responsive layout. */
class StartViewBonusTest {
    private static LinkedHashMap<String, Consumer<Runnable>> bonusActions(StartView view) {
        LinkedHashMap<String, Consumer<Runnable>> actions = new LinkedHashMap<>();
        actions.put("Play Online", view::setOnlineAction);
        actions.put("Accessibility", view::setAccessibilityAction);
        actions.put("Resume Saved Game", view::setResumeAction);
        actions.put("Practice", view::setPracticeAction);
        actions.put("Tutorial", view::setTutorialAction);
        actions.put("Tournament", view::setTournamentAction);
        actions.put("Player Profile", view::setProfileAction);
        actions.put("Replay", view::setReplayAction);
        return actions;
    }

    @Test
    void retainsLegacyActionsAndRules() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            AtomicInteger count = new AtomicInteger();
            view.setNewGameAction(count::incrementAndGet);
            view.setHistoryAction(count::incrementAndGet);
            view.setAdminAction(count::incrementAndGet);

            for (String label : List.of("New Game", "Game History", "Question Management")) {
                JButton button = button(view, label);
                assertTrue(button.isEnabled());
                button.doClick(0);
            }
            assertEquals(3, count.get());
            assertNotNull(button(view, "Board legend"));
            assertTrue(components(view, JLabel.class).stream()
                    .anyMatch(label -> "Game rules".equals(label.getText())));
        });
    }

    @Test
    void exposesEveryBonusActionWithoutPrematureActivation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            for (String label : bonusActions(view).keySet()) {
                JButton button = button(view, label);
                assertFalse(button.isEnabled(), label);
                assertEquals(label, button.getAccessibleContext().getAccessibleName());
                assertTrue(button.getAccessibleContext().getAccessibleDescription()
                        .contains("Not available yet"));
            }
        });
    }

    @Test
    void eachCallbackRoutesOnlyItsOwnAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            List<String> events = new ArrayList<>();
            Map<String, Consumer<Runnable>> actions = bonusActions(view);
            actions.forEach((label, setter) -> setter.accept(() -> events.add(label)));

            for (String label : actions.keySet()) {
                JButton button = button(view, label);
                assertTrue(button.isEnabled(), label);
                button.doClick(0);
            }
            assertEquals(List.copyOf(actions.keySet()), events);
        });
    }

    @Test
    void replacingCallbacksNeverDuplicatesOrRetainsOldAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            AtomicInteger oldCount = new AtomicInteger();
            AtomicInteger newCount = new AtomicInteger();
            for (var entry : bonusActions(view).entrySet()) {
                entry.getValue().accept(oldCount::incrementAndGet);
                entry.getValue().accept(newCount::incrementAndGet);
                button(view, entry.getKey()).doClick(0);
            }
            assertEquals(0, oldCount.get());
            assertEquals(8, newCount.get());
        });
    }

    @Test
    void clearingCallbackDisablesOnlyItsOwnButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            AtomicInteger calls = new AtomicInteger();
            view.setOnlineAction(calls::incrementAndGet);
            view.setResumeAction(calls::incrementAndGet);
            view.setOnlineAction(null);

            JButton online = button(view, "Play Online");
            assertFalse(online.isEnabled());
            online.doClick(0);
            assertEquals(0, calls.get());
            JButton resume = button(view, "Resume Saved Game");
            assertTrue(resume.isEnabled());
            resume.doClick(0);
            assertEquals(1, calls.get());
        });
    }

    @Test
    void enabledButtonsHaveAccessibleLabelsDescriptionsAndDistinctKeyboardShortcuts()
            throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            view.setNewGameAction(() -> {});
            view.setHistoryAction(() -> {});
            view.setAdminAction(() -> {});
            bonusActions(view).values().forEach(setter -> setter.accept(() -> {}));
            Set<Integer> mnemonics = new HashSet<>();
            List<String> labels = new ArrayList<>(bonusActions(view).keySet());
            labels.addAll(List.of("New Game", "Game History", "Question Management"));

            for (String label : labels) {
                JButton button = button(view, label);
                assertTrue(button.isFocusable(), label);
                assertEquals(label, button.getAccessibleContext().getAccessibleName());
                String description = button.getAccessibleContext().getAccessibleDescription();
                assertNotNull(description, label);
                assertFalse(description.isBlank() || description.contains("Not available yet"), label);
                assertNotEquals(0, button.getMnemonic(), label);
                assertTrue(mnemonics.add(button.getMnemonic()), "Duplicate shortcut: " + label);
            }
        });
    }

    @Test
    void repeatedResizesKeepEveryActionAndBinding() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            AtomicInteger calls = new AtomicInteger();
            view.setAccessibilityAction(calls::incrementAndGet);

            for (Dimension size : List.of(new Dimension(1050, 730),
                    new Dimension(660, 680), new Dimension(480, 600),
                    new Dimension(1050, 730))) {
                layout(view, size);
                JButton accessibility = button(view, "Accessibility");
                assertTrue(accessibility.isEnabled());
                assertTrue(accessibility.getWidth() > 0, size.toString());
                accessibility.doClick(0);
                assertTrue(button(view, "Board legend").getWidth() > 0, size.toString());
            }
            assertEquals(4, calls.get());
        });
    }

    @Test
    void menuAndGuideFitSideBySideAtNormalWindowSize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            layout(view, new Dimension(1050, 730));
            JScrollPane menu = menuScroll(view);
            JButton legend = button(view, "Board legend");
            Rectangle menuBounds = SwingUtilities.convertRectangle(menu.getParent(),
                    menu.getBounds(), view);
            Rectangle legendBounds = SwingUtilities.convertRectangle(legend.getParent(),
                    legend.getBounds(), view);
            assertTrue(menuBounds.x + menuBounds.width <= legendBounds.x, "Guide overlaps menu");
            assertTrue(menu.getViewport().getExtentSize().height > 0);
            assertFalse(menu.getHorizontalScrollBar().isVisible(), "Normal text must not need horizontal scrolling");
        });
    }

    @Test
    void narrowWindowPreservesScrollAccessToEveryMenuButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            layout(view, new Dimension(480, 600));
            JScrollPane menu = menuScroll(view);
            Rectangle viewport = menu.getViewport().getViewRect();
            assertTrue(viewport.height > 0);
            assertTrue(menu.getViewport().getViewSize().height >= viewport.height);
            assertFalse(menu.getHorizontalScrollBar().isVisible(), "Normal text must not need horizontal scrolling");

            List<String> labels = new ArrayList<>(bonusActions(view).keySet());
            labels.addAll(List.of("New Game", "Game History", "Question Management"));
            Component body = menu.getViewport().getView();
            for (String label : labels) {
                JButton button = button(view, label);
                Rectangle bounds = SwingUtilities.convertRectangle(button.getParent(),
                        button.getBounds(), body);
                assertTrue(bounds.width > 0 && bounds.height > 0, label);
                assertTrue(bounds.x >= 0, label);
                assertTrue(bounds.x + bounds.width <= body.getWidth(), label + " clipped horizontally");
                button.scrollRectToVisible(new Rectangle(0, 0, button.getWidth(), button.getHeight()));
                assertTrue(menu.getViewport().getViewRect().intersects(bounds),
                        label + " cannot be reached by scrolling");
            }
        });
    }

    @Test
    void narrowGuideIsBelowMenuAndKeepsLegendAccessible() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            layout(view, new Dimension(480, 600));
            JScrollPane menu = menuScroll(view);
            JButton legend = button(view, "Board legend");
            Rectangle menuBounds = SwingUtilities.convertRectangle(menu.getParent(),
                    menu.getBounds(), view);
            Rectangle legendBounds = SwingUtilities.convertRectangle(legend.getParent(),
                    legend.getBounds(), view);
            assertTrue(legendBounds.y >= menuBounds.y + menuBounds.height,
                    "Stacked guide overlaps menu");
            assertTrue(legendBounds.width > 0 && legendBounds.height > 0);
            assertTrue(legendBounds.y + legendBounds.height <= view.getHeight());
        });
    }

    @Test
    void doubleTextSizeReflowsButtonsWithoutClippingAndPreservesScrollAccess() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView view = new StartView();
            for (JLabel label : components(view, JLabel.class)) {
                label.setFont(label.getFont().deriveFont(label.getFont().getSize2D() * 2));
            }
            for (JButton button : components(view, JButton.class)) {
                button.setFont(button.getFont().deriveFont(button.getFont().getSize2D() * 2));
            }
            List<String> names = new ArrayList<>(bonusActions(view).keySet());
            names.addAll(List.of("New Game", "Game History", "Question Management"));
            for (Dimension size : List.of(new Dimension(1050, 730), new Dimension(660, 680),
                    new Dimension(480, 600), new Dimension(1050, 730))) {
                layout(view, size);
                JScrollPane menu = menuScroll(view);
                Component body = menu.getViewport().getView();
                for (String name : names) {
                    JButton button = button(view, name);
                    int textWidth = button.getFontMetrics(button.getFont()).stringWidth(name)
                            + button.getInsets().left + button.getInsets().right;
                    int textHeight = button.getFontMetrics(button.getFont()).getHeight()
                            + button.getInsets().top + button.getInsets().bottom;
                    assertTrue(button.getWidth() >= textWidth, size + " truncated " + name);
                    assertTrue(button.getHeight() >= textHeight, size + " clipped height " + name);
                    Rectangle bounds = SwingUtilities.convertRectangle(button.getParent(), button.getBounds(), body);
                    assertTrue(new Rectangle(0, 0, body.getWidth(), body.getHeight()).contains(bounds), name);
                    button.scrollRectToVisible(new Rectangle(0, 0, button.getWidth(), button.getHeight()));
                    assertTrue(menu.getViewport().getViewRect().intersects(bounds), name + " not reachable");
                }
            }
        });
    }

    private static void layout(StartView view, Dimension size) {
        view.setSize(size);
        // Scroll panes can require a second pass after the menu reflows from
        // one column to two (or back). No sleeps or timers are involved.
        for (int pass = 0; pass < 4; pass++) {
            layoutRecursively(view);
        }
    }

    private static void layoutRecursively(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents()) {
            if (child instanceof Container container) {
                layoutRecursively(container);
            }
        }
    }

    private static JScrollPane menuScroll(StartView view) {
        return components(view, JScrollPane.class).stream()
                .filter(pane -> "Game and learning menu".equals(
                        pane.getAccessibleContext().getAccessibleName()))
                .findFirst().orElseThrow();
    }

    private static JButton button(StartView view, String text) {
        List<JButton> matches = components(view, JButton.class).stream()
                .filter(button -> text.equals(button.getText())).toList();
        assertEquals(1, matches.size(), "Missing or duplicate button: " + text);
        return matches.getFirst();
    }

    private static <T extends Component> List<T> components(Container parent, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof Container nested) {
                found.addAll(components(nested, type));
            }
        }
        return found;
    }
}
