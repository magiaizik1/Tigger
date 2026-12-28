package View;

import Model.AccessProfile;
import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.QuestionDto;
import Model.Difficulty;
import Model.ExtraContracts.PracticeResult;
import Model.ExtraContracts.PracticeSnapshot;
import Model.TopicId;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Function;

/**
 * Practice view: renders immutable session DTOs and forwards user actions.
 * The controller owns sessions, persistence, tutor calls and screen navigation.
 * Construct and update Swing components on the EDT.
 */
public final class PracticePanel extends JPanel {
    @FunctionalInterface
    public interface PracticeStartAction {
        void start(List<TopicId> topics, Difficulty difficulty, int count);
    }

    private enum Screen { SETUP, QUESTION, RESULT }
    private enum Busy { NONE, START, ANSWER, NEXT }

    private final StudyTopicsPanel topics;
    private final JComboBox<Difficulty> difficulty = new JComboBox<>(Difficulty.values());
    private final JComboBox<Integer> count = new JComboBox<>(new Integer[]{5, 10, 15});
    private final JPanel questionArea = vertical();
    private final JPanel setupArea = vertical();
    private final JPanel resultArea = vertical();
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final JScrollPane scroll = new JScrollPane(body);

    private final JLabel progress = heading("Practice", "practiceProgress", 19);
    private final JTextArea prompt = textArea("practiceQuestion", "Practice question");
    private final JRadioButton[] options = new JRadioButton[4];
    private final ButtonGroup answerGroup = new ButtonGroup();
    private final JTextArea feedback = textArea("practiceFeedback", "Answer feedback");
    private JScrollPane feedbackScroll;
    private final JTextArea resultSummary = textArea("practiceResult", "Practice result");
    private final JTextArea topicResults = textArea("practiceTopicResults", "Topic results");
    private final JTextArea status = textArea("practiceStatus", "Practice status");

    private final JButton start = button("Start practice", "practiceStart", KeyEvent.VK_S);
    private final JButton submit = button("Submit answer", "practiceSubmit", KeyEvent.VK_S);
    private final JButton next = button("Next", "practiceNext", KeyEvent.VK_N);
    private final JButton tutor = button("Ask Tutor", "practiceTutor", KeyEvent.VK_T);
    private final JButton read = button("Read aloud", "practiceRead", KeyEvent.VK_L);
    private final JButton report = button("Learning report", "practiceReport", KeyEvent.VK_R);
    private final JButton again = button("Practice again", "practiceAgain", KeyEvent.VK_P);
    private final JButton back = button("Back", "practiceBack", KeyEvent.VK_B);

    private Screen screen = Screen.SETUP;
    private Busy busy = Busy.NONE;
    private PracticeSnapshot current;
    private PracticeResult result;
    // Every asynchronous operation has a unique identity, including retries.
    private UUID activeRequestId;
    private UUID resultRequestId;
    private UUID dispatchingRequestId;
    private Integer pendingAnswer;
    private boolean retryAnswer;
    private boolean retryNext;
    private AccessProfile accessProfile = AccessProfile.defaults();

    private PracticeStartAction startAction;
    private IntConsumer answerAction;
    private Runnable nextAction;
    private Consumer<UUID> tutorAction;
    private Consumer<String> readAloudAction;
    private Runnable returnAction;
    private Runnable reportAction;
    private Function<TopicId, String> topicLabeler = PracticePanel::defaultTopicLabel;

    public PracticePanel(StudyTopicsPanel topics) {
        super(new BorderLayout(10, 10));
        this.topics = Objects.requireNonNull(topics, "Study topics panel is required.");
        getAccessibleContext().setAccessibleName("Practice");
        setBackground(UiTheme.CREAM);
        setBorder(BorderFactory.createEmptyBorder(16, 18, 16, 18));

        add(progress, BorderLayout.NORTH);
        configureSetup();
        configureQuestion();
        configureResult();
        body.setOpaque(false);
        body.add(setupArea, Screen.SETUP.name());
        body.add(questionArea, Screen.QUESTION.name());
        body.add(resultArea, Screen.RESULT.name());
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(UiTheme.CREAM);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        scroll.getAccessibleContext().setAccessibleName("Practice content");
        add(scroll, BorderLayout.CENTER);

        status.setRows(2);
        status.setVisible(false);
        JPanel footer = vertical();
        footer.add(status);
        footer.add(actionRow(back));
        add(footer, BorderLayout.SOUTH);

        start.addActionListener(e -> startPractice());
        submit.addActionListener(e -> submitAnswer());
        next.addActionListener(e -> {
            if (next.isEnabled()) {
                runAction(Busy.NEXT, nextAction, "Finishing question...",
                        "Could not continue. Please retry.");
            }
        });
        tutor.addActionListener(e -> {
            if (tutor.isEnabled() && current != null && tutorAction != null) {
                tutorAction.accept(current.lastAnswerEventId());
            }
        });
        read.addActionListener(e -> {
            if (read.isEnabled() && readAloudAction != null) readAloudAction.accept(narrationText());
        });
        back.addActionListener(e -> {
            if (back.isEnabled()) {
                resultRequestId = null;
                returnAction.run();
            }
        });
        report.addActionListener(e -> { if (report.isEnabled()) reportAction.run(); });
        again.addActionListener(e -> { if (again.isEnabled()) showSetup(); });

        showSetup();
        applyAppearance(this);
    }

    private void configureSetup() {
        NavigationButtonStyle.combo(difficulty);
        NavigationButtonStyle.combo(count);
        difficulty.setName("practiceDifficulty");
        count.setName("practiceCount");
        setupArea.add(heading("Start practice", "practiceSetupHeading", 17));
        topics.setAlignmentX(Component.LEFT_ALIGNMENT);
        setupArea.add(topics);
        setupArea.add(labeled("Difficulty", difficulty, KeyEvent.VK_D));
        setupArea.add(labeled("Number of questions", count, KeyEvent.VK_C));
        setupArea.add(text("If fewer questions are available, the session uses the remaining pool."));
        setupArea.add(actionRow(start));
    }

    private void configureQuestion() {
        prompt.setFont(prompt.getFont().deriveFont(Font.BOLD, 17f));
        questionArea.add(readableText(prompt, 4));
        for (int i = 0; i < options.length; i++) {
            JRadioButton option = new JRadioButton();
            options[i] = option;
            option.setName("practiceOption" + i);
            option.setMnemonic(KeyEvent.VK_1 + i);
            option.setOpaque(false);
            option.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
            option.setAlignmentX(Component.LEFT_ALIGNMENT);
            option.setForeground(UiTheme.PLUM);
            answerGroup.add(option);
            option.addActionListener(e -> refreshControls());
            questionArea.add(option);
            questionArea.add(Box.createVerticalStrut(4));
        }
        feedback.setVisible(false);
        feedbackScroll = readableText(feedback, 4);
        feedbackScroll.setVisible(false);
        questionArea.add(feedbackScroll);
        questionArea.add(actionRow(submit, next));
        questionArea.add(actionRow(tutor, read));
    }

    private void configureResult() {
        resultSummary.setRows(2);
        resultSummary.setFont(resultSummary.getFont().deriveFont(Font.BOLD, 18f));
        resultArea.add(readableText(resultSummary, 3));
        resultArea.add(heading("Results by topic", "practiceTopicHeading", 16));
        resultArea.add(readableText(topicResults, 6));
        resultArea.add(actionRow(report, again));
    }

    public void setStartAction(PracticeStartAction action) {
        startAction = action;
        refreshControls();
    }
    public void setAnswerAction(IntConsumer action) {
        answerAction = action;
        refreshControls();
    }
    public void setNextAction(Runnable action) {
        nextAction = action;
        refreshControls();
    }
    public void setTutorAction(Consumer<UUID> action) {
        tutorAction = action;
        refreshControls();
    }
    public void setReturnAction(Runnable action) {
        returnAction = action;
        refreshControls();
    }
    public void setReportAction(Runnable action) {
        reportAction = action;
        refreshControls();
    }
    public void setReadAloudAction(Consumer<String> action) {
        readAloudAction = action;
        refreshControls();
    }

    /** Main may supply catalog::label for consistent labels across learning screens. */
    public void setTopicLabeler(Function<TopicId, String> topicLabeler) {
        this.topicLabeler = Objects.requireNonNull(topicLabeler);
        if (result != null) showResultBody();
    }

    /** Return to setup; no session or persistence operation is performed here. */
    public void showSetup() {
        activeRequestId = null;
        resultRequestId = null;
        current = null;
        result = null;
        busy = Busy.NONE;
        pendingAnswer = null;
        retryAnswer = false;
        retryNext = false;
        answerGroup.clearSelection();
        setStatus("");
        progress.setText("Practice");
        show(Screen.SETUP);
        refreshControls();
    }

    /** Use when entering practice from a learning report's recommendation. */
    public void showSetup(List<TopicId> recommendedTopics) {
        topics.setPreferences(List.copyOf(recommendedTopics));
        showSetup();
    }

    private void startPractice() {
        if (!start.isEnabled()) return;
        List<TopicId> selected = List.copyOf(topics.getPreferences());
        Difficulty level = (Difficulty) difficulty.getSelectedItem();
        Integer size = (Integer) count.getSelectedItem();
        if (level == null || size == null) return;
        runAction(Busy.START, () -> startAction.start(selected, level, size),
                "Starting practice...", "Could not start practice. Please retry.");
    }

    private void submitAnswer() {
        if (!submit.isEnabled() || current == null) return;
        int chosen = pendingAnswer == null ? selectedAnswer() : pendingAnswer;
        if (chosen < 0) return;
        pendingAnswer = chosen;
        retryAnswer = false;
        runAction(Busy.ANSWER, () -> answerAction.accept(chosen),
                "Saving answer...", "Could not save the answer. Please retry the same answer.");
    }

    private int selectedAnswer() {
        for (int i = 0; i < options.length; i++) {
            if (options[i].isSelected()) return i;
        }
        return -1;
    }

    /**
     * Capture this ID on the EDT inside start/answer/next callbacks, BEFORE
     * scheduling a worker. Deliver the same ID with every response/error.
     */
    public UUID activeRequestId() {
        return activeRequestId;
    }

    private void runAction(Busy operation, Runnable action, String message, String failureMessage) {
        if (busy != Busy.NONE || action == null) return;
        UUID requestId = UUID.randomUUID();
        activeRequestId = requestId;
        resultRequestId = null;
        busy = operation;
        setStatus(message);
        refreshControls();
        UUID previous = dispatchingRequestId;
        dispatchingRequestId = requestId;
        try {
            action.run();
        } catch (RuntimeException failure) {
            showError(requestId, failureMessage);
        } finally {
            dispatchingRequestId = previous;
        }
    }

    /** Legacy shortcut is safe only for a synchronous callback on the EDT. */
    public void showError(String message) {
        showError(dispatchingRequestId, message);
    }

    /** Call on EDT with the ID captured when the operation was started. */
    public void showError(UUID requestId, String message) {
        Objects.requireNonNull(message, "Error message is required.");
        if (requestId == null) return;
        if (!requestId.equals(activeRequestId)) {
            if (requestId.equals(resultRequestId) && result == null && current != null && current.finished()) {
                resultRequestId = null;
                setStatus(message);
            }
            return;
        }
        if (busy == Busy.ANSWER) retryAnswer = pendingAnswer != null;
        if (busy == Busy.NEXT) retryNext = true;
        activeRequestId = null;
        busy = Busy.NONE;
        setStatus(message);
        refreshControls();
    }

    /** Legacy shortcut is safe only during the synchronous request callback. */
    public void render(PracticeSnapshot snapshot) {
        render(dispatchingRequestId, snapshot);
    }

    public void render(UUID requestId, PracticeSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "Practice snapshot is required.");
        if (requestId == null || !requestId.equals(activeRequestId)) return;
        if (busy == Busy.START) {
            if (current != null || screen != Screen.SETUP) return;
        } else {
            if (current == null || !current.sessionId().equals(snapshot.sessionId())
                    || snapshot.total() != current.total() || isStale(snapshot)
                    || snapshot.equals(current)) return;
            if (busy == Busy.ANSWER) {
                if (snapshot.finished() || snapshot.questionNumber() != current.questionNumber()
                        || snapshot.lastAnswer() == null || pendingAnswer == null
                        || snapshot.lastAnswer().selectedIndex() != pendingAnswer) return;
            } else if (busy == Busy.NEXT) {
                if (current.lastAnswer() == null || snapshot.lastAnswer() != null
                        || (snapshot.finished()
                            ? current.questionNumber() != current.total()
                            : snapshot.questionNumber() != current.questionNumber() + 1)) return;
            } else return;
        }
        activeRequestId = null;
        resultRequestId = snapshot.finished() ? requestId : null;
        boolean sameQuestion = current != null && current.sessionId().equals(snapshot.sessionId())
                && current.questionNumber() == snapshot.questionNumber()
                && !current.finished() && !snapshot.finished();
        boolean resetAnswer = !sameQuestion || snapshot.lastAnswer() != null;
        current = snapshot;
        result = null;
        busy = Busy.NONE;
        if (resetAnswer) {
            pendingAnswer = null;
            retryAnswer = false;
            retryNext = false;
            answerGroup.clearSelection();
        }
        setStatus("");
        if (snapshot.finished()) {
            renderSummary(snapshot.total(), snapshot.correct());
            topicResults.setText(snapshot.total() == 0 ? "No topic results." : "Loading topic results...");
            show(Screen.RESULT);
        } else {
            progress.setText("Question " + snapshot.questionNumber() + " of " + snapshot.total());
            renderQuestion(snapshot);
            show(Screen.QUESTION);
            if (!sameQuestion) scroll.getVerticalScrollBar().setValue(0);
        }
        refreshControls();
    }

    private boolean isStale(PracticeSnapshot incoming) {
        if (current == null || !current.sessionId().equals(incoming.sessionId())) return false;
        if (current.finished() && !incoming.finished()) return true;
        if (incoming.questionNumber() < current.questionNumber()) return true;
        return incoming.questionNumber() == current.questionNumber()
                && current.lastAnswer() != null && incoming.lastAnswer() == null && !incoming.finished();
    }

    private void renderQuestion(PracticeSnapshot snapshot) {
        QuestionDto question = snapshot.question();
        prompt.setText(question.text());
        prompt.setCaretPosition(0);
        for (int i = 0; i < options.length; i++) {
            String label = (char) ('A' + i) + ". " + question.options().get(i);
            options[i].setText("<html><div style='width:340px'>" + html(label) + "</div></html>");
            options[i].getAccessibleContext().setAccessibleName(label);
        }

        AnswerDto answer = snapshot.lastAnswer();
        feedback.setVisible(answer != null);
        feedbackScroll.setVisible(answer != null);
        if (answer != null) {
            options[answer.selectedIndex()].setSelected(true);
            String chosen = question.options().get(answer.selectedIndex());
            String correct = question.options().get(answer.correctIndex());
            feedback.setText((answer.correct() ? "Correct!" : "Incorrect.") +
                    "\nYour answer: " + chosen + "\nCorrect answer: " + correct);
            feedback.setCaretPosition(0);
        } else {
            feedback.setText("");
        }
    }

    /** Synchronous shortcut; asynchronous result retrieval must pass the request ID. */
    public void renderResult(PracticeResult value) {
        renderResult(dispatchingRequestId, value);
    }

    public void renderResult(UUID requestId, PracticeResult value) {
        Objects.requireNonNull(value, "Practice result is required.");
        if (requestId == null || !requestId.equals(resultRequestId)
                || current == null || !current.finished()
                || !current.sessionId().equals(value.sessionId())
                || current.total() != value.total() || current.correct() != value.correct()) return;
        resultRequestId = null;
        result = value;
        busy = Busy.NONE;
        pendingAnswer = null;
        retryAnswer = false;
        retryNext = false;
        setStatus("");
        showResultBody();
        show(Screen.RESULT);
        refreshControls();
    }

    private void showResultBody() {
        renderSummary(result.total(), result.correct());
        StringBuilder text = new StringBuilder();
        for (var stats : result.topics()) {
            text.append(topicLabeler.apply(stats.topic())).append(": ")
                    .append(stats.correct()).append(" / ").append(stats.attempts())
                    .append(" correct\n");
        }
        topicResults.setText(text.isEmpty() ? "No topic results." : text.toString().stripTrailing());
        topicResults.setCaretPosition(0);
    }

    private void renderSummary(int total, int correct) {
        progress.setText(total == 0 ? "Practice" : "Practice complete");
        if (total == 0) {
            resultSummary.setText("No questions available for these settings. Choose different topics or difficulty.");
        } else {
            resultSummary.setText("Correct answers: " + correct + " / " + total
                    + "\nAccuracy: " + Math.round(100.0 * correct / total) + "%");
        }
        resultSummary.setCaretPosition(0);
    }

    private void refreshControls() {
        boolean ready = busy == Busy.NONE;
        boolean setup = screen == Screen.SETUP;
        boolean question = screen == Screen.QUESTION && current != null && !current.finished();
        boolean unanswered = question && current.lastAnswer() == null;
        boolean answered = question && current.lastAnswer() != null;

        difficulty.setEnabled(setup && ready);
        count.setEnabled(setup && ready);
        // M17 owns the internal enabled/disabled state of its ranked combo boxes.
        topics.setVisible(setup && ready);
        start.setEnabled(setup && ready && startAction != null);
        for (JRadioButton option : options) {
            if (option != null) option.setEnabled(unanswered && ready && pendingAnswer == null);
        }
        submit.setEnabled(unanswered && ready && answerAction != null
                && (pendingAnswer == null ? selectedAnswer() >= 0 : retryAnswer));
        submit.setText(retryAnswer ? "Retry answer" : "Submit answer");
        next.setEnabled(answered && ready && nextAction != null);
        next.setText(retryNext ? "Retry next" : answered && current.questionNumber() == current.total()
                ? "Finish" : "Next");
        tutor.setEnabled(answered && ready && tutorAction != null && current.lastAnswerEventId() != null);
        read.setEnabled(question && ready && readAloudAction != null);
        report.setEnabled(screen == Screen.RESULT && result != null
                && ready && reportAction != null);
        again.setEnabled(screen == Screen.RESULT && ready);
        back.setEnabled(ready && returnAction != null);
    }

    private String narrationText() {
        StringBuilder spoken = new StringBuilder(progress.getText()).append(". ").append(prompt.getText());
        for (int i = 0; i < current.question().options().size(); i++) {
            spoken.append(". Option ").append((char) ('A' + i)).append(": ")
                    .append(current.question().options().get(i));
        }
        if (current.lastAnswer() != null) spoken.append(". ").append(feedback.getText());
        return spoken.toString();
    }

    private void show(Screen value) {
        boolean changed = screen != value;
        screen = value;
        cards.show(body, value.name());
        if (changed) scroll.getVerticalScrollBar().setValue(0);
        revalidate();
        repaint();
    }

    private void setStatus(String message) {
        status.setText(message);
        status.setVisible(!message.isBlank());
        status.setCaretPosition(0);
        revalidate();
    }

    /** Uses the common accessibility DTO; narration stays a controller callback. */
    public void setAccessProfile(AccessProfile profile) {
        Objects.requireNonNull(profile, "Accessibility profile is required.");
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setAccessProfile(profile));
            return;
        }
        accessProfile = profile;
        applyAppearance(this);
        revalidate();
        repaint();
    }

    private record Appearance(Font font, Color foreground, Color background, boolean opaque,
                              Color caret, Color selection, Color selectedText) {}

    private void applyAppearance(Component component) {
        if (component instanceof JComponent c) {
            if (c.getClientProperty("practice.originalAppearance") == null) {
                JTextComponent text = c instanceof JTextComponent t ? t : null;
                c.putClientProperty("practice.originalAppearance",
                        new Appearance(c.getFont(), c.getForeground(), c.getBackground(), c.isOpaque(),
                                text == null ? null : text.getCaretColor(),
                                text == null ? null : text.getSelectionColor(),
                                text == null ? null : text.getSelectedTextColor()));
            }
            Appearance original = (Appearance) c.getClientProperty("practice.originalAppearance");
            boolean contrast = accessProfile.highContrast();
            if (original.font() != null) {
                c.setFont(original.font().deriveFont(original.font().getSize2D()
                        * accessProfile.textPercent() / 100f));
            }
            // Keep the existing combo look and feel; the renderer uses its own selection colors.
            if (!(c instanceof JComboBox<?>)) {
                c.setForeground(contrast ? Color.WHITE :
                        original.foreground());
                c.setBackground(contrast ? Color.BLACK : original.background());
                c.setOpaque(contrast || original.opaque());
            }
            if (c instanceof JTextComponent text) {
                text.setCaretColor(contrast ? Color.WHITE : original.caret());
                text.setSelectionColor(contrast ? Color.WHITE : original.selection());
                text.setSelectedTextColor(contrast ? Color.BLACK : original.selectedText());
            }
        }
        if (component instanceof Container container && !(component instanceof JComboBox<?>)
                && !(component instanceof AbstractButton) && !(component instanceof JTextComponent)
                && !(component instanceof JScrollBar)) {
            for (Component child : container.getComponents()) applyAppearance(child);
        }
    }

    private static JPanel vertical() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return panel;
    }

    private static JPanel actionRow(JButton... buttons) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 5));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (JButton button : buttons) row.add(button);
        return row;
    }

    private static JPanel labeled(String label, JComponent input, int mnemonic) {
        JPanel row = new JPanel(new BorderLayout(6, 4));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel title = heading(label, "", 14);
        title.setLabelFor(input);
        title.setDisplayedMnemonic(mnemonic);
        input.getAccessibleContext().setAccessibleName(label);
        row.add(title, BorderLayout.NORTH);
        row.add(input, BorderLayout.CENTER);
        row.setBorder(BorderFactory.createEmptyBorder(5, 0, 5, 0));
        return row;
    }

    private static JLabel heading(String text, String name, int fontSize) {
        JLabel label = new JLabel(text);
        label.setName(name);
        label.setFont(label.getFont().deriveFont(Font.BOLD, (float) fontSize));
        label.setForeground(UiTheme.PLUM);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JTextArea textArea(String name, String accessibleName) {
        JTextArea area = new JTextArea();
        area.setName(name);
        area.getAccessibleContext().setAccessibleName(accessibleName);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setColumns(30);
        area.setForeground(UiTheme.PLUM);
        area.setBackground(UiTheme.PAPER);
        area.setAlignmentX(Component.LEFT_ALIGNMENT);
        area.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        return area;
    }

    private static JScrollPane readableText(JTextArea area, int rows) {
        area.setRows(rows);
        JScrollPane pane = new JScrollPane(area, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setAlignmentX(Component.LEFT_ALIGNMENT);
        pane.getVerticalScrollBar().setUnitIncrement(16);
        pane.getAccessibleContext().setAccessibleName(area.getAccessibleContext().getAccessibleName());
        return pane;
    }

    private static JTextArea text(String message) {
        JTextArea area = textArea("", "Practice instructions");
        area.setText(message);
        area.setRows(2);
        return area;
    }

    private static JButton button(String label, String name, int mnemonic) {
        JButton button = new JButton(label);
        button.setName(name);
        button.setMnemonic(mnemonic);
        if (name.equals("practiceStart") || name.equals("practiceSubmit") || name.equals("practiceNext"))
            NavigationButtonStyle.primary(button);
        else NavigationButtonStyle.shell(button);
        return button;
    }

    private static String defaultTopicLabel(TopicId topic) {
        String name = topic.name().replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String html(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("\n", "<br>");
    }
}
