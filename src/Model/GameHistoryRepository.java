package Model;

import java.util.List;

/** Persists completed game results and reads the saved history. */
public interface GameHistoryRepository {

    /** Returns an immutable snapshot in storage order, or an empty list. */
    List<GameResult> loadAll();

    /** Saves a result once. Conflicting data for the same ID is a storage error. */
    void append(GameResult result);
}
