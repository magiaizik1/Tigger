package Model;

import Model.BonusContracts.*;
import Model.LearningContracts.TopicStats;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Constructs isolated seeded engines and verifies each reconstructed command. */
public final class EngineFactory {
    public static final int RULES_VERSION = 1;
    private final QuestionRepository repository;
    private final Clock wall;
    private final LongSupplier monotonic;
    private final LearningAnalyticsService analytics;

    public EngineFactory(QuestionRepository repository, Clock wall,
                         LongSupplier monotonic, LearningAnalyticsService analytics) {
        this.repository = Objects.requireNonNull(repository);
        this.wall = Objects.requireNonNull(wall);
        this.monotonic = Objects.requireNonNull(monotonic);
        this.analytics = Objects.requireNonNull(analytics);
    }

    public GameEngine create(SessionSpec spec) {
        return create(spec, new java.security.SecureRandom().nextLong());
    }

    public GameEngine create(SessionSpec spec, long seed) {
        Objects.requireNonNull(spec);
        UUID id = UUID.randomUUID();
        var streams = streams(seed);
        Board board = new BoardGenerator(streams.board()).createBoard(spec.difficulty());
        QuestionService questions = new QuestionService(repository, streams.questions());
        List<Question> bank = questions.loadValidatedQuestionsForGame(board);
        Map<UUID, List<TopicStats>> stats = new LinkedHashMap<>();
        for (PlayerSpec seat : spec.players()) {
            if (seat.kind() == PlayerKind.HUMAN)
                stats.put(seat.profileId(), analytics.stats(seat.profileId()));
        }
        Instant started = wall.instant();
        GameJournal journal = new GameJournal(RULES_VERSION, id, started, seed, spec, bank, stats);
        return build(board, questions, streams, journal, new SessionTime(monotonic, true)).engine();
    }

    /** Restore the exact saved version and its original clock state. */
    public GameEngine restore(GameJournal journal) {
        return restore(journal, false);
    }

    /** Restore a local game paused, without charging time for reconstruction or the automatic PAUSE. */
    GameEngine restorePaused(GameJournal journal) {
        return restore(journal, true);
    }

    private GameEngine restore(GameJournal journal, boolean pauseOnRestore) {
        Objects.requireNonNull(journal);
        GameJournal source = journal.copyThrough(journal.entries().size());
        Reconstruction restored = reconstruct(source, source.entries().size(), frame -> {});
        GameSnapshot state = restored.engine().snapshot();
        if (pauseOnRestore) {
            if (state.abandoned() || state.phase() == TurnPhase.GAME_FINISHED)
                throw new IllegalStateException("Completed games are replay-only.");
            if (!state.paused()) {
                // SessionTime is still frozen. Record a real PAUSE at exactly the
                // saved elapsed time, before switching to the live time source.
                Result result = restored.engine().dispatch(new Command(UUID.randomUUID(), state.version(), null,
                        CommandType.PAUSE, null, null));
                if (!result.accepted()) throw new IllegalStateException("Could not pause restored game.");
                state = result.snapshot();
            }
        }
        restored.time().start();
        restored.clock().restore(state.elapsedMillis(), state.paused(),
                state.abandoned() || state.phase() == TurnPhase.GAME_FINISHED);
        return restored.engine();
    }

    /** Read-only reconstruction of a prefix; never writes history, learning or saves. */
    public GameEngine replay(GameJournal journal, int commandCount) {
        GameEngine replay = reconstruct(journal, commandCount, frame -> {}).engine();
        replay.sealReplay();
        return replay;
    }

    /** Replay all frames in a single pass rather than rebuilding every prefix. */
    List<GameSnapshot> replayFrames(GameJournal journal) {
        var frames = new ArrayList<GameSnapshot>();
        GameJournal source = journal.copyThrough(journal.entries().size());
        reconstruct(source, source.entries().size(), frames::add);
        return List.copyOf(frames);
    }

    private Reconstruction reconstruct(GameJournal journal, int count, Consumer<GameSnapshot> output) {
        Objects.requireNonNull(journal);
        GameJournal source = journal.copyThrough(journal.entries().size());
        if (source.rulesVersion() != RULES_VERSION)
            throw new IllegalArgumentException("Unsupported game rules version: " + source.rulesVersion());
        List<GameJournal.Entry> entries = source.entries();
        if (count < 0 || count > entries.size()) throw new IllegalArgumentException("Invalid replay position");
        RandomStreams rng = streams(source.seed());
        Board board = new BoardGenerator(rng.board()).createBoard(source.spec().difficulty());
        // The active question service is always backed by the saved frozen bank.
        // Do not even read the current admin repository during reconstruction.
        QuestionService questions = new QuestionService(new FrozenRepository(source.frozenBank()), rng.questions());
        var fresh = new GameJournal(source.rulesVersion(), source.gameId(), source.startedAt(),
                source.seed(), source.spec(), source.frozenBank(), source.statsAtStart());
        Reconstruction session = build(board, questions, rng, fresh, new SessionTime(monotonic, false));
        output.accept(session.engine().snapshot());
        for (int i = 0; i < count; i++) {
            GameSnapshot frame = session.engine().applyRecorded(entries.get(i));
            source.verifyState(i + 1, frame);
            output.accept(frame);
        }
        return session;
    }

    private Reconstruction build(Board board, QuestionService questions, RandomStreams rng,
                                 GameJournal journal, SessionTime time) {
        questions.setGameQuestions(journal.frozenBank());
        questions.setAdaptiveSelector(new AdaptiveQuestionSelector(rng.questions(), journal.statsAtStart()));
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        MovementService movement = new MovementService(routes, blocks, new CaptureService());
        LandingResolver landings = new LandingResolver(movement, questions,
                new SurpriseService(rng.surprises(), movement), routes, blocks);
        var players = new ArrayList<Player>();
        int tokenId = 1;
        for (PlayerSpec seat : journal.spec().players()) {
            players.add(new Player(seat.name(), seat.color(), tokenId));
            tokenId += Player.TOKEN_COUNT;
        }
        ActiveGameClock clock = new ActiveGameClock(wall, time, journal.startedAt());
        Game game = new Game(players, board, journal.spec().difficulty(), movement, clock.gameClock(),
                journal.gameId(), journal.startedAt());
        return new Reconstruction(new GameEngine(game, movement, landings, new Dice(rng.dice()), questions,
                journal.spec(), clock, journal), clock, time);
    }

    private static RandomStreams streams(long seed) {
        Random source = new Random(seed);
        return new RandomStreams(new Random(source.nextLong()), new Random(source.nextLong()),
                new Random(source.nextLong()), new Random(source.nextLong()));
    }
    private record RandomStreams(Random board, Random dice, Random questions, Random surprises) {}
    private record Reconstruction(GameEngine engine, ActiveGameClock clock, SessionTime time) {}

    private static final class SessionTime implements LongSupplier {
        private final LongSupplier live;
        private volatile boolean running;
        SessionTime(LongSupplier live, boolean running) { this.live = live; this.running = running; }
        void start() { running = true; }
        @Override public long getAsLong() { return running ? live.getAsLong() : 0L; }
    }

    private record FrozenRepository(List<Question> bank) implements QuestionRepository {
        FrozenRepository { bank = List.copyOf(bank); }
        @Override public List<Question> loadAll() { return bank; }
        @Override public void saveAll(List<Question> questions) {
            throw new UnsupportedOperationException("Frozen replay question bank");
        }
    }
}
