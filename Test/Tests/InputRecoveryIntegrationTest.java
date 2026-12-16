package Tests;

import Controller.*;
import Model.*;
import View.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** A3: invalid form input must not prevent a corrected submission. */
class InputRecoveryIntegrationTest {
    @TempDir Path directory;

    @Test void correctedBlankAndDuplicateNamesStartExactlyOneGameOnSameForm() throws Exception {
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger generated = new AtomicInteger();
        BoardGenerator generator = new BoardGenerator(new Random(42)) {
            @Override public Board createBoard(Difficulty difficulty) {
                generated.incrementAndGet();
                return super.createBoard(difficulty);
            }
        };
        RouteResolver routes = new RouteResolver();
        BlockService blocks = new BlockService();
        MovementService moves = new MovementService(routes, blocks, new CaptureService());
        QuestionService questions = new QuestionService(new MemoryRepository(), new Random(1));
        LandingResolver resolver = new LandingResolver(moves, questions,
                new SurpriseService(new Random(2), moves), routes, blocks);
        GameController game = new GameController(new Dice(), generator, moves);
        GameSetupView form = edt(() -> {
            game.configureIteration2(moves, resolver, questions);
            game.setQuestionController(new QuestionController(resolver, new JPanel(), () -> 1,
                    game::handleResolutionProduced, game::handleLandingResolution,
                    game::handleSpecialSelection, game::handleEventError, game::abandonGame));
            GameSetupView view = new GameSetupView();
            GameSetupController setup = new GameSetupController(view, game, true);
            setup.setOnGameStarted(starts::incrementAndGet);
            find(view, JComboBox.class, b -> b.getSelectedItem() instanceof Difficulty)
                    .setSelectedItem(Difficulty.EASY);
            return view;
        });
        try {
            edt(() -> {
                playerField(form, 1).setText("\u00A0\u2003");
                playerField(form, 2).setText("דנה");
                button(form, "START GAME").doClick(0);
                assertTrue(find(form, JLabel.class,
                        l -> "Player name cannot be empty.".equals(l.getText())) != null);
                assertNull(game.getGame());
                assertEquals(0, starts.get());
                assertEquals(0, generated.get());
                assertTrue(button(form, "START GAME").isEnabled());
                playerField(form, 1).setText("  דנה\u00A0");
                button(form, "START GAME").doClick(0);
                assertNotNull(find(form, JLabel.class,
                        l -> "Players 1 and 2 need different names.".equals(l.getText())));
                assertNull(game.getGame());
                assertEquals(0, starts.get());
                assertEquals(0, generated.get());
                assertEquals("  דנה\u00A0", playerField(form, 1).getText());
                assertEquals("דנה", playerField(form, 2).getText());

                playerField(form, 1).setText("רוני");
                button(form, "START GAME").doClick(0);
                button(form, "START GAME").doClick(0);
            });
            await(() -> game.getGame() != null && starts.get() == 1);
            edt(() -> {
                assertEquals(1, generated.get());
                assertEquals(1, starts.get());
                assertEquals(Difficulty.EASY, game.getGame().getDifficulty());
                var players = game.getGame().getPlayers();
                assertEquals(2, players.size());
                assertEquals("רוני", players.get(0).getName());
                assertEquals("דנה", players.get(1).getName());
                assertTrue(players.get(0).getColor() != players.get(1).getColor());
                JLabel setupFeedback = find(form, JLabel.class,
                        l -> "Game settings error".equals(l.getAccessibleContext().getAccessibleName()));
                assertTrue(setupFeedback.getText().isBlank());
            });
        } finally {
            edt(game::abandonGame);
        }
    }

    @Test void correctedDuplicateOptionPersistsExactlyOnceOnSameAdminForm() throws Exception {
        Path database = directory.resolve("recovery.db");
        var repository = new SqliteQuestionRepository(database);
        repository.initializeIfFirstRun(List.of(new Question(1, "Existing",
                List.of("A", "B", "C", "D"), 0, Difficulty.EASY)));
        var before = contents(database);
        var authentication = auth();
        var login = edt(AdminLoginView::new);
        var view = edt(QuestionAdminView::new);
        var controller = edt(() -> QuestionAdminControllerTestAccess.create(
                new QuestionAdminService(repository, authentication), authentication,
                login, view, authentication::authenticate));
        try {
            edt(() -> {
                find(login, JPasswordField.class, f -> true).setText(TEST_PASSWORD);
                button(login, "LOGIN").doClick(0);
            });
            await(() -> !controller.isBusy() && find(view, JTable.class, t -> true).getRowCount() == 1);
            String text = "מהי התשובה הנכונה?";
            List<String> valid = List.of("ראשונה", "שנייה\u00A0נכונה", "שלישית", "רביעית");
            edt(() -> {
                find(view, JTextArea.class, t -> true).setText(text);
                var fields = components(view, JTextField.class);
                assertEquals(4, fields.size());
                for (int i = 0; i < 4; i++) fields.get(i).setText(valid.get(i));
                fields.get(1).setText("ראשונה\u00A0");
                components(view, JRadioButton.class).get(1).doClick(0);
                find(view, JComboBox.class, b -> true).setSelectedItem(Difficulty.HARD);
                button(view, "Add").doClick(0);
            });
            await(() -> !controller.isBusy() && find(view, JLabel.class,
                    l -> l.getText() != null && l.getText().startsWith("Error: ")) != null);
            assertEquals(before, contents(database));
            edt(() -> {
                assertEquals(1, find(view, JTable.class, t -> true).getRowCount());
                assertEquals(text, find(view, JTextArea.class, t -> true).getText());
                assertTrue(button(view, "Add").isEnabled());
                components(view, JTextField.class).get(1).setText(valid.get(1));
                button(view, "Add").doClick(0);
                button(view, "Add").doClick(0);
            });
            await(() -> !controller.isBusy() && find(view, JLabel.class,
                    l -> l.getText() != null && l.getText().startsWith("Question added.")) != null);
            var expected = new ArrayList<>(before);
            expected.add(List.of(2, text, Difficulty.HARD, valid, 1));
            assertEquals(expected, contents(database));
            assertEquals(2, edt(() -> find(view, JTable.class, t -> true).getRowCount()));
        } finally {
            edt(controller::handleLogout);
        }
    }

    private static JTextField playerField(GameSetupView view, int number) {
        return find(view, JTextField.class, field -> ("Player " + number + " name")
                .equals(field.getAccessibleContext().getAccessibleName()));
    }

    private static List<List<Object>> contents(Path database) {
        return new SqliteQuestionRepository(database).loadAll().stream()
                .map(q -> List.<Object>of(q.getId(), q.getText(), q.getDifficulty(),
                        q.getOptions(), q.getCorrectOptionIndex())).toList();
    }

    private static <T extends Component> List<T> components(Container root, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) result.add(type.cast(child));
            if (child instanceof Container nested) result.addAll(components(nested, type));
        }
        return result;
    }
}
