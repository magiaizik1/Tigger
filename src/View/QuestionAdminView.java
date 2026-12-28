package View;

import Model.Difficulty;
import Model.Question;
import Model.LearningContracts.QuestionDraft;
import Model.TopicCatalog;
import Model.TopicId;
import Model.LearningContracts.SourceRef;
import java.util.Optional;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import static View.NavigationButtonStyle.*;
import java.awt.*;
import java.util.List;
import java.util.ArrayList;
import java.util.OptionalInt;
import java.util.function.IntConsumer;

/** Displays question data and collects edits; does not access storage. */
public class QuestionAdminView extends JPanel {
    private final DefaultTableModel tableModel = new DefaultTableModel(
            new String[]{"ID", "Question", "Difficulty", "Answer 1", "Answer 2",
                    "Answer 3", "Answer 4", "Correct answer", "Topic"}, 0) {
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
    private final ContrastStatusLabel statusLabel = new ContrastStatusLabel();
    private final JTabbedPane tabs = new JTabbedPane();
    private final JPanel management = panel(new BorderLayout(0, 8));
    private final JComboBox<String> filterTopic = new JComboBox<>();
    private final JComboBox<String> filterLevel = new JComboBox<>();
    private final javax.swing.table.TableRowSorter<DefaultTableModel> sorter =
            new javax.swing.table.TableRowSorter<>(tableModel);
    private Evidence evidence;
    private QuestionDraft pendingDraft;
    private boolean filtering;
    private Integer selectedQuestionId;
    private List<Question> questions = List.of();
    private boolean busy;
    private boolean questionBankAvailable;
    private Runnable addAction, updateAction, logoutAction;
    private IntConsumer deleteAction;

    public QuestionAdminView() {
        super(new BorderLayout(10, 10));
        setBackground(BACKGROUND);
        setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));
        JPanel header = panel(new BorderLayout(12, 0));
        JLabel title = new JLabel("Question Management");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 24f));
        title.setForeground(PURPLE);
        header.add(title, BorderLayout.CENTER);
        NavigationButtonStyle.shell(logoutButton);
        header.add(logoutButton, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        questionsTable.setRowHeight(34);
        questionsTable.setShowGrid(false);
        questionsTable.setIntercellSpacing(new Dimension(0, 1));
        questionsTable.setBackground(CARD);
        questionsTable.setForeground(TEXT);
        NavigationButtonStyle.table(questionsTable);
        questionsTable.getAccessibleContext().setAccessibleName("Question bank");
        var tableHeader = questionsTable.getTableHeader();
        tableHeader.setBackground(PURPLE);
        tableHeader.setForeground(Color.WHITE);
        tableHeader.setFont(tableHeader.getFont().deriveFont(Font.BOLD));
        tableHeader.setPreferredSize(new Dimension(0, 32));
        int[] widths = {58, 400, 120, 220, 220, 220, 220, 230, 240};
        float baseTableFont = questionsTable.getFont().getSize2D();
        questionsTable.addPropertyChangeListener("font", event -> {
            float scale = questionsTable.getFont().getSize2D() / baseTableFont;
            for (int i = 0; i < questionsTable.getColumnCount(); i++) {
                var column = questionsTable.getColumnModel().getColumn(i);
                column.setPreferredWidth(Math.round(widths[column.getModelIndex()] * scale));
            }
            int h = questionsTable.getFontMetrics(questionsTable.getFont()).getHeight();
            questionsTable.setRowHeight(Math.max(34, h+10));
            tableHeader.setPreferredSize(new Dimension(0, Math.max(32, h+10)));
        });
        questionsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        installLiteralCellRenderer();
        questionsTable.setRowSorter(sorter);
        questionsTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        for (int i = 0; i < widths.length; i++)
            questionsTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        questionsTable.getSelectionModel().addListSelectionListener(e -> {
            if (!filtering && !e.getValueIsAdjusting()) loadSelection();
        });

        JScrollPane bank = new JScrollPane(questionsTable);
        bank.getViewport().setBackground(CARD);
        bank.setBorder(BorderFactory.createLineBorder(BORDER));
        bank.setMinimumSize(new Dimension(0, 105));
        JScrollPane editor = new JScrollPane(createEditor());
        editor.setBorder(BorderFactory.createLineBorder(BORDER));
        editor.getViewport().setBackground(CARD);
        editor.getVerticalScrollBar().setUnitIncrement(24);
        editor.setMinimumSize(new Dimension(0, 170));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, bank, editor);
        split.setBorder(null);
        split.setBackground(BACKGROUND);
        split.setDividerSize(8);
        split.setResizeWeight(0.45);
        bank.setPreferredSize(new Dimension(560, 195));
        editor.setPreferredSize(new Dimension(560, 330));
        management.add(split, BorderLayout.CENTER);
        // Use model columns so sorting never changes which question is edited.
        var filters = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        filterLevel.addItem("All difficulties");
        for (var level : Difficulty.values()) filterLevel.addItem(level.name());
        filterTopic.addItem("All topics");
        for (var id : TopicId.values()) filterTopic.addItem(topicName(id));
        filterLevel.getAccessibleContext().setAccessibleName("Filter by difficulty");
        filterTopic.getAccessibleContext().setAccessibleName("Filter by topic");
        filterLevel.addActionListener(e -> applyFilters());
        filterTopic.addActionListener(e -> applyFilters());
        filters.add(filterLevel);
        filters.add(filterTopic);
        management.add(filters, BorderLayout.NORTH);
        add(management, BorderLayout.CENTER);

        JPanel footer = panel(new BorderLayout(0, 7));
        JPanel actions = panel(new GridLayout(1, 3, 8, 0));
        NavigationButtonStyle.primary(addButton);
        NavigationButtonStyle.primary(updateButton);
        NavigationButtonStyle.danger(deleteButton);
        actions.add(addButton);
        actions.add(updateButton);
        actions.add(deleteButton);
        NavigationButtonStyle.shell(clearButton);
        JPanel commandRow = panel(new BorderLayout(20, 0));
        commandRow.add(clearButton, BorderLayout.WEST);
        commandRow.add(actions, BorderLayout.CENTER);
        footer.add(commandRow, BorderLayout.NORTH);
        statusLabel.setStatusForeground(MUTED);
        statusLabel.putClientProperty("html.disable", Boolean.TRUE);
        footer.add(statusLabel, BorderLayout.SOUTH);
        management.add(footer, BorderLayout.SOUTH);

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

    private static JPanel panel(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    private JPanel createEditor() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBackground(CARD);
        form.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        NavigationButtonStyle.field(questionText);
        NavigationButtonStyle.combo(difficultyBox);
        NavigationButtonStyle.combo(filterLevel);
        NavigationButtonStyle.combo(filterTopic);
        questionText.setLineWrap(true);
        questionText.setWrapStyleWord(true);
        questionText.setMargin(new Insets(5, 7, 5, 7));
        JScrollPane prompt = new JScrollPane(questionText);
        prompt.setMinimumSize(new Dimension(120, 62));
        addField(form, 0, "Question", prompt, questionText);
        JPanel level = panel(new BorderLayout(12, 0));
        level.add(difficultyBox, BorderLayout.WEST);
        JLabel hint = new JLabel("Select one correct answer.");
        hint.setForeground(MUTED);
        level.add(hint, BorderLayout.CENTER);
        addField(form, 1, "Difficulty", level, difficultyBox);
        for (int i = 0; i < answerFields.length; i++) {
            String name = "Answer " + (i + 1);
            JTextField field = new JTextField(24);
            answerFields[i] = field;
            field.getAccessibleContext().setAccessibleName(name);
            field.getAccessibleContext().setAccessibleDescription(
                    "Enter the answer, then select Correct if this is the right option.");
            field.setMargin(new Insets(5, 7, 5, 7));
            JRadioButton choice = new JRadioButton("Correct");
            correctButtons[i] = choice;
            choice.setOpaque(false);
            choice.setActionCommand(Integer.toString(i));
            choice.getAccessibleContext().setAccessibleName("Mark " + name + " as correct");
            correctAnswerGroup.add(choice);
            NavigationButtonStyle.field(answerFields[i]);
            JPanel row = new JPanel(new BorderLayout(8, 0));
            row.add(field, BorderLayout.CENTER);
            row.add(choice, BorderLayout.EAST);
            choice.addItemListener(event -> styleAnswer(row, choice));
            styleAnswer(row, choice);
            addField(form, i + 2, name, row, field);
        }
        return form;
    }

    private void styleAnswer(JPanel row, JRadioButton choice) {
        boolean selected = choice.isSelected();
        boolean contrast = Color.BLACK.equals(QuestionAdminView.this.getBackground());
        row.setBackground(contrast ? Color.BLACK : selected ? new Color(0xD6EFDF) : SURFACE);
        row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(contrast ? Color.WHITE : selected ? SUCCESS : BORDER),
                BorderFactory.createEmptyBorder(3, 4, 3, 4)));
        choice.setForeground(contrast ? Color.WHITE : selected ? SUCCESS : MUTED);
        choice.setFont(choice.getFont().deriveFont(selected ? Font.BOLD : Font.PLAIN));
    }

    private void installLiteralCellRenderer() {
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focused, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                boolean correct = table.convertColumnIndexToModel(column) == 7;
                if (!selected) {
                    boolean contrast = Color.BLACK.equals(table.getBackground());
                    setBackground(contrast ? Color.BLACK : row % 2 == 0 ? CARD : SURFACE);
                    setForeground(contrast ? Color.WHITE : correct ? SUCCESS : TEXT);
                }
                setFont(table.getFont().deriveFont(correct ? Font.BOLD : Font.PLAIN));
                if (!focused) setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                return this;
            }
        };
        renderer.putClientProperty("html.disable", Boolean.TRUE);
        questionsTable.setDefaultRenderer(String.class, renderer);
    }

    private static void addField(JPanel form, int row, String text, JComponent content,
                                 JComponent input) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.insets = new Insets(3, 5, 3, 5);
        c.anchor = GridBagConstraints.LINE_START;
        JLabel label = new JLabel(text);
        label.setForeground(TEXT);
        label.setLabelFor(input);
        form.add(label, c);
        c.gridx = 1;
        c.weightx = 1;
        c.weighty = row == 0 ? 1 : 0;
        c.fill = GridBagConstraints.BOTH;
        form.add(content, c);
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
        pendingDraft = null;
        evidence = new Evidence(q.getTopic(), q.getSources());
        questionText.setText(q.getText());
        questionText.setCaretPosition(0);
        difficultyBox.setSelectedItem(q.getDifficulty());
        for (int i = 0; i < answerFields.length; i++) {
            answerFields[i].setText(q.getOptions().get(i));
            answerFields[i].setCaretPosition(0);
        }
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
                    a.get(0), a.get(1), a.get(2), a.get(3), a.get(q.getCorrectOptionIndex()), topicName(q.getTopic())});
        }
        questionBankAvailable = true;
        updateButtons();
        statusLabel.setToolTipText(null);
        statusLabel.setStatusForeground(MUTED);
        statusLabel.setText(this.questions.isEmpty() ? "No questions." : this.questions.size() + " questions.");
    }

    public void showError(String message) { statusLabel.setStatusForeground(NavigationButtonStyle.ERROR); statusLabel.setText("Error: " + message); statusLabel.setToolTipText(message); }
    public void showSuccess(String message) { statusLabel.setStatusForeground(TEXT); statusLabel.setText(message); statusLabel.setToolTipText(message); }
    public void showLoading() { statusLabel.setStatusForeground(MUTED); statusLabel.setText("Loading questions..."); statusLabel.setToolTipText(null); }
    public void setBusy(boolean busy) {
        this.busy = busy;
        questionsTable.setEnabled(!busy);
        filterLevel.setEnabled(!busy);
        filterTopic.setEnabled(!busy);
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
        deleteButton.setEnabled(!busy && questionBankAvailable && selectedQuestionId != null
                && questionsTable.getSelectedRow() >= 0);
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
        pendingDraft = null;
        evidence = null;
        questionText.setText("");
        for (JTextField field : answerFields) field.setText("");
        difficultyBox.setSelectedIndex(0);
        correctAnswerGroup.clearSelection();
    }
    public void setAddAction(Runnable action) { addAction = action; }
    public void setUpdateAction(Runnable action) { updateAction = action; }
    public void setDeleteAction(IntConsumer action) { deleteAction = action; }
    public void setLogoutAction(Runnable action) { logoutAction = action; }
    private static String topicName(TopicId id) {
        return id.name().replace('_', ' ');
    }

    private void applyFilters() {
        // A filter changes visible rows only. Do not reload the editor from a selection event.
        filtering = true;
        try {
            sorter.setRowFilter(new RowFilter<>() {
                @Override public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> row) {
                    return (filterLevel.getSelectedIndex() == 0 || row.getValue(2).equals(filterLevel.getSelectedItem()))
                            && (filterTopic.getSelectedIndex() == 0 || row.getValue(8).equals(filterTopic.getSelectedItem()));
                }
            });
            if (selectedQuestionId != null) {
                for (int i = 0; i < questions.size(); i++) {
                    if (questions.get(i).getId() != selectedQuestionId) continue;
                    int row = questionsTable.convertRowIndexToView(i);
                    if (row >= 0) questionsTable.setRowSelectionInterval(row, row);
                    else questionsTable.clearSelection();
                    break;
                }
            }
        } finally {
            filtering = false;
        }
        updateButtons();
    }

    public void setSuggestionPanel(AdminSuggestionPanel panel) {
        if (tabs.getTabCount() == 0) {
            remove(management);
            tabs.addTab("Manage questions", management);
            add(tabs, BorderLayout.CENTER);
        } else {
            tabs.removeTabAt(1);
        }
        tabs.addTab("Question suggestions", panel);
        revalidate();
        repaint();
    }

    public void fillDraft(QuestionDraft draft) {
        filterLevel.setSelectedIndex(0);
        filterTopic.setSelectedIndex(0);
        clearForm();
        questionText.setText(draft.text());
        difficultyBox.setSelectedItem(draft.difficulty());
        for (int i = 0; i < 4; i++) answerFields[i].setText(draft.options().get(i));
        correctButtons[draft.correctIndex()].setSelected(true);
        pendingDraft = draft;
        evidence = new Evidence(draft.topic(), draft.sources());
        if (tabs.getTabCount() > 0) tabs.setSelectedIndex(0);
        showSuccess("Review the draft and click Add to save. Source — " + draft.sources().getFirst().heading());
    }

    /** Only an unmodified suggestion may reuse its reviewed evidence on Add. */
    public boolean matchesDraft() {
        return pendingDraft != null && pendingDraft.text().equals(getQuestionText())
                && pendingDraft.options().equals(getAnswerOptions())
                && pendingDraft.correctIndex() == getCorrectIndex()
                && pendingDraft.difficulty() == getSelectedDifficulty();
    }

    public TopicId getSelectedTopic() {
        if (matchesDraft()) return pendingDraft.topic();
        return evidence == null ? TopicId.UNCLASSIFIED : evidence.topic();
    }

    public List<SourceRef> getSources() {
        if (matchesDraft()) return pendingDraft.sources();
        return evidence == null ? List.of() : evidence.sources();
    }

    public record Evidence(TopicId topic, List<SourceRef> sources) {}

    /** Each submission starts with no selection, even when editing an existing row. */
    public Optional<Evidence> chooseEvidence(TopicCatalog catalog) {
        var topics = catalog.selectableTopics();
        if (topics.isEmpty()) {
            showError("Course sources unavailable. Check the packaged course material before saving.");
            return Optional.empty();
        }
        var topic = new JComboBox<>(topics.stream().map(catalog::label).toArray(String[]::new));
        topic.setSelectedIndex(-1);
        topic.getAccessibleContext().setAccessibleName("Course topic");
        var sources = new JList<String>();
        sources.getAccessibleContext().setAccessibleName("Supporting course pages");
        sources.setVisibleRowCount(7);
        topic.addActionListener(event -> {
            sources.clearSelection();
            int index = topic.getSelectedIndex();
            sources.setListData(index < 0 ? new String[0] : catalog.sources(topics.get(index)).stream()
                    .map(ref -> ref.heading() + "  —  " + ref.fileName() + ", p. " + ref.page())
                    .toArray(String[]::new));
        });
        var panel = new JPanel(new BorderLayout(6, 6));
        panel.add(topic, BorderLayout.NORTH);
        var scroll = new JScrollPane(sources);
        scroll.setPreferredSize(new Dimension(520, 160));
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(new JLabel("Select the topic and pages that support this question and its answer."), BorderLayout.SOUTH);
        if (!confirmEvidence(panel)) return Optional.empty();
        if (topic.getSelectedIndex() < 0 || sources.isSelectionEmpty()) {
            showError("Select a course topic and at least one supporting page.");
            return Optional.empty();
        }
        var selected = topics.get(topic.getSelectedIndex());
        var refs = catalog.sources(selected);
        evidence = new Evidence(selected,
                java.util.Arrays.stream(sources.getSelectedIndices()).mapToObj(refs::get).toList());
        return Optional.of(evidence);
    }

    protected boolean confirmEvidence(JPanel panel) {
        return JOptionPane.showConfirmDialog(this, panel, "Verify question sources",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
    }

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
        if (tabs.getTabCount() > 0) tabs.setSelectedIndex(0);
        filterLevel.setSelectedIndex(0);
        filterTopic.setSelectedIndex(0);
        setQuestions(List.of());
        questionBankAvailable = false;
        updateButtons();
        statusLabel.setText(" ");
        statusLabel.setToolTipText(null);
    }
}
