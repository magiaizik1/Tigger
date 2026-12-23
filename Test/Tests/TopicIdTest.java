package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import Model.Bonus.TopicId;

class TopicIdTest {
    @Test
    void preservesPublishedDatabaseAndWireNames() {
        List<String> names = List.of("REQUIREMENTS", "LIFECYCLE_AGILE", "REVIEWS",
                "MODELING_ARCHITECTURE", "DESIGN_PATTERNS", "UI_DESIGN",
                "WHITE_BLACK_TESTING", "TESTING_LIFECYCLE", "SOFTWARE_EVOLUTION",
                "UNCLASSIFIED");
        assertEquals(names, Arrays.stream(TopicId.values()).map(TopicId::name).toList());
        for (String name : names) {
            assertEquals(name, TopicId.valueOf(name).name());
        }
    }

    @Test
    void freeTextIsNotATopic() {
        assertThrows(IllegalArgumentException.class, () -> TopicId.valueOf("User Interface Design"));
    }
}
