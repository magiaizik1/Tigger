package Model;

import java.util.List;

/**
 * Provides a shared repository for the question bank bundled with the game.
 * The game supplies this instance to QuestionService through the
 * QuestionRepository interface, so tests can supply their own repository.
 */
public final class DefaultQuestionRepository implements QuestionRepository {

    private static final DefaultQuestionRepository INSTANCE =
            new DefaultQuestionRepository();

    private final FileQuestionRepository repository;

    private DefaultQuestionRepository() {
        // Set up the delegate here. The question bank is read only when loadAll() is called.
        repository = new FileQuestionRepository();
    }

    public static DefaultQuestionRepository getInstance() {
        return INSTANCE;
    }

    @Override
    public List<Question> loadAll() {
        return repository.loadAll();
    }

    /**
     * Delegates saving to the file repository.
     *
     * @throws UnsupportedOperationException while saving is unsupported by the delegate
     */
    @Override
    public void saveAll(List<Question> questions) {
        repository.saveAll(questions);
    }
}