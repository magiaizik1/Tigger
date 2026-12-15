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
        assertEquals(3, service.nextQuestionId(session));
        service.addQuestion(session, question(3));
        assertEquals(1, repository.writes);
        assertEquals(List.of(1, 2, 3), repository.data.stream().map(Question::getId).toList());
    }
    @Test void duplicateIdRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.addQuestion(session, question(2)));
        assertEquals(0, repository.writes);
        assertEquals(2, repository.data.size());
    }
    @Test void updateKeepsIdAndReplacesContent() {
        Question updated = new Question(2, "Updated", List.of("A","B","C","D"), 3, Difficulty.HARD);
        service.updateQuestion(session, updated);
        assertSame(updated, repository.data.get(1));
        assertEquals(1, repository.data.get(0).getId());
        assertEquals(1, repository.writes);
    }
    @Test void updateMissingIdRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.updateQuestion(session, question(99)));
        assertEquals(0, repository.writes);
    }
    @Test void deleteExistingQuestionPersists() {
        service.deleteQuestion(session, 2);
        assertEquals(1, repository.writes);
        assertEquals(List.of(1), repository.data.stream().map(Question::getId).toList());
    }
    @Test void deleteMissingIdRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.deleteQuestion(session, 99));
        assertEquals(0, repository.writes);
        assertEquals(2, repository.data.size());
    }
    @Test void revokedSessionCannotMutate() {
        auth.logout(session);
        assertThrows(SecurityException.class, () -> service.addQuestion(session, question(3)));
        assertThrows(SecurityException.class, () -> service.updateQuestion(session, question(1)));
        assertThrows(SecurityException.class, () -> service.deleteQuestion(session, 1));
        assertEquals(0, repository.reads);
        assertEquals(0, repository.writes);
    }
    @Test void failedSaveDoesNotChangeData() {
        List<Question> original = repository.data;
        repository.failSave = true;
        assertThrows(StorageException.class, () -> service.deleteQuestion(session, 2));
        assertSame(original, repository.data);
        assertEquals(0, repository.writes);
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
}
