package View;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/** Displays a pending question and its feedback on the Swing EDT. */
public final class QuestionView extends JPanel {
    private static final long serialVersionUID = 1L;

    // Match the existing GameView card and action button colors.
    private static final Color BACKGROUND = new Color(22, 28, 46);
    private static final Color CARD = new Color(35, 44, 65);
    private static final Color TEXT = new Color(250, 245, 232);
    private static final Color MUTED = new Color(185, 195, 213);
    private static final Color GOLD = new Color(238, 185, 94);
    private static final Color BORDER = new Color(139, 111, 66);
    private static final Color BUTTON_TEXT = new Color(55, 32, 17);
    private static final Color DISABLED_BUTTON = new Color(65, 74, 94);

    private final JTextArea prompt = new JTextArea() {
        @Override
        public Dimension getPreferredSize() {
            if (QuestionView.this.getParent() == null
                    || QuestionView.this.getParent().getWidth() <= 0) {
                return super.getPreferredSize();
            }
            Insets cardInsets = QuestionView.this.getInsets();
            Insets textInsets = getInsets();
            int width = Math.max(1, QuestionView.this.getParent().getWidth()
                    - cardInsets.left - cardInsets.right);

            // Measure wrapping before BorderLayout allocates the question header.
            javax.swing.text.View textView = getUI().getRootView(this);
            textView.setSize(Math.max(1, width - textInsets.left - textInsets.right),
                    Integer.MAX_VALUE);
            int height = (int) Math.ceil(textView.getPreferredSpan(
                    javax.swing.text.View.Y_AXIS)) + textInsets.top + textInsets.bottom;
            return new Dimension(width, height);
        }
    };
    private final JLabel context = new JLabel();
    private final JLabel feedback = new JLabel(" ");
    private final JButton continueButton = new JButton("Continue");
    private final JButton[] answers = new JButton[4];
    private Runnable continueAction;

    public QuestionView(IntConsumer onAnswer) {
        Objects.requireNonNull(onAnswer, "onAnswer");

        setLayout(new BorderLayout(0, 4));
        setBackground(CARD);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER),
                BorderFactory.createEmptyBorder(5, 12, 5, 12)));

        prompt.setEditable(false);
        prompt.setLineWrap(true);
        prompt.setWrapStyleWord(true);
        prompt.setBackground(CARD);
        prompt.setForeground(TEXT);
        prompt.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        context.setForeground(TEXT);
        context.setVisible(false);
        JPanel header = new JPanel(new BorderLayout(0, 4));
        header.setOpaque(false);
        header.add(context, BorderLayout.NORTH);
        header.add(prompt, BorderLayout.CENTER);
        add(header, BorderLayout.NORTH);

        JPanel answerPanel = new JPanel(new GridLayout(0, 1, 0, 4));
        answerPanel.setOpaque(false);
        for (int index = 0; index < answers.length; index++) {
            int selectedIndex = index;
            JButton button = new JButton();
            styleButton(button, BACKGROUND, TEXT);
            button.setHorizontalAlignment(JButton.LEFT);
            button.addActionListener(event -> {
                if (button.isEnabled()) {
                    // Lock all answers before notifying the controller.
                    disableAnswers();
                    onAnswer.accept(selectedIndex);
                }
            });
            answers[index] = button;
            answerPanel.add(button);
        }
        add(answerPanel, BorderLayout.CENTER);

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

        JPanel footer = new JPanel(new BorderLayout(12, 0));
        footer.setOpaque(false);
        footer.add(feedback, BorderLayout.CENTER);
        footer.add(continueButton, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        closeQuestion();
    }

    public void setQuestionContext(String text) {
        context.setText(Objects.requireNonNull(text, "context"));
        context.setVisible(!text.isBlank());
    }

    public void showQuestion(String text, List<String> options) {
        if (options.size() != answers.length) {
            throw new IllegalArgumentException("Expected exactly four answers.");
        }

        clearContinue();
        prompt.setText(text);
        feedback.setText(" ");
        for (int index = 0; index < answers.length; index++) {
            JButton button = answers[index];
            button.setText(options.get(index));
            button.setBackground(BACKGROUND);
            button.setForeground(TEXT);
            button.setEnabled(true);
        }
        setVisible(true);
    }

    public void showFeedback(boolean correct) {
        disableAnswers();
        feedback.setText(correct ? "Correct answer" : "Incorrect answer");
    }

    public void disableAnswers() {
        for (JButton button : answers) {
            button.setEnabled(false);
            button.setBackground(DISABLED_BUTTON);
            button.setForeground(MUTED);
        }
    }

    public void showContinue(Runnable action) {
        continueAction = Objects.requireNonNull(action, "action");
        continueButton.setVisible(true);
    }

    public void closeQuestion() {
        clearContinue();
        disableAnswers();
        setVisible(false);
    }

    private static void styleButton(JButton button, Color background, Color foreground) {
        button.setOpaque(true);
        button.setBackground(background);
        button.setForeground(foreground);
        button.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER),
                BorderFactory.createEmptyBorder(3, 12, 3, 12)));
    }

    private void clearContinue() {
        continueAction = null;
        continueButton.setVisible(false);
    }
}