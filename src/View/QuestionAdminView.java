package View;

import Model.Difficulty;
import Model.Question;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;
import java.util.ArrayList;
import java.util.OptionalInt;
import java.util.function.IntConsumer;

/** Displays question data and collects edits; does not access storage. */
public class QuestionAdminView extends JPanel {
    private final DefaultTableModel tableModel = new DefaultTableModel(
            new String[]{"ID", "Question", "Difficulty", "Answer 1", "Answer 2",
                    "Answer 3", "Answer 4", "Correct answer"}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
        @Override public Class<?> getColumnClass(int column) {
            return column == 0 ? Integer.class : String.class;
        }
    };
    private final JTable questionsTable = new JTable(tableModel);
    private final JTextArea questionText = new JTextArea(3, 35);
    private final JTextField[] answerFields = new JTextField[4];
    private final JComboBox<Difficulty> difficultyBox = new JComboBox<>(Difficulty.values());
    private final ButtonGroup correctAnswerGroup = new ButtonGroup();
    private final JRadioButton[] correctButtons = new JRadioButton[4];
    private final JButton addButton = new JButton("Add");
    private final JButton updateButton = new JButton("Update");
    private final JButton deleteButton = new JButton("Delete");
    private final JButton clearButton = new JButton("New / Clear");
    private final JButton logoutButton = new JButton("Logout");
    private final JLabel statusLabel = new JLabel(" ");
    private Integer selectedQuestionId;
    private List<Question> questions = List.of();
    private boolean busy;
    private boolean questionBankAvailable;
    private Runnable addAction, updateAction, logoutAction;
    private IntConsumer deleteAction;

    public QuestionAdminView() {
        super(new BorderLayout(10, 10));
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JLabel title = new JLabel("Question Management");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        add(title, BorderLayout.NORTH);
        questionsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        installLiteralCellRenderer();
        questionsTable.setAutoCreateRowSorter(true);
        questionsTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths = {65, 280, 100, 170, 170, 170, 170, 170};
        for (int i = 0; i < widths.length; i++)
            questionsTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        questionsTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) loadSelection();
        });

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 5, 3, 5);
        c.fill = GridBagConstraints.HORIZONTAL;
        questionText.setLineWrap(true);
        questionText.setWrapStyleWord(true);
        addField(form, c, 0, "Question", new JScrollPane(questionText));
        addField(form, c, 1, "Difficulty", difficultyBox);
        for (int i = 0; i < 4; i++) {
            answerFields[i] = new JTextField(25);
            correctButtons[i] = new JRadioButton("Correct");
            correctButtons[i].setActionCommand(Integer.toString(i));
            correctAnswerGroup.add(correctButtons[i]);
            JPanel answer = new JPanel(new BorderLayout(5, 0));
            answer.add(answerFields[i], BorderLayout.CENTER);
            answer.add(correctButtons[i], BorderLayout.EAST);
            addField(form, c, i + 2, "Answer " + (i + 1), answer);
        }

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        for (JButton b : new JButton[]{clearButton, addButton, updateButton, deleteButton, logoutButton})
            buttons.add(b);
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(buttons, BorderLayout.NORTH);
        footer.add(statusLabel, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(questionsTable), new JScrollPane(form));
        split.setResizeWeight(0.55);
        add(split, BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);

        clearButton.addActionListener(e -> clearForm());
        addButton.addActionListener(e -> { if (addAction != null) addAction.run(); });
        updateButton.addActionListener(e -> { if (updateAction != null) updateAction.run(); });
        deleteButton.addActionListener(e -> {
            Integer id = selectedQuestionId;
            if (id != null && deleteAction != null && confirmDeletion(id)) deleteAction.accept(id);
        });
        logoutButton.addActionListener(e -> { if (logoutAction != null) logoutAction.run(); });
        clearForm();
    }

    private void installLiteralCellRenderer() {
        // Disable Swing HTML before the shared renderer receives any question text.
        var renderer = new javax.swing.table.DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", Boolean.TRUE);
        questionsTable.setDefaultRenderer(String.class, renderer);
    }

    private static void addField(JPanel panel, GridBagConstraints c, int row,
                                 String label, Component component) {
        c.gridy = row; c.gridx = 0; c.weightx = 0;
        panel.add(new JLabel(label), c);
        c.gridx = 1; c.weightx = 1;
        panel.add(component, c);
    }

    protected boolean confirmDeletion(int id) {
        return JOptionPane.showConfirmDialog(this, "Delete question #" + id + "?",
                "Confirm deletion", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
    }

    /** Warn before committing a change that would worsen question-bank readiness. */
    public boolean confirmBankImpact(String description) {
        return JOptionPane.showConfirmDialog(this,
                description + "\nContinue with this change?",
                "Question bank warning", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
    }

    private void loadSelection() {
        int row = questionsTable.getSelectedRow();
        if (row < 0) {
            if (selectedQuestionId != null) resetEditor();
            updateButtons();
            return;
        }
        Question q = questions.get(questionsTable.convertRowIndexToModel(row));
        selectedQuestionId = q.getId();
        questionText.setText(q.getText());
        difficultyBox.setSelectedItem(q.getDifficulty());
        for (int i = 0; i < 4; i++) answerFields[i].setText(q.getOptions().get(i));
        correctButtons[q.getCorrectOptionIndex()].setSelected(true);
        updateButtons();
    }

    public void setQuestions(List<Question> questions) {
        clearForm();
        this.questions = List.copyOf(questions);
        tableModel.setRowCount(0);
        for (Question q : this.questions) {
            List<String> a = q.getOptions();
            tableModel.addRow(new Object[]{q.getId(), q.getText(), q.getDifficulty().name(),
                    a.get(0), a.get(1), a.get(2), a.get(3), a.get(q.getCorrectOptionIndex())});
        }
        questionBankAvailable = true;
        updateButtons();
        statusLabel.setToolTipText(null);
        statusLabel.setText(this.questions.isEmpty() ? "No questions." : this.questions.size() + " questions.");
    }

    public void showError(String message) { statusLabel.setText("Error: " + message); statusLabel.setToolTipText(message); }
    public void showSuccess(String message) { statusLabel.setText(message); statusLabel.setToolTipText(message); }
    public void showLoading() { statusLabel.setText("Loading questions..."); statusLabel.setToolTipText(null); }
    public void setBusy(boolean busy) {
        this.busy = busy;
        questionsTable.setEnabled(!busy);
        questionText.setEditable(!busy);
        difficultyBox.setEnabled(!busy);
        for (int i = 0; i < 4; i++) {
            answerFields[i].setEditable(!busy);
            correctButtons[i].setEnabled(!busy);
        }
        updateButtons();
    }
    private void updateButtons() {
        addButton.setEnabled(!busy && questionBankAvailable && selectedQuestionId == null);
        updateButton.setEnabled(!busy && questionBankAvailable && selectedQuestionId != null);
        deleteButton.setEnabled(!busy && questionBankAvailable && selectedQuestionId != null);
        clearButton.setEnabled(!busy);
        logoutButton.setEnabled(!busy);
    }
    public void clearForm() {
        questionsTable.clearSelection();
        resetEditor();
        updateButtons();
    }

    private void resetEditor() {
        selectedQuestionId = null;
        questionText.setText("");
        for (JTextField field : answerFields) field.setText("");
        difficultyBox.setSelectedIndex(0);
        correctAnswerGroup.clearSelection();
    }
    public void setAddAction(Runnable action) { addAction = action; }
    public void setUpdateAction(Runnable action) { updateAction = action; }
    public void setDeleteAction(IntConsumer action) { deleteAction = action; }
    public void setLogoutAction(Runnable action) { logoutAction = action; }
    public OptionalInt getSelectedQuestionId() {
        return selectedQuestionId == null ? OptionalInt.empty() : OptionalInt.of(selectedQuestionId);
    }
    public String getQuestionText() { return questionText.getText(); }
    public List<String> getAnswerOptions() {
        List<String> answers = new ArrayList<>(4);
        for (JTextField field : answerFields) answers.add(field.getText());
        return List.copyOf(answers);
    }
    public int getCorrectIndex() {
        return correctAnswerGroup.getSelection() == null ? -1
                : Integer.parseInt(correctAnswerGroup.getSelection().getActionCommand());
    }
    public Difficulty getSelectedDifficulty() { return (Difficulty) difficultyBox.getSelectedItem(); }
    public void clearQuestions() {
        setQuestions(List.of());
        questionBankAvailable = false;
        updateButtons();
        statusLabel.setText(" ");
        statusLabel.setToolTipText(null);
    }
}
