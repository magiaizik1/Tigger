package Controller;

import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.AnswerAttempt;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** A single ordered persistence queue per live game. Engines publish in version order. */
public final class SessionEventCoordinator {
    /** Adapter for the engine. Replay and tutorial adapters must return false. */
    public interface Session {
        boolean live();
        GameJournal journal();
        Optional<Question> answeredQuestion(UUID eventId);
        Optional<GameResult> finalResult();
        void addListener(Consumer<Result> listener);
        void removeListener(Consumer<Result> listener);
    }

    /** The tournament owner resolves the game binding and ignores ordinary games. */
    @FunctionalInterface public interface TournamentResults {
        void finished(UUID gameId, List<UUID> rankedProfiles);
    }

    public enum Status { PENDING, SAVED, FAILED }
    public record Update(UUID gameId, long version, Status status, RuntimeException failure) {}

    private final LearningAnalyticsService learning;
    private final AchievementService achievements;
    private final GameHistoryRepository history;
    private final SavedGameRepository saves;
    private final TournamentResults tournaments;
    private final ExecutorService io;
    private volatile Consumer<Update> status = update -> {};

    private static final class QueueState {
        final Deque<Batch> pending = new ArrayDeque<>();
        final Set<UUID> events = new HashSet<>();
        long version = -1;
        boolean running, failed;
        Session session;
        Consumer<Result> listener;
    }
    private record Batch(long version, Deque<Runnable> steps) {}
    private final Map<UUID, QueueState> games = new HashMap<>();

    public SessionEventCoordinator(LearningAnalyticsService learning, AchievementService achievements,
                                   GameHistoryRepository history, SavedGameRepository saves,
                                   TournamentResults tournaments, ExecutorService io) {
        this.learning = Objects.requireNonNull(learning);
        this.achievements = Objects.requireNonNull(achievements);
        this.history = Objects.requireNonNull(history);
        this.saves = Objects.requireNonNull(saves);
        this.tournaments = Objects.requireNonNull(tournaments);
        this.io = Objects.requireNonNull(io);
    }

    /** Observers receive the saved version. Swing observers should marshal to the EDT. */
    public void setStatusAction(Consumer<Update> action) { status = Objects.requireNonNull(action); }

    public void attach(Session engine) {
        if (!engine.live()) return;
        UUID id = engine.journal().gameId();
        Consumer<Result> listener = result -> onAccepted(engine, result);
        synchronized (this) {
            var state = games.computeIfAbsent(id, key -> new QueueState());
            if (state.session == engine) return;
            if (state.session != null) throw new IllegalStateException("Game already attached");
            state.session = engine;
            state.listener = listener;
        }
        try {
            engine.addListener(listener);
        } catch (RuntimeException failure) {
            detach(engine);
            throw failure;
        }
        boolean stale;
        synchronized (this) {
            var state = games.get(id);
            stale = state == null || state.listener != listener;
        }
        if (stale) engine.removeListener(listener);
    }

    public void detach(Session engine) {
        UUID id = engine.journal().gameId();
        Consumer<Result> listener;
        synchronized (this) {
            var state = games.get(id);
            if (state == null || state.session != engine) return;
            listener = state.listener;
            state.listener = null;
            state.session = null;
            if (!state.running && state.pending.isEmpty()) games.remove(id);
        }
        engine.removeListener(listener);
    }

    public void onAccepted(Session engine, Result result) {
        if (!result.accepted() || !engine.live()) return;
        var frame = result.snapshot();
        UUID id = frame.gameId();
        var journal = engine.journal();
        if (!id.equals(journal.gameId())) throw new IllegalArgumentException("Foreign game");
        QueueState state;
        synchronized (this) {
            state = games.get(id);
            if (state == null || state.session != engine || frame.version() <= state.version) return;
        }
        // Resolve engine data now. Background work must never read a newer turn.
        var frozen = journal.copyThrough(Math.toIntExact(frame.version()));
        var seats = new EnumMap<PlayerColor, PlayerSpec>(PlayerColor.class);
        for (var seat : frozen.spec().players()) seats.put(seat.color(), seat);
        var effects = new LinkedHashMap<UUID, List<Runnable>>();
        for (var event : result.events()) {
            if (effects.containsKey(event.eventId())) continue;
            if (event.kind() == EventKind.ABANDONED) {
                effects.put(event.eventId(), List.of(() -> achievements.onGameEvent(null, id, event)));
                continue;
            }
            if (frame.abandoned() || event.kind() != EventKind.ANSWERED && event.kind() != EventKind.CAPTURE)
                continue;
            var seat = Objects.requireNonNull(seats.get(event.actor()), "Unknown event actor");
            if (seat.kind() != PlayerKind.HUMAN) continue;
            var tasks = new ArrayList<Runnable>();
            if (event.kind() == EventKind.ANSWERED) {
                var question = engine.answeredQuestion(event.eventId()).orElseThrow();
                if (question.getId() != event.answer().questionId())
                    throw new IllegalArgumentException("Question differs from answered event");
                var attempt = new AnswerAttempt(event.eventId(), id, seat.profileId(), question.getId(),
                        question.getTopic(), question.getDifficulty(), event.answer().correct(), false,
                        frame.startedAt().plusMillis(frame.elapsedMillis()));
                tasks.add(() -> learning.record(attempt));
            }
            tasks.add(() -> achievements.onGameEvent(seat.profileId(), id, event));
            effects.put(event.eventId(), tasks);
        }
        var finish = new ArrayList<Runnable>();
        if (!frame.abandoned() && frame.phase() == TurnPhase.GAME_FINISHED) {
            var completed = engine.finalResult().orElseThrow();
            if (!id.equals(completed.getGameId()) || frame.ranking().size() != seats.size()
                    || !seats.keySet().equals(new HashSet<>(frame.ranking())))
                throw new IllegalArgumentException("Invalid final result");
            var ranking = frame.ranking().stream().map(seats::get).toList();
            finish.add(() -> history.append(completed));
            for (int i = 0; i < ranking.size(); i++) {
                var seat = ranking.get(i);
                int place = i + 1;
                if (seat.kind() == PlayerKind.HUMAN)
                    finish.add(() -> achievements.onGameFinished(seat.profileId(), id, place));
            }
            var profiles = ranking.stream().map(PlayerSpec::profileId).toList();
            finish.add(() -> tournaments.finished(id, profiles));
        }
        synchronized (this) {
            if (games.get(id) != state || state.session != engine || frame.version() <= state.version) return;
            Deque<Runnable> steps = new ArrayDeque<>();
            steps.add(() -> saves.save(frozen));
            effects.forEach((key, tasks) -> { if (state.events.add(key)) steps.addAll(tasks); });
            steps.addAll(finish);
            state.pending.add(new Batch(frame.version(), steps));
            state.version = frame.version();
        }
        schedule(id, false);
    }

    public void retryPending(UUID gameId) { schedule(gameId, true); }

    private void schedule(UUID id, boolean retry) {
        QueueState state;
        synchronized (this) {
            state = games.get(id);
            if (state == null || state.running || state.pending.isEmpty() || state.failed && !retry) return;
            state.running = true;
            state.failed = false;
        }
        try {
            io.execute(() -> drain(id, state));
        } catch (RejectedExecutionException error) {
            failed(id, state, error);
        }
    }

    private void drain(UUID id, QueueState state) {
        while (true) {
            Batch batch;
            synchronized (this) {
                batch = state.pending.peek();
                if (batch == null) {
                    state.running = false;
                    if (state.session == null) games.remove(id);
                    return;
                }
            }
            publish(new Update(id, batch.version(), Status.PENDING, null));
            try {
                while (!batch.steps().isEmpty()) {
                    batch.steps().element().run();
                    batch.steps().remove(); // On failure retry only the unfinished suffix.
                }
            } catch (RuntimeException error) {
                failed(id, state, error);
                return;
            }
            synchronized (this) { state.pending.remove(); }
            publish(new Update(id, batch.version(), Status.SAVED, null));
        }
    }

    private void failed(UUID id, QueueState state, RuntimeException error) {
        long version;
        synchronized (this) {
            state.running = false;
            state.failed = true;
            version = state.pending.element().version();
        }
        publish(new Update(id, version, Status.FAILED, error));
    }

    private void publish(Update update) {
        try { status.accept(update); }
        catch (RuntimeException error) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                    "Storage status observer failed", error);
        }
    }
}
