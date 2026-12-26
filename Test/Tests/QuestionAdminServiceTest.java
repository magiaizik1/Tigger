package Tests;

import Model.*;
import org.junit.jupiter.api.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static Tests.OfriTestSupport.*;

class QuestionAdminServiceTest {
    private AdminAuthService auth;
    private AdminSession session;
    private MemoryRepository repository;
    private QuestionAdminService service;

    @BeforeEach void setUp() throws Exception {
        auth = auth();
        session = auth.authenticate(TEST_PASSWORD.toCharArray()).orElseThrow();
        repository = new MemoryRepository();
        service = new QuestionAdminService(repository, auth);
    }
    @AfterEach void tearDown() { if (session != null) auth.logout(session); }

    @Test void reviewedEditSurvivesSqliteReinitializationWithAllSeedRows(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var db = dir.resolve("bank.db");
        var seed = new FileQuestionRepository().loadAll();
        var store = new SqliteQuestionRepository(db);
        store.initializeIfFirstRun(seed);
        var manager = new QuestionAdminService(store, auth, CourseCorpus.loadBundled().catalog());
        var before = manager.getQuestions(session);
        var original = before.stream().filter(q -> q.getId() == 19).findFirst().orElseThrow();
        var edited = new Question(19, "Where should a future Scrum change request be recorded?",
                original.getOptions(), original.getCorrectOptionIndex(), original.getDifficulty());
        // Wording alone does not change the bank size or difficulty coverage.
        manager.updateWithSources(session, original, edited, preview(before, before),
                original.getTopic(), original.getSources());

        var reopened = new SqliteQuestionRepository(db);
        reopened.initializeIfFirstRun(seed);
        var after = reopened.loadAll();
        assertEquals(42, after.size());
        for (var row : seed) {
            var saved = after.stream().filter(q -> q.getId() == row.getId()).findFirst().orElseThrow();
            assertEquals(fields(row.getId() == 19 ? edited : row), fields(saved));
            assertEquals(row.getTopic(), saved.getTopic());
            assertEquals(row.getSources(), saved.getSources());
        }
    }

    @Test void authorizedReadReturnsQuestions() {
        List<Question> result = service.getQuestions(session);
        assertEquals(List.of(1, 2), result.stream().map(Question::getId).toList());
        assertThrows(UnsupportedOperationException.class, () -> result.add(question(3)));
        assertEquals(0, repository.writes);
    }
    @Test void readWithoutSessionRejected() {
        assertThrows(SecurityException.class, () -> service.getQuestions(null));
        assertThrows(SecurityException.class, () -> service.nextQuestionId(null));
        assertEquals(0, repository.reads);
    }
    @Test void addNewQuestionPersistsOnce() {
        List<List<Object>> before = storedContents();
        service.addDraft(session, "New question", List.of("W", "X", "Y", "Z"), 2, Difficulty.HARD);
        List<Question> loaded = service.getQuestions(session);
        assertEquals(before.size() + 1, loaded.size());
        assertEquals(before, loaded.subList(0, before.size()).stream().map(QuestionAdminServiceTest::fields).toList());
        Question created = loaded.getLast();
        assertTrue(created.getId() > 0);
        assertEquals(loaded.size(), loaded.stream().map(Question::getId).distinct().count());
        assertEquals("New question", created.getText());
        assertEquals(List.of("W", "X", "Y", "Z"), created.getOptions());
        assertEquals(2, created.getCorrectOptionIndex());
        assertEquals(Difficulty.HARD, created.getDifficulty());
    }
    @Test void duplicateIdRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.addQuestion(session, question(2)));
        assertEquals(0, repository.writes);
        assertEquals(2, repository.data.size());
    }
    @Test void updateKeepsIdAndReplacesContent() {
        List<Question> before = service.getQuestions(session);
        Question original = before.get(1);
        Question updated = new Question(original.getId(), "Updated", List.of("A","B","C","D"), 3, Difficulty.HARD);
        service.updateQuestion(session, original, updated,
                preview(before, List.of(before.get(0), updated)));
        List<Question> loaded = service.getQuestions(session);
        assertEquals(List.of(fields(before.get(0)), fields(updated)),
                loaded.stream().map(QuestionAdminServiceTest::fields).toList());
    }
    @Test void updateMissingIdRejected() {
        List<Question> original = service.getQuestions(session);
        List<List<Object>> before = storedContents();
        Question absent = question(99);
        assertThrows(IllegalArgumentException.class, () ->
                service.updateQuestion(session, absent, absent, preview(original, original)));
        assertEquals(before, storedContents());
    }
    @Test void deleteExistingQuestionPersists() {
        List<Question> before = service.getQuestions(session);
        service.deleteQuestion(session, before.get(1), preview(before, List.of(before.get(0))));
        assertEquals(List.of(fields(before.get(0))),
                service.getQuestions(session).stream().map(QuestionAdminServiceTest::fields).toList());
    }
    @Test void deleteMissingIdRejected() {
        List<Question> original = service.getQuestions(session);
        List<List<Object>> before = storedContents();
        assertThrows(IllegalArgumentException.class, () ->
                service.deleteQuestion(session, question(99), preview(original, original)));
        assertEquals(before, storedContents());
    }

    @Test void failedSaveDoesNotChangeData() {
        List<Question> original = service.getQuestions(session);
        List<List<Object>> before = storedContents();
        repository.failSave = true;
        assertThrows(StorageException.class, () ->
                service.deleteQuestion(session, original.get(1), preview(original, List.of(original.get(0)))));
        assertEquals(before, service.getQuestions(session).stream().map(QuestionAdminServiceTest::fields).toList());
    }
    @Test void invalidIdOrNullRejectedBeforeStorage() {
        assertThrows(IllegalArgumentException.class, () -> service.addQuestion(session, null));
        assertThrows(IllegalArgumentException.class, () -> service.updateQuestion(session, null));
        assertThrows(IllegalArgumentException.class, () -> service.deleteQuestion(session, -1));
        assertEquals(0, repository.reads);
        assertEquals(0, repository.writes);
    }

    @Test void revokedSessionRejectsEveryAdminEntryPoint() {
        AdminSession revoked = session;
        // Prepare valid inputs while authorized; failures must be authorization failures.
        List<Question> original = List.copyOf(service.getQuestions(session));
        Question expected = original.get(0);
        Question replacement = new Question(expected.getId(), "Edited question",
                List.of("First", "Second", "Third", "Fourth"), 2, Difficulty.HARD);
        Question addition = question(service.nextQuestionId(session));
        List<Question> updated = new java.util.ArrayList<>(original);
        updated.set(0, replacement);
        List<Question> deleted = new java.util.ArrayList<>(original);
        deleted.remove(0);
        QuestionBankImpact before = QuestionBankImpact.from(original);
        var updatePreview = new QuestionBankImpact.Preview(before, QuestionBankImpact.from(updated));
        var deletePreview = new QuestionBankImpact.Preview(before, QuestionBankImpact.from(deleted));
        auth.logout(revoked);

        for (int phase = 0; phase < 2; phase++) {
            if (phase == 1) {
                session = auth.authenticate(TEST_PASSWORD.toCharArray()).orElseThrow();
                assertTrue(auth.isAuthorized(session));
                assertNotSame(revoked, session);
                assertEquals(original, service.getQuestions(session));
            }
            for (AdminSession denied : new AdminSession[] {revoked, null}) {
                assertFalse(auth.isAuthorized(denied));
                int reads = repository.reads;
                int writes = repository.writes;
                List<List<Object>> contents = storedContents();
                List<org.junit.jupiter.api.function.Executable> operations = List.of(
                        () -> service.getQuestions(denied),
                        () -> service.nextQuestionId(denied),
                        () -> service.addQuestion(denied, addition),
                        () -> service.addDraft(denied, "New draft", List.of("A", "B", "C", "D"),
                                1, Difficulty.EASY),
                        () -> service.updateQuestion(denied, replacement),
                        () -> service.deleteQuestion(denied, expected.getId()),
                        () -> service.updateQuestion(denied, expected, replacement),
                        () -> service.deleteQuestion(denied, expected),
                        () -> service.updateQuestion(denied, expected, replacement, updatePreview),
                        () -> service.deleteQuestion(denied, expected, deletePreview));
                String[] names = {"getQuestions", "nextQuestionId", "addQuestion", "addDraft",
                        "updateQuestion legacy", "deleteQuestion legacy", "updateQuestion expected",
                        "deleteQuestion expected", "updateQuestion preview", "deleteQuestion preview"};
                for (int index = 0; index < operations.size(); index++) {
                    String context = names[index] + ", phase=" + phase + ", null session=" + (denied == null);
                    assertThrows(SecurityException.class, operations.get(index), context);
                    assertEquals(reads, repository.reads, context);
                    assertEquals(writes, repository.writes, context);
                    assertEquals(contents, storedContents(), context);
                }
            }
        }
        assertEquals(original, service.getQuestions(session));
    }

    private List<List<Object>> storedContents() {
        return repository.data.stream()
                .map(q -> List.<Object>of(q.getId(), q.getText(), q.getOptions(),
                        q.getCorrectOptionIndex(), q.getDifficulty()))
                .toList();
    }

    private static QuestionBankImpact.Preview preview(List<Question> before, List<Question> after) {
        return new QuestionBankImpact.Preview(QuestionBankImpact.from(before), QuestionBankImpact.from(after));
    }

    private static List<Object> fields(Question q) {
        return List.of(q.getId(), q.getText(), q.getOptions(), q.getCorrectOptionIndex(), q.getDifficulty());
    }

    @Test void replacingAStaleQuestionDoesNotChangeAnyStoredContent() {
        List<Question> original = service.getQuestions(session);
        Question stale = original.getFirst();
        Question replacement = new Question(stale.getId(), "First edit",
                List.of("A", "B", "C", "D"), 3, Difficulty.MEDIUM);
        List<Question> edited = List.of(replacement, original.get(1));
        service.updateQuestion(session, stale, replacement, preview(original, edited));
        List<List<Object>> expected = storedContents();
        assertThrows(IllegalArgumentException.class, () -> service.updateQuestion(
                session, stale, new Question(stale.getId(), "Stale edit",
                        List.of("A", "B", "C", "D"), 1, Difficulty.EASY), preview(original, original)));
        assertEquals(expected, storedContents());
    }

}
