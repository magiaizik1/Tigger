package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import Model.Board;
import Model.BoardGenerator;
import Model.Difficulty;
import Model.Question;
import Model.QuestionAnswerResult;
import Model.QuestionRepository;
import Model.QuestionService;
import Model.StorageException;
import java.util.concurrent.atomic.AtomicInteger;

/** Requirement-based tests for question selection, answers and game readiness. */
class QuestionServiceTest {

    private static Question question(int id, Difficulty level, int correctAnswer) {
        return new Question(id, "Question " + id,
                List.of("Option A", "Option B", "Option C", "Option D"),
                correctAnswer, level);
    }

    private static List<Question> bank(int perLevel) {
        List<Question> result = new ArrayList<>();
        int id = 1;
        for (Difficulty level : Difficulty.values()) {
            for (int i = 0; i < perLevel; i++) {
                result.add(question(id++, level, i % 4));
            }
        }
        return result;
    }

    private static QuestionRepository repository(List<Question> data) {
        return new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.copyOf(data); }
            @Override public void saveAll(List<Question> questions) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static QuestionService service(List<Question> bank) {
        return new QuestionService(repository(bank), new Random(7));
    }

    @Test
    void correctAndIncorrectAnswersProduceRequiredSignedMovementForAllLevels() {
        EnumMap<Difficulty, Integer> steps = new EnumMap<>(Difficulty.class);
        steps.put(Difficulty.EASY, 1);
        steps.put(Difficulty.MEDIUM, 2);
        steps.put(Difficulty.HARD, 3);
        QuestionService service = service(bank(10));
        int id = 100;
        for (Difficulty level : Difficulty.values()) {
            for (int correctIndex = 0; correctIndex < 4; correctIndex++) {
                Question question = question(id++, level, correctIndex);
                QuestionAnswerResult correct = service.checkAnswer(question, correctIndex);
                assertTrue(correct.isCorrect(), level + " / answer " + correctIndex);
                assertEquals(steps.get(level), correct.getMovementDelta());
                for (int wrongIndex = 0; wrongIndex < 4; wrongIndex++) {
                    if (wrongIndex == correctIndex) continue;
                    QuestionAnswerResult incorrect = service.checkAnswer(question, wrongIndex);
                    assertFalse(incorrect.isCorrect(), level + " / answer " + wrongIndex);
                    assertEquals(-steps.get(level), incorrect.getMovementDelta());
                }
            }
        }
    }

    @Test
    void questionSelectionNeverReturnsAnotherDifficultyOrChangesTheQuestion() {
        List<Question> data = bank(10);
        QuestionService service = service(data);
        for (Difficulty level : Difficulty.values()) {
            for (int attempt = 0; attempt < 100; attempt++) {
                Question selected = service.selectQuestion(level).orElseThrow();
                assertEquals(level, selected.getDifficulty());
                assertTrue(data.contains(selected));
            }
        }
        assertEquals(30, data.size());
    }

    @Test
    void selectionCanReachEveryQuestionAtARequestedLevel() {

        List<Question> data = bank(10);

        for (Difficulty level : Difficulty.values()) {

            List<Question> candidates = data.stream()
                    .filter(question ->
                            question.getDifficulty() == level)
                    .toList();

            for (int index = 0;
                    index < candidates.size();
                    index++) {

                final int selectedIndex = index;

                Random controlledRandom = new Random() {

                    private static final long serialVersionUID = 1L;

                    @Override
                    public int nextInt(int bound) {

                        assertEquals(candidates.size(), bound);

                        return selectedIndex;
                    }
                };

                QuestionService service = new QuestionService(
                        repository(data), controlledRandom);

                Question selected = service.selectQuestion(level)
                        .orElseThrow();

                assertSame(candidates.get(index), selected);

                assertEquals(level, selected.getDifficulty());
            }
        }
    }

    @Test
    void missingLevelReturnsEmptyAndNeverFallsBackToAnotherLevel() {
        QuestionService service = service(List.of(question(1, Difficulty.EASY, 0)));
        assertTrue(service.selectQuestion(Difficulty.MEDIUM).isEmpty());
        assertTrue(service.selectQuestion(Difficulty.HARD).isEmpty());
        assertTrue(service.selectQuestion(Difficulty.EASY).isPresent());
    }

    @Test
    void rejectsInvalidAnswerIndexesInsteadOfTreatingThemAsWrongAnswers() {
        QuestionService service = service(bank(10));
        Question question = question(1, Difficulty.MEDIUM, 2);
        for (int index : new int[]{-1, 4, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class,
                    () -> service.checkAnswer(question, index));
        }
    }

    @Test
    void validatesDependenciesAndInvalidArguments() {

        assertThrows(NullPointerException.class,
                () -> new QuestionService(null, new Random()));

        assertThrows(NullPointerException.class,
                () -> new QuestionService(
                        repository(bank(10)), null));

        QuestionService service = service(bank(10));

        assertThrows(NullPointerException.class,
                () -> service.selectQuestion(null));

        assertThrows(NullPointerException.class,
                () -> service.checkAnswer(null, 0));

        assertThrows(NullPointerException.class,
                () -> service.calculateMovementDelta(null, true));

        assertThrows(NullPointerException.class,
                () -> service.validateRepositoryForGame(
                        (Difficulty) null));

        assertThrows(NullPointerException.class,
                () -> service.validateRepositoryForGame(
                        (Board) null));
    }

    @Test
    void easyModeDoesNotRequireQuestionFileWhenNoQuestionSquaresExist() {
        QuestionRepository missingFile = new QuestionRepository() {
            @Override public List<Question> loadAll() {
                throw new StorageException("Question bank unavailable");
            }
            @Override public void saveAll(List<Question> questions) { throw new UnsupportedOperationException(); }
        };
        QuestionService service = new QuestionService(missingFile, new Random());
        assertDoesNotThrow(() -> service.validateRepositoryForGame(Difficulty.EASY));
        assertDoesNotThrow(() -> service.validateRepositoryForGame(
                new BoardGenerator(new Random(1)).createBoard(Difficulty.EASY)));
    }

    @Test
    void mediumAndHardRequireMinimumThirtyQuestionsAndAllRequiredLevels() {

        List<Question> twentyNine =
                new ArrayList<>(bank(10));

        twentyNine.remove(twentyNine.size() - 1);

        List<Question> thirty = bank(10);

        List<Question> thirtyOne =
                new ArrayList<>(bank(10));

        thirtyOne.add(question(31, Difficulty.EASY, 0));

        assertEquals(29, twentyNine.size());
        assertEquals(30, thirty.size());
        assertEquals(31, thirtyOne.size());

        for (Difficulty gameLevel :
                List.of(Difficulty.MEDIUM, Difficulty.HARD)) {

            assertThrows(StorageException.class,
                    () -> service(twentyNine)
                            .validateRepositoryForGame(gameLevel));

            assertDoesNotThrow(
                    () -> service(thirty)
                            .validateRepositoryForGame(gameLevel));

            assertDoesNotThrow(
                    () -> service(thirtyOne)
                            .validateRepositoryForGame(gameLevel));

            List<Question> thirtyWithoutHard =
                    new ArrayList<>();

            for (int i = 0; i < 15; i++) {

                thirtyWithoutHard.add(
                        question(i + 1, Difficulty.EASY, 0));

                thirtyWithoutHard.add(
                        question(i + 16, Difficulty.MEDIUM, 1));
            }

            assertThrows(StorageException.class,
                    () -> service(thirtyWithoutHard)
                            .validateRepositoryForGame(gameLevel),
                    "A large bank cannot compensate for an absent required level");
        }
    }

    @Test
    void aGameWithThirtyQuestionsIsAcceptedAtTheExactBoundary() {
        assertDoesNotThrow(() -> service(bank(10)).validateRepositoryForGame(Difficulty.MEDIUM));
        assertDoesNotThrow(() -> service(bank(10)).validateRepositoryForGame(Difficulty.HARD));
    }

    @Test
    void generatedBoardValidationUsesItsActualQuestionSquares() {
        List<Question> complete = bank(10);
        for (Difficulty gameLevel : Difficulty.values()) {
            Board board = new BoardGenerator(new Random(11)).createBoard(gameLevel);
            assertDoesNotThrow(() -> service(complete).validateRepositoryForGame(board));
        }
    }

    @Test
    void storageFailureIsNotSilentlyConvertedIntoMissingQuestion() {
        QuestionRepository broken = new QuestionRepository() {
            @Override public List<Question> loadAll() { throw new StorageException("Unreadable bank"); }
            @Override public void saveAll(List<Question> questions) { throw new UnsupportedOperationException(); }
        };
        QuestionService service = new QuestionService(broken, new Random());
        assertThrows(StorageException.class, () -> service.selectQuestion(Difficulty.HARD));
        assertThrows(StorageException.class, () -> service.validateRepositoryForGame(Difficulty.HARD));
    }
    @Test
    void gameSnapshotIsImmutable() {
        List<Question> data = bank(10);
        QuestionService service = service(data);

        Board board = new BoardGenerator(new Random(11))
                .createBoard(Difficulty.HARD);

        List<Question> snapshot =
                service.loadValidatedQuestionsForGame(board);

        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.clear());

        List<Question> mutableSnapshot = new ArrayList<>(snapshot);
        service.setGameQuestions(mutableSnapshot);

        mutableSnapshot.clear();
        data.clear();

        for (Difficulty level : Difficulty.values()) {
            Question selected = service.selectQuestion(level)
                    .orElseThrow();

            assertEquals(level, selected.getDifficulty());
            assertTrue(snapshot.contains(selected));
        }
    }

    @Test
    void activeGameSelectsQuestionsWithoutRepositoryAccess() {
        List<Question> data = bank(10);
        AtomicInteger loadCount = new AtomicInteger();

        QuestionRepository trackedRepository = new QuestionRepository() {
            @Override
            public List<Question> loadAll() {
                if (loadCount.incrementAndGet() > 1) {
                    throw new StorageException(
                            "Repository accessed during active game");
                }

                return List.copyOf(data);
            }

            @Override
            public void saveAll(List<Question> questions) {
                throw new UnsupportedOperationException();
            }
        };

        QuestionService service =
                new QuestionService(trackedRepository, new Random(7));

        Board board = new BoardGenerator(new Random(11))
                .createBoard(Difficulty.HARD);

        service.setGameQuestions(
                service.loadValidatedQuestionsForGame(board));

        for (Difficulty level : Difficulty.values()) {
            for (int attempt = 0; attempt < 10; attempt++) {
                Question selected = service.selectQuestion(level)
                        .orElseThrow();

                assertEquals(level, selected.getDifficulty());
            }
        }

        assertEquals(1, loadCount.get());
    }

    @Test
    void newGameLoadsUpdatedQuestions() {
        List<Question> data = bank(10);
        QuestionService service = service(data);

        Board board = new BoardGenerator(new Random(11))
                .createBoard(Difficulty.HARD);

        List<Question> firstSnapshot =
                service.loadValidatedQuestionsForGame(board);

        service.setGameQuestions(firstSnapshot);

        List<Question> updatedQuestions = new ArrayList<>();

        int id = 100;

        for (Difficulty level : Difficulty.values()) {
            for (int i = 0; i < 10; i++) {
                updatedQuestions.add(question(id++, level, i % 4));
            }
        }

        data.clear();
        data.addAll(updatedQuestions);

        for (Difficulty level : Difficulty.values()) {
            Question selected = service.selectQuestion(level)
                    .orElseThrow();

            assertTrue(firstSnapshot.contains(selected));
            assertFalse(updatedQuestions.contains(selected));
        }

        service.clearGameQuestions();

        List<Question> secondSnapshot =
                service.loadValidatedQuestionsForGame(board);

        service.setGameQuestions(secondSnapshot);

        assertEquals(updatedQuestions, secondSnapshot);

        for (Difficulty level : Difficulty.values()) {
            Question selected = service.selectQuestion(level)
                    .orElseThrow();

            assertTrue(updatedQuestions.contains(selected));
            assertFalse(firstSnapshot.contains(selected));
        }
    }

    @Test
    void clearingGameSnapshotRestoresRepositorySelection() {
        List<Question> data = bank(10);
        QuestionService service = service(data);

        Board board = new BoardGenerator(new Random(11))
                .createBoard(Difficulty.HARD);

        service.setGameQuestions(
                service.loadValidatedQuestionsForGame(board));

        Question updatedQuestion =
                question(100, Difficulty.EASY, 0);

        data.clear();
        data.add(updatedQuestion);

        Question selectedDuringGame =
                service.selectQuestion(Difficulty.EASY)
                        .orElseThrow();

        assertNotEquals(100, selectedDuringGame.getId());

        service.clearGameQuestions();

        Question selectedAfterGame =
                service.selectQuestion(Difficulty.EASY)
                        .orElseThrow();

        assertSame(updatedQuestion, selectedAfterGame);
        assertTrue(service.selectQuestion(Difficulty.HARD).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 29, 30, 31, 39, 40, 42, 43, 100, 1000})
    void validatesBankSizesAcrossModes(int n) {
        // FR-29: thirty is the runtime minimum, independently of the seed size.
        for (Difficulty missing : new Difficulty[] {null, Difficulty.EASY,
                Difficulty.MEDIUM, Difficulty.HARD}) {
            List<Difficulty> levels = new ArrayList<>(List.of(Difficulty.values()));
            if (missing != null) levels.remove(missing);
            List<Question> data = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                // Ensure coverage when possible, then deliberately skew the distribution.
                Difficulty level = levels.get(i < levels.size() ? i : 0);
                data.add(question(i + 1, level, i % 4));
            }
            AtomicInteger reads = new AtomicInteger();
            QuestionService checked = new QuestionService(new QuestionRepository() {
                @Override public List<Question> loadAll() {
                    reads.incrementAndGet();
                    return List.copyOf(data);
                }
                @Override public void saveAll(List<Question> questions) {
                    throw new AssertionError("Validation must not write the bank");
                }
            }, new Random(7));
            for (Difficulty mode : Difficulty.values()) {
                Board board = TestBoards.create(mode);
                String context = "size=" + n + ", missing=" + missing + ", mode=" + mode;
                reads.set(0);
                if (mode == Difficulty.EASY) {
                    assertDoesNotThrow(() -> checked.validateRepositoryForGame(mode), context);
                    assertEquals(List.of(), checked.loadValidatedQuestionsForGame(board), context);
                    assertEquals(0, reads.get(), context);
                } else if (n >= 30 && missing == null) {
                    assertDoesNotThrow(() -> checked.validateRepositoryForGame(mode), context);
                    assertEquals(data, checked.loadValidatedQuestionsForGame(board), context);
                    assertEquals(2, reads.get(), context);
                } else {
                    assertThrows(StorageException.class,
                            () -> checked.validateRepositoryForGame(mode), context);
                    assertThrows(StorageException.class,
                            () -> checked.loadValidatedQuestionsForGame(board), context);
                    assertEquals(2, reads.get(), context);
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Difficulty.class, names = {"MEDIUM", "HARD"})
    void questionBoardsRequireEveryLevelEvenAtTheMinimumSize(Difficulty mode) {
        // A valid board freezes its squares and distributes questions equally.
        // Vary the repository, not the generated board, to isolate each missing level.
        Board board = TestBoards.create(mode);
        List<Question> complete = bank(10);
        assertEquals(complete, service(complete).loadValidatedQuestionsForGame(board));
        assertThrows(StorageException.class,
                () -> service(complete.subList(0, 29)).validateRepositoryForGame(board));

        for (Difficulty missing : Difficulty.values()) {
            Difficulty substitute = missing == Difficulty.EASY ? Difficulty.HARD : Difficulty.EASY;
            List<Question> incomplete = complete.stream()
                    .map(q -> q.getDifficulty() == missing
                            ? question(q.getId(), substitute, q.getCorrectOptionIndex()) : q)
                    .toList();
            assertEquals(30, incomplete.size());
            StorageException failure = assertThrows(StorageException.class,
                    () -> service(incomplete).validateRepositoryForGame(board));
            assertTrue(failure.getMessage().contains(missing.name()), failure::getMessage);
        }
    }
}
