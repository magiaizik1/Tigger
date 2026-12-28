package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

import Model.DefaultQuestionRepository;
import Model.AchievementService;
import Model.CourseCorpus;
import Model.FileQuestionRepository;
import Model.LearningAnalyticsService;
import Model.OfflineTutorProvider;
import Model.PracticeSession;
import Model.Difficulty;
import Model.Question;
import Model.SqliteQuestionRepository;
import Model.TopicId;
import Model.LearningContracts.SourceRef;

class DefaultQuestionMetadataTest {
    @TempDir Path home;
    private static final List<String> OPTIONS = List.of("A", "B", "C", "D");
    private static final List<SourceRef> REFS = List.of(new SourceRef("fixture.pdf", 2, "Topic"));

    // Isolate the singleton and place a synthetic TSV ahead of the real classpath.
    private void runWithSeed(String seed, String action) throws Exception {
        Path resources = Files.createDirectories(home.resolve("resources"));
        Files.createDirectories(resources.resolve("Model"));
        Files.writeString(resources.resolve("Model/questions.tsv"), seed);
        String java = File.separatorChar == '\\' ? "java.exe" : "java";
        var output = home.resolve("probe.log");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", java).toString(),
                "-Duser.home=" + home, "-cp", resources + File.pathSeparator + System.getProperty("java.class.path"),
                Probe.class.getName(), action).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), Files.readString(output));
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    public static class Probe {
        public static void main(String[] args) {
            var repository = DefaultQuestionRepository.getInstance();
            repository.loadAll();
            if (args[0].equals("add")) {
                repository.insertDraft("Added", OPTIONS, 0, Difficulty.MEDIUM, TopicId.UI_DESIGN, REFS);
            }
        }
    }

    private SqliteQuestionRepository database() {
        return new SqliteQuestionRepository(home.resolve(".tigger/questions.db"));
    }

    private String row(int id) {
        return id + "\tEASY\t1\tQ\tA\tB\tC\tD\tREVIEWS\tfixture.pdf:2:Topic\n";
    }

    @Test
    void freshBankAndNewDraftRetainMetadataAfterRestart() throws Exception {
        runWithSeed(row(1), "add");
        runWithSeed(row(1), "load");
        var bank = database().loadAll();
        assertEquals(List.of(TopicId.REVIEWS, TopicId.UI_DESIGN), bank.stream().map(Question::getTopic).toList());
        assertTrue(bank.stream().allMatch(q -> q.getSources().equals(REFS)));
    }

    @Test
    void onlyExactLegacyMatchesAreEnrichedAndDeletedRowsStayDeleted() throws Exception {
        database().initializeIfFirstRun(List.of(
                new Question(1, "Q", OPTIONS, 1, Difficulty.EASY),
                new Question(2, "Edited", OPTIONS, 1, Difficulty.EASY),
                new Question(3, "Q", OPTIONS.reversed(), 1, Difficulty.EASY),
                new Question(4, "Q", OPTIONS, 2, Difficulty.EASY),
                new Question(5, "Q", OPTIONS, 1, Difficulty.HARD),
                new Question(6, "Q", OPTIONS, 1, Difficulty.EASY, TopicId.UI_DESIGN, REFS)));
        runWithSeed(row(1) + row(2) + row(3) + row(4) + row(5) + row(6) + row(7), "load");
        var bank = database().loadAll();
        assertEquals(6, bank.size());
        assertEquals(TopicId.REVIEWS, bank.getFirst().getTopic());
        assertEquals(REFS, bank.getFirst().getSources());
        assertTrue(bank.subList(1, 5).stream().allMatch(q -> q.getTopic() == TopicId.UNCLASSIFIED));
        assertEquals("Edited", bank.get(1).getText());
        assertEquals(TopicId.UI_DESIGN, bank.getLast().getTopic());
    }

    @Test
    void damagedPackagedSeedDoesNotDisableAnExistingBank() throws Exception {
        database().initializeIfFirstRun(List.of(new Question(1, "Existing", OPTIONS, 1, Difficulty.EASY)));
        runWithSeed("broken row", "load");
        assertEquals("Existing", database().loadAll().getFirst().getText());
    }

    private static final String PREVIOUS = """
            22\tHARD\t1\tDiscount rules must be selectable per order without subclassing Order. New rules should not require editing its calculation method. Which design fits?\tStore one global discount in a Singleton\tDelegate to a Strategy supplied for each order\tWrap all rules in a Facade with a fixed switch\tClone the order using Prototype before pricing
            28\tHARD\t3\tA changed requirement affects several modules. The team must identify linked tests and spot requirements with no tests. Which record supports both tasks?\tA list of commits ordered by date\tA summary of total branch coverage\tA dependency graph of modules alone\tA matrix linking requirement IDs to modules and test cases
            42\tHARD\t2\tA question bank update fails after some rows have been written. Which design best preserves the previously saved valid bank?\tIgnore the failure and display a success message\tCommit each row separately and retry only the failed row\tPerform the entire update in one transaction and roll it back on failure\tDelete the existing bank and rebuild it from default questions
            """;

    private String bundledSeed() throws Exception {
        try (var stream = Model.Question.class.getResourceAsStream("questions.tsv")) {
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @Test
    void upgradesAllThreeOriginalsWithVerifiedExplanationsAcrossRestarts() throws Exception {
        String current = bundledSeed();
        runWithSeed(PREVIOUS, "load");
        runWithSeed(current, "load");
        runWithSeed(current, "load");
        var bank = database().loadAll();
        assertEquals(List.of(22, 28, 42), bank.stream().map(Question::getId).toList());
        var corpus = Model.CourseCorpus.loadBundled();
        for (var q : bank) {
            assertNotEquals(TopicId.UNCLASSIFIED, q.getTopic());
            assertFalse(q.getSources().isEmpty());
            assertTrue(corpus.explanationFor(q).isPresent());
        }
    }

    @Test
    void replacementsRespectEditedOptionsAnswersAndMetadata() throws Exception {
        runWithSeed(PREVIOUS, "load");
        var db = database();
        var old = db.loadAll();
        var a = old.get(0);
        var b = old.get(1);
        var c = old.get(2);
        db.replaceQuestion(a, new Question(22, a.getText(), a.getOptions().reversed(), 1, Difficulty.HARD));
        db.replaceQuestion(b, new Question(28, b.getText(), b.getOptions(), 0, Difficulty.HARD));
        db.replaceQuestion(c, new Question(42, c.getText(), c.getOptions(), 2, Difficulty.HARD, TopicId.REVIEWS, REFS));
        runWithSeed(bundledSeed(), "load");
        var bank = db.loadAll();
        assertEquals(a.getOptions().reversed(), bank.get(0).getOptions());
        assertEquals(0, bank.get(1).getCorrectOptionIndex());
        assertEquals(c.getText(), bank.get(2).getText());
        assertEquals(REFS, bank.get(2).getSources());
    }

    /** Full released TSV fixtures, independent of the compact production variant list. */
    private List<Question> createLegacyDatabase(String revision) throws Exception {
        String name = "fixtures/legacy-questions/" + revision + ".tsv";
        Path snapshot = home.resolve("legacy.tsv");
        try (var stream = getClass().getResourceAsStream(name)) {
            assertNotNull(stream, name);
            Files.writeString(snapshot, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        List<Question> old = new FileQuestionRepository(snapshot).loadAll();
        Path storage = Files.createDirectories(home.resolve(".tigger"));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + storage.resolve("questions.db"));
             var schema = connection.createStatement()) {
            schema.executeUpdate("""
                    CREATE TABLE questions (id INTEGER PRIMARY KEY, difficulty TEXT, text TEXT,
                        option0 TEXT, option1 TEXT, option2 TEXT, option3 TEXT, correct_index INTEGER)
                    """);
            try (var insert = connection.prepareStatement("INSERT INTO questions VALUES (?,?,?,?,?,?,?,?)")) {
                for (Question q : old) {
                    insert.setInt(1, q.getId());
                    insert.setString(2, q.getDifficulty().name());
                    insert.setString(3, q.getText());
                    for (int i = 0; i < 4; i++) insert.setString(i + 4, q.getOptions().get(i));
                    insert.setInt(8, q.getCorrectOptionIndex());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
        Files.createFile(storage.resolve("questions.initialized"));
        return old;
    }

    private void assertUpgradedBank(List<Question> original) {
        Map<Integer, Question> current = new FileQuestionRepository().loadAll().stream()
                .collect(Collectors.toMap(Question::getId, q -> q));
        var bank = database().loadAll();
        // Existing IDs only: a missing ID may have been intentionally deleted.
        assertEquals(original.stream().map(Question::getId).sorted().toList(),
                bank.stream().map(Question::getId).sorted().toList());
        var corpus = CourseCorpus.loadBundled();
        for (Question actual : bank) {
            Question expected = current.get(actual.getId());
            assertNotNull(expected);
            assertAll("question " + actual.getId(),
                    () -> assertEquals(expected.getText(), actual.getText()),
                    () -> assertEquals(expected.getOptions(), actual.getOptions()),
                    () -> assertEquals(expected.getCorrectOptionIndex(), actual.getCorrectOptionIndex()),
                    () -> assertEquals(expected.getDifficulty(), actual.getDifficulty()),
                    () -> assertEquals(expected.getTopic(), actual.getTopic()),
                    () -> assertEquals(expected.getSources(), actual.getSources()),
                    () -> assertTrue(corpus.explanationFor(actual).isPresent()));
        }
    }

    @ParameterizedTest(name = "migrates released seed {0}")
    @ValueSource(strings = {"08c5d0d", "796cafb", "717b2db", "815e1df", "08f03fe"})
    void historicalBanksBecomeUsableInFilteredPracticeAndStayStableAfterRestart(String revision) throws Exception {
        List<Question> original = createLegacyDatabase(revision);
        runWithSeed(bundledSeed(), "load");
        assertUpgradedBank(original);
        Path learningDb = home.resolve("learning.sqlite");
        var analytics = new LearningAnalyticsService(learningDb);
        var achievements = new AchievementService(learningDb, Clock.systemUTC());
        var medium = new PracticeSession(UUID.randomUUID(),
                List.of(TopicId.WHITE_BLACK_TESTING, TopicId.UI_DESIGN, TopicId.SOFTWARE_EVOLUTION),
                Difficulty.MEDIUM, 5, database(), new Random(1), analytics, achievements).snapshot();
        assertEquals(1, medium.total());
        assertFalse(medium.finished());
        var hard = new PracticeSession(UUID.randomUUID(), List.of(TopicId.WHITE_BLACK_TESTING),
                Difficulty.HARD, 5, database(), new Random(1), analytics, achievements).snapshot();
        assertEquals(revision.equals("08c5d0d") ? 2 : 3, hard.total());
        assertFalse(hard.finished());
        var anyEasy = new PracticeSession(UUID.randomUUID(), List.of(), Difficulty.EASY, 5,
                database(), new Random(1), analytics, achievements).snapshot();
        assertEquals(5, anyEasy.total());
        runWithSeed(bundledSeed(), "load");
        assertUpgradedBank(original);
    }

    @Test
    void fullHistoricalMigrationPreservesEditedDeletedAndCustomQuestions() throws Exception {
        createLegacyDatabase("717b2db");
        var db = database();
        List<Question> original = db.loadAll();
        Question existing = original.stream().filter(q -> q.getId() == 23).findFirst().orElseThrow();
        var edited = new Question(existing.getId(), "Administrator's edited question",
                existing.getOptions(), existing.getCorrectOptionIndex(), existing.getDifficulty());
        db.replaceQuestion(existing, edited);
        Question removed = original.stream().filter(q -> q.getId() == 29).findFirst().orElseThrow();
        db.removeQuestion(removed);
        var custom = new Question(100, "Custom reviewed question", OPTIONS, 0, Difficulty.MEDIUM,
                TopicId.REVIEWS, REFS);
        db.insertQuestion(custom);

        for (int restart = 0; restart < 2; restart++) {
            runWithSeed(bundledSeed(), "load");
            Map<Integer, Question> bank = db.loadAll().stream().collect(Collectors.toMap(Question::getId, q -> q));
            assertEquals(original.size(), bank.size());
            assertFalse(bank.containsKey(29));
            assertEquals(edited.getText(), bank.get(23).getText());
            assertEquals(TopicId.UNCLASSIFIED, bank.get(23).getTopic());
            assertEquals(custom.getText(), bank.get(100).getText());
            assertEquals(REFS, bank.get(100).getSources());
            assertEquals(TopicId.WHITE_BLACK_TESTING, bank.get(38).getTopic());
            assertTrue(new OfflineTutorProvider(CourseCorpus.loadBundled()).reply(bank.get(38),
                    new Model.LearningContracts.TutorRequest(UUID.randomUUID(), UUID.randomUUID(), "Why?"),
                    List.of()).grounded());
        }
    }

}
