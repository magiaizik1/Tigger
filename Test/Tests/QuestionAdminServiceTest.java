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
        assertThrows(IllegalArgumentException.class, () -> service.addQuestion(session, question(0)));
        assertThrows(IllegalArgumentException.class, () -> service.updateQuestion(session, null));
        assertThrows(IllegalArgumentException.class, () -> service.deleteQuestion(session, -1));
        assertEquals(0, repository.reads);
        assertEquals(0, repository.writes);
    }
}
