package View;

import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.QuestionDto;
import Model.TopicId;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Font;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.LayoutManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import javax.swing.AbstractAction;
import javax.swing.KeyStroke;
import java.util.function.IntConsumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.JTextArea;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;

/** Displays a pending question and its feedback on the Swing EDT. */
public final class QuestionView extends JPanel {
    private static final long serialVersionUID = 1L;

    // Match the existing GameView card and action button colors.
    private static final Color BACKGROUND = UiTheme.CREAM;
    private static final Color CARD = UiTheme.PAPER;
    private static final Color TEXT = UiTheme.PLUM;
    private static final Color MUTED = UiTheme.DARK_MUTED;
    private static final Color GOLD = UiTheme.GOLD;
    private static final Color BORDER = UiTheme.LIGHT_BORDER;
    private static final Color BUTTON_TEXT = UiTheme.PLUM;
    private static final Color DISABLED_BUTTON = UiTheme.LIGHT_SURFACE;

    private static final int ROW_GAP = 4;
    private static final int DEFAULT_CONTENT_WIDTH = 460;
    // Keep the question card from taking over the board in the stacked layout.
    private static final int MAX_PREFERRED_SCROLL_HEIGHT = 220;

    private final JTextArea prompt = new JTextArea();
    private static final Color CORRECT_BACKGROUND = new Color(0xDEEFE1);
    private static final Color CORRECT_TEXT = new Color(0x22634B);
    private static final Color INCORRECT_BACKGROUND = new Color(0xFBE0E2);
    private static final Color INCORRECT_TEXT = new Color(0xA1263C);

    private final JTextArea context = new JTextArea();
    private final JTextArea topicLabel = new JTextArea();
    private final JTextArea shortcutHint = new JTextArea("Keys 1–4: choose an answer.");
    private final JButton tutorButton = new JButton("Ask Tutor");
    private final JLabel feedback = new JLabel(" ");
    private final JButton continueButton = new JButton("Continue");
    private final AnswerButton[] answers = new AnswerButton[4];
    private final QuestionContent content = new QuestionContent();
    private final JScrollPane scroll = new JScrollPane(
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
            JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    private int viewportWidth;
    private int correctOption = -1;
    private int selectedOption = -1;
    private Runnable continueAction;
    private QuestionDto bonusQuestion;
    private UUID answeredEventId;
    private UUID questionOccurrence;
    private boolean highContrast;
    private boolean keyboardHints = true;
    private Boolean feedbackCorrect;
    private Consumer<UUID> tutorAction;
    private Function<TopicId, String> topicLabeler = topic -> topic.name().replace('_', ' ');

    public QuestionView(IntConsumer onAnswer) {
        Objects.requireNonNull(onAnswer, "onAnswer");

        setLayout(new BorderLayout(0, 4));
        setBackground(CARD);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1, true),
                BorderFactory.createEmptyBorder(5, 12, 5, 12)));

        getAccessibleContext().setAccessibleName("Question and answers");
        prompt.setName("question.prompt");
        prompt.getAccessibleContext().setAccessibleName("Question text");
        prompt.setEditable(false);
        prompt.setLineWrap(true);
        prompt.setWrapStyleWord(true);
        prompt.setBackground(CARD);
        prompt.setForeground(TEXT);
        prompt.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        context.setForeground(MUTED);
        context.setEditable(false);
        context.setFocusable(false);
        context.setOpaque(false);
        context.setLineWrap(true);
        context.setWrapStyleWord(true);
        context.setFont(prompt.getFont().deriveFont(Font.PLAIN));
        context.setVisible(false);
        topicLabel.setName("question.topic");
        topicLabel.setForeground(MUTED);
        topicLabel.setEditable(false);
        topicLabel.setFocusable(false);
        topicLabel.setOpaque(false);
        topicLabel.setLineWrap(true);
        topicLabel.setWrapStyleWord(true);
        topicLabel.setFont(context.getFont());
        topicLabel.getAccessibleContext().setAccessibleName("Study topic");
        topicLabel.setVisible(false);
        content.add(context);
        content.add(topicLabel);
        shortcutHint.setEditable(false);
        shortcutHint.setFocusable(false);
        shortcutHint.setOpaque(false);
        shortcutHint.setLineWrap(true);
        shortcutHint.setWrapStyleWord(true);
        shortcutHint.setForeground(MUTED);
        shortcutHint.setFont(context.getFont());
        shortcutHint.setVisible(false);
        content.add(shortcutHint);
        content.add(prompt);
        for (int index = 0; index < answers.length; index++) {
            int selectedIndex = index;
            AnswerButton button = new AnswerButton();
            button.setName("question.answer." + index);
            button.addActionListener(event -> {
                if (button.isEnabled()) {
                    // Lock all answers before notifying the controller.
                    selectedOption = selectedIndex;
                    disableAnswers();
                    onAnswer.accept(selectedIndex);
                }
            });
            answers[index] = button;
            content.add(button);
            String shortcut = "question.select." + index;
            getActionMap().put(shortcut, new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    if (isVisible() && bonusQuestion != null && button.isEnabled()) button.doClick(0);
                }
            });
        }
        scroll.setViewport(new AnswerViewport());
        scroll.setViewportView(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getViewport().addChangeListener(event -> {
            int width = scroll.getViewport().getExtentSize().width;
            if (width != viewportWidth) {
                viewportWidth = width;
                // Re-measure wrapping when the window or scrollbar changes the width.
                content.revalidate();
                scroll.revalidate();
            }
        });
        add(scroll, BorderLayout.CENTER);

        feedback.setName("question.feedback");
        feedback.getAccessibleContext().setAccessibleName("Answer feedback");
        feedback.setForeground(MUTED);
        feedback.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        styleButton(continueButton, GOLD, BUTTON_TEXT);
        continueButton.addActionListener(event -> {
            // Clear the callback before invoking it to prevent a second submission.
            Runnable action = continueAction;
            clearContinue();
            if (action != null) {
                action.run();
            }
        });

        tutorButton.setName("question.tutor");
        styleButton(tutorButton, GOLD, BUTTON_TEXT);
        tutorButton.getAccessibleContext().setAccessibleDescription("Ask about the confirmed answer");
        tutorButton.addActionListener(event -> {
            UUID confirmed = answeredEventId;
            Consumer<UUID> action = tutorAction;
            if (isVisible() && tutorButton.isEnabled() && confirmed != null && action != null) {
                action.accept(confirmed);
            }
        });
        JPanel footer = new JPanel(new BorderLayout(12, 4));
        footer.setOpaque(false);
        footer.add(tutorButton, BorderLayout.NORTH);
        footer.add(feedback, BorderLayout.CENTER);
        footer.add(continueButton, BorderLayout.SOUTH);
        add(footer, BorderLayout.SOUTH);
        closeQuestion();
    }

    private static final class AnswerViewport extends JViewport {
        @Override
        public void scrollRectToVisible(Rectangle target) {
            Point before = getViewPosition();
            super.scrollRectToVisible(target);
            JViewport outer = (JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, getParent());
            if (outer != null) {
                Point after = getViewPosition();
                Rectangle visible = new Rectangle(target);
                visible.translate(before.x - after.x, before.y - after.y);
                visible = visible.intersection(new Rectangle(getExtentSize()));
                if (!visible.isEmpty()) {
                    outer.scrollRectToVisible(SwingUtilities.convertRectangle(this, visible, outer));
                }
            }
        }
    }

    public void setQuestionContext(String text) {
        context.setText(Objects.requireNonNull(text, "context"));
        context.setVisible(!text.isBlank());
        content.revalidate();
    }

    public void showQuestion(String text, List<String> options) {
        showQuestion(text, options, -1);
    }

    public void showQuestion(String text, List<String> options, int correctOption) {
        if (options.size() != answers.length) {
            throw new IllegalArgumentException("Expected exactly four answers.");
        }

        if (correctOption < -1 || correctOption >= answers.length) {
            throw new IllegalArgumentException("Invalid correct answer index.");
        }
        resetBonusQuestion();
        this.correctOption = correctOption;
        selectedOption = -1;
        clearContinue();
        prompt.setText(text);
        feedback.setText(" ");
        feedbackCorrect = null;
        for (int index = 0; index < answers.length; index++) {
            AnswerButton button = answers[index];
            button.setAnswer(options.get(index));
            button.setFeedbackMark("", null);
            button.setBackground(BACKGROUND);
            button.setForeground(TEXT);
            button.setEnabled(true);
        }
        refreshContrast();
        setVisible(true);
        scroll.getViewport().setViewPosition(new Point());
        content.revalidate();
        revalidate();
        repaint();
    }

    /** A bonus question carries no correct option until the controller confirms the answer. */
    public void showQuestion(QuestionDto question) {
        showQuestion(question, null);
    }

    /** Controllers with asynchronous feedback must supply the stable question occurrence. */
    public void showQuestion(QuestionDto question, UUID occurrenceId) {
        Objects.requireNonNull(question, "question");
        showQuestion(question.text(), question.options());
        bonusQuestion = question;
        questionOccurrence = occurrenceId;
        updateTopicLabel();
        for (int i = 0; i < answers.length; i++) {
            getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .put(KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, 0), "question.select." + i);
        }
        answers[0].requestFocusInWindow();
        content.revalidate();
        revalidate();
    }

    /** Accept only the controller's confirmed ANSWERED event for the displayed question. */
    public void showAnswerFeedback(AnswerDto answer, UUID eventId) {
        Objects.requireNonNull(answer, "answer");
        Objects.requireNonNull(eventId, "answered event ID");
        showAnswerFeedback(answer, eventId, null);
    }

    public void showAnswerFeedback(AnswerDto answer, UUID eventId, UUID occurrenceId) {
        Objects.requireNonNull(answer, "answer");
        Objects.requireNonNull(eventId, "answered event ID");
        if (!Objects.equals(questionOccurrence, occurrenceId)) return;
        if (bonusQuestion == null || !isVisible() || answer.questionId() != bonusQuestion.id()
                || answeredEventId != null) return;
        correctOption = answer.correctIndex();
        selectedOption = answer.selectedIndex();
        answeredEventId = eventId;
        shortcutHint.setVisible(false);
        showFeedback(answer.correct());
        updateTutorButton();
        if (tutorButton.isEnabled()) tutorButton.requestFocusInWindow();
    }

    public void setTutorAction(Consumer<UUID> action) {
        tutorAction = action;
        updateTutorButton();
    }

    public void setTopicLabeler(Function<TopicId, String> labeler) {
        topicLabeler = Objects.requireNonNull(labeler, "topic labeler");
        updateTopicLabel();
    }

    private void updateTopicLabel() {
        topicLabel.setText(bonusQuestion == null ? "" : "Topic: " + topicLabeler.apply(bonusQuestion.topic()));
        topicLabel.setVisible(bonusQuestion != null);
        shortcutHint.setVisible(keyboardHints && bonusQuestion != null && answeredEventId == null);
        content.revalidate();
        revalidate();
        repaint();
    }

    private void updateTutorButton() {
        boolean available = bonusQuestion != null && answeredEventId != null && tutorAction != null;
        tutorButton.setEnabled(available);
        tutorButton.setVisible(available);
        revalidate();
        repaint();
    }

    /** Invalidate prior bonus feedback without removing the controller's integration callbacks. */
    public void resetBonusQuestion() {
        if (bonusQuestion != null) {
            disableAnswers();
            clearContinue();
            correctOption = -1;
            selectedOption = -1;
            feedback.setText(" ");
            feedbackCorrect = null;
            for (AnswerButton answer : answers) answer.setFeedbackMark("", null);
        }
        bonusQuestion = null;
        answeredEventId = null;
        questionOccurrence = null;
        for (int i = 0; i < answers.length; i++) {
            getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .remove(KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, 0));
        }
        updateTopicLabel();
        updateTutorButton();
    }

    public void showFeedback(boolean correct) {
        disableAnswers();
        feedbackCorrect = correct;
        feedback.setText(correct ? "Correct answer" : "Incorrect answer");
        feedback.setForeground(correct ? CORRECT_TEXT : INCORRECT_TEXT);
        if (correctOption >= 0) {
            AnswerButton correctAnswer = answers[correctOption];
            correctAnswer.setBackground(CORRECT_BACKGROUND);
            correctAnswer.setForeground(CORRECT_TEXT);
            correctAnswer.setFeedbackMark("✓", "Correct option");
            if (!correct && selectedOption >= 0 && selectedOption != correctOption) {
                AnswerButton selectedAnswer = answers[selectedOption];
                selectedAnswer.setBackground(INCORRECT_BACKGROUND);
                selectedAnswer.setForeground(INCORRECT_TEXT);
                selectedAnswer.setFeedbackMark("×", "Your selection, incorrect");
            }
            correctAnswer.scrollRectToVisible(new Rectangle(0, 0, correctAnswer.getWidth(),
                    correctAnswer.getHeight()));
        }
        refreshContrast();
    }

    /** Preserve high-contrast colors during in-place question state updates. */
    public void setHighContrast(boolean enabled) {
        highContrast = enabled;
        refreshContrast();
    }

    public void setKeyboardHints(boolean enabled) {
        keyboardHints = enabled;
        updateTopicLabel();
    }

    private void refreshContrast() {
        setBackground(highContrast ? Color.BLACK : CARD);
        prompt.setBackground(highContrast ? Color.BLACK : CARD);
        prompt.setForeground(highContrast ? Color.WHITE : TEXT);
        for (JTextArea label : List.of(context, topicLabel, shortcutHint)) {
            label.setForeground(highContrast ? Color.WHITE : MUTED);
        }
        for (JButton action : List.of(tutorButton, continueButton)) {
            action.setBackground(highContrast ? Color.BLACK : GOLD);
            action.setForeground(highContrast ? Color.WHITE : BUTTON_TEXT);
        }
        feedback.setForeground(highContrast ? Color.WHITE : feedbackCorrect == null ? MUTED
                : feedbackCorrect ? CORRECT_TEXT : INCORRECT_TEXT);
        for (int index = 0; index < answers.length; index++) {
            AnswerButton button = answers[index];
            Color background = button.isEnabled() ? BACKGROUND : DISABLED_BUTTON;
            Color foreground = button.isEnabled() ? TEXT : MUTED;
            if (feedbackCorrect != null && index == correctOption) {
                background = CORRECT_BACKGROUND;
                foreground = CORRECT_TEXT;
            } else if (Boolean.FALSE.equals(feedbackCorrect) && index == selectedOption) {
                background = INCORRECT_BACKGROUND;
                foreground = INCORRECT_TEXT;
            }
            button.setBackground(highContrast ? Color.BLACK : background);
            button.setForeground(highContrast ? Color.WHITE : foreground);
        }
    }

    public void disableAnswers() {
        for (JButton button : answers) {
            button.setEnabled(false);
            button.setBackground(DISABLED_BUTTON);
            button.setForeground(MUTED);
        }
        refreshContrast();
    }

    public void showContinue(Runnable action) {
        continueAction = Objects.requireNonNull(action, "action");
        continueButton.setVisible(true);
        continueButton.requestFocusInWindow();
    }

    public void closeQuestion() {
        resetBonusQuestion();
        clearContinue();
        disableAnswers();
        setVisible(false);
    }

    /** Measure a wrapped text area at its allocated width, including its insets. */
    private static int wrappedHeight(JTextArea area, int width) {
        Insets insets = area.getInsets();
        javax.swing.text.View view = area.getUI().getRootView(area);
        view.setSize(Math.max(1, width - insets.left - insets.right), Integer.MAX_VALUE);
        return (int) Math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS))
                + insets.top + insets.bottom;
    }

    /** A real button with a non-interactive, plain-text wrapping label. */
    private static final class AnswerButton extends JButton {
        private static final long serialVersionUID = 1L;
        private final JLabel mark = new JLabel("", SwingConstants.CENTER) {
            @Override public boolean contains(int x, int y) { return false; }
            @Override public Dimension getPreferredSize() {
                var metrics = getFontMetrics(getFont());
                return new Dimension(Math.max(21, Math.max(metrics.stringWidth("✓"),
                        metrics.stringWidth("×")) + 4), getText().isEmpty() ? 1 : metrics.getHeight());
            }
        };
        private final JTextArea label = new JTextArea() {
            @Override
            public boolean contains(int x, int y) {
                // The whole answer remains a single mouse/keyboard target.
                return false;
            }
        };

        AnswerButton() {
            styleButton(this, BACKGROUND, TEXT);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(BORDER, 1, true),
                    BorderFactory.createEmptyBorder(4, 12, 4, 12)));
            putClientProperty("html.disable", Boolean.TRUE);
            setHorizontalAlignment(JButton.LEFT);
            setLayout(new BorderLayout(5, 0));
            mark.setFont(getFont().deriveFont(Font.BOLD, 16f));
            label.setEditable(false);
            label.setFocusable(false);
            label.setHighlighter(null);
            label.setOpaque(false);
            label.setBorder(null);
            label.setMargin(new Insets(0, 0, 0, 0));
            label.setLineWrap(true);
            label.setWrapStyleWord(true);
            label.setFont(getFont());
            label.setForeground(getForeground());
            addPropertyChangeListener("foreground", event -> {
                label.setForeground(getForeground());
                mark.setForeground(getForeground());
            });
            addPropertyChangeListener("font", event -> {
                label.setFont(getFont());
                mark.setFont(getFont().deriveFont(Font.BOLD, getFont().getSize2D() * 16f / 13f));
            });
            add(label, BorderLayout.CENTER);
            add(mark, BorderLayout.LINE_START);
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent event) {
                    scrollRectToVisible(new Rectangle(0, 0, getWidth(), getHeight()));
                }
            });
        }

        void setAnswer(String text) {
            // Keep getText(), accessibility and existing answer selection contracts unchanged.
            setText(text);
            label.setText(text);
        }

        void setFeedbackMark(String symbol, String description) {
            mark.setText(symbol);
            getAccessibleContext().setAccessibleDescription(description);
        }

        int heightAt(int width) {
            Insets insets = getInsets();
            Dimension markSize = mark.getPreferredSize();
            return Math.max(34, Math.max(markSize.height, wrappedHeight(label,
                    Math.max(1, width - insets.left - insets.right - markSize.width - 5)))
                    + insets.top + insets.bottom);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            // Paint the button background, then Swing paints the wrapping child label.
            // Do not paint the default single-line button text a second time.
            Graphics g = graphics.create();
            try {
                g.setColor(getModel().isArmed() && getModel().isPressed()
                        ? getBackground().darker() : getBackground());
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                if (isFocusPainted() && hasFocus()) {
                    g.setColor(Color.BLACK.equals(getBackground()) ? Color.WHITE : UiTheme.ROYAL_BLUE);
                    g.drawRoundRect(2, 2, Math.max(0, getWidth() - 5), Math.max(0, getHeight() - 5), 10, 10);
                }
            } finally {
                g.dispose();
            }
        }
    }

    /** A width-tracking scrollable stack: each row gets its own wrapped height. */
    private final class QuestionContent extends JPanel implements Scrollable {
        private static final long serialVersionUID = 1L;

        QuestionContent() {
            setOpaque(false);
            setLayout(new LayoutManager() {
                @Override public void addLayoutComponent(String name, Component component) { }
                @Override public void removeLayoutComponent(Component component) { }
                @Override public Dimension minimumLayoutSize(Container parent) {
                    return new Dimension(1, 1);
                }
                @Override public Dimension preferredLayoutSize(Container parent) {
                    return measure(availableWidth(), false);
                }
                @Override public void layoutContainer(Container parent) {
                    measure(Math.max(1, parent.getWidth()), true);
                }
            });
        }

        private int availableWidth() {
            if (getParent() != null && getParent().getWidth() > 0) {
                return getParent().getWidth();
            }
            int width = QuestionView.this.getWidth();
            if (width <= 0 && QuestionView.this.getParent() != null) {
                width = QuestionView.this.getParent().getWidth();
            }
            Insets insets = QuestionView.this.getInsets();
            return width > 0 ? Math.max(1, width - insets.left - insets.right)
                    : DEFAULT_CONTENT_WIDTH;
        }

        private Dimension measure(int width, boolean layout) {
            int y = 0;
            for (Component row : getComponents()) {
                if (!row.isVisible()) continue;
                if (y > 0) y += ROW_GAP;
                int height = row instanceof AnswerButton answer ? answer.heightAt(width)
                        : row instanceof JTextArea area ? wrappedHeight(area, width)
                        : row.getPreferredSize().height;
                if (layout) row.setBounds(0, y, width, height);
                y += height;
            }
            return new Dimension(width, y);
        }

        @Override public Dimension getPreferredScrollableViewportSize() {
            Dimension size = getPreferredSize();
            return new Dimension(size.width, Math.min(size.height, MAX_PREFERRED_SCROLL_HEIGHT));
        }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(1, prompt.getFontMetrics(prompt.getFont()).getHeight());
        }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            int size = orientation == SwingConstants.VERTICAL ? visible.height : visible.width;
            return Math.max(1, size - getScrollableUnitIncrement(visible, orientation, direction));
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static void styleButton(JButton button, Color background, Color foreground) {
        UiTheme.styleGameButton(button);
        button.setBackground(background);
        button.setForeground(foreground);
        button.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1, true),
                BorderFactory.createEmptyBorder(8, 12, 8, 12)));
    }

    private void clearContinue() {
        continueAction = null;
        continueButton.setVisible(false);
    }
}
