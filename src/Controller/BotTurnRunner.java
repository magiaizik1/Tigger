package Controller;

import Model.*;
import Model.BonusContracts.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Runs one delayed computer action at a time; no rules or dice are duplicated. */
public final class BotTurnRunner {
    private final ScheduledExecutorService executor;
    private final Map<BotLevel, BotPolicy> policies;
    private final Random random;
    private final long delayMillis;
    private GameEngine engine;
    private Consumer<Result> listener;
    private ScheduledFuture<?> task;
    private long generation;
    private long scheduledVersion = -1;
    private long executingVersion = -1;

    public BotTurnRunner(ScheduledExecutorService executor, Map<BotLevel, BotPolicy> policies, Random random) {
        this(executor, policies, random, 250);
    }

    BotTurnRunner(ScheduledExecutorService executor, Map<BotLevel, BotPolicy> policies, Random random, long delayMillis) {
        this.executor = Objects.requireNonNull(executor);
        this.policies = Map.copyOf(policies);
        this.random = Objects.requireNonNull(random);
        if (delayMillis < 0) throw new IllegalArgumentException("Negative bot delay.");
        this.delayMillis = delayMillis;
    }

    public synchronized void start(GameEngine next) {
        Objects.requireNonNull(next);
        if (engine == next) { schedule(); return; }
        stop();
        if (!next.live()) return;
        engine = next;
        long ticket = generation;
        listener = result -> {
            synchronized (this) {
                if (next == engine && ticket == generation) onResult(result);
            }
        };
        next.addListener(listener);
        schedule();
    }

    public synchronized void onResult(Result result) {
        Objects.requireNonNull(result);
        if (engine == null || !result.accepted() || result.snapshot() == null) return;
        GameSnapshot state = engine.snapshot();
        if (!state.gameId().equals(result.snapshot().gameId())) return;
        schedule();
    }

    public synchronized void stop() {
        generation++;
        if (task != null) task.cancel(false);
        task = null;
        scheduledVersion = executingVersion = -1;
        if (engine != null && listener != null) engine.removeListener(listener);
        engine = null;
        listener = null;
    }

    /** Attached runners stay active during human turns and pause, ready to resume. */
    public synchronized boolean isRunning() { return engine != null; }

    private void schedule() {
        if (engine == null) return;
        GameSnapshot state = engine.snapshot();
        if (state.abandoned() || state.phase() == TurnPhase.GAME_FINISHED) { stop(); return; }
        PlayerColor actor = actor(state);
        List<Command> legal = actor == null ? List.of() : BotPolicy.legalCommands(state, actor);
        if (legal.isEmpty()) {
            cancelScheduled();
            return;
        }
        if (scheduledVersion == state.version() || executingVersion != -1) return;
        cancelScheduled();
        GameEngine expected = engine;
        long ticket = generation;
        long version = state.version();
        scheduledVersion = version;
        try {
            task = executor.schedule(() -> execute(expected, ticket, version), delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException unavailable) {
            task = null;
            scheduledVersion = -1;
            stop();
        }
    }

    private void cancelScheduled() {
        if (task != null) task.cancel(false);
        task = null;
        scheduledVersion = -1;
    }

    private static PlayerColor actor(GameSnapshot state) {
        return state.pending() == null ? state.activePlayer() : state.pending().actor();
    }

    private void execute(GameEngine expected, long ticket, long version) {
        GameSnapshot state;
        PlayerColor actor;
        BotPolicy policy;
        Random decisionRandom;
        synchronized (this) {
            if (expected != engine || ticket != generation || scheduledVersion != version) return;
            task = null;
            scheduledVersion = -1;
            state = expected.snapshot();
            actor = actor(state);
            if (state.version() != version || actor == null || BotPolicy.legalCommands(state, actor).isEmpty()) {
                schedule();
                return;
            }
            executingVersion = version;
            BotLevel level = expected.spec().players().stream().filter(seat -> seat.color() == actor)
                    .findFirst().orElseThrow().botLevel();
            policy = policies.getOrDefault(level, new EasyBotPolicy());
            // Keep strategy work off the runner monitor and isolate the random
            // stream if the prior task is still returning after stop/start.
            decisionRandom = new Random(random.nextLong());
        }

        try {
            Command selected;
            try {
                selected = policy.choose(state, actor, decisionRandom);
                if (!legalProposal(state, actor, selected)) throw new IllegalArgumentException("Illegal bot proposal");
            } catch (RuntimeException failedPolicy) {
                selected = new EasyBotPolicy().choose(state, actor, decisionRandom);
            }

            synchronized (this) {
                if (expected != engine || ticket != generation || expected.snapshot().version() != version) return;
            }
            // A command already entering dispatch when stop is called may
            // complete. It cannot schedule a subsequent action after stop.
            // The engine independently rejects stale versions and wrong actors.
            expected.dispatch(selected);
        } catch (RuntimeException failure) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                    "Computer action failed.", failure);
            synchronized (this) { if (expected == engine && ticket == generation) stop(); }
        } finally {
            synchronized (this) {
                if (expected == engine && ticket == generation) {
                    if (executingVersion == version) executingVersion = -1;
                    // A new version may have arrived during the decision.
                    // Never spin forever if the engine rejected this very version.
                    if (expected.snapshot().version() != version) schedule();
                }
            }
        }
    }

    private static boolean legalProposal(GameSnapshot state, PlayerColor actor, Command command) {
        return command != null && command.expectedVersion() == state.version() && command.actor() == actor
                && BotPolicy.legalCommands(state, actor).stream().anyMatch(candidate ->
                    candidate.type() == command.type() && Objects.equals(candidate.value(), command.value())
                            && candidate.targetColor() == command.targetColor());
    }
}
