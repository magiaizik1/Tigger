package View;

import Model.AccessProfile;
import Model.ExtraContracts.Achievement;
import Model.ExtraContracts.Profile;
import Model.TopicId;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ProfilePanelTest {
    private static final List<String> AVATARS = List.of("default", "tiger", "owl");
    private static final List<String> STYLES = List.of("default", "star", "ring");

    private static Profile profile(String name) {
        return new Profile(UUID.randomUUID(), name, "default", "default",
                List.of(TopicId.REQUIREMENTS));
    }

    @Test
    void accessibilityWorksForGuestsAndPreservesUnsavedProfileEdits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new ProfilePanel(AVATARS, STYLES);
            var button = find(panel, "profileAccessibility", JButton.class);
            assertFalse(button.isEnabled());
            assertTrue(button.isFocusable());
            assertEquals("Accessibility", button.getAccessibleContext().getAccessibleName());
            var opens = new AtomicInteger();
            panel.setAccessibilityAction(opens::incrementAndGet);
            panel.setSaveAction(p -> fail("Settings must not save the draft"));
            button.doClick(0);
            assertEquals(1, opens.get());

            panel.render(profile("Player"), List.of());
            var name = find(panel, "profileName", JTextField.class);
            name.setText("Draft");
            var style = find(panel, "tokenStyle", JComboBox.class);
            style.setSelectedItem("ring");
            panel.setAccessibilityAction(() -> {
                opens.incrementAndGet();
                panel.setAccessProfile(AccessProfile.defaults());
            });
            button.doClick(0);
            assertEquals(2, opens.get());
            assertEquals("Draft", name.getText());
            assertEquals("ring", style.getSelectedItem());
            panel.render(null, List.of());
            assertEquals("default", style.getSelectedItem());
            assertTrue(button.isEnabled());
        });
    }

    @Test
    void guestUsesDefaultAppearanceAndCannotSaveDeleteOrOpenReport() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            AtomicInteger creations = new AtomicInteger();
            panel.setCreateAction(creations::incrementAndGet);
            panel.setSaveAction(p -> fail("Guest cannot save"));
            panel.setDeleteAction(() -> fail("Guest cannot delete"));
            panel.setReportAction(() -> fail("Guest has no report"));
            assertEquals("Guest", find(panel, "profileName", JTextField.class).getText());
            assertFalse(find(panel, "profileName", JTextField.class).isEnabled());
            assertTrue(find(panel, "avatar:default", JToggleButton.class).isSelected());
            assertEquals("default", find(panel, "tokenStyle", JComboBox.class).getSelectedItem());
            assertFalse(find(panel, "profileSave", JButton.class).isEnabled());
            assertFalse(find(panel, "profileDelete", JButton.class).isEnabled());
            assertFalse(find(panel, "profileReport", JButton.class).isEnabled());
            find(panel, "profileCreate", JButton.class).doClick(0);
            assertEquals(1, creations.get());
        });
    }

    @Test
    void editingSendsSameUuidNewAppearanceAndPreservedTopics() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Profile initial = profile("Adi");
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            AtomicReference<Profile> saved = new AtomicReference<>();
            panel.setSaveAction(saved::set);
            panel.render(initial, List.of());
            find(panel, "profileName", JTextField.class).setText("  Adi edited ");
            find(panel, "avatar:tiger", JToggleButton.class).doClick(0);
            find(panel, "tokenStyle", JComboBox.class).setSelectedItem("ring");
            find(panel, "profileSave", JButton.class).doClick(0);
            assertEquals(new Profile(initial.profileId(), "Adi edited", "tiger", "ring",
                    initial.preferredTopics()), saved.get());
        });
    }

    @Test
    void invalidNameDoesNotCallSaveAndDisplaysError() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            panel.setSaveAction(p -> fail("Empty name must not be saved"));
            panel.render(profile("Adi"), List.of());
            find(panel, "profileName", JTextField.class).setText("   ");
            find(panel, "profileSave", JButton.class).doClick(0);
            assertFalse(find(panel, "profileStatus", JLabel.class).getText().isBlank());
        });
    }

    @Test
    void sharedTopicEditorReceivesCurrentRankingAndReturnsEditedRanking() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            Profile initial = profile("Adi");
            AtomicReference<List<TopicId>> ranked = new AtomicReference<>();
            AtomicReference<Profile> saved = new AtomicReference<>();
            JPanel editor = new JPanel();
            panel.render(initial, List.of());
            panel.setTopicEditor(editor, ranked::set, ranked::get);
            panel.setSaveAction(saved::set);
            assertEquals(initial.preferredTopics(), ranked.get());
            List<TopicId> choices = List.of(TopicId.UI_DESIGN, TopicId.REVIEWS, TopicId.DESIGN_PATTERNS);
            ranked.set(choices);
            find(panel, "profileSave", JButton.class).doClick(0);
            assertEquals(choices, saved.get().preferredTopics());
            ranked.set(List.of(TopicId.REVIEWS, TopicId.REVIEWS));
            saved.set(null);
            find(panel, "profileSave", JButton.class).doClick(0);
            assertNull(saved.get());
            panel.render(null, List.of());
            assertEquals(List.of(), ranked.get());
            assertFalse(editor.isVisible());
        });
    }

    @Test
    void duplicateNamesRemainDistinctAndRenderDoesNotTriggerSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Profile first = profile("Adi");
            Profile second = profile("Adi");
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            AtomicReference<UUID> selected = new AtomicReference<>();
            AtomicInteger changes = new AtomicInteger();
            panel.setSelectAction(id -> { selected.set(id); changes.incrementAndGet(); });
            panel.setProfiles(List.of(first, second));
            panel.render(first, List.of());
            assertEquals(0, changes.get());
            JComboBox<?> selector = find(panel, "profileSelector", JComboBox.class);
            assertEquals(3, selector.getItemCount());
            assertNotEquals(selector.getItemAt(1).toString(), selector.getItemAt(2).toString());
            selector.setSelectedIndex(2);
            assertEquals(second.profileId(), selected.get());
            assertEquals(1, changes.get());
            panel.render(second, List.of());
            assertEquals(1, changes.get());
            selector.setSelectedIndex(0);
            assertNull(selected.get());
            assertEquals(2, changes.get());
        });
    }

    @Test
    void achievementsAreRenderedAndClearedWhenSwitchingProfiles() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            panel.render(profile("Adi"), List.of(new Achievement("first", "First win",
                    "Win a game.", Instant.parse("2026-12-23T10:00:00Z"))));
            JPanel awards = find(panel, "achievements", JPanel.class);
            assertTrue(containsText(awards, "First win"));
            assertTrue(containsText(awards, "Win a game."));
            panel.render(profile("Other"), List.of());
            assertFalse(containsText(awards, "First win"));
            assertTrue(containsText(awards, "No achievements yet."));
        });
    }

    @Test
    void deletionRequiresConfirmationAndReportDelegatesToController() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicBoolean confirm = new AtomicBoolean();
            AtomicInteger deletes = new AtomicInteger();
            AtomicInteger reports = new AtomicInteger();
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES, p -> confirm.get());
            panel.render(profile("Adi"), List.of());
            panel.setDeleteAction(deletes::incrementAndGet);
            panel.setReportAction(reports::incrementAndGet);
            find(panel, "profileDelete", JButton.class).doClick(0);
            assertEquals(0, deletes.get());
            confirm.set(true);
            find(panel, "profileDelete", JButton.class).doClick(0);
            assertEquals(1, deletes.get());
            find(panel, "profileReport", JButton.class).doClick(0);
            assertEquals(1, reports.get());
        });
    }

    @Test
    void controlsHaveAccessibleNamesAndKeyboardFocusableOptions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            panel.render(profile("Adi"), List.of());
            JTextField field = find(panel, "profileName", JTextField.class);
            JToggleButton avatar = find(panel, "avatar:owl", JToggleButton.class);
            assertEquals("Name", field.getAccessibleContext().getAccessibleName());
            assertEquals("Owl avatar", avatar.getAccessibleContext().getAccessibleName());
            assertTrue(field.isFocusable());
            assertTrue(avatar.isFocusable());
            assertTrue(hasLabelFor(panel, field));
            assertTrue(hasLabelFor(panel, find(panel, "tokenStyle", JComboBox.class)));
        });
    }

    @Test
    void sharedAccessProfileScalesTextAndIconsWithoutCompoundingAndRestoresNormalSize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            panel.render(profile("Adi"), List.of());
            JTextField field = find(panel, "profileName", JTextField.class);
            JToggleButton avatar = find(panel, "avatar:owl", JToggleButton.class);
            float baseSize = field.getFont().getSize2D();
            int baseIconSize = avatar.getIcon().getIconWidth();
            AccessProfile large = AccessProfile.defaults().withTextPercent(200);
            panel.setAccessProfile(large);
            assertEquals(baseSize * 2, field.getFont().getSize2D(), 0.01f);
            assertEquals(baseIconSize * 2, avatar.getIcon().getIconWidth());
            panel.setAccessProfile(large);
            assertEquals(baseSize * 2, field.getFont().getSize2D(), 0.01f);
            panel.render(profile("Other"), List.of(new Achievement("win", "First Win", "Win a game.",
                    Instant.parse("2026-12-24T09:00:00Z"))));
            JPanel awards = find(panel, "achievements", JPanel.class);
            JLabel awardTitle = labelWithText(awards, "First Win");
            assertNotNull(awardTitle);
            assertEquals(64, awardTitle.getIcon().getIconWidth());
            float largeAwardFont = awardTitle.getFont().getSize2D();
            panel.setAccessProfile(AccessProfile.defaults());
            assertEquals(baseSize, field.getFont().getSize2D(), 0.01f);
            assertEquals(baseIconSize, avatar.getIcon().getIconWidth());
            assertEquals(largeAwardFont / 2, awardTitle.getFont().getSize2D(), 0.01f);
        });
    }

    @Test
    void highContrastUsesReadableColorsAndCanBeReverted() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            panel.render(profile("Adi"), List.of());
            JTextField field = find(panel, "profileName", JTextField.class);
            Color originalForeground = field.getForeground();
            Color originalBackground = field.getBackground();
            AccessProfile contrast = new AccessProfile(100, 100, AccessProfile.ColorMode.STANDARD,
                    true, false, false, false, false, AccessProfile.TimingMode.STANDARD);
            panel.setAccessProfile(contrast);
            assertEquals(Color.WHITE, field.getForeground());
            assertEquals(Color.BLACK, field.getBackground());
            assertEquals(Color.WHITE, field.getCaretColor());
            panel.setAccessProfile(AccessProfile.defaults());
            assertEquals(originalForeground, field.getForeground());
            assertEquals(originalBackground, field.getBackground());
        });
    }

    @Test
    void asynchronousSelectionDisablesOldProfileActionsUntilRenderOrError() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Profile first = profile("First");
            Profile second = profile("Second");
            ProfilePanel panel = new ProfilePanel(AVATARS, STYLES);
            AtomicReference<UUID> requested = new AtomicReference<>();
            panel.setProfiles(List.of(first, second));
            panel.setSelectAction(requested::set);
            panel.setSaveAction(p -> fail("Old profile must not be saved"));
            panel.setDeleteAction(() -> fail("Old profile must not be deleted"));
            panel.setReportAction(() -> fail("Old report must not be opened"));
            panel.render(first, List.of());
            JComboBox<?> selector = find(panel, "profileSelector", JComboBox.class);
            JButton save = find(panel, "profileSave", JButton.class);
            assertTrue(save.isEnabled());
            selector.setSelectedIndex(2);
            assertEquals(second.profileId(), requested.get());
            assertFalse(selector.isEnabled());
            assertFalse(save.isEnabled());
            assertFalse(find(panel, "profileDelete", JButton.class).isEnabled());
            assertFalse(find(panel, "profileReport", JButton.class).isEnabled());
            save.doClick(0);
            panel.showError("Could not load profile.");
            assertTrue(selector.isEnabled());
            assertEquals(1, selector.getSelectedIndex());
            assertTrue(save.isEnabled());
            selector.setSelectedIndex(2);
            panel.render(second, List.of());
            assertTrue(save.isEnabled());
            assertEquals("Second", find(panel, "profileName", JTextField.class).getText());
        });
    }

    private static JLabel labelWithText(Component root, String text) {
        if (root instanceof JLabel label && text.equals(label.getText())) return label;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JLabel result = labelWithText(child, text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static <T extends Component> T find(Component root, String name, Class<T> type) {
        T found = search(root, name, type);
        assertNotNull(found, "Missing component: " + name);
        return found;
    }

    private static <T extends Component> T search(Component root, String name, Class<T> type) {
        if (name.equals(root.getName()) && type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                T result = search(child, name, type);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static boolean containsText(Component root, String text) {
        if (root instanceof JLabel label && text.equals(label.getText())) return true;
        if (root instanceof JTextArea area && text.equals(area.getText())) return true;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (containsText(child, text)) return true;
            }
        }
        return false;
    }

    private static boolean hasLabelFor(Component root, Component target) {
        if (root instanceof JLabel label && label.getLabelFor() == target) return true;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (hasLabelFor(child, target)) return true;
            }
        }
        return false;
    }
}
