package Tests;

import static Model.Bonus.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicCatalog;
import Model.Bonus.TopicId;

class TopicCatalogTest {
    private final List<SourceRef> refs = List.of(new SourceRef("fixture.pdf", 2, "Topic"));
    private final TopicCatalog catalog = new TopicCatalog(
            Map.of(REVIEWS, "Reviews", REQUIREMENTS, "Requirements", UI_DESIGN, "User Interface Design",
                    DESIGN_PATTERNS, "Design Patterns", SOFTWARE_EVOLUTION, "Software Evolution",
                    UNCLASSIFIED, "Unclassified"),
            Map.of(REVIEWS, refs, REQUIREMENTS, refs, UI_DESIGN, refs, DESIGN_PATTERNS, refs,
                    UNCLASSIFIED, refs, SOFTWARE_EVOLUTION, List.of(), TESTING_LIFECYCLE, refs));

    @Test
    void onlyNamedAndSourcedTopicsAreOfferedInStableOrder() {
        assertEquals(List.of(REQUIREMENTS, REVIEWS, DESIGN_PATTERNS, UI_DESIGN),
                catalog.selectableTopics());
        assertEquals("User Interface Design", catalog.label(UI_DESIGN));
        assertTrue(catalog.sources(WHITE_BLACK_TESTING).isEmpty());
    }

    @Test
    void allowsNoPreferenceAndPreservesThePlayersRanking() {
        var ranking = List.of(UI_DESIGN, REQUIREMENTS, REVIEWS);
        for (int size = 0; size <= 3; size++) {
            catalog.validatePreferences(ranking.subList(0, size));
        }
        assertEquals(UI_DESIGN, ranking.getFirst());
    }

    @Test
    void rejectsOverflowDuplicatesAndUnavailableTopics() {
        for (var invalid : List.of(catalog.selectableTopics(), List.of(REVIEWS, REVIEWS),
                List.of(UNCLASSIFIED), List.of(SOFTWARE_EVOLUTION), List.of(TESTING_LIFECYCLE),
                Arrays.asList(UI_DESIGN, null))) {
            assertThrows(IllegalArgumentException.class, () -> catalog.validatePreferences(invalid));
        }
    }

    @Test
    void laterChangesToInputCollectionsCannotChangeAvailability() {
        var labels = new EnumMap<TopicId, String>(TopicId.class);
        labels.put(REVIEWS, "Reviews");
        var mutable = new ArrayList<>(refs);
        var snapshot = new TopicCatalog(labels, Map.of(REVIEWS, mutable));
        labels.clear();
        mutable.clear();
        assertEquals("Reviews", snapshot.label(REVIEWS));
        assertEquals(refs, snapshot.sources(REVIEWS));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.sources(REVIEWS).clear());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.selectableTopics().clear());
    }
}
