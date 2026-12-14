package Model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Provides a shared SQLite question repository.
 * The packaged question bank is used only during initial setup.
 */
public final class DefaultQuestionRepository
        implements QuestionRepository {

    private static final DefaultQuestionRepository INSTANCE =
            new DefaultQuestionRepository();

    private final Path storageDirectory;
    private final Path databasePath;
    private final Path initializationMarker;

    private final SqliteQuestionRepository repository;

    private boolean initialized;

    private DefaultQuestionRepository() {

        storageDirectory = Path.of(
                System.getProperty("user.home"),
                ".tigger");

        databasePath =
                storageDirectory.resolve("questions.db");

        initializationMarker =
                storageDirectory.resolve("questions.initialized");

        repository =
                new SqliteQuestionRepository(databasePath);
    }

    public static DefaultQuestionRepository getInstance() {
        return INSTANCE;
    }

    /**
     * Initializes the database only when required.
     * Never replaces an existing database with packaged questions.
     */
    private synchronized void ensureInitialized() {

        if (initialized) {
            return;
        }

        try {
            Files.createDirectories(storageDirectory);

            if (Files.exists(initializationMarker)
                    && !Files.isRegularFile(databasePath)) {

                throw new StorageException(
                        "The initialized question database is missing.");
            }

            if (Files.exists(databasePath)) {

                // Validate the existing database without replacing it.
                repository.loadAll();

            } else {

                // Read the packaged question bank only on the first run.
                List<Question> seed =
                        new FileQuestionRepository().loadAll();

                repository.initializeIfFirstRun(seed);
            }

            if (!Files.exists(initializationMarker)) {

                Files.createFile(initializationMarker);
            }

            initialized = true;

        } catch (IOException | SecurityException failure) {

            throw new StorageException(
                    "Cannot initialize the question repository.",
                    failure);
        }
    }

    @Override
    public List<Question> loadAll() {

        ensureInitialized();

        return repository.loadAll();
    }

    @Override
    public void insertDraft(String text, List<String> options, int correctIndex, Difficulty difficulty) {
        ensureInitialized();
        repository.insertDraft(text, options, correctIndex, difficulty);
    }

    @Override
    public void insertQuestion(Question question) {
        ensureInitialized();
        repository.insertQuestion(question);
    }

    @Override
    public void replaceQuestion(Question expected, Question replacement) {
        ensureInitialized();
        repository.replaceQuestion(expected, replacement);
    }

    @Override
    public void removeQuestion(Question expected) {
        ensureInitialized();
        repository.removeQuestion(expected);
    }

    @Override
    public void replaceQuestion(Question expected, Question replacement, QuestionBankImpact.Preview preview) {
        ensureInitialized();
        repository.replaceQuestion(expected, replacement, preview);
    }

    @Override
    public void removeQuestion(Question expected, QuestionBankImpact.Preview preview) {
        ensureInitialized();
        repository.removeQuestion(expected, preview);
    }

    @Override
    public void saveAll(List<Question> questions) {

        ensureInitialized();

        repository.saveAll(questions);
    }
}