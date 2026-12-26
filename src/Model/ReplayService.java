package Model;

import Model.BonusContracts.GameSnapshot;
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

    /** Reconstruct one immutable frame from an already selected journal version.
     * The caller decides authorization and which version was committed.
     */
    public GameSnapshot frame(GameJournal journal, int index) {
        Objects.requireNonNull(journal);
        return factory.replay(journal, index).snapshot();
    }

    /** Restored games wait for explicit resume without accumulating active time. */
    public GameEngine resume(UUID gameId) {
        GameJournal journal = load(gameId);
        if (journal.isFinished()) throw new IllegalStateException("Completed games are replay-only.");
        return factory.restorePaused(journal);
    }

    private GameJournal load(UUID gameId) {
        return repository.load(Objects.requireNonNull(gameId))
                .orElseThrow(() -> new IllegalArgumentException("Saved game does not exist."));
    }
}
