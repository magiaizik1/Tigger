package Model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.List;

import Model.LearningContracts.SourceRef;

/**
 * Provides a shared SQLite question repository.
 * Packaged metadata can enrich unchanged legacy questions without replacing user edits.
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

        this(Path.of(System.getProperty("user.home"), ".tigger"));
    }

    private DefaultQuestionRepository(Path directory) {
        storageDirectory = java.util.Objects.requireNonNull(directory).toAbsolutePath().normalize();

        databasePath =
                storageDirectory.resolve("questions.db");

        initializationMarker =
                storageDirectory.resolve("questions.initialized");

        repository =
                new SqliteQuestionRepository(databasePath);
    }

    /** Independent repository for an explicitly configured persistent server volume. */
    public static DefaultQuestionRepository forDirectory(Path directory) {
        return new DefaultQuestionRepository(directory);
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

            // The repository lock prevents reading a newly reserved, incomplete database.
            boolean existing = Files.isRegularFile(databasePath);
            FileQuestionRepository packaged = new FileQuestionRepository();
            repository.initializeIfFirstRun(packaged::loadAll);
            if (existing) {
                enrichLegacyQuestions(packaged);
            }

            try {
                Files.createFile(initializationMarker);
            } catch (FileAlreadyExistsException alreadyInitialized) {
                if (!Files.isRegularFile(initializationMarker)) {
                    throw alreadyInitialized;
                }
            }

            initialized = true;

        } catch (IOException | SecurityException failure) {

            throw new StorageException(
                    "Cannot initialize the question repository.",
                    failure);
        }
    }

    private void enrichLegacyQuestions(FileQuestionRepository packaged) {
        List<Question> seed;
        try {
            seed = packaged.loadAll();
        } catch (StorageException missingSeed) {
            // A working local bank remains usable if optional enrichment is unavailable.
            System.getLogger(DefaultQuestionRepository.class.getName()).log(
                    System.Logger.Level.WARNING, "Packaged question metadata unavailable.", missingSeed);
            return;
        }
        repository.applySeedMetadata(seed);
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
    public void insertDraft(String text, List<String> options, int correctIndex, Difficulty difficulty,
                            TopicId topic, List<SourceRef> sources) {
        ensureInitialized();
        repository.insertDraft(text, options, correctIndex, difficulty, topic, sources);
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