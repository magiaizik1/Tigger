package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.DefaultQuestionRepository;
import Model.Difficulty;
import Model.Question;
import Model.SqliteQuestionRepository;
import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;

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
        var corpus = Model.Bonus.CourseCorpus.loadBundled();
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
}
