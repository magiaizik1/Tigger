package Controller;

import Model.Dice;
import Model.GameHistoryRepository;
import Model.Question;
import Model.QuestionRepository;
import java.util.List;
import javax.swing.JFrame;

/** Test-only access to the production application composition, with isolated storage. */
public final class MainTestAccess {
    private MainTestAccess() {}

    static Main.ApplicationWindow open(GameHistoryRepository history, Dice dice) {
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.of(); }
            @Override public void saveAll(List<Question> values) {
                throw new UnsupportedOperationException("No administrator writes in this test");
            }
        };
        return Main.openApplication(questions, history, null, dice);
    }

    public static JFrame openHistoryWindow(GameHistoryRepository history) {
        return open(history, new Dice()).frame();
    }
}
