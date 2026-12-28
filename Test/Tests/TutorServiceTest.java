package Tests;

import Model.CourseCorpus;
import Model.FileQuestionRepository;
import Model.Question;
import Model.LearningContracts.SourceRef;

import static Tests.CourseCorpusTest.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import Model.OfflineTutorProvider;
import Model.TutorService;
import Model.TutorProvider;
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

    @Test void sameEventCannotBeReboundToARevisedQuestionOrItsSources() {
        var bank = new FileQuestionRepository().loadAll();
        var question = bank.stream().filter(q -> q.getId() == 19).findFirst().orElseThrow();
        var service = new TutorService(new OfflineTutorProvider(CourseCorpus.loadBundled()));
        var first = service.ask(user, question, request);
        var changedSource = new Question(19, question.getText(), question.getOptions(),
                question.getCorrectOptionIndex(), question.getDifficulty(), question.getTopic(),
                List.of(new SourceRef("other.pdf", 47, "Different evidence")));
        var followUp = new TutorRequest(conversation, request.eventId(), "Example?");
        assertThrows(IllegalArgumentException.class, () -> service.ask(user, changedSource, followUp));
        var reply = service.ask(user, question, followUp);
        assertTrue(reply.grounded());
        assertEquals(first.sources(), reply.sources());
        assertEquals(conversation, reply.conversationId());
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
            assertTrue(accepted <= 12);
            // Busy attempts are not queued or counted as turns; successful retries still reach the exact limit.
            for (int i = accepted; i < 12; i++) assertTrue(tutor.ask(user, Q, request).grounded());
            assertThrows(IllegalStateException.class, () -> tutor.ask(user, Q, request));
        }
    }

    @Test void pendingConversationRejectsSevenFollowersWithoutBlockingOtherProfiles() throws Exception {
        var local = new OfflineTutorProvider(fixture(dir, PASSAGE, ROW));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var observed = new CopyOnWriteArrayList<List<TutorProvider.Turn>>();
        var service = new TutorService((question, prompt, history) -> {
            if (prompt.conversationId().equals(conversation)) {
                observed.add(history);
                if (history.isEmpty() && observed.size() == 1) {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Provider not released");
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                }
            }
            return local.answer(question, prompt, history);
        });
        try (var workers = Executors.newFixedThreadPool(9)) {
            var first = workers.submit(() -> service.ask(user, Q, request));
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var contenders = new ArrayList<Future<IllegalStateException>>();
                for (int i = 0; i < 7; i++) {
                    contenders.add(workers.submit(() -> assertThrows(IllegalStateException.class,
                            () -> service.ask(user, Q, request))));
                }
                for (var contender : contenders)
                    assertTrue(contender.get(1, TimeUnit.SECONDS).getMessage().contains("pending"));
                var independent = new TutorRequest(UUID.randomUUID(), UUID.randomUUID(), "Why?");
                assertTrue(workers.submit(() -> service.ask(UUID.randomUUID(), Q, independent))
                        .get(1, TimeUnit.SECONDS).grounded());
                assertFalse(first.isDone());
                assertEquals(1, observed.size(), "Busy requests must never call the provider");
            } finally { release.countDown(); }
            assertTrue(first.get(2, TimeUnit.SECONDS).grounded());
            var followUp = new TutorRequest(conversation, request.eventId(), "Example?");
            assertTrue(service.ask(user, Q, followUp).grounded());
            assertEquals(2, observed.size());
            assertEquals(1, observed.getLast().size());
            assertEquals(request.message(), observed.getLast().getFirst().message());
        }
    }

    @Test void clearInvalidatesPendingReplyWithoutWaitingAndProviderFailureReleasesReservation() throws Exception {
        var local = new OfflineTutorProvider(fixture(dir, PASSAGE, ROW));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var service = new TutorService((question, prompt, history) -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
            } else if (calls.get() == 2) throw new IllegalStateException("Provider failed");
            return local.answer(question, prompt, history);
        });
        try (var workers = Executors.newFixedThreadPool(2)) {
            var pending = workers.submit(() -> service.ask(user, Q, request));
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                workers.submit(() -> service.clear(user, conversation)).get(1, TimeUnit.SECONDS);
                assertThrows(IllegalStateException.class, () -> service.ask(user, Q, other));
            } finally { release.countDown(); }
            assertInstanceOf(IllegalStateException.class,
                    assertThrows(ExecutionException.class, () -> pending.get(2, TimeUnit.SECONDS)).getCause());
            assertThrows(IllegalStateException.class, () -> service.ask(user, Q, other));
            assertTrue(service.ask(user, Q, other).grounded());
        }
    }

}
