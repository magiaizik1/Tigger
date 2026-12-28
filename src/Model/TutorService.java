package Model;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import Model.LearningContracts.*;

/** Short-lived conversation history scoped to one profile and confirmed answer event. */
public final class TutorService {
    private static final int MAX_MESSAGE = 500;
    private static final int MAX_REPLIES = 12;
    private static final int MAX_CONVERSATIONS = 256;
    private static final Duration IDLE_LIMIT = Duration.ofMinutes(15);
    private record Key(UUID profile, UUID conversation) {}
    private record History(UUID event, Question question, Instant lastUsed, List<TutorProvider.Turn> turns) {}

    private final TutorProvider provider;
    private final Clock clock;
    private final Map<Key, History> conversations = new LinkedHashMap<>();
    // Serialize each conversation; never hold the shared history monitor during network I/O.
    private final Object[] locks = new Object[256];
    { Arrays.setAll(locks, ignored -> new Object()); }

    private Object lock(Key key) {
        return locks[Math.floorMod(key.hashCode(), locks.length)];
    }

    public TutorService(TutorProvider provider) {
        this(provider, Clock.systemUTC());
    }

    public TutorService(TutorProvider provider, Clock clock) {
        this.provider = Objects.requireNonNull(provider);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * The trusted controller must resolve the authenticated learner's ANSWERED event
     * (or submitted practice attempt) before calling. Never accept a client-supplied Question.
     */
    public TutorReply ask(UUID profileId, Question answeredQuestion, TutorRequest request) {
        Objects.requireNonNull(profileId);
        Objects.requireNonNull(request);
        if (answeredQuestion == null) throw new IllegalStateException("Submit an answer first.");
        if (request.message().length() > MAX_MESSAGE) throw new IllegalArgumentException("Message too long.");
        Key key = new Key(profileId, request.conversationId());
        synchronized (lock(key)) {
            List<TutorProvider.Turn> past;
            synchronized (conversations) {
                Instant now = clock.instant();
                conversations.values().removeIf(h -> !h.lastUsed().plus(IDLE_LIMIT).isAfter(now));
                History history = conversations.get(key);
                if (history != null && (!history.event().equals(request.eventId())
                        || !sameQuestion(history.question(), answeredQuestion))) {
                    throw new IllegalArgumentException("Conversation belongs to another answer.");
                }
                past = history == null ? List.of() : history.turns();
                if (past.size() >= MAX_REPLIES) throw new IllegalStateException("Start a new conversation.");
            }
            var reply = Objects.requireNonNull(provider.answer(answeredQuestion, request, past));
            if (!request.conversationId().equals(reply.conversationId()))
                throw new IllegalStateException("Tutor reply belongs to another conversation.");
            if (Thread.currentThread().isInterrupted())
                throw new IllegalStateException("Tutor request interrupted.");
            var next = new ArrayList<>(past);
            next.add(new TutorProvider.Turn(request.message(), reply));
            synchronized (conversations) {
                conversations.remove(key);
                if (conversations.size() >= MAX_CONVERSATIONS) {
                    conversations.remove(conversations.keySet().iterator().next());
                }
                conversations.put(key, new History(request.eventId(), answeredQuestion,
                        clock.instant(), List.copyOf(next)));
            }
            return reply;
        }
    }

    private static boolean sameQuestion(Question a, Question b) {
        return a.getId() == b.getId() && a.getDifficulty() == b.getDifficulty()
                && a.getCorrectOptionIndex() == b.getCorrectOptionIndex()
                && a.getText().equals(b.getText()) && a.getOptions().equals(b.getOptions())
                && a.getTopic() == b.getTopic() && a.getSources().equals(b.getSources());
    }

    public void clear(UUID profileId, UUID conversationId) {
        Key key = new Key(profileId, conversationId);
        synchronized (lock(key)) {
            synchronized (conversations) {
                conversations.remove(key);
            }
        }
    }
}
