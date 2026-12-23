package Model.Bonus;

import Model.Question;
import Model.Bonus.LearningContracts.*;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Short-lived conversation history scoped to one profile and confirmed answer event. */
public final class TutorService {
    private static final int MAX_MESSAGE = 500;
    private static final int MAX_REPLIES = 12;
    private static final int MAX_CONVERSATIONS = 256;
    private static final Duration IDLE_LIMIT = Duration.ofMinutes(15);
    private record Key(UUID profile, UUID conversation) {}
    private record History(UUID event, Question question, Instant lastUsed, List<TutorReply> replies) {}

    private final OfflineTutorProvider provider;
    private final Clock clock;
    private final Map<Key, History> conversations = new LinkedHashMap<>();

    public TutorService(OfflineTutorProvider provider) {
        this(provider, Clock.systemUTC());
    }

    public TutorService(OfflineTutorProvider provider, Clock clock) {
        this.provider = Objects.requireNonNull(provider);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * The trusted controller must resolve the authenticated learner's ANSWERED event
     * (or submitted practice attempt) before calling. Never accept a client-supplied Question.
     */
    public synchronized TutorReply ask(UUID profileId, Question answeredQuestion, TutorRequest request) {
        Objects.requireNonNull(profileId);
        Objects.requireNonNull(request);
        if (answeredQuestion == null) throw new IllegalStateException("Submit an answer first.");
        if (request.message().length() > MAX_MESSAGE) throw new IllegalArgumentException("Message too long.");
        Instant now = clock.instant();
        conversations.values().removeIf(h -> !h.lastUsed().plus(IDLE_LIMIT).isAfter(now));
        Key key = new Key(profileId, request.conversationId());
        History history = conversations.get(key);
        if (history != null && (!history.event().equals(request.eventId())
                || !sameQuestion(history.question(), answeredQuestion))) {
            throw new IllegalArgumentException("Conversation belongs to another answer.");
        }
        List<TutorReply> past = history == null ? List.of() : history.replies();
        if (past.size() >= MAX_REPLIES) throw new IllegalStateException("Start a new conversation.");
        var reply = provider.reply(answeredQuestion, request, past);
        var next = new ArrayList<>(past);
        next.add(reply);
        conversations.remove(key);
        if (conversations.size() >= MAX_CONVERSATIONS) {
            conversations.remove(conversations.keySet().iterator().next());
        }
        conversations.put(key, new History(request.eventId(), answeredQuestion, now, List.copyOf(next)));
        return reply;
    }

    private static boolean sameQuestion(Question a, Question b) {
        return a.getId() == b.getId() && a.getDifficulty() == b.getDifficulty()
                && a.getCorrectOptionIndex() == b.getCorrectOptionIndex()
                && a.getText().equals(b.getText()) && a.getOptions().equals(b.getOptions())
                && a.getTopic() == b.getTopic() && a.getSources().equals(b.getSources());
    }

    public synchronized void clear(UUID profileId, UUID conversationId) {
        conversations.remove(new Key(profileId, conversationId));
    }
}
