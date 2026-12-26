package Controller;

import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.AnswerAttempt;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * An ordered persistence queue per live game. Save the journal before external
 * effects and acknowledge each accepted command only after every effect succeeds.
 * A durable unconfirmed suffix can be reconciled without a running game.
 */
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

    /**
     * Resolve the durable match binding and ignore ordinary games. Return
     * normally only after all required tournament effects (including the
     * final champion award) are durably confirmed. Throw on failure so the
     * journal watermark cannot advance; exact retries must be idempotent.
     */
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
    private final EngineFactory recoveryFactory;
    private volatile Consumer<Update> status = update -> {};
    private final CopyOnWriteArrayList<Consumer<Update>> statusListeners = new CopyOnWriteArrayList<>();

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
        // Recovery uses only the journal's frozen question bank and recorded time.
        // Fail closed if reconstruction ever tries to consult the mutable bank.
        QuestionRepository frozenOnly = new QuestionRepository() {
            @Override public List<Question> loadAll() {
                throw new IllegalStateException("Recovery requires the saved question bank");
            }
            @Override public void saveAll(List<Question> questions) {
                throw new IllegalStateException("Recovery cannot edit questions");
            }
        };
        this.recoveryFactory = new EngineFactory(frozenOnly, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                () -> 0L, learning);
    }

    /** Observers receive the saved version. Swing observers should marshal to the EDT. */
    public void setStatusAction(Consumer<Update> action) { status = Objects.requireNonNull(action); }

    /** Additional observers do not replace the existing desktop or application callback. */
    public void addStatusListener(Consumer<Update> listener) {
        statusListeners.addIfAbsent(Objects.requireNonNull(listener));
    }

    public void removeStatusListener(Consumer<Update> listener) {
        statusListeners.remove(listener);
    }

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
        int version = Math.toIntExact(frame.version());
        // A synthetic checkpoint (new game or restored session) has no events.
        // Reconstruct any outstanding effects from the saved journal instead of
        // interpreting an empty presentation result as proof of completion.
        boolean checkpoint = result.events().isEmpty();
        QueueState state;
        synchronized (this) {
            state = games.get(id);
            if (state == null || state.session != engine || alreadyQueued(state, version, checkpoint)) return;
        }
        // Resolve engine data now. Background work must never read a newer turn.
        var frozen = journal.copyThrough(version);
        EffectPlan plan = checkpoint ? null : effects(frozen, result, engine::answeredQuestion, engine::finalResult);
        synchronized (this) {
            if (games.get(id) != state || state.session != engine || alreadyQueued(state, version, checkpoint)) return;
            Deque<Runnable> steps = new ArrayDeque<>();
            steps.add(() -> saves.save(frozen));
            if (checkpoint) {
                if (version > 0) steps.add(() -> reconcileThrough(id, version));
            } else {
                // On resume the first visible result may follow an older durable
                // prefix or an automatic PAUSE issued before listeners attached.
                if (version > 1 && state.version < version - 1)
                    steps.add(() -> reconcileThrough(id, version - 1));
                plan.events().forEach((key, tasks) -> { if (state.events.add(key)) steps.addAll(tasks); });
                steps.addAll(plan.finish());
                if (version > 0) {
                    var entry = frozen.entries().getLast();
                    steps.add(() -> saves.confirmEffects(id, entry));
                }
            }
            state.pending.add(new Batch(version, steps));
            state.version = version;
        }
        schedule(id, false);
    }

    private static boolean alreadyQueued(QueueState state, int version, boolean checkpoint) {
        // If recovery finished immediately before a session attached, its
        // presentation checkpoint still needs a fresh SAVED notification.
        return version < state.version || version == state.version
                && (!checkpoint || !state.pending.isEmpty());
    }

    private record EffectPlan(Map<UUID, List<Runnable>> events, List<Runnable> finish) {}

    /** Freeze all inputs before running storage tasks; used for live and recovered results alike. */
    private EffectPlan effects(GameJournal journal, Result result,
                               Function<UUID, Optional<Question>> answeredQuestion,
                               Supplier<Optional<GameResult>> finalResult) {
        var frame = result.snapshot();
        UUID id = journal.gameId();
        var seats = new EnumMap<PlayerColor, PlayerSpec>(PlayerColor.class);
        for (var seat : journal.spec().players()) seats.put(seat.color(), seat);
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
                var question = answeredQuestion.apply(event.eventId()).orElseThrow();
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
            var completed = finalResult.get().orElseThrow();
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
        return new EffectPlan(effects, finish);
    }

    /**
     * Discover active and terminal journals with unfinished effects. Invoke on
     * application startup from a storage/background thread, before exposing
     * saved sessions or accepting new room actions. Work is serialized by the
     * same queue as live results; a later attach cannot overtake reconciliation.
     * Returns the number of newly scheduled games, not the number recovered.
     * Failures are published through the existing observer and retryPending.
     */
    public int recoverPending() {
        int scheduled = 0;
        for (var info : saves.listPendingEffects()) {
            UUID id = info.gameId();
            synchronized (this) {
                var state = games.computeIfAbsent(id, key -> new QueueState());
                // An existing live or failed queue already owns this game's writes.
                if (state.session != null || state.running || !state.pending.isEmpty()) continue;
                Deque<Runnable> steps = new ArrayDeque<>();
                steps.add(() -> reconcileThrough(id, info.commandCount()));
                state.pending.add(new Batch(info.commandCount(), steps));
                state.version = info.commandCount();
            }
            schedule(id, false);
            scheduled++;
        }
        return scheduled;
    }

    /**
     * Rebuild the verified journal once, then use exact accepted-command
     * retries on the isolated restored engine to retrieve its cached immutable
     * results. No listener is attached and no new command is executed.
     * The persisted watermark, not in-memory progress, decides what to retry.
     */
    private void reconcileThrough(UUID id, int through) {
        var journal = saves.load(id).orElseThrow(() -> new StorageException("Saved game is missing: " + id));
        var entries = journal.entries();
        if (through > entries.size())
            throw new StorageException("Saved game is behind the recovery target: " + id);
        if (journal.effectsConfirmedThrough() >= through) return;

        var reconstructed = recoveryFactory.restore(journal);
        for (int version = journal.effectsConfirmedThrough() + 1; version <= through; version++) {
            var entry = entries.get(version - 1);
            // GameEngine's exact-command idempotency returns the original
            // result before version/terminal validation, even for finished games.
            Result recorded = reconstructed.dispatch(entry.command());
            if (!recorded.accepted())
                throw new IllegalStateException("Accepted command missing from recovery: " + version);
            journal.verifyState(version, recorded.snapshot());
            var plan = effects(journal, recorded, reconstructed::answeredQuestion, reconstructed::finalResult);
            plan.events().values().forEach(tasks -> tasks.forEach(Runnable::run));
            plan.finish().forEach(Runnable::run);
            saves.confirmEffects(id, entry);
        }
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
        notifyStatus(status, update);
        for (Consumer<Update> listener : statusListeners) notifyStatus(listener, update);
    }

    private void notifyStatus(Consumer<Update> listener, Update update) {
        try { listener.accept(update); }
        catch (RuntimeException error) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                    "Storage status observer failed", error);
        }
    }
}
