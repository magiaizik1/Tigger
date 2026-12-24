package Tests;

import static Tests.CourseCorpusTest.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import Model.OfflineTutorProvider;
import Model.TutorService;
import Model.LearningContracts.TutorRequest;

class TutorServiceTest {
    @TempDir Path dir;
    private final UUID user = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final TutorRequest request = new TutorRequest(conversation, UUID.randomUUID(), "Why?");
    private final TutorRequest other = new TutorRequest(conversation, UUID.randomUUID(), "Example?");
    private TutorService tutor;
    private Instant now = Instant.EPOCH;

    @BeforeEach void setup() throws Exception {
        var provider = new OfflineTutorProvider(fixture(dir, PASSAGE, ROW));
        tutor = new TutorService(provider, new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
            public Instant instant() { return now; }
        });
    }

    @Test void missingSubmissionAndOversizedMessageLeaveNoHistory() {
        assertThrows(IllegalStateException.class, () -> tutor.ask(user, null, request));
        assertThrows(IllegalArgumentException.class, () -> tutor.ask(user, Q,
                new TutorRequest(conversation, request.eventId(), "x".repeat(501))));
        assertTrue(tutor.ask(user, Q, other).grounded());
    }

    @Test void isolatesProfilesAndRejectsChangingEventsUntilCleared() {
        tutor.ask(user, Q, request);
        UUID second = UUID.randomUUID();
        tutor.ask(second, Q, other);
        assertThrows(IllegalArgumentException.class, () -> tutor.ask(user, Q, other));
        tutor.clear(user, conversation);
        assertTrue(tutor.ask(user, Q, other).grounded());
        assertThrows(IllegalArgumentException.class, () -> tutor.ask(second, Q, request));
    }

    @Test void expiresIdleHistoryAndBoundsConversations() {
        for (int i = 0; i < 12; i++) tutor.ask(user, Q, request);
        assertThrows(IllegalStateException.class, () -> tutor.ask(user, Q, request));
        now = now.plus(Duration.ofMinutes(15));
        assertTrue(tutor.ask(user, Q, other).grounded());
    }

    @Test void concurrentRequestsPreserveTheReplyLimit() throws Exception {
        try (var workers = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 16; i++) {
                results.add(workers.submit(() -> {
                    try { return tutor.ask(user, Q, request).grounded(); }
                    catch (IllegalStateException limit) { return false; }
                }));
            }
            int accepted = 0;
            for (var result : results) if (result.get()) accepted++;
            assertEquals(12, accepted);
        }
    }
}
