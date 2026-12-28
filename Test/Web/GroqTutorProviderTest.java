package Web;

import Model.*;
import Model.LearningContracts.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.io.TempDir;
import Model.ExtraContracts.PracticeSnapshot;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class GroqTutorProviderTest {
    @TempDir Path dir;
    private static final String KEY = "test-secret-never-in-a-prompt";
    private final OnlineJsonCodec json = new OnlineJsonCodec();
    private final CourseCorpus corpus = CourseCorpus.loadBundled();
    private final Question question = new FileQuestionRepository().loadAll().stream()
            .filter(q -> q.getId() == 19).findFirst().orElseThrow();
    private final UUID profile = UUID.randomUUID(), conversation = UUID.randomUUID(), event = UUID.randomUUID();
    private final List<String> bodies = new CopyOnWriteArrayList<>(), headers = new CopyOnWriteArrayList<>();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;
    private ExecutorService workers;
    private volatile int status = 200;
    private volatile String response = success("White-box testing examines internal code paths.");
    private volatile CountDownLatch waitFor;
    private volatile CountDownLatch holdBody;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        workers = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(workers);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                headers.add(exchange.getRequestHeaders().getFirst("Authorization"));
                bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CountDownLatch wait = waitFor;
                if (wait != null) {
                    try { wait.await(3, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
                byte[] data = response.getBytes(StandardCharsets.UTF_8);
                CountDownLatch hold = holdBody;
                exchange.sendResponseHeaders(status, hold == null ? data.length : 0);
                exchange.getResponseBody().write(data);
                exchange.getResponseBody().flush();
                if (hold != null) {
                    try { hold.await(10, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
            }
        });
        server.start();
    }

    @AfterEach void stop() {
        if (waitFor != null) waitFor.countDown();
        if (holdBody != null) holdBody.countDown();
        server.stop(0);
        workers.shutdownNow();
    }

    private GroqTutorProvider provider(Duration timeout) {
        return new GroqTutorProvider(corpus, new OfflineTutorProvider(corpus), KEY,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions"), timeout);
    }

    private TutorRequest ask(String text) { return new TutorRequest(conversation, event, text); }

    private static String success(String text) {
        return new OnlineJsonCodec().encode(Map.of("choices", List.of(Map.of(
                "finish_reason", "stop", "message", Map.of("role", "assistant", "content", text)))));
    }

    @Test void noKeyUsesReviewedOfflineWithoutNetwork() {
        for (String key : Arrays.asList(null, "", "  ")) {
            var offline = GroqTutorProvider.configured(corpus, key);
            assertInstanceOf(OfflineTutorProvider.class, offline);
            assertTrue(new TutorService(offline).ask(profile, question, ask("Why?")).grounded());
        }
        assertEquals(0, calls.get());
    }

    @Test void sendsConfirmedContextAndBothSidesOfConversationWithoutIdentifiers() {
        var tutor = new TutorService(provider(Duration.ofSeconds(3)));
        var first = tutor.ask(profile, question, ask("What is White Box Testing?"));
        assertFalse(first.grounded());
        assertTrue(first.sources().isEmpty());
        assertTrue(first.answer().contains("AI-generated explanation (Groq)"));
        assertTrue(first.answer().contains("internal code paths"));
        assertEquals(conversation, first.conversationId());
        response = success("Try following the branches of a conditional.");
        var second = tutor.ask(profile, question, ask("תן דוגמה"));
        assertTrue(second.answer().contains("conditional"));
        assertEquals(2, calls.get());
        assertEquals(List.of("Bearer " + KEY, "Bearer " + KEY), headers);
        var payload = (Map<?, ?>) json.parseTree(bodies.getLast());
        assertEquals("openai/gpt-oss-120b", payload.get("model"));
        assertEquals(false, payload.get("include_reasoning"));
        var messages = (List<?>) payload.get("messages");
        assertEquals(5, messages.size());
        String contextText = (String) ((Map<?, ?>) messages.get(1)).get("content");
        var context = (Map<?, ?>) json.parseTree(contextText.substring(contextText.indexOf('{')));
        assertEquals(question.getText(), context.get("question"));
        assertEquals(question.getOptions(), context.get("options"));
        assertEquals(question.getOptions().get(question.getCorrectOptionIndex()), context.get("correctAnswer"));
        assertEquals(String.valueOf((char) ('A' + question.getCorrectOptionIndex())), context.get("correctOption"));
        assertTrue(context.containsKey("reviewedRationale"));
        assertEquals(Map.of("role", "user", "content", "What is White Box Testing?"), messages.get(2));
        assertEquals(Map.of("role", "assistant", "content", first.answer()), messages.get(3));
        assertEquals(Map.of("role", "user", "content", "תן דוגמה"), messages.get(4));
        for (String body : bodies) {
            assertFalse(body.contains(KEY));
            assertFalse(body.contains(profile.toString()));
            assertFalse(body.contains(event.toString()));
            assertFalse(body.contains(conversation.toString()));
        }
    }

    @Test void invalidAndRateLimitedResponsesUseOfflineAndDoNotLeakProviderBody() {
        for (int httpStatus : List.of(401, 429, 503, 200)) {
            status = httpStatus;
            response = "{\"error\":\"private provider details " + KEY + "\"}";
            var tutor = new TutorService(provider(Duration.ofSeconds(3)));
            var reply = tutor.ask(profile, question, ask("Why?"));
            assertTrue(reply.grounded(), "Fallback for " + httpStatus);
            assertTrue(reply.answer().startsWith("AI temporarily unavailable"));
            assertEquals(question.getSources(), reply.sources());
            assertFalse(reply.answer().contains(KEY));
            assertFalse(reply.answer().contains("private provider details"));
            int previous = calls.get();
            assertTrue(tutor.ask(profile, question, ask("Why?")).grounded());
            assertEquals(previous, calls.get(), "Failure cooldown should avoid repeated calls");
        }
        assertEquals(4, calls.get());
    }

    @Test void malformedBlankAndIncompleteCompletionsFallBack() {
        status = 200;
        for (String invalid : List.of("not json", "{}", success(" "), success(KEY),
                "{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"partial\"}}]}")) {
            response = invalid;
            var reply = new TutorService(provider(Duration.ofSeconds(3))).ask(profile, question, ask("Why?"));
            assertTrue(reply.grounded());
        }
    }

    @Test void timeoutReturnsReviewedFallback() {
        waitFor = new CountDownLatch(1);
        var tutor = new TutorService(provider(Duration.ofMillis(250)));
        var reply = assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> tutor.ask(profile, question, ask("Why?")));
        assertTrue(reply.grounded());
    }

    @Test void subscriberCancelsBeforeCopyingAnOversizedBatch() throws Exception {
        var subscriber = new GroqTutorProvider.BoundedBodySubscriber();
        var cancelled = new AtomicBoolean();
        subscriber.onSubscribe(new Flow.Subscription() {
            public void request(long n) {}
            public void cancel() { cancelled.set(true); }
        });
        var first = ByteBuffer.allocate(GroqTutorProvider.MAX_RESPONSE_BYTES - 1);
        subscriber.onNext(List.of(first));
        assertFalse(cancelled.get());
        var overflow = ByteBuffer.wrap(new byte[]{1, 2});
        subscriber.onNext(List.of(overflow));
        assertTrue(cancelled.get());
        assertEquals(0, overflow.position(), "Oversized data must not be copied");
        assertThrows(ExecutionException.class, () -> subscriber.getBody().toCompletableFuture().get());
    }

    @Test void exactByteLimitStillAcceptsAValidResponse() {
        String valid = success("A short explanation.");
        response = valid + " ".repeat(GroqTutorProvider.MAX_RESPONSE_BYTES - valid.getBytes(StandardCharsets.UTF_8).length);
        var reply = new TutorService(provider(Duration.ofSeconds(3))).ask(profile, question, ask("Why?"));
        assertFalse(reply.grounded());
        assertTrue(reply.answer().contains("A short explanation."));
    }

    @Test void oversizedChunkedResponseFallsBackBeforeEndOfStream() {
        // Valid JSON if completed, but the server deliberately holds the stream open.
        response = success("A short explanation.") + " ".repeat(GroqTutorProvider.MAX_RESPONSE_BYTES + 1);
        holdBody = new CountDownLatch(1);
        var tutor = new TutorService(provider(Duration.ofSeconds(8)));
        try {
            var reply = assertTimeoutPreemptively(Duration.ofSeconds(3),
                    () -> tutor.ask(profile, question, ask("Why?")));
            assertTrue(reply.grounded());
            assertEquals(question.getSources(), reply.sources());
            assertTrue(reply.answer().startsWith("AI temporarily unavailable"));
            assertEquals(1, calls.get());
            assertTrue(tutor.ask(profile, question, ask("Why?")).grounded());
            assertEquals(1, calls.get(), "Cooldown avoids another oversized response");
        } finally { holdBody.countDown(); }
    }

    @Test void oversizedFixedLengthResponseUsesReviewedFallback() {
        String valid = success("A short explanation.");
        // This response is below the old character limit but exceeds the actual UTF-8 byte budget.
        response = valid.substring(0, valid.length() - 1) + ",\"padding\":\"" + "א".repeat(35_000) + "\"}";
        assertTrue(response.length() < GroqTutorProvider.MAX_RESPONSE_BYTES);
        assertTrue(response.getBytes(StandardCharsets.UTF_8).length > GroqTutorProvider.MAX_RESPONSE_BYTES);
        var reply = new TutorService(provider(Duration.ofSeconds(3))).ask(profile, question, ask("Why?"));
        assertTrue(reply.grounded());
        assertEquals(question.getSources(), reply.sources());
    }

    @Test void webPracticeCallsGroqOnlyAfterAnAuthenticatedAnswer() throws Exception {
        try (var fixture = new OnlineServerTest.Fixture(dir, List.of(question),
                new java.security.SecureRandom(), () -> {}, provider(Duration.ofSeconds(3)));
             var http = HttpClient.newHttpClient()) {
            URI base = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            var learner = fixture.register(base, "Learner");
            var other = fixture.register(base, "Other");
            var start = new OnlineServer.PracticeStart(List.of(question.getTopic()), question.getDifficulty(), 5);
            var opened = post(http, base, "/api/practice", learner.token(), start);
            assertEquals(200, opened.statusCode(), opened.body());
            var practice = json.decode(opened.body(), PracticeSnapshot.class);
            String path = "/api/practice/" + practice.sessionId();
            assertEquals(403, post(http, base, path + "/tutor", learner.token(), ask("Before answer")).statusCode());
            assertEquals(0, calls.get());
            var submitted = post(http, base, path + "/answer", learner.token(),
                    new OnlineServer.PracticeAnswer(question.getCorrectOptionIndex(), practice.questionNumber()));
            assertEquals(200, submitted.statusCode(), submitted.body());
            var answered = json.decode(submitted.body(), PracticeSnapshot.class);
            var request = new TutorRequest(conversation, answered.lastAnswerEventId(), "Why is B correct?");
            assertEquals(403, post(http, base, path + "/tutor", other.token(), request).statusCode());
            assertEquals(0, calls.get());
            var result = post(http, base, path + "/tutor", learner.token(), request);
            assertEquals(200, result.statusCode(), result.body());
            var reply = json.decode(result.body(), TutorReply.class);
            assertFalse(reply.grounded());
            assertTrue(reply.answer().contains("AI-generated explanation"));
            assertEquals(conversation, reply.conversationId());
            assertEquals(1, calls.get());
            assertFalse(result.body().contains(KEY));
            var current = http.send(HttpRequest.newBuilder(base.resolve(path))
                    .header("Authorization", "Bearer " + learner.token()).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(answered, json.decode(current.body(), PracticeSnapshot.class),
                    "Tutoring must not change the practice state.");
        }
    }

    private HttpResponse<String> post(HttpClient http, URI base, String path, String token, Object payload)
            throws Exception {
        return http.send(HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.encode(payload))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test void otherProfilesDoNotReceiveAnotherLearnersHistory() {
        var tutor = new TutorService(provider(Duration.ofSeconds(3)));
        tutor.ask(profile, question, ask("First learner's private prompt"));
        tutor.ask(UUID.randomUUID(), question, ask("Why?"));
        assertEquals(2, calls.get());
        assertFalse(bodies.getLast().contains("First learner"));
        int previous = calls.get();
        assertThrows(IllegalArgumentException.class, () -> tutor.ask(profile, question,
                new TutorRequest(conversation, UUID.randomUUID(), "Wrong event")));
        assertThrows(IllegalStateException.class, () -> tutor.ask(profile, null, ask("Not answered")));
        assertEquals(previous, calls.get());
    }
}
