package View;

import Model.AccessProfile;
import Model.AccessProfile.ColorMode;
import Model.AccessProfile.TimingMode;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AccessibilityPanelTest {
    private static final AccessProfile CUSTOM = new AccessProfile(175, 200,
            ColorMode.DEUTAN, true, true, true, true, true, TimingMode.FLEXIBLE);

    @Test
    void allSupportedSelectionsAndFlagsRoundTrip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            for (int text : new int[]{100, 125, 150, 175, 200}) {
                for (int board : new int[]{100, 125, 150, 200}) {
                    for (ColorMode mode : ColorMode.values()) {
                        AccessProfile expected = new AccessProfile(text, board, mode,
                                true, false, true, false, true, TimingMode.FLEXIBLE);
                        panel.setProfile(expected);
                        assertEquals(expected, panel.getProfile());
                    }
                }
            }
            assertEquals(5, find(panel, "textPercent", JComboBox.class).getItemCount());
            assertEquals(4, find(panel, "boardPercent", JComboBox.class).getItemCount());
            assertEquals(5, find(panel, "colorMode", JComboBox.class).getItemCount());
        });
    }

    @Test
    void editsStayInDraftUntilApplyAndCancelRestoresLastAppliedValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            List<AccessProfile> applied = new ArrayList<>();
            AtomicInteger cancelled = new AtomicInteger();
            panel.setApplyAction(applied::add);
            panel.setCancelAction(cancelled::incrementAndGet);

            chooseCustom(panel);
            assertEquals(CUSTOM, panel.getProfile());
            assertTrue(applied.isEmpty());
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(AccessProfile.defaults(), panel.getProfile());
            assertEquals(1, cancelled.get());
            assertTrue(applied.isEmpty());

            chooseCustom(panel);
            find(panel, "apply", JButton.class).doClick(0);
            assertEquals(List.of(CUSTOM), applied);
            find(panel, "narration", JCheckBox.class).doClick(0);
            find(panel, "textPercent", JComboBox.class).setSelectedItem(100);
            assertNotEquals(CUSTOM, panel.getProfile());
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(CUSTOM, panel.getProfile());
            assertEquals(2, cancelled.get());
            assertEquals(List.of(CUSTOM), applied);
        });
    }

    @Test
    void replacingCallbacksAndProfileDoesNotInvokeActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            AtomicInteger oldActions = new AtomicInteger();
            AtomicInteger newActions = new AtomicInteger();
            panel.setApplyAction(profile -> oldActions.incrementAndGet());
            panel.setCancelAction(oldActions::incrementAndGet);
            panel.setApplyAction(profile -> newActions.incrementAndGet());
            panel.setCancelAction(newActions::incrementAndGet);
            panel.setProfile(CUSTOM);
            assertEquals(0, newActions.get());
            find(panel, "apply", JButton.class).doClick(0);
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(0, oldActions.get());
            assertEquals(2, newActions.get());
            panel.setApplyAction(null);
            panel.setCancelAction(null);
            assertFalse(find(panel, "apply", JButton.class).isEnabled());
            assertFalse(find(panel, "cancel", JButton.class).isEnabled());
        });
    }

    @Test
    void previewRespondsToControlsWithoutCallingApply() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            AtomicInteger actions = new AtomicInteger();
            panel.setApplyAction(profile -> actions.incrementAndGet());
            JTextArea sample = find(panel, "previewText", JTextArea.class);
            JTextArea status = find(panel, "previewStatus", JTextArea.class);
            JPanel board = find(panel, "previewBoard", JPanel.class);
            float originalFont = sample.getFont().getSize2D();
            Dimension originalBoard = board.getPreferredSize();

            find(panel, "textPercent", JComboBox.class).setSelectedItem(200);
            find(panel, "boardPercent", JComboBox.class).setSelectedItem(200);
            find(panel, "colorMode", JComboBox.class).setSelectedItem(ColorMode.MONOCHROME);
            find(panel, "highContrast", JCheckBox.class).doClick(0);
            find(panel, "keyboardHints", JCheckBox.class).doClick(0);
            find(panel, "reducedMotion", JCheckBox.class).doClick(0);
            find(panel, "flexibleTiming", JCheckBox.class).doClick(0);
            assertEquals(originalFont * 2, sample.getFont().getSize2D(), 0.01f);
            assertEquals(originalBoard.width * 2, board.getPreferredSize().width);
            assertEquals(Color.BLACK, sample.getBackground());
            assertEquals(Color.WHITE, sample.getForeground());
            assertTrue(board.getAccessibleContext().getAccessibleDescription().contains("MONOCHROME"));
            assertTrue(status.getText().contains("Keyboard hints: On"));
            assertTrue(status.getText().contains("Reduced motion: On"));
            assertTrue(status.getText().contains("Timing: Flexible"));
            assertEquals(0, actions.get());

            find(panel, "textPercent", JComboBox.class).setSelectedItem(100);
            assertEquals(originalFont, sample.getFont().getSize2D(), 0.01f);
        });
    }

    @Test
    void controlsHaveAccessibleLabelsAndKeyboardActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            for (String name : new String[]{"textPercent", "boardPercent", "colorMode"}) {
                JComboBox<?> combo = find(panel, name, JComboBox.class);
                assertTrue(combo.isFocusable());
                assertFalse(combo.getAccessibleContext().getAccessibleName().isBlank());
                assertTrue(labels(panel).stream().anyMatch(label ->
                        label.getLabelFor() == combo && label.getDisplayedMnemonic() != 0));
            }
            for (String name : new String[]{"highContrast", "narration", "sound",
                    "reducedMotion", "keyboardHints", "flexibleTiming"}) {
                JCheckBox box = find(panel, name, JCheckBox.class);
                assertTrue(box.isFocusable());
                assertNotEquals(0, box.getMnemonic());
                assertFalse(box.getAccessibleContext().getAccessibleName().isBlank());
            }
            AtomicInteger cancels = new AtomicInteger();
            panel.setCancelAction(cancels::incrementAndGet);
            find(panel, "highContrast", JCheckBox.class).doClick(0);
            Object key = panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
            panel.getActionMap().get(key).actionPerformed(new ActionEvent(panel, 0, "cancel"));
            assertEquals(1, cancels.get());
            assertEquals(AccessProfile.defaults(), panel.getProfile());
        });
    }

    @Test
    void rendersAtSmallAndLargeSizesWithScrollableContentAndVisibleActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(CUSTOM.withTextPercent(200));
            panel.setApplyAction(profile -> {});
            panel.setCancelAction(() -> {});
            for (Dimension size : List.of(new Dimension(340, 420), new Dimension(1000, 760))) {
                panel.setSize(size);
                layoutTree(panel);
                BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = image.createGraphics();
                try { panel.paint(g); } finally { g.dispose(); }
                JScrollPane scroll = find(panel, "accessibilityScroll", JScrollPane.class);
                assertTrue(scroll.getViewport().getExtentSize().height > 0);
                if (size.width == 340) {
                    assertTrue(scroll.getVerticalScrollBar().getMaximum() >
                            scroll.getVerticalScrollBar().getVisibleAmount());
                }
                JTextArea preview = find(panel, "previewText", JTextArea.class);
                assertTrue(preview.getWidth() >= scroll.getViewport().getExtentSize().width - 32);
                assertTrue(preview.getHeight() >= preview.getFontMetrics(preview.getFont()).getHeight() * 3);
                assertFalse(scroll.getHorizontalScrollBar().isVisible());
                for (String name : new String[]{"apply", "cancel"}) {
                    JButton button = find(panel, name, JButton.class);
                    Rectangle bounds = SwingUtilities.convertRectangle(button.getParent(), button.getBounds(), panel);
                    assertTrue(bounds.width > 0 && bounds.height > 0);
                    assertTrue(new Rectangle(0, 0, size.width, size.height).contains(bounds));
                }
            }
        });
    }

    @Test
    void corruptedPreferencesAreAnnouncedInThePanel(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws Exception {
        var file = directory.resolve("accessibility.properties");
        java.nio.file.Files.writeString(file, "version=invalid");
        var preferences = new Model.AccessibilityPreferences(file);
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(preferences);
            assertEquals(AccessProfile.defaults(), panel.getProfile());
            JTextArea message = find(panel, "applyFeedback", JTextArea.class);
            assertTrue(message.isVisible());
            assertTrue(message.getText().contains("Using defaults"));
        });
    }

    @Test
    void failedApplyRetainsBaselineAndAllowsRetryOrCancel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            panel.setCancelAction(() -> {});
            panel.setApplyAction(profile -> { throw new Model.StorageException("Test failure"); });
            chooseCustom(panel);
            find(panel, "apply", JButton.class).doClick(0);
            assertTrue(find(panel, "applyFeedback", JTextArea.class).isVisible());
            assertEquals(CUSTOM, panel.getProfile());
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(AccessProfile.defaults(), panel.getProfile());
            chooseCustom(panel);
            panel.setApplyAction(profile -> {});
            find(panel, "apply", JButton.class).doClick(0);
            assertFalse(find(panel, "applyFeedback", JTextArea.class).isVisible());
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(CUSTOM, panel.getProfile());
        });
    }

    @Test
    void asynchronousApplyDisablesControlsAndKeepsBaselineOnFailure() throws Exception {
        var future = new java.util.concurrent.CompletableFuture<Void>();
        var reference = new java.util.concurrent.atomic.AtomicReference<AccessibilityPanel>();
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            reference.set(panel);
            panel.setCancelAction(() -> {});
            panel.setAsyncApplyAction(ignored -> future);
            chooseCustom(panel);
            find(panel, "apply", JButton.class).doClick(0);
            assertFalse(find(panel, "apply", JButton.class).isEnabled());
            assertFalse(find(panel, "cancel", JButton.class).isEnabled());
            assertFalse(find(panel, "highContrast", JCheckBox.class).isEnabled());
        });
        future.completeExceptionally(new Model.StorageException("Save failed"));
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = reference.get();
            assertTrue(find(panel, "apply", JButton.class).isEnabled());
            assertEquals(CUSTOM, panel.getProfile());
            assertTrue(find(panel, "applyFeedback", JTextArea.class).getText().contains("Save failed"));
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(AccessProfile.defaults(), panel.getProfile());
            chooseCustom(panel);
            panel.setAsyncApplyAction(value -> java.util.concurrent.CompletableFuture.completedFuture(null));
            find(panel, "apply", JButton.class).doClick(0);
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(CUSTOM, panel.getProfile());
        });
    }

    @Test
    void profileSwitchInvalidatesOlderSaveEvenWhileAnotherSaveIsPending() throws Exception {
        var first = new java.util.concurrent.CompletableFuture<Void>();
        var second = new java.util.concurrent.CompletableFuture<Void>();
        var ref = new java.util.concurrent.atomic.AtomicReference<AccessibilityPanel>();
        AccessProfile next = new AccessProfile(125, 125, ColorMode.PROTAN,
                false, false, false, true, false, TimingMode.STANDARD);
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            ref.set(panel);
            panel.setCancelAction(() -> {});
            panel.setAsyncApplyAction(profile -> first);
            chooseCustom(panel);
            find(panel, "apply", JButton.class).doClick(0);
            panel.setProfile(next);
            assertEquals(next, panel.getProfile());
            assertTrue(find(panel, "apply", JButton.class).isEnabled());
            panel.setAsyncApplyAction(profile -> second);
            chooseCustom(panel);
            find(panel, "apply", JButton.class).doClick(0);
            assertFalse(find(panel, "apply", JButton.class).isEnabled());
        });
        first.complete(null);
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = ref.get();
            assertFalse(find(panel, "apply", JButton.class).isEnabled(), "Earlier success must not unlock the newer save");
        });
        second.completeExceptionally(new Model.StorageException("Current save failed"));
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = ref.get();
            assertTrue(find(panel, "applyFeedback", JTextArea.class).getText().contains("Current save failed"));
            find(panel, "cancel", JButton.class).doClick(0);
            assertEquals(next, panel.getProfile(), "Old save must not overwrite the replacement baseline");
        });
    }

    @Test
    void largeFontsKeepLabelsAndIconsUnclipped() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            for (JLabel label : labels(panel)) label.setFont(label.getFont().deriveFont(24f));
            for (Dimension size : List.of(new Dimension(340, 420), new Dimension(1000, 760))) {
                panel.setSize(size);
                layoutTree(panel);
                for (JLabel label : labels(panel)) {
                    if (label.getLabelFor() == null) continue;
                    assertTrue(label.getWidth() >= label.getPreferredSize().width, label.getText());
                    assertTrue(label.getHeight() >= label.getPreferredSize().height, label.getText());
                    assertTrue(label.getIcon().getIconWidth() >= 60);
                    assertTrue(label.getIcon().getIconWidth() < label.getWidth());
                }
            }
        });
    }

    @Test
    void eachCheckboxChangesOnlyItsOwnField() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AccessibilityPanel panel = new AccessibilityPanel(AccessProfile.defaults());
            String[] names = {"highContrast", "narration", "sound", "reducedMotion", "keyboardHints", "flexibleTiming"};
            for (int i = 0; i < names.length; i++) {
                panel.setProfile(AccessProfile.defaults());
                find(panel, names[i], JCheckBox.class).doClick(0);
                assertEquals(new AccessProfile(100, 100, ColorMode.STANDARD,
                        i == 0, i == 1, i == 2, i == 3, i == 4,
                        i == 5 ? TimingMode.FLEXIBLE : TimingMode.STANDARD), panel.getProfile());
            }
        });
    }

    private static void chooseCustom(AccessibilityPanel panel) {
        find(panel, "textPercent", JComboBox.class).setSelectedItem(175);
        find(panel, "boardPercent", JComboBox.class).setSelectedItem(200);
        find(panel, "colorMode", JComboBox.class).setSelectedItem(ColorMode.DEUTAN);
        for (String name : new String[]{"highContrast", "narration", "sound",
                "reducedMotion", "keyboardHints", "flexibleTiming"}) {
            find(panel, name, JCheckBox.class).doClick(0);
        }
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container child) layoutTree(child);
        }
    }

    private static List<JLabel> labels(Container root) {
        List<JLabel> result = new ArrayList<>();
        for (Component component : root.getComponents()) {
            if (component instanceof JLabel label) result.add(label);
            if (component instanceof Container child) result.addAll(labels(child));
        }
        return result;
    }

    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        T result = findOrNull(root, name, type);
        assertNotNull(result, "Missing control " + name);
        return result;
    }

    private static <T extends Component> T findOrNull(Container root, String name, Class<T> type) {
        for (Component component : root.getComponents()) {
            if (name.equals(component.getName()) && type.isInstance(component)) return type.cast(component);
            if (component instanceof Container child) {
                T result = findOrNull(child, name, type);
                if (result != null) return result;
            }
        }
        return null;
    }
}
