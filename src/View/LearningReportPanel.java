package View;

import Model.LearningContracts.LearningReport;
import Model.LearningContracts.TopicStats;
import Model.TopicId;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

/** Displays the authorized player's report supplied by the controller. */
public final class LearningReportPanel extends JPanel {
    private final JTextArea summary = textArea();
    private final JPanel topics = new JPanel(new GridBagLayout());
    private final JTextArea recommendations = textArea();
    private final JButton practice = new JButton("Start practice");
    private LearningReport report;
    private Runnable visualRefresh = () -> {};
    private Consumer<List<TopicId>> practiceAction;
    private Function<TopicId, String> topicLabeler = LearningReportPanel::defaultLabel;

    public LearningReportPanel() {
        super(new BorderLayout(8, 8));
        setBackground(UiTheme.PAPER);
        setBorder(NavigationButtonStyle.cardBorder(14));
        getAccessibleContext().setAccessibleName("Personal learning report");

        JLabel heading = new JLabel("Learning report");
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, (float) UiTheme.HEADING));
        NavigationButtonStyle.primary(practice);
        heading.setForeground(UiTheme.GOLD_INK);
        add(heading, BorderLayout.NORTH);

        summary.setName("learningSummary");
        summary.getAccessibleContext().setAccessibleName("Overall learning results");
        topics.setName("learningTopics");
        topics.setOpaque(false);
        topics.getAccessibleContext().setAccessibleName("Accuracy by topic");
        recommendations.setName("learningRecommendations");
        recommendations.getAccessibleContext().setAccessibleName("Recommended practice topics");

        JPanel content = new JPanel(new GridBagLayout());
        content.setBackground(UiTheme.PAPER);
        addSection(content, summary, 0);
        addSection(content, sectionHeading("Accuracy by topic"), 1);
        addSection(content, topics, 2);
        addSection(content, sectionHeading("Recommended practice"), 3);
        addSection(content, recommendations, 4);
        GridBagConstraints filler = constraints(5);
        filler.weighty = 1;
        content.add(Box.createVerticalGlue(), filler);

        JScrollPane scroll = new JScrollPane(content);
        scroll.setName("learningReportScroll");
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.getAccessibleContext().setAccessibleName("Scrollable learning results");
        add(scroll, BorderLayout.CENTER);

        practice.setName("learningPractice");
        practice.addActionListener(event -> {
            if (report != null && practiceAction != null) {
                practiceAction.accept(report.recommendedTopics());
            }
        });
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        footer.setOpaque(false);
        footer.add(practice);
        add(footer, BorderLayout.SOUTH);
        render(null);
    }

    /** Replaces all displayed data. Null clears the panel when leaving or switching profiles. */
    public void render(LearningReport report) {
        this.report = report;
        topics.removeAll();
        if (report == null) {
            summary.setText("No report selected.");
            recommendations.setText("Select a personal report to view recommendations.");
            addSection(topics, text("No topic data."), 0);
        } else {
            summary.setText("Correct answers: " + report.correct() + " / " + report.attempts()
                    + "\nAccuracy: " + accuracy(report.correct(), report.attempts()));
            if (report.topics().isEmpty()) {
                addSection(topics, text("No topic attempts yet."), 0);
            } else {
                int row = 0;
                for (TopicStats topic : report.topics()) {
                    addSection(topics, topicRow(topic), row++);
                }
            }
            if (report.attempts() == 0) {
                recommendations.setText("Complete a question to build your learning report.");
            } else if (report.recommendedTopics().isEmpty()) {
                recommendations.setText("No specific topics recommended. You can choose what to practice.");
            } else {
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < report.recommendedTopics().size(); i++) {
                    text.append(i + 1).append(". ")
                            .append(topicLabeler.apply(report.recommendedTopics().get(i))).append('\n');
                }
                recommendations.setText(text.toString().stripTrailing());
            }
        }
        summary.setCaretPosition(0);
        recommendations.setCaretPosition(0);
        refreshPractice();
        visualRefresh.run();
        topics.revalidate();
        revalidate();
        repaint();
    }

    public void setVisualRefresh(Runnable action) { visualRefresh = java.util.Objects.requireNonNull(action); }

    public void setPracticeAction(Consumer<List<TopicId>> action) {
        practiceAction = action;
        refreshPractice();
    }

    /** Allows the controller to supply the same labels used by the topic-selection screen. */
    public void setTopicLabeler(Function<TopicId, String> labeler) {
        topicLabeler = java.util.Objects.requireNonNull(labeler);
        render(report);
    }

    private void refreshPractice() {
        practice.setEnabled(report != null && practiceAction != null);
    }

    private JPanel topicRow(TopicStats topic) {
        JPanel row = new JPanel(new BorderLayout(0, 3));
        row.setOpaque(false);
        row.setName("topicRow-" + topic.topic().name());
        String name = topicLabeler.apply(topic.topic());
        String counts = topic.correct() + " / " + topic.attempts() + " correct";
        String rate = accuracy(topic.correct(), topic.attempts());
        JTextArea label = text(name + "\n" + counts + " | " + rate);
        label.setName("topicLabel-" + topic.topic().name());
        JProgressBar bar = new JProgressBar(0, 1000);
        bar.setName("topicAccuracy-" + topic.topic().name());
        bar.setValue(topic.attempts() == 0 ? 0
                : (int) Math.round(1000.0 * topic.correct() / topic.attempts()));
        bar.setForeground(UiTheme.ROYAL_BLUE);
        bar.setBackground(UiTheme.LIGHT_SURFACE);
        bar.setStringPainted(true);
        bar.setString(rate);
        bar.getAccessibleContext().setAccessibleName(name + ": " + counts + ", accuracy " + rate);
        row.add(label, BorderLayout.NORTH);
        row.add(bar, BorderLayout.CENTER);
        return row;
    }

    private static String accuracy(int correct, int attempts) {
        if (attempts == 0) return "Not available";
        if (correct == 0) return "0%";
        if (correct == attempts) return "100%";
        return String.format(Locale.ROOT, "%.1f%%", 100.0 * correct / attempts);
    }

    private static JTextArea textArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setForeground(UiTheme.PLUM);
        area.setFont(UIManager.getFont("Label.font"));
        return area;
    }

    private static JTextArea text(String value) {
        JTextArea area = textArea();
        area.setText(value);
        return area;
    }

    private static JLabel sectionHeading(String title) {
        JLabel label = new JLabel(title);
        label.setForeground(UiTheme.GOLD_INK);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 15f));
        return label;
    }

    private static GridBagConstraints constraints(int row) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.FIRST_LINE_START;
        c.insets = new Insets(6, 6, 6, 6);
        return c;
    }

    private static void addSection(JPanel container, Component component, int row) {
        container.add(component, constraints(row));
    }

    private static String defaultLabel(TopicId topic) {
        return switch (topic) {
            case REQUIREMENTS -> "Requirements";
            case LIFECYCLE_AGILE -> "Life Cycle & Agile";
            case REVIEWS -> "Reviews";
            case MODELING_ARCHITECTURE -> "Modeling & Architecture";
            case DESIGN_PATTERNS -> "Design Patterns";
            case UI_DESIGN -> "User Interface Design";
            case WHITE_BLACK_TESTING -> "White/Black Box Testing";
            case TESTING_LIFECYCLE -> "Testing During Life Cycle";
            case SOFTWARE_EVOLUTION -> "Software Evolution";
            case UNCLASSIFIED -> "Unclassified";
        };
    }
}
