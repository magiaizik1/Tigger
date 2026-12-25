package Model;

import Model.BonusContracts.*;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Read-only replay and verified restoration of saved local games. */
public final class ReplayService {
    private final EngineFactory factory;
    private final SavedGameRepository repository;

    public ReplayService(EngineFactory factory, SavedGameRepository repository) {
        this.factory = Objects.requireNonNull(factory);
        this.repository = Objects.requireNonNull(repository);
    }

    public List<GameSnapshot> frames(UUID gameId) {
        return factory.replayFrames(load(gameId));
    }

    /** Restored games wait for explicit resume. Journal a real PAUSE if needed
     * so a later replay can reproduce the original saved version and this pause. */
    public GameEngine resume(UUID gameId) {
        GameJournal journal = load(gameId);
        if (journal.isFinished()) throw new IllegalStateException("Completed games are replay-only.");
        GameEngine engine = factory.restore(journal);
        GameSnapshot frame = engine.snapshot();
        if (!frame.paused()) {
            Result result = engine.dispatch(new Command(UUID.randomUUID(), frame.version(), null,
                    CommandType.PAUSE, null, null));
            if (!result.accepted()) throw new IllegalStateException("Could not pause restored game.");
        }
        return engine;
    }

    private GameJournal load(UUID gameId) {
        return repository.load(Objects.requireNonNull(gameId))
                .orElseThrow(() -> new IllegalArgumentException("Saved game does not exist."));
    }
}
