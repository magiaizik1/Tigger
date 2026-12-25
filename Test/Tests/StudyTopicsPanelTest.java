package Tests;

import Model.LearningContracts.SourceRef;
import Model.TopicCatalog;
import Model.TopicId;
import View.StudyTopicsPanel;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static Model.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

class StudyTopicsPanelTest {
    private static TopicCatalog catalog() {
        List<SourceRef> refs = List.of(new SourceRef("fixture.pdf", 1, "Course topic"));
        return new TopicCatalog(
                Map.of(REQUIREMENTS, "Requirements", REVIEWS, "Reviews", UI_DESIGN, "UI Design",
                        DESIGN_PATTERNS, "Design Patterns", SOFTWARE_EVOLUTION, "Unavailable",
                        UNCLASSIFIED, "Unclassified"),
                Map.of(REQUIREMENTS, refs, REVIEWS, refs, UI_DESIGN, refs,
                        DESIGN_PATTERNS, refs, UNCLASSIFIED, refs));
    }

    @Test void offersOnlyAvailableTopicsAndNoPreference() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel panel = new StudyTopicsPanel(catalog());
            JComboBox<?> first = choice(panel, 1);
            List<Object> options = new ArrayList<>();
            for (int i = 0; i < first.getItemCount(); i++) options.add(first.getItemAt(i));
            assertEquals(List.of("No preference", REQUIREMENTS, REVIEWS, DESIGN_PATTERNS, UI_DESIGN),
                    options);
            assertFalse(first.isEditable());
            assertTrue(panel.getPreferences().isEmpty());
            assertTrue(first.isEnabled());
            assertFalse(choice(panel, 2).isEnabled());
            assertFalse(choice(panel, 3).isEnabled());
            assertEquals("Preference 1", first.getAccessibleContext().getAccessibleName());
        });
    }

    @Test void selectsThreeRankedTopicsAndNotifiesOncePerChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel panel = new StudyTopicsPanel(catalog());
            List<List<TopicId>> changes = new ArrayList<>();
            panel.setChangeAction(changes::add);
            choice(panel, 1).setSelectedItem(UI_DESIGN);
            assertTrue(choice(panel, 2).isEnabled());
            choice(panel, 2).setSelectedItem(REVIEWS);
            choice(panel, 3).setSelectedItem(REQUIREMENTS);
            assertEquals(List.of(UI_DESIGN, REVIEWS, REQUIREMENTS), panel.getPreferences());
            assertEquals(List.of(List.of(UI_DESIGN), List.of(UI_DESIGN, REVIEWS),
                    List.of(UI_DESIGN, REVIEWS, REQUIREMENTS)), changes);
            assertThrows(UnsupportedOperationException.class, () -> changes.getFirst().clear());
        });
    }

    @Test void reordersExistingTopicsWithoutCreatingDuplicates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel panel = new StudyTopicsPanel(catalog());
            panel.setPreferences(List.of(REQUIREMENTS, REVIEWS, UI_DESIGN));
            choice(panel, 1).setSelectedItem(UI_DESIGN);
            assertEquals(List.of(UI_DESIGN, REVIEWS, REQUIREMENTS), panel.getPreferences());
            assertEquals(UI_DESIGN, choice(panel, 1).getSelectedItem());
            assertEquals(REQUIREMENTS, choice(panel, 3).getSelectedItem());
            choice(panel, 2).setSelectedItem(REVIEWS);
            assertEquals(List.of(UI_DESIGN, REVIEWS, REQUIREMENTS), panel.getPreferences());
        });
    }

    @Test void clearingMiddleRankCompactsAndClearButtonResetsAll() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel panel = new StudyTopicsPanel(catalog());
            panel.setPreferences(List.of(REQUIREMENTS, REVIEWS, UI_DESIGN));
            List<List<TopicId>> changes = new ArrayList<>();
            panel.setChangeAction(changes::add);
            choice(panel, 2).setSelectedItem("No preference");
            assertEquals(List.of(REQUIREMENTS, UI_DESIGN), panel.getPreferences());
            assertEquals(UI_DESIGN, choice(panel, 2).getSelectedItem());
            assertEquals("No preference", choice(panel, 3).getSelectedItem());
            clear(panel).doClick(0);
            assertTrue(panel.getPreferences().isEmpty());
            assertEquals(List.of(List.of(REQUIREMENTS, UI_DESIGN), List.of()), changes);
            assertFalse(clear(panel).isEnabled());
            assertFalse(choice(panel, 2).isEnabled());
        });
    }

    @Test void invalidProgrammaticRankingsDoNotChangeExistingSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel panel = new StudyTopicsPanel(catalog());
            panel.setPreferences(List.of(REVIEWS));
            for (List<TopicId> invalid : List.of(List.of(REVIEWS, REVIEWS), List.of(UNCLASSIFIED),
                    List.of(SOFTWARE_EVOLUTION), List.of(WHITE_BLACK_TESTING),
                    List.of(REQUIREMENTS, REVIEWS, UI_DESIGN, DESIGN_PATTERNS))) {
                assertThrows(IllegalArgumentException.class, () -> panel.setPreferences(invalid));
                assertEquals(List.of(REVIEWS), panel.getPreferences());
            }
            assertThrows(IllegalArgumentException.class, () -> panel.setPreferences(null));
            assertEquals(REVIEWS, choice(panel, 1).getSelectedItem());
        });
    }

    @Test void playerPanelsAreIndependentAndProgrammaticLoadsAreSilent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TopicCatalog catalog = catalog();
            StudyTopicsPanel first = new StudyTopicsPanel(catalog);
            StudyTopicsPanel second = new StudyTopicsPanel(catalog);
            List<List<TopicId>> changes = new ArrayList<>();
            first.setChangeAction(changes::add);
            var input = new ArrayList<>(List.of(REVIEWS, UI_DESIGN));
            first.setPreferences(input);
            input.clear();
            second.setPreferences(List.of(DESIGN_PATTERNS, REQUIREMENTS, REVIEWS));
            assertEquals(List.of(REVIEWS, UI_DESIGN), first.getPreferences());
            assertTrue(changes.isEmpty());
            assertThrows(UnsupportedOperationException.class, () -> first.getPreferences().clear());
            choice(first, 2).setSelectedItem(REQUIREMENTS);
            assertEquals(List.of(DESIGN_PATTERNS, REQUIREMENTS, REVIEWS), second.getPreferences());
            assertEquals(List.of(List.of(REVIEWS, REQUIREMENTS)), changes);
        });
    }

    @Test void emptyCatalogDoesNotOfferUnavailableTopics() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel panel = new StudyTopicsPanel(new TopicCatalog(Map.of(), Map.of()));
            assertTrue(panel.getPreferences().isEmpty());
            assertEquals(1, choice(panel, 1).getItemCount());
            for (int i = 1; i <= 3; i++) assertFalse(choice(panel, i).isEnabled());
            assertFalse(clear(panel).isEnabled());
        });
    }

    private static JComboBox<?> choice(StudyTopicsPanel panel, int rank) {
        return (JComboBox<?>) named(panel, "topicPreference" + rank);
    }

    private static JButton clear(StudyTopicsPanel panel) {
        return (JButton) named(panel, "clearTopicPreferences");
    }

    private static Component named(StudyTopicsPanel panel, String name) {
        for (Component component : panel.getComponents()) {
            if (name.equals(component.getName())) return component;
        }
        throw new AssertionError("Missing component: " + name);
    }
}
