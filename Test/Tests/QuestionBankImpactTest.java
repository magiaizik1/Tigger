package Tests;

import Model.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class QuestionBankImpactTest {

    private List<Question> bank(int count) {
        List<Question> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            result.add(new Question(i + 1, "Question " + i,
                    List.of("A", "B", "C", "D"), 0,
                    Difficulty.values()[i % 3]));
        }
        return result;
    }

    @Test
    void crossingMinimumRequiresWarningButThirtyRemainsValid() {
        var thirtyOne = QuestionBankImpact.from(bank(31));
        var thirty = QuestionBankImpact.from(bank(30));
        var twentyNine = QuestionBankImpact.from(bank(29));
        assertFalse(thirty.worsens(thirtyOne));
        assertTrue(thirty.supportsQuestionGames());
        assertTrue(twentyNine.worsens(thirty));
        assertFalse(twentyNine.supportsQuestionGames());
        assertTrue(twentyNine.description().contains("29 / 30"));
        assertTrue(twentyNine.description().contains("EASY remains available"));
    }

    @Test
    void losingLastQuestionOfLevelRequiresWarningEvenAboveMinimum() {
        var questions = new ArrayList<>(bank(33));
        questions.removeIf(q -> q.getDifficulty() == Difficulty.HARD);
        for (int i = 100; questions.size() < 31; i++) {
            questions.add(new Question(i, "Easy " + i,
                    List.of("A", "B", "C", "D"), 0, Difficulty.EASY));
        }
        var lastHard = new Question(999, "Last hard", List.of("A", "B", "C", "D"),
                0, Difficulty.HARD);
        questions.add(lastHard);
        var before = QuestionBankImpact.from(questions);
        questions.set(questions.size() - 1, new Question(999, "Edited",
                List.of("A", "B", "C", "D"), 0, Difficulty.MEDIUM));
        var after = QuestionBankImpact.from(questions);
        assertTrue(before.supportsQuestionGames());
        assertTrue(after.worsens(before));
        assertFalse(after.supportsQuestionGames());
        assertEquals(java.util.Set.of(Difficulty.HARD), after.missingLevels());
    }

    @Test
    void repairsAndNeutralEditsDoNotRequireWarning() {
        var missing = QuestionBankImpact.from(bank(29));
        var repaired = QuestionBankImpact.from(bank(30));
        assertFalse(repaired.worsens(missing));
        assertFalse(missing.worsens(missing));
        assertTrue(repaired.supportsQuestionGames());
    }
}
