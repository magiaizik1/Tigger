package Tests;

import Model.Difficulty;
import Model.LearningAnalyticsService;
import Model.LearningContracts.AnswerAttempt;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.Instant;

import Model.LearningContracts.LearningReport;
import Model.LearningContracts.TopicStats;
import Model.TopicId;
import View.LearningReportPanel;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static Model.TopicId.*;
import static org.junit.jupiter.api.Assertions.*;

class LearningReportPanelTest {
    @Test void reopenedAnalyticsRoutePracticeToTheCurrentlyDisplayedLearner(
            @TempDir Path directory) throws Exception {
        var db = directory.resolve("learning.db");
        var analytics = new LearningAnalyticsService(db);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID(), game = UUID.randomUUID();
        analytics.record(new AnswerAttempt(UUID.randomUUID(), game, first, 1, REVIEWS,
                Difficulty.EASY, false, false, Instant.EPOCH));
        analytics.record(new AnswerAttempt(UUID.randomUUID(), game, second, 2, REQUIREMENTS,
                Difficulty.MEDIUM, true, true, Instant.EPOCH));

        var reopened = new LearningAnalyticsService(db);
        var firstReport = reopened.report(first);
        var secondReport = reopened.report(second);
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LearningReportPanel();
            List<List<TopicId>> actions = new ArrayList<>();
            panel.setPracticeAction(actions::add);
            panel.render(firstReport);
            practice(panel).doClick(0);
            panel.render(secondReport);
            practice(panel).doClick(0);
            assertEquals(List.of(List.of(REVIEWS), List.of(REQUIREMENTS)), actions);
            assertEquals(1, bars(panel).size());
            assertTrue(bars(panel).getFirst().getName().endsWith("REQUIREMENTS"));
            assertEquals("Correct answers: 1 / 1\nAccuracy: 100%", summary(panel).getText());
        });
    }

    @Test void noSelectionAndZeroAttemptsDoNotInventAccuracy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LearningReportPanel panel = new LearningReportPanel();
            List<List<TopicId>> actions = new ArrayList<>();
            panel.setPracticeAction(actions::add);
            assertFalse(practice(panel).isEnabled());
            panel.render(report(0, 0, List.of(), List.of()));
            assertEquals("Correct answers: 0 / 0\nAccuracy: Not available", summary(panel).getText());
            assertTrue(recommendations(panel).getText().contains("Complete a question"));
            assertEquals(0, bars(panel).size());
            practice(panel).doClick(0);
            assertEquals(List.of(List.of()), actions);
        });
    }

    @Test void fullAccuracyShowsExactCountsAndAccessibleChart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LearningReportPanel panel = new LearningReportPanel();
            panel.render(report(3, 3, List.of(new TopicStats(REVIEWS, 3, 3)), List.of()));
            assertEquals("Correct answers: 3 / 3\nAccuracy: 100%", summary(panel).getText());
            JProgressBar bar = bars(panel).getFirst();
            assertEquals(bar.getMaximum(), bar.getValue());
            assertEquals("100%", bar.getString());
            assertTrue(bar.getAccessibleContext().getAccessibleName().contains("3 / 3 correct"));
            assertTrue(recommendations(panel).getText().contains("No specific topics"));
            assertFalse(summary(panel).isEditable());
            assertFalse(recommendations(panel).isEditable());
        });
    }

    @Test void displaysEachTopicAndServiceRecommendationOrder() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LearningReportPanel panel = new LearningReportPanel();
            List<TopicId> recommended = List.of(UI_DESIGN, REQUIREMENTS);
            panel.render(report(9, 4, List.of(new TopicStats(REVIEWS, 3, 2),
                    new TopicStats(UI_DESIGN, 2, 0), new TopicStats(REQUIREMENTS, 4, 2)), recommended));
            assertTrue(summary(panel).getText().contains("44.4%"));
            assertEquals(List.of("66.7%", "0%", "50.0%"),
                    bars(panel).stream().map(JProgressBar::getString).toList());
            assertEquals(List.of(667, 0, 500), bars(panel).stream().map(JProgressBar::getValue).toList());
            assertEquals("1. User Interface Design\n2. Requirements", recommendations(panel).getText());
            List<List<TopicId>> actions = new ArrayList<>();
            panel.setPracticeAction(actions::add);
            practice(panel).doClick(0);
            assertEquals(List.of(recommended), actions);
            assertThrows(UnsupportedOperationException.class, actions.getFirst()::clear);
        });
    }

    @Test void replacementAndClearRemovePreviousProfilesPrivateData() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LearningReportPanel panel = new LearningReportPanel();
            List<List<TopicId>> actions = new ArrayList<>();
            panel.setPracticeAction(actions::add);
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            panel.render(new LearningReport(first, 8, 1,
                    List.of(new TopicStats(SOFTWARE_EVOLUTION, 8, 1)), List.of(SOFTWARE_EVOLUTION)));
            panel.render(new LearningReport(second, 2, 2,
                    List.of(new TopicStats(REVIEWS, 2, 2)), List.of()));
            assertEquals("Correct answers: 2 / 2\nAccuracy: 100%", summary(panel).getText());
            assertEquals(1, bars(panel).size());
            assertTrue(bars(panel).getFirst().getName().endsWith("REVIEWS"));
            assertFalse(recommendations(panel).getText().contains("Software Evolution"));
            practice(panel).doClick(0);
            assertEquals(List.of(List.of()), actions);
            panel.render(null);
            assertEquals(0, bars(panel).size());
            assertFalse(practice(panel).isEnabled());
            assertFalse(summary(panel).getText().contains(first.toString()));
            assertFalse(summary(panel).getText().contains(second.toString()));
        });
    }

    @Test void zeroAttemptTopicAndUnclassifiedHistoryRemainReadable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LearningReportPanel panel = new LearningReportPanel();
            panel.render(report(2, 1,
                    List.of(new TopicStats(UI_DESIGN, 0, 0), new TopicStats(UNCLASSIFIED, 2, 1)), List.of()));
            assertEquals("Not available", bars(panel).getFirst().getString());
            assertEquals("50.0%", bars(panel).getLast().getString());
            assertTrue(bars(panel).getLast().getAccessibleContext().getAccessibleName().contains("Unclassified"));
        });
    }

    @Test void customCatalogLabelsRerenderWithoutFiringPracticeAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LearningReportPanel panel = new LearningReportPanel();
            List<List<TopicId>> actions = new ArrayList<>();
            panel.setPracticeAction(actions::add);
            panel.render(report(1, 0, List.of(new TopicStats(REVIEWS, 1, 0)), List.of(REVIEWS)));
            panel.setTopicLabeler(topic -> "Course reviews");
            assertTrue(recommendations(panel).getText().contains("Course reviews"));
            assertTrue(bars(panel).getFirst().getAccessibleContext().getAccessibleName().contains("Course reviews"));
            assertTrue(actions.isEmpty());
        });
    }

    private static LearningReport report(int total, int correct, List<TopicStats> topics, List<TopicId> recommended) {
        return new LearningReport(UUID.randomUUID(), total, correct, topics, recommended);
    }

    private static JTextArea summary(LearningReportPanel panel) {
        return (JTextArea) named(panel, "learningSummary");
    }

    private static JTextArea recommendations(LearningReportPanel panel) {
        return (JTextArea) named(panel, "learningRecommendations");
    }

    private static JButton practice(LearningReportPanel panel) {
        return (JButton) named(panel, "learningPractice");
    }

    private static List<JProgressBar> bars(Container container) {
        List<JProgressBar> result = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (child instanceof JProgressBar bar) result.add(bar);
            else if (child instanceof Container nested) result.addAll(bars(nested));
        }
        return result;
    }

    private static Component named(Container container, String name) {
        for (Component child : container.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container nested) {
                Component found = named(nested, name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
