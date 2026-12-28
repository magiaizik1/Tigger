package View;

import Model.Difficulty;
import Model.LearningContracts.QuestionDraft;
import Model.QuestionSuggestionService.Coverage;
import Model.TopicCatalog;
import Model.TopicId;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Presents anonymous coverage and one editable draft at a time. Never writes to storage. */
public final class AdminSuggestionPanel extends JPanel {
    private final TopicCatalog catalog;
    private final JComboBox<TopicId> topic = new JComboBox<>();
    private final JComboBox<Difficulty> difficulty = new JComboBox<>(Difficulty.values());
    private final JButton suggest = new JButton("Suggest a question");
    private final JButton use = new JButton("Use draft");
    private final JComboBox<String> choices = new JComboBox<>();
    private final JTextArea detail = new JTextArea(12, 42);
    private final JTextArea coverage = new JTextArea(12, 30);
    private List<QuestionDraft> suggestions = List.of();
    private BiConsumer<TopicId, Difficulty> request = (t, d) -> {};
    private Consumer<QuestionDraft> accept = draft -> {};

    public AdminSuggestionPanel(TopicCatalog catalog) {
        super(new BorderLayout(10, 10));
        this.catalog = catalog;
        topic.addItem(null);
        catalog.selectableTopics().forEach(topic::addItem);
        topic.setSelectedIndex(-1);
        topic.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list,
                        value == null ? "Recommended topic" : catalog.label((TopicId) value), index, selected, focus);
            }
        });
        var controls = new JPanel(new GridLayout(1, 3, 8, 0));
        controls.add(topic);
        controls.add(difficulty);
        setBackground(NavigationButtonStyle.CARD);
        controls.setBackground(NavigationButtonStyle.CARD);
        NavigationButtonStyle.online(suggest);
        NavigationButtonStyle.primary(use);
        for (var box : List.of(topic, difficulty, choices)) NavigationButtonStyle.combo(box);
        controls.add(suggest);
        topic.getAccessibleContext().setAccessibleName("Suggestion topic");
        difficulty.getAccessibleContext().setAccessibleName("Question difficulty");
        choices.getAccessibleContext().setAccessibleName("Select a draft");
        add(controls, BorderLayout.NORTH);
        var preview = new JPanel(new BorderLayout(6, 6));
        preview.setBackground(NavigationButtonStyle.CARD);
        preview.setBorder(NavigationButtonStyle.cardBorder(8));
        preview.add(choices, BorderLayout.NORTH);
        preview.add(new JScrollPane(detail), BorderLayout.CENTER);
        preview.add(use, BorderLayout.SOUTH);
        for (var area : List.of(detail, coverage)) {
            area.setBackground(NavigationButtonStyle.INPUT);
            area.setForeground(NavigationButtonStyle.TEXT);
            area.setFont(area.getFont().deriveFont((float) UiTheme.BODY));
            area.setEditable(false);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            area.setMargin(new Insets(10, 10, 10, 10));
        }
        detail.getAccessibleContext().setAccessibleName("Draft, explanation and sources");
        coverage.getAccessibleContext().setAccessibleName("Anonymous topic coverage");
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(coverage), preview);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setBackground(NavigationButtonStyle.BACKGROUND);
        split.setResizeWeight(0.35);
        add(split, BorderLayout.CENTER);
        suggest.addActionListener(e -> request.accept((TopicId) topic.getSelectedItem(),
                (Difficulty) difficulty.getSelectedItem()));
        choices.addActionListener(e -> display());
        use.addActionListener(e -> {
            int i = choices.getSelectedIndex();
            if (i >= 0 && i < suggestions.size()) accept.accept(suggestions.get(i));
        });
        topic.addActionListener(e -> clearDrafts("Request suggestions for the selected topic."));
        difficulty.addActionListener(e -> {
            clearCoverage();
            clearDrafts("Request suggestions for the selected difficulty.");
        });
        reset();
    }

    public void setSuggestAction(BiConsumer<TopicId, Difficulty> action) { request = action; }
    public void setUseDraftAction(Consumer<QuestionDraft> action) { accept = action; }

    private void clearCoverage() {
        coverage.setText("Request suggestions to view topic coverage and anonymous results.");
    }

    public void reset() {
        clearCoverage();
        clearDrafts("Select a difficulty and request a draft. Nothing is saved until you click Add.");
        setLoading(false);
    }

    private void clearDrafts(String message) {
        suggestions = List.of();
        choices.removeAllItems();
        use.setEnabled(false);
        detail.setText(message);
    }

    public void showFailure() {
        reset();
        clearDrafts("Unable to load suggestions. Please try again.");
    }

    public void setLoading(boolean loading) {
        if (loading) clearDrafts("Checking the question bank and course sources…");
        topic.setEnabled(!loading);
        difficulty.setEnabled(!loading);
        suggest.setEnabled(!loading);
    }

    public void showCoverage(List<Coverage> rows) {
        var text = new StringBuilder("Topic coverage and results\nTopics with fewer questions at the selected difficulty appear first.\n");
        for (var row : rows) {
            text.append("\n").append(catalog.label(row.topic())).append("\n")
                    .append(row.questions()).append(" questions\n")
                    .append("Easy: ").append(row.count(Difficulty.EASY))
                    .append(" | Medium: ").append(row.count(Difficulty.MEDIUM))
                    .append(" | Hard: ").append(row.count(Difficulty.HARD)).append("\n")
                    .append(row.attempts() == 0 ? "No attempts" : row.correct() + "/" + row.attempts() + " correct")
                    .append("\n");
        }
        coverage.setText(text.toString());
        coverage.setCaretPosition(0);
    }

    public void showSuggestions(List<QuestionDraft> drafts) {
        clearDrafts("No new verified draft for this selection. Try another topic or difficulty.");
        setLoading(false);
        suggestions = List.copyOf(drafts);
        for (int i = 0; i < suggestions.size(); i++)
            choices.addItem((i + 1) + ". " + catalog.label(suggestions.get(i).topic()));
        display();
    }

    private void display() {
        int i = choices.getSelectedIndex();
        if (i < 0 || i >= suggestions.size()) return;
        var draft = suggestions.get(i);
        var text = new StringBuilder(draft.text()).append("\n\n");
        for (int n = 0; n < 4; n++)
            text.append((char) ('A' + n)).append(". ").append(draft.options().get(n)).append("\n");
        text.append("\nCorrect answer ").append((char) ('A' + draft.correctIndex()))
                .append("\n").append(draft.explanation()).append("\n\n");
        for (var ref : draft.sources())
            text.append(ref.fileName()).append(", p. ").append(ref.page()).append(" — ").append(ref.heading()).append("\n");
        detail.setText(text.toString());
        detail.setCaretPosition(0);
        use.setEnabled(true);
    }
}
