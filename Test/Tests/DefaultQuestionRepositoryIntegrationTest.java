
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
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
import Model.Question;
import Model.QuestionAdminService;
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

        public static void main(String[] args) {

            DefaultQuestionRepository repository =
                    DefaultQuestionRepository.getInstance();

            switch (args[0]) {

                case "initialize" ->
                        verifyInitialQuestions(repository);

                case "modify" ->
                        modifyQuestions(repository);

                case "verifyChanges" ->
                        verifyPersistedChanges(repository);

                case "rejectInvalidDatabase" ->
                        verifyInvalidDatabase(repository);

                default -> throw new IllegalArgumentException(
                        "Unknown scenario: " + args[0]);
            }
        }

        private static void verifyInitialQuestions(
                DefaultQuestionRepository repository) {

            List<Question> questions = repository.loadAll();

            require(
                    questions.size() == 40,
                    "Expected 40 initial questions.");

            Set<Integer> expectedIds = new HashSet<>();

            for (int id = 1; id <= 40; id++) {
                expectedIds.add(id);
            }

            Set<Integer> actualIds = questions.stream()
                    .map(Question::getId)
                    .collect(Collectors.toSet());

            require(
                    expectedIds.equals(actualIds),
                    "Question IDs must be unique and complete.");

            for (Difficulty difficulty : Difficulty.values()) {

                require(
                        questions.stream().anyMatch(
                                q -> q.getDifficulty() == difficulty),
                        "Missing difficulty: " + difficulty);
            }
        }

        private static void modifyQuestions(
                DefaultQuestionRepository repository) {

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
                    new QuestionAdminService(repository, auth);

            try {

                service.addQuestion(
                        session,
                        new Question(
                                41,
                                "New integration question",
                                List.of("A", "B", "C", "D"),
                                1,
                                Difficulty.EASY));

                service.updateQuestion(
                        session,
                        new Question(
                                2,
                                "Updated integration question",
                                List.of("First", "Second",
                                        "Third", "Fourth"),
                                2,
                                Difficulty.HARD));

                service.deleteQuestion(session, 1);

                verifyPersistedChanges(repository);

            } finally {

                auth.logout(session);
            }
        }

        private static void verifyPersistedChanges(
                DefaultQuestionRepository repository) {

            List<Question> questions = repository.loadAll();

            require(
                    questions.size() == 40,
                    "Unexpected number of persisted questions.");

            require(
                    questions.stream().noneMatch(
                            question -> question.getId() == 1),
                    "Deleted question was restored.");

            Question updated = questions.stream()
                    .filter(question -> question.getId() == 2)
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

            Question added = questions.stream()
                    .filter(question -> question.getId() == 41)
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
