package Tests;

import java.time.Instant;
import java.util.UUID;

import Controller.QuestionAdminController;
import Model.*;
import View.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class AdminSuggestionPanelTest {
    @TempDir Path dir;
    private final MemoryRepository repo = new MemoryRepository();
    private QuestionAdminController controller;
    private QuestionAdminView view;
    private AdminSuggestionPanel panel;
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile boolean block;

    @BeforeEach void setup() throws Exception {
        var corpus = CourseCorpus.loadBundled();
        var auth = auth();
        var analytics = new LearningAnalyticsService(dir.resolve("learning.db"));
        var reader = new QuestionRepository() {
            public List<Question> loadAll() {
                if (SwingUtilities.isEventDispatchThread()) throw new AssertionError("Storage on EDT");
                if (block) {
                    entered.countDown();
                    try { release.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                return repo.loadAll();
            }
            public void saveAll(List<Question> data) { fail("Suggestions must be read-only"); }
        };
        edt(() -> {
            view = new QuestionAdminView();
            controller = new QuestionAdminController(new QuestionAdminService(repo, auth, corpus.catalog()),
                    auth, new AdminLoginView(), view);
            controller.setSuggestionService(new QuestionSuggestionService(corpus, reader, auth, analytics));
            panel = find(view, AdminSuggestionPanel.class, p -> true);
            controller.handleSuggest(null, Difficulty.EASY);
            assertEquals(0, repo.reads);
            controller.handleLogin(TEST_PASSWORD.toCharArray());
        });
        await(() -> !controller.isBusy() && button(view, "Add").isEnabled());
    }

    @AfterEach void close() throws Exception {
        release.countDown();
        edt(controller::handleLogout);
    }

    @Test void coverageCombinesPlayersWithoutExposingIdentifiersAndClearsOnLogout() throws Exception {
        var analytics = new LearningAnalyticsService(dir.resolve("learning.db"));
        var gameId = UUID.randomUUID();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        for (var profile : List.of(first, second)) {
            analytics.record(new LearningContracts.AnswerAttempt(UUID.randomUUID(), gameId, profile,
                    7, TopicId.REVIEWS, Difficulty.EASY, profile.equals(first), false, Instant.EPOCH));
        }
        edt(() -> controller.handleSuggest(TopicId.REVIEWS, Difficulty.EASY));
        await(() -> button(panel, "Use draft").isEnabled());
        edt(() -> {
            var coverage = find(panel, JTextArea.class, area ->
                    "Anonymous topic coverage".equals(area.getAccessibleContext().getAccessibleName()));
            assertTrue(coverage.getText().contains("1/2 correct"));
            for (var id : List.of(first, second, gameId))
                assertFalse(coverage.getText().contains(id.toString()));
            controller.handleLogout();
            assertFalse(coverage.getText().contains("1/2 correct"));
            assertFalse(button(panel, "Use draft").isEnabled());
            assertEquals(0, repo.writes);
        });
    }

    @Test void changingDifficultyClearsPreviousCoverageUntilNextRequest() throws Exception {
        edt(() -> button(panel, "Suggest a question").doClick(0));
        await(() -> button(panel, "Use draft").isEnabled());
        edt(() -> {
            var coverage = find(panel, JTextArea.class, area ->
                    "Anonymous topic coverage".equals(area.getAccessibleContext().getAccessibleName()));
            var difficulty = find(panel, JComboBox.class, box -> box.getSelectedItem() instanceof Difficulty);
            assertTrue(coverage.getText().contains("Topic coverage and results"));
            difficulty.setSelectedItem(Difficulty.HARD);
            assertEquals("Request suggestions to view topic coverage and anonymous results.", coverage.getText());
            assertFalse(button(panel, "Use draft").isEnabled());
            button(panel, "Suggest a question").doClick(0);
        });
        await(() -> button(panel, "Suggest a question").isEnabled());
        edt(() -> assertTrue(find(panel, JTextArea.class, area ->
                "Anonymous topic coverage".equals(area.getAccessibleContext().getAccessibleName()))
                .getText().contains("Topic coverage and results")));
    }

    @Test void useFillsNewFormAndOnlyExplicitAddWrites() throws Exception {
        edt(() -> button(panel, "Suggest a question").doClick(0));
        await(() -> button(panel, "Use draft").isEnabled());
        edt(() -> {
            button(panel, "Use draft").doClick(0);
            assertTrue(view.matchesDraft());
            var text = find(view, JTextArea.class, JTextArea::isEditable);
            var original = text.getText();
            text.append(" Edited");
            assertFalse(view.matchesDraft());
            text.setText(original);
            assertTrue(view.matchesDraft());
            assertFalse(view.getSources().isEmpty());
            assertTrue(view.getSelectedQuestionId().isEmpty());
            assertEquals(0, repo.writes);
            button(view, "Add").doClick(0);
        });
        await(() -> !controller.isBusy());
        assertEquals(1, repo.writes);
        var saved = repo.data.getLast();
        assertFalse(saved.getSources().isEmpty());
        edt(() -> controller.handleSuggest(saved.getTopic(), saved.getDifficulty()));
        await(() -> button(panel, "Suggest a question").isEnabled());
        edt(() -> assertFalse(button(panel, "Use draft").isEnabled()));
    }

    @Test void logoutWhileReadingDiscardsSuggestions() throws Exception {
        block = true;
        edt(() -> controller.handleSuggest(null, Difficulty.EASY));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        edt(controller::handleLogout);
        release.countDown();
        edt(() -> {
            assertFalse(button(panel, "Use draft").isEnabled());
            assertTrue(view.getQuestionText().isEmpty());
            assertFalse(button(view, "Add").isEnabled());
        });
        assertEquals(0, repo.writes);
    }

    @Test void refreshCancelsDraftAndFiltersPreserveTheSelectedModelId() throws Exception {
        block = true;
        edt(() -> controller.handleSuggest(null, Difficulty.MEDIUM));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        repo.data = new FileQuestionRepository().loadAll();
        edt(controller::refreshQuestions);
        release.countDown();
        await(() -> !controller.isBusy());
        edt(() -> {
            assertFalse(button(panel, "Use draft").isEnabled());
            var table = find(view, JTable.class, t -> true);
            var level = find(view, JComboBox.class, b -> "Filter by difficulty".equals(b.getAccessibleContext().getAccessibleName()));
            var topic = find(view, JComboBox.class, b -> "Filter by topic".equals(b.getAccessibleContext().getAccessibleName()));
            level.setSelectedItem("HARD");
            topic.setSelectedItem("DESIGN PATTERNS");
            assertTrue(table.getRowCount() > 0);
            table.getRowSorter().toggleSortOrder(1);
            table.setRowSelectionInterval(0, 0);
            assertEquals(table.getValueAt(0, 0), view.getSelectedQuestionId().orElseThrow());
            assertEquals(TopicId.DESIGN_PATTERNS, view.getSelectedTopic());
            assertEquals(Difficulty.HARD, view.getSelectedDifficulty());
        });
    }

    @Test void filtersKeepEditedSuggestionAndClearRemainsExplicit() throws Exception {
        edt(() -> controller.handleSuggest(TopicId.REVIEWS, Difficulty.EASY));
        await(() -> button(panel, "Use draft").isEnabled());
        edt(() -> {
            assertNotNull(find(panel, JTextArea.class,
                    a -> a.getText().contains("Easy: 0 | Medium: 0 | Hard: 0")));
            button(panel, "Use draft").doClick(0);
            var editor = find(view, JTextArea.class, JTextArea::isEditable);
            editor.append(" Revised");
            var text = view.getQuestionText();
            var options = view.getAnswerOptions();
            var correct = view.getCorrectIndex();
            var refs = view.getSources();
            filter("difficulty", "HARD");
            filter("topic", "UI DESIGN");
            assertEquals(text, view.getQuestionText());
            assertEquals(options, view.getAnswerOptions());
            assertEquals(correct, view.getCorrectIndex());
            assertEquals(Difficulty.EASY, view.getSelectedDifficulty());
            assertEquals(TopicId.REVIEWS, view.getSelectedTopic());
            assertEquals(refs, view.getSources());
            assertFalse(view.matchesDraft());
            button(view, "New / Clear").doClick(0);
            assertTrue(view.getQuestionText().isEmpty());
            assertTrue(view.getSources().isEmpty());
            assertEquals(0, repo.writes);
        });
    }

    @Test void filteringOutSelectedQuestionPreservesUnsavedChangesAndIdentity() throws Exception {
        edt(() -> {
            var table = find(view, JTable.class, t -> true);
            table.setRowSelectionInterval(0, 0);
            var editor = find(view, JTextArea.class, JTextArea::isEditable);
            editor.setText("Unsaved edits");
            filter("difficulty", "HARD");
            assertEquals(0, table.getRowCount());
            assertEquals("Unsaved edits", view.getQuestionText());
            assertFalse(button(view, "Delete").isEnabled());
            filter("difficulty", "All difficulties");
            assertEquals(1, view.getSelectedQuestionId().orElseThrow());
            assertEquals(0, table.getSelectedRow());
            assertEquals("Unsaved edits", view.getQuestionText());
            assertEquals(0, repo.writes);
        });
    }

    private void filter(String field, String value) {
        find(view, JComboBox.class, box -> ("Filter by " + field)
                .equals(box.getAccessibleContext().getAccessibleName())).setSelectedItem(value);
    }
}
