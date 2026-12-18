package Tests;

import Model.Difficulty;
import Model.Question;
import Model.SqliteQuestionRepository;
import Model.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QuestionWhitespaceRegressionTest {

    @TempDir
    Path directory;

    @Test
    void rejectsVisuallyBlankQuestionsAndOptions() {
        for (String blank : List.of("", " ", "\u00A0", "\u2003", "\u202F", "\t\u00A0",
                "\u200B", "\u200E", "\uFEFF", "\u0007", "\uFE0F", "\u034F", "\u2800", "\u0301")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Question(1, blank, List.of("A", "B", "C", "D"), 0, Difficulty.HARD));
            assertThrows(IllegalArgumentException.class,
                    () -> new Question(1, "Valid?", List.of("A", blank, "C", "D"), 0, Difficulty.HARD));
        }
    }

    @Test
    void rejectsOptionsDifferingOnlyInOuterWhitespaceAndCase() {
        for (String duplicate : List.of("First\u00A0", "\u2003First", "\u202FFIRST\u00A0",
                "First\u200B", "\u200EFirst", "F\uFEFFirst", "First\uFE0F")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Question(1, "Valid?", List.of("First", duplicate, "C", "D"), 0, Difficulty.HARD));
        }
    }

    @Test
    void preservesHebrewTextAnswerOrderAndCorrectIndexAcrossReload() {
        Path database = directory.resolve("questions.db");
        Question original = new Question(1, "מהי התשובה הנכונה?",
                List.of("תשובה ראשונה", "תשובה\u00A0שנייה", "תשובה שלישית", "תשובה רביעית"),
                1, Difficulty.HARD);
        SqliteQuestionRepository repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(original));
        Question loaded = new SqliteQuestionRepository(database).loadAll().get(0);
        assertEquals(original.getText(), loaded.getText());
        assertEquals(original.getOptions(), loaded.getOptions());
        assertEquals(1, loaded.getCorrectOptionIndex());
        assertTrue(loaded.isCorrect(1));
    }

    @Test
    void invalidStoredWhitespaceDoesNotEraseExistingRows() throws Exception {
        Path database = directory.resolve("questions.db");
        SqliteQuestionRepository repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(
                new Question(1, "Valid?", List.of("A", "B", "C", "D"), 0, Difficulty.HARD),
                new Question(2, "Other?", List.of("A", "B", "C", "D"), 1, Difficulty.EASY)));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.prepareStatement("UPDATE questions SET option0 = ? WHERE id = 1")) {
            statement.setString(1, "\u00A0");
            assertEquals(1, statement.executeUpdate());
        }
        var before = rawContents(database);
        assertEquals(2, before.size());
        assertThrows(StorageException.class, repository::loadAll);
        assertEquals(before, rawContents(database),
                "A failed read must preserve every stored field, including the invalid value.");
    }
    private static List<List<Object>> rawContents(Path database) throws Exception {
        List<List<Object>> result = new java.util.ArrayList<>();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT * FROM questions ORDER BY id")) {
            int columns = rows.getMetaData().getColumnCount();
            while (rows.next()) {
                List<Object> row = new java.util.ArrayList<>();
                for (int i = 1; i <= columns; i++) row.add(rows.getObject(i));
                result.add(row);
            }
        }
        return result;
    }

    @Test
    void canonicalEquivalentAndVisuallyIdenticalWhitespaceOptionsAreRejected() {
        for (List<String> options : List.of(
                List.of("é", "e\u0301", "C", "D"),
                List.of("First answer", "First\u00A0  answer", "C", "D"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Question(1, "Valid?", options, 0, Difficulty.HARD));
        }
    }

    @Test
    void invalidDraftIsRejectedBeforeAnyDatabaseChange() {
        Path database = directory.resolve("draft.db");
        Question original = new Question(1, "שאלה", List.of("A", "B", "C", "D"), 1, Difficulty.HARD);
        SqliteQuestionRepository repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(original));
        assertThrows(IllegalArgumentException.class, () ->
                repository.insertDraft("\u200B", List.of("A", "B", "C", "D"), 0, Difficulty.HARD));
        assertThrows(IllegalArgumentException.class, () ->
                repository.insertDraft("Valid?", List.of("A", "A\u200B", "C", "D"), 0, Difficulty.HARD));
        List<Question> loaded = repository.loadAll();
        assertEquals(1, loaded.size());
        assertEquals(original.getText(), loaded.getFirst().getText());
        assertEquals(original.getOptions(), loaded.getFirst().getOptions());
        assertEquals(original.getCorrectOptionIndex(), loaded.getFirst().getCorrectOptionIndex());
    }

    @Test
    void visibleHebrewTextWithDirectionMarkersIsStoredUnchanged() {
        Path database = directory.resolve("hebrew.db");
        Question original = new Question(1, "\u200Eמה התשובה?",
                List.of("תשובה", "\u200Fכן", "לא", "אחר"), 1, Difficulty.HARD);
        SqliteQuestionRepository repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(original));
        Question loaded = repository.loadAll().getFirst();
        assertEquals(original.getText(), loaded.getText());
        assertEquals(original.getOptions(), loaded.getOptions());
        assertEquals(1, loaded.getCorrectOptionIndex());
    }

}
