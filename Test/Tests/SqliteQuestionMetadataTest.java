package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.Difficulty;
import Model.Question;
import Model.QuestionBankImpact;
import Model.SqliteQuestionRepository;
import Model.StorageException;
import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;

class SqliteQuestionMetadataTest {
    @TempDir Path directory;
    private Path database;
    private SqliteQuestionRepository repository;
    private final List<String> options = List.of("A", "B", "C", "D");
    private final List<SourceRef> refs = List.of(new SourceRef("משאב 1.pdf", 3, "A:B;C + D"),
            new SourceRef("Other.pdf", 4, "Another heading"));

    @BeforeEach
    void setUp() {
        database = directory.resolve("questions.db");
        repository = new SqliteQuestionRepository(database);
    }

    private void legacyBank(int correct) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE questions (id INTEGER PRIMARY KEY, difficulty TEXT, text TEXT,
                        option0 TEXT, option1 TEXT, option2 TEXT, option3 TEXT, correct_index INTEGER)
                    """);
            statement.executeUpdate("INSERT INTO questions VALUES (1,'HARD','Q','A','B','C','D'," + correct + ")");
        }
    }

    @Test
    void firstWriteUpgradesAnOldBankAndPreservesOriginalAnswers() throws Exception {
        legacyBank(2);
        repository.insertDraft("Other", options, 1, Difficulty.MEDIUM, TopicId.REVIEWS, refs);
        var bank = new SqliteQuestionRepository(database).loadAll();
        assertEquals(2, bank.size());
        assertEquals(TopicId.UNCLASSIFIED, bank.getFirst().getTopic());
        assertTrue(bank.getFirst().getSources().isEmpty());
        assertTrue(bank.getFirst().isCorrect(2));
        assertEquals(TopicId.REVIEWS, bank.getLast().getTopic());
        assertEquals(refs, bank.getLast().getSources());
    }

    @Test
    void invalidLegacyDataRollsBackTheWholeSchemaChange() throws Exception {
        legacyBank(6);
        assertThrows(StorageException.class, repository::loadAll);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM pragma_table_info('questions')")) {
            assertTrue(rows.next());
            assertEquals(8, rows.getInt(1));
        }
    }

    @Test
    void staleSourcesAndTopicsInvalidateBothEditAndDeleteEvenWithMatchingReadiness() {
        var original = new Question(1, "Q", options, 1, Difficulty.EASY, TopicId.REVIEWS, refs);
        repository.initializeIfFirstRun(List.of(original));
        var impact = QuestionBankImpact.from(List.of(original));
        var preview = new QuestionBankImpact.Preview(impact, impact);
        var changed = new Question(1, "Q", options, 1, Difficulty.EASY, TopicId.REVIEWS, refs.reversed());
        repository.replaceQuestion(original, changed, preview);
        assertThrows(IllegalArgumentException.class, () -> repository.replaceQuestion(original, original, preview));
        assertThrows(IllegalArgumentException.class, () -> repository.removeQuestion(original));
        assertEquals(refs.reversed(), repository.loadAll().getFirst().getSources());
        var reclassified = new Question(1, "Q", options, 1, Difficulty.EASY, TopicId.UI_DESIGN, refs.reversed());
        repository.replaceQuestion(changed, reclassified);
        assertThrows(IllegalArgumentException.class, () -> repository.replaceQuestion(changed, original));
        assertThrows(IllegalArgumentException.class, () -> repository.removeQuestion(changed));
        repository.removeQuestion(reclassified);
        assertTrue(repository.loadAll().isEmpty());
    }

    @Test
    void batchSaveAndFailedReadinessCheckPreserveTheSourceList() {
        repository.initializeIfFirstRun(List.of());
        var q = new Question(1, "Q", options, 1, Difficulty.EASY, TopicId.REVIEWS, refs);
        repository.saveAll(List.of(q));
        var before = QuestionBankImpact.from(List.of(q));
        assertThrows(IllegalArgumentException.class, () -> repository.removeQuestion(q,
                new QuestionBankImpact.Preview(before, before)));
        assertEquals(refs, repository.loadAll().getFirst().getSources());
        assertThrows(IllegalArgumentException.class, () -> repository.insertDraft("Q", options,
                1, Difficulty.HARD, TopicId.UNCLASSIFIED, List.of()));
    }

    @Test
    void concurrentClassifiedInsertsUseDistinctIdsAcrossInstances() throws Exception {
        legacyBank(1);
        try (var workers = Executors.newFixedThreadPool(4)) {
            var jobs = IntStream.range(0, 12).mapToObj(i -> workers.submit(() ->
                    new SqliteQuestionRepository(database).insertDraft("Q" + i, options, 2,
                            Difficulty.HARD, TopicId.REVIEWS, refs))).toList();
            for (var job : jobs) job.get();
        }
        var bank = repository.loadAll();
        assertEquals(13, bank.stream().map(Question::getId).distinct().count());
        assertEquals(12, bank.stream().filter(q -> q.getSources().equals(refs)).count());
    }
}
