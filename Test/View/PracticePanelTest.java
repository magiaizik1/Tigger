package View;

import Model.AccessProfile;
import Model.AchievementService;
import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.QuestionDto;
import Model.CourseCorpus;
import Model.Difficulty;
import Model.ExtraContracts.PracticeResult;
import Model.ExtraContracts.PracticeSnapshot;
import Model.LearningAnalyticsService;
import Model.LearningContracts.SourceRef;
import Model.LearningContracts.TopicStats;
import Model.PracticeSession;
import Model.Question;
import Model.QuestionRepository;
import Model.TopicId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static Model.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

class PracticePanelTest {
    @TempDir Path directory;

    private static StudyTopicsPanel topics() {
        return new StudyTopicsPanel(CourseCorpus.loadBundled().catalog());
    }

    private static final UUID SESSION = UUID.randomUUID();
    private static final UUID EVENT = UUID.randomUUID();
    private static QuestionDto question(int id) {
        return new QuestionDto(id, REVIEWS, Difficulty.EASY, "What is a peer review?",
                List.of("A meeting", "Examining work", "Writing code", "Deploying it"));
    }

    private static PracticeSnapshot unanswered(int number, int correct) {
        return new PracticeSnapshot(SESSION, number, 2, question(number), null, null,
                false, correct, List.of(REVIEWS));
    }
    private static PracticeSnapshot answered(int number, int correct, int selection) {
        return new PracticeSnapshot(SESSION, number, 2, question(number),
                new AnswerDto(number, selection, 1, selection == 1, 0), EVENT, false, correct,
                List.of(REVIEWS));
    }

    @Test
    void startUsesSharedTopicEditorAndSelectedDifficultyAndCount() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel shared = topics();
            PracticePanel panel = new PracticePanel(shared);
            var capturedTopics = new AtomicReference<List<TopicId>>();
            var capturedDifficulty = new AtomicReference<Difficulty>();
            var capturedCount = new AtomicInteger();
            AtomicInteger starts = new AtomicInteger();
            panel.setStartAction((ranked, level, count) -> {
                starts.incrementAndGet();
                capturedTopics.set(ranked);
                capturedDifficulty.set(level);
                capturedCount.set(count);
            });
            panel.showSetup(List.of(REVIEWS, REQUIREMENTS));
            find(panel, "practiceDifficulty", JComboBox.class).setSelectedItem(Difficulty.HARD);
            find(panel, "practiceCount", JComboBox.class).setSelectedItem(10);
            click(panel, "practiceStart");
            assertEquals(List.of(REVIEWS, REQUIREMENTS), capturedTopics.get());
            assertEquals(Difficulty.HARD, capturedDifficulty.get());
            assertEquals(10, capturedCount.get());
            assertFalse(button(panel, "practiceStart").isEnabled());
            button(panel, "practiceStart").doClick(0);
            assertEquals(1, starts.get());
            assertFalse(shared.isVisible());
        });
    }

    @Test
    void failedStartCanBeRetriedAndSetupPreferencesArePreserved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StudyTopicsPanel shared = topics();
            PracticePanel panel = new PracticePanel(shared);
            panel.showSetup(List.of(REVIEWS));
            AtomicInteger attempts = new AtomicInteger();
            panel.setStartAction((ranked, level, count) -> attempts.incrementAndGet());
            click(panel, "practiceStart");
            panel.showError(panel.activeRequestId(), "Try again.");
            assertTrue(button(panel, "practiceStart").isEnabled());
            assertTrue(shared.isVisible());
            assertEquals(List.of(REVIEWS), shared.getPreferences());
            assertEquals("Try again.", text(panel, "practiceStatus").getText());
            click(panel, "practiceStart");
            assertEquals(2, attempts.get());
        });
    }

    @Test
    void unansweredQuestionHasNoFeedbackTutorOrNextAndSubmissionOccursOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            List<Integer> sent = new ArrayList<>();
            panel.setAnswerAction(sent::add);
            panel.setTutorAction(event -> fail("Tutor cannot open before an answer"));
            panel.setNextAction(() -> fail("Next cannot run before an answer"));
            startWith(panel, unanswered(1, 0));
            assertEquals("Question 1 of 2", find(panel, "practiceProgress", JLabel.class).getText());
            assertFalse(button(panel, "practiceSubmit").isEnabled());
            assertFalse(button(panel, "practiceNext").isEnabled());
            assertFalse(button(panel, "practiceTutor").isEnabled());
            assertFalse(text(panel, "practiceFeedback").isVisible());
            option(panel, 1).doClick(0);
            click(panel, "practiceSubmit");
            assertEquals(List.of(1), sent);
            // A duplicate snapshot while saving must not unlock the answer.
            panel.render(panel.activeRequestId(), unanswered(1, 0));
            assertFalse(button(panel, "practiceSubmit").isEnabled());
            assertFalse(option(panel, 2).isEnabled());
            button(panel, "practiceSubmit").doClick(0);
            assertEquals(List.of(1), sent);
        });
    }

    @Test
    void persistenceRetryUsesOnlyOriginalSelectedAnswer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            List<Integer> sent = new ArrayList<>();
            panel.setAnswerAction(sent::add);
            startWith(panel, unanswered(1, 0));
            option(panel, 0).doClick(0);
            click(panel, "practiceSubmit");
            panel.showError(panel.activeRequestId(), "Saving failed.");
            assertEquals("Retry answer", button(panel, "practiceSubmit").getText());
            assertTrue(button(panel, "practiceSubmit").isEnabled());
            assertFalse(option(panel, 1).isEnabled());
            option(panel, 1).doClick(0);
            click(panel, "practiceSubmit");
            assertEquals(List.of(0, 0), sent);
            panel.render(panel.activeRequestId(), answered(1, 0, 0));
            assertFalse(button(panel, "practiceSubmit").isEnabled());
        });
    }

    @Test
    void answerFeedbackDisplaysCorrectOptionAndTutorReceivesConfirmedEvent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            AtomicReference<UUID> event = new AtomicReference<>();
            AtomicInteger next = new AtomicInteger();
            panel.setTutorAction(event::set);
            panel.setNextAction(next::incrementAndGet);
            startWith(panel, answered(1, 0, 0));
            String feedback = text(panel, "practiceFeedback").getText();
            assertTrue(feedback.startsWith("Incorrect."));
            assertTrue(feedback.contains("Your answer: A meeting"));
            assertTrue(feedback.contains("Correct answer: Examining work"));
            assertFalse(option(panel, 1).isEnabled());
            click(panel, "practiceTutor");
            assertEquals(EVENT, event.get());
            click(panel, "practiceNext");
            assertEquals(1, next.get());
            UUID nextRequest = panel.activeRequestId();
            panel.render(nextRequest, answered(1, 0, 0));
            assertFalse(button(panel, "practiceNext").isEnabled());
            panel.render(nextRequest, unanswered(2, 0));
            assertFalse(button(panel, "practiceTutor").isEnabled());
            assertFalse(text(panel, "practiceFeedback").isVisible());
            assertTrue(option(panel, 1).isEnabled());
            // A stale earlier feedback cannot replace question 2.
            panel.render(nextRequest, answered(1, 0, 0));
            assertEquals("Question 2 of 2", find(panel, "practiceProgress", JLabel.class).getText());
        });
    }

    @Test
    void nextFailureRetainsFeedbackAndAllowsRetry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            var calls = new AtomicInteger();
            panel.setNextAction(calls::incrementAndGet);
            startWith(panel, answered(2, 2, 1));
            assertEquals("Finish", button(panel, "practiceNext").getText());
            click(panel, "practiceNext");
            panel.showError(panel.activeRequestId(), "Finish failed.");
            assertTrue(text(panel, "practiceFeedback").isVisible());
            assertEquals("Retry next", button(panel, "practiceNext").getText());
            click(panel, "practiceNext");
            assertEquals(2, calls.get());
        });
    }

    @Test
    void resultShowsCountsAndReportAndReturnCallbacksWithoutInventingStats() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            AtomicInteger reports = new AtomicInteger();
            AtomicInteger returns = new AtomicInteger();
            panel.setReportAction(reports::incrementAndGet);
            panel.setReturnAction(returns::incrementAndGet);
            PracticeSnapshot finished = new PracticeSnapshot(SESSION, 2, 2, null, null,
                    null, true, 1, List.of(REVIEWS));
            UUID finishRequest = startWith(panel, finished);
            assertFalse(button(panel, "practiceReport").isEnabled());
            panel.renderResult(finishRequest, new PracticeResult(SESSION, 2, 1,
                    List.of(new TopicStats(REVIEWS, 2, 1))));
            assertTrue(text(panel, "practiceResult").getText().contains("1 / 2"));
            assertTrue(text(panel, "practiceResult").getText().contains("50%"));
            assertTrue(text(panel, "practiceTopicResults").getText().contains("1 / 2 correct"));
            panel.render(finishRequest, finished); // repeated finished snapshots do not discard the full result
            click(panel, "practiceReport");
            click(panel, "practiceBack");
            assertEquals(1, reports.get());
            assertEquals(1, returns.get());
            click(panel, "practiceAgain");
            panel.render(finishRequest, finished); // delayed updates from the previous session must not leave setup
            panel.renderResult(finishRequest, new PracticeResult(SESSION, 2, 1,
                    List.of(new TopicStats(REVIEWS, 2, 1))));
            assertFalse(button(panel, "practiceReport").isEnabled());
            assertTrue(find(panel, "practiceDifficulty", JComboBox.class).isEnabled());
        });
    }

    @Test
    void emptyPoolShowsUsefulMessageAndNoFakeAccuracy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            UUID finishRequest = startWith(panel, new PracticeSnapshot(SESSION, 0, 0, null, null, null,
                    true, 0, List.of(REVIEWS)));
            panel.renderResult(finishRequest, new PracticeResult(SESSION, 0, 0, List.of()));
            String summary = text(panel, "practiceResult").getText();
            assertTrue(summary.contains("No questions available"));
            assertFalse(summary.contains("%"));
            assertEquals("No topic results.", text(panel, "practiceTopicResults").getText());
            assertTrue(button(panel, "practiceAgain").isEnabled());
        });
    }

    @Test
    void narrationBeforeSubmissionContainsQuestionButNotCorrectAnswerFeedback() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            AtomicReference<String> spoken = new AtomicReference<>();
            panel.setReadAloudAction(spoken::set);
            startWith(panel, unanswered(1, 0));
            click(panel, "practiceRead");
            assertTrue(spoken.get().contains("What is a peer review?"));
            assertTrue(spoken.get().contains("Option B: Examining work"));
            assertFalse(spoken.get().contains("Correct answer:"));
            panel.setAnswerAction(answer -> panel.render(answered(1, 1, answer)));
            option(panel, 1).doClick(0);
            click(panel, "practiceSubmit");
            click(panel, "practiceRead");
            assertTrue(spoken.get().contains("Correct answer: Examining work"));
        });
    }

    @Test
    void keyboardLabelsScrollingAndTextScaleAreAccessible() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            startWith(panel, unanswered(1, 0));
            JTextArea prompt = text(panel, "practiceQuestion");
            assertTrue(prompt.getLineWrap());
            assertNotNull(SwingUtilities.getAncestorOfClass(JScrollPane.class, prompt));
            assertEquals("Practice question", prompt.getAccessibleContext().getAccessibleName());
            assertEquals("B. Examining work", option(panel, 1).getAccessibleContext().getAccessibleName());
            assertTrue(option(panel, 1).isFocusable());
            assertNotEquals(0, option(panel, 1).getMnemonic());
            float base = prompt.getFont().getSize2D();
            AccessProfile contrast = new AccessProfile(200, 100, AccessProfile.ColorMode.STANDARD,
                    true, false, false, false, true, AccessProfile.TimingMode.STANDARD);
            panel.setAccessProfile(contrast);
            assertEquals(base * 2, prompt.getFont().getSize2D(), 0.01f);
            assertEquals(Color.WHITE, prompt.getForeground());
            assertEquals(Color.BLACK, prompt.getBackground());
            panel.setAccessProfile(contrast);
            assertEquals(base * 2, prompt.getFont().getSize2D(), 0.01f);
            panel.setAccessProfile(AccessProfile.defaults());
            assertEquals(base, prompt.getFont().getSize2D(), 0.01f);
        });
    }

    @Test
    void realPracticeSessionAndPanelIntegrateThroughCallbacks() throws Exception {
        Path db = directory.resolve("learning.db");
        UUID profile = UUID.randomUUID();
        LearningAnalyticsService analytics = new LearningAnalyticsService(db);
        AchievementService achievements = new AchievementService(db, Clock.systemUTC());
        Question one = new Question(1, "What is a review?", List.of("A", "B", "C", "D"), 1,
                Difficulty.EASY, REVIEWS, List.of(new SourceRef("fixture.pdf", 1, "Fixture")));
        QuestionRepository bank = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.of(one); }
            @Override public void saveAll(List<Question> questions) { fail("Practice must not edit questions"); }
        };
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            AtomicReference<PracticeSession> session = new AtomicReference<>();
            panel.showSetup(List.of(REVIEWS));
            panel.setStartAction((selected, difficulty, count) -> {
                session.set(new PracticeSession(profile, selected, difficulty, count, bank,
                        new Random(1), analytics, achievements));
                panel.render(session.get().snapshot());
            });
            panel.setAnswerAction(answer -> panel.render(session.get().submit(answer)));
            panel.setNextAction(() -> {
                var snapshot = session.get().next();
                panel.render(snapshot);
                if (snapshot.finished()) panel.renderResult(session.get().result());
            });
            click(panel, "practiceStart");
            assertEquals("Question 1 of 1", find(panel, "practiceProgress", JLabel.class).getText());
            option(panel, 1).doClick(0);
            click(panel, "practiceSubmit");
            click(panel, "practiceNext");
            assertEquals(1, session.get().result().correct());
            assertTrue(text(panel, "practiceResult").getText().contains("1 / 1"));
        });
        assertEquals(1, analytics.report(profile).attempts());
        assertTrue(achievements.list(profile).stream().anyMatch(a -> a.id().equals("completed_practice")));
    }

    @Test
    void delayedStartsSnapshotsResultsAndErrorsCannotReplaceOrUnlockNewerOperation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            panel.setStartAction((ranked, level, count) -> {});
            panel.setAnswerAction(answer -> {});
            UUID aSession = UUID.randomUUID(), bSession = UUID.randomUUID(), cSession = UUID.randomUUID();
            click(panel, "practiceStart");
            UUID a = panel.activeRequestId();
            panel.render(a, new PracticeSnapshot(aSession, 0, 0, null, null, null,
                    true, 0, List.of(REVIEWS)));
            panel.showSetup();
            click(panel, "practiceStart");
            UUID b = panel.activeRequestId();
            panel.render(b, new PracticeSnapshot(bSession, 1, 2, question(1), null, null,
                    false, 0, List.of(REVIEWS)));
            panel.showSetup();
            click(panel, "practiceStart");
            UUID c = panel.activeRequestId();
            panel.render(a, new PracticeSnapshot(aSession, 0, 0, null, null, null,
                    true, 0, List.of(REVIEWS)));
            panel.renderResult(a, new PracticeResult(aSession, 0, 0, List.of()));
            panel.showError(b, "Old error");
            panel.showError("Unscoped late error");
            assertEquals(c, panel.activeRequestId());
            assertFalse(button(panel, "practiceStart").isEnabled());
            panel.render(c, new PracticeSnapshot(cSession, 1, 2, question(1), null, null,
                    false, 0, List.of(REVIEWS)));
            option(panel, 1).doClick(0);
            click(panel, "practiceSubmit");
            UUID answer = panel.activeRequestId();
            panel.render(b, new PracticeSnapshot(bSession, 2, 2, question(2), null, null,
                    false, 0, List.of(REVIEWS)));
            panel.showError(a, "Old error");
            panel.render(answer, new PracticeSnapshot(bSession, 1, 2, question(1),
                    new AnswerDto(1, 1, 1, true, 0), UUID.randomUUID(), false, 1, List.of(REVIEWS)));
            assertEquals(answer, panel.activeRequestId());
            assertFalse(button(panel, "practiceSubmit").isEnabled());
            panel.showError(answer, "Retry");
            click(panel, "practiceSubmit");
            UUID retry = panel.activeRequestId();
            panel.showError(answer, "Delayed first-attempt error");
            assertEquals(retry, panel.activeRequestId());
            assertFalse(button(panel, "practiceSubmit").isEnabled());
            panel.render(retry, new PracticeSnapshot(cSession, 1, 2, question(1),
                    new AnswerDto(1, 1, 1, true, 0), UUID.randomUUID(), false, 1, List.of(REVIEWS)));
            assertNull(panel.activeRequestId());
            assertTrue(text(panel, "practiceFeedback").isVisible());
        });
    }

    @Test
    void delayedUnansweredStartCannotWinRaceAgainstAnotherStart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PracticePanel panel = new PracticePanel(topics());
            panel.setStartAction((ranked, level, count) -> {});
            click(panel, "practiceStart");
            UUID old = panel.activeRequestId();
            panel.showSetup();
            click(panel, "practiceStart");
            UUID current = panel.activeRequestId();
            panel.render(old, unanswered(1, 0));
            assertEquals(current, panel.activeRequestId());
            assertFalse(button(panel, "practiceStart").isEnabled());
            panel.render(current, unanswered(1, 0));
            assertNull(panel.activeRequestId());
        });
    }

    private static UUID startWith(PracticePanel panel, PracticeSnapshot snapshot) {
        AtomicReference<UUID> request = new AtomicReference<>();
        panel.setStartAction((ranked, level, count) -> {
            request.set(panel.activeRequestId());
            panel.render(snapshot);
        });
        click(panel, "practiceStart");
        return request.get();
    }

    private static JButton button(PracticePanel panel, String name) {
        return find(panel, name, JButton.class);
    }
    private static void click(PracticePanel panel, String name) {
        JButton button = button(panel, name);
        assertTrue(button.isEnabled(), name + " should be enabled");
        button.doClick(0);
    }
    private static JTextArea text(PracticePanel panel, String name) {
        return find(panel, name, JTextArea.class);
    }
    private static JRadioButton option(PracticePanel panel, int index) {
        return find(panel, "practiceOption" + index, JRadioButton.class);
    }

    private static <T extends Component> T find(Component root, String name, Class<T> type) {
        T value = search(root, name, type);
        assertNotNull(value, "Missing component: " + name);
        return value;
    }
    private static <T extends Component> T search(Component root, String name, Class<T> type) {
        if (name.equals(root.getName()) && type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                T value = search(child, name, type);
                if (value != null) return value;
            }
        }
        return null;
    }
}
