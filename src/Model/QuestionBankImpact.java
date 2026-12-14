package Model;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Describes the consequences of an administrative question-bank change. */
public record QuestionBankImpact(int questionCount, Set<Difficulty> missingLevels) {

    public static final int MINIMUM_QUESTION_COUNT = 30;

    public record Preview(QuestionBankImpact before, QuestionBankImpact after) {
        public Preview {
            java.util.Objects.requireNonNull(before);
            java.util.Objects.requireNonNull(after);
        }
    }

    static void requirePreview(QuestionBankImpact expected, QuestionBankImpact actual) {
        if (!java.util.Objects.requireNonNull(expected).equals(actual)) {
            throw new IllegalArgumentException("Question bank changed. Reopen management to reload and confirm again.");
        }
    }

    public QuestionBankImpact {
        missingLevels = Set.copyOf(missingLevels);
    }

    public static QuestionBankImpact from(List<Question> questions) {
        EnumSet<Difficulty> missing = EnumSet.allOf(Difficulty.class);
        for (Question question : questions) missing.remove(question.getDifficulty());
        return new QuestionBankImpact(questions.size(), missing);
    }

    public boolean supportsQuestionGames() {
        return questionCount >= MINIMUM_QUESTION_COUNT && missingLevels.isEmpty();
    }

    /** Warn only when a change introduces or worsens a requirement deficit. */
    public boolean worsens(QuestionBankImpact previous) {
        return Math.max(0, MINIMUM_QUESTION_COUNT - questionCount) > Math.max(0, MINIMUM_QUESTION_COUNT - previous.questionCount)
                || !previous.missingLevels.containsAll(missingLevels);
    }

    public String description() {
        String missing = java.util.Arrays.stream(Difficulty.values())
                .filter(missingLevels::contains).map(Enum::name)
                .collect(java.util.stream.Collectors.joining(", "));
        return "Questions: " + questionCount + " / " + MINIMUM_QUESTION_COUNT + " minimum. Missing levels: "
                + (missing.isEmpty() ? "none" : missing) + "."
                + (supportsQuestionGames() ? "" : " MEDIUM and HARD cannot start. EASY remains available.");
    }
}
