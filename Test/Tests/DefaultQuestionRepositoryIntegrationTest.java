
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.AdminAuthConfig;
import Model.AdminAuthService;
import Model.AdminSession;
import Model.Board;
import Model.BoardGenerator;
import Model.DefaultQuestionRepository;
import Model.Difficulty;
import Model.FileQuestionRepository;
import Model.Question;
import Model.QuestionAdminService;
import Model.Bonus.CourseCorpus;
import Model.Bonus.TopicId;
import Model.QuestionService;
import Model.StorageException;

class DefaultQuestionRepositoryIntegrationTest {

    @TempDir
    Path temporaryHome;

    @Test
    void firstRunCreatesDatabaseAndInitializationMarker()
            throws Exception {

        runInSeparateProcess("initialize");

        assertTrue(Files.isRegularFile(databasePath()));
        assertTrue(Files.isRegularFile(markerPath()));
    }

    @Test
    void questionChangesPersistAcrossApplicationRestarts()
            throws Exception {

        runInSeparateProcess("initialize");

        runInSeparateProcess("modify");

        runInSeparateProcess("verifyChanges");

        assertTrue(Files.isRegularFile(databasePath()));
        assertTrue(Files.isRegularFile(markerPath()));
    }

    @Test
    void missingInitializedDatabaseIsNotRecreated()
            throws Exception {

        runInSeparateProcess("initialize");

        Files.delete(databasePath());

        assertTrue(Files.exists(markerPath()));
        assertFalse(Files.exists(databasePath()));

        runInSeparateProcess("rejectInvalidDatabase");

        assertFalse(Files.exists(databasePath()));
        assertTrue(Files.exists(markerPath()));
    }

    @Test
    void corruptedDatabaseIsRejectedAndNeverOverwritten()
            throws Exception {

        runInSeparateProcess("initialize");

        byte[] corruptedContent = {
                10, 20, 30, 40, 50, 60
        };

        Files.write(databasePath(), corruptedContent);

        runInSeparateProcess("rejectInvalidDatabase");

        assertArrayEquals(
                corruptedContent,
                Files.readAllBytes(databasePath()));

        assertTrue(Files.exists(markerPath()));
    }

    @Test
    void restartPreservesValidNonSeedSizes() throws Exception {
        runInSeparateProcess("initialize");
        runInSeparateProcess("saveThirty");
        runInSeparateProcess("verifyThirty");
        runInSeparateProcess("saveFortyThree");
        runInSeparateProcess("verifyFortyThree");
        assertTrue(Files.isRegularFile(databasePath()));
        assertTrue(Files.isRegularFile(markerPath()));
    }

    private Path databasePath() {

        return temporaryHome.resolve(".tigger")
                .resolve("questions.db");
    }

    private Path markerPath() {

        return temporaryHome.resolve(".tigger")
                .resolve("questions.initialized");
    }

    private void runInSeparateProcess(String scenario)
            throws Exception {

        boolean windows = System.getProperty("os.name")
                .toLowerCase(java.util.Locale.ROOT)
                .contains("win");

        Path javaExecutable = Path.of(
                System.getProperty("java.home"),
                "bin",
                windows ? "java.exe" : "java");

        Path output = temporaryHome.resolve(
                scenario + ".log");

        ProcessBuilder builder = new ProcessBuilder(
                javaExecutable.toString(),
                "-Duser.home=" + temporaryHome.toAbsolutePath(),
                "-cp",
                System.getProperty("java.class.path"),
                RepositoryProbe.class.getName(),
                scenario);

        builder.redirectErrorStream(true);
        builder.redirectOutput(output.toFile());

        Process process = builder.start();

        try {

            assertTrue(
                    process.waitFor(60, TimeUnit.SECONDS),
                    "Repository process exceeded its timeout.");

            assertEquals(
                    0,
                    process.exitValue(),
                    Files.readString(output));

        } finally {

            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
            }
        }
    }

    public static final class RepositoryProbe {

        public static void main(String[] args) throws IOException {

            DefaultQuestionRepository repository =
                    DefaultQuestionRepository.getInstance();

            switch (args[0]) {

                case "initialize" ->
                        verifyInitialQuestions(repository);

                case "modify" ->
                        modifyQuestions(repository);

                case "verifyChanges" ->
                        verifyPersistedChanges(repository);

                case "saveThirty" -> {
                    verifyInitialQuestions(repository);
                    repository.saveAll(customBank(30));
                    verifyCustomBank(repository, 30);
                }

                case "verifyThirty" ->
                        verifyCustomBank(repository, 30);

                case "saveFortyThree" -> {
                    verifyCustomBank(repository, 30);
                    repository.saveAll(customBank(43));
                    verifyCustomBank(repository, 43);
                }

                case "verifyFortyThree" ->
                        verifyCustomBank(repository, 43);

                case "rejectInvalidDatabase" ->
                        verifyInvalidDatabase(repository);

                default -> throw new IllegalArgumentException(
                        "Unknown scenario: " + args[0]);
            }
        }

        private static void verifyInitialQuestions(
                DefaultQuestionRepository repository) {

            List<Question> questions = repository.loadAll();

            List<Question> seedQuestions =
                    new FileQuestionRepository().loadAll();

            require(
                    questions.size() >= 40,
                    "Expected at least 40 initial questions.");

            require(
                    questions.size() == seedQuestions.size(),
                    "Database size must match the packaged question bank.");

            Set<Integer> expectedIds = seedQuestions.stream()
                    .map(Question::getId)
                    .collect(Collectors.toSet());

            Set<Integer> actualIds = questions.stream()
                    .map(Question::getId)
                    .collect(Collectors.toSet());

            require(
                    actualIds.size() == questions.size(),
                    "Question IDs must be unique.");

            require(
                    expectedIds.equals(actualIds),
                    "Database question IDs must match the TSV question bank.");

            require(questionContents(seedQuestions).equals(questionContents(questions)),
                    "Initial SQLite contents must match every packaged question field.");

            for (Difficulty difficulty : Difficulty.values()) {

                require(
                        questions.stream().anyMatch(
                                q -> q.getDifficulty() == difficulty),
                        "Missing difficulty: " + difficulty);
            }
        }

        private static List<List<Object>> questionContents(List<Question> questions) {
            return questions.stream()
                    .sorted(java.util.Comparator.comparingInt(Question::getId))
                    .map(q -> List.<Object>of(q.getId(), q.getText(), q.getOptions(),
                            q.getCorrectOptionIndex(), q.getDifficulty()))
                    .toList();
        }

        private static List<Question> customBank(int count) {
            List<Question> questions = new java.util.ArrayList<>();
            for (int index = 0; index < count; index++) {
                int id = 1001 + index * 2;
                // Preserve the first 30 rows except for an explicit edit when growing.
                boolean edited = count == 43 && index == 0;
                questions.add(new Question(id,
                        edited ? "Edited after restart" : "Custom question " + id,
                        edited ? List.of("One", "Two", "Three", "Four")
                                : List.of("A", "B", "C", "D"),
                        edited ? 3 : index % 4,
                        edited ? Difficulty.HARD : Difficulty.values()[index % 3]));
            }
            return questions;
        }

        private static void verifyCustomBank(DefaultQuestionRepository repository, int count) {
            List<Question> actual = repository.loadAll();
            List<List<Object>> expected = questionContents(customBank(count));
            require(expected.equals(questionContents(actual)),
                    "Restart changed IDs, count or stored fields for bank size " + count);
            QuestionService service = new QuestionService(repository, new Random(7));
            for (Difficulty difficulty : Difficulty.values()) {
                Board board = new BoardGenerator(new Random(7)).createBoard(difficulty);
                service.validateRepositoryForGame(difficulty);
                List<Question> loaded = service.loadValidatedQuestionsForGame(board);
                require(difficulty == Difficulty.EASY ? loaded.isEmpty()
                                : expected.equals(questionContents(loaded)),
                        "Unexpected game snapshot for " + difficulty + ", bank size " + count);
            }
        }

        private static Path verificationDataPath() {

            return Path.of(
                    System.getProperty("user.home"),
                    "repository-verification.txt");
        }

        private static void modifyQuestions(
                DefaultQuestionRepository repository)
                throws IOException {

            Path configuration = Path.of(
                    System.getProperty("user.home"),
                    ".tigger",
                    "admin.properties");

            AdminAuthConfig.initialize(
                    configuration,
                    "RepositoryTestPassword".toCharArray());

            AdminAuthService auth = AdminAuthConfig
                    .load(configuration)
                    .orElseThrow();

            AdminSession session = auth.authenticate(
                    "RepositoryTestPassword".toCharArray())
                    .orElseThrow();

            QuestionAdminService service =
                    new QuestionAdminService(repository, auth, CourseCorpus.loadBundled().catalog());

            try {

                List<Question> initialQuestions =
                        service.getQuestions(session);

                int initialCount = initialQuestions.size();

                require(
                        initialCount >= 40,
                        "Expected at least 40 initial questions.");

                int deletedId = initialQuestions.get(0).getId();
                int updatedId = initialQuestions.get(1).getId();
                int addedId = service.nextQuestionId(session);

                require(
                        initialQuestions.stream().noneMatch(
                                question -> question.getId() == addedId),
                        "The generated question ID must be available.");

                Files.write(
                        verificationDataPath(),
                        List.of(
                                Integer.toString(initialCount),
                                Integer.toString(deletedId),
                                Integer.toString(updatedId),
                                Integer.toString(addedId)));

                var catalog = service.topicCatalog().orElseThrow();
                service.addQuestion(
                        session,
                        new Question(
                                addedId,
                                "New integration question",
                                List.of("A", "B", "C", "D"),
                                1,
                                Difficulty.EASY, TopicId.REVIEWS,
                                List.of(catalog.sources(TopicId.REVIEWS).getFirst())));

                require(
                        repository.loadAll().size() == initialCount + 1,
                        "Adding a question must increase the count by one.");

                service.updateQuestion(
                        session,
                        new Question(
                                updatedId,
                                "Updated integration question",
                                List.of("First", "Second",
                                        "Third", "Fourth"),
                                2,
                                Difficulty.HARD, TopicId.WHITE_BLACK_TESTING,
                                List.of(catalog.sources(TopicId.WHITE_BLACK_TESTING).getFirst())));

                require(
                        repository.loadAll().size() == initialCount + 1,
                        "Updating a question must preserve the count.");

                service.deleteQuestion(session, deletedId);

                verifyPersistedChanges(repository);

            } finally {

                auth.logout(session);
            }
        }

        private static void verifyPersistedChanges(
                DefaultQuestionRepository repository)
                throws IOException {

            List<String> verificationData =
                    Files.readAllLines(verificationDataPath());

            int initialCount = Integer.parseInt(verificationData.get(0));
            int deletedId = Integer.parseInt(verificationData.get(1));
            int updatedId = Integer.parseInt(verificationData.get(2));
            int addedId = Integer.parseInt(verificationData.get(3));

            List<Question> questions = repository.loadAll();

            require(
                    questions.size() == initialCount,
                    "Question count must match the original count after CRUD operations.");

            require(
                    questions.stream().noneMatch(
                            question -> question.getId() == deletedId),
                    "Deleted question was restored.");

            Question updated = questions.stream()
                    .filter(question -> question.getId() == updatedId)
                    .findFirst()
                    .orElseThrow();

            require(
                    updated.getText().equals(
                            "Updated integration question"),
                    "Updated text was not persisted.");

            require(
                    updated.getDifficulty() == Difficulty.HARD,
                    "Updated difficulty was not persisted.");

            require(
                    updated.getCorrectOptionIndex() == 2,
                    "Updated answer index was not persisted.");

            require(
                    updated.getOptions().equals(
                            List.of("First", "Second",
                                    "Third", "Fourth")),
                    "Updated answer options were not persisted.");

            var sources = CourseCorpus.loadBundled().catalog().sources(TopicId.WHITE_BLACK_TESTING);
            require(updated.getTopic() == TopicId.WHITE_BLACK_TESTING
                            && updated.getSources().equals(List.of(sources.getFirst())),
                    "Updated topic and sources must survive a restart.");

            Question added = questions.stream()
                    .filter(question -> question.getId() == addedId)
                    .findFirst()
                    .orElseThrow();

            require(
                    added.getText().equals(
                            "New integration question"),
                    "Added question was not persisted.");

            require(
                    added.getDifficulty() == Difficulty.EASY,
                    "Added difficulty was not persisted.");

            require(
                    added.getCorrectOptionIndex() == 1,
                    "Added answer index was not persisted.");

            require(
                    added.getOptions().equals(
                            List.of("A", "B", "C", "D")),
                    "Added answer options were not persisted.");
        }

        private static void verifyInvalidDatabase(
                DefaultQuestionRepository repository) {

            expectStorageFailure(repository::loadAll);

            QuestionService service = new QuestionService(
                    repository, new Random(7));

            BoardGenerator generator =
                    new BoardGenerator(new Random(7));

            Board medium = generator.createBoard(
                    Difficulty.MEDIUM);

            Board hard = generator.createBoard(
                    Difficulty.HARD);

            Board easy = generator.createBoard(
                    Difficulty.EASY);

            expectStorageFailure(
                    () -> service.loadValidatedQuestionsForGame(
                            medium));

            expectStorageFailure(
                    () -> service.loadValidatedQuestionsForGame(
                            hard));

            require(
                    service.loadValidatedQuestionsForGame(easy)
                            .isEmpty(),
                    "EASY must remain available without questions.");
        }

        private static void expectStorageFailure(
                Runnable action) {

            try {

                action.run();

            } catch (StorageException expected) {

                return;
            }

            throw new AssertionError(
                    "Expected StorageException.");
        }

        private static void require(
                boolean condition,
                String message) {

            if (!condition) {
                throw new AssertionError(message);
            }
        }
    }
}
