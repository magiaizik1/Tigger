package Model;

import java.util.List;

/**
 * Defines the storage operations available to the question service.
 */
public interface QuestionRepository {

    /**
     * Loads all questions from the configured source.
     *
     * @throws StorageException if the source cannot be read or parsed
     */
    List<Question> loadAll();

    /**
     * Replaces the stored questions when the repository supports editing.
     */
    void saveAll(List<Question> questions);
}