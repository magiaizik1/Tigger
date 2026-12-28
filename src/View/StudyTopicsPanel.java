package View;

import Model.TopicCatalog;
import Model.TopicId;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Selects up to three ranked, available study topics for one player. */
public final class StudyTopicsPanel extends JPanel {
    private static final int MAX_TOPICS = 3;
    private static final String NO_PREFERENCE = "No preference";

    private final TopicCatalog catalog;
    private final List<JComboBox<Object>> choices = new ArrayList<>(MAX_TOPICS);
    private final JButton clear = new JButton("Clear preferences");
    private List<TopicId> ranked = List.of();
    private Consumer<List<TopicId>> changeAction;
    private boolean updating;

    public StudyTopicsPanel(TopicCatalog catalog) {
        super(new GridBagLayout());
        this.catalog = Objects.requireNonNull(catalog, "Topic catalog is required.");
        setBackground(UiTheme.PAPER);
        setBorder(NavigationButtonStyle.cardBorder(10));
        NavigationButtonStyle.shell(clear);
        getAccessibleContext().setAccessibleName("Study topic preferences");

        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(5, 6, 5, 6);
        constraints.anchor = GridBagConstraints.LINE_START;
        constraints.gridx = 0;
        constraints.gridy = 0;
        constraints.gridwidth = 2;
        JLabel heading = new JLabel("Study topics (optional)");
        heading.setForeground(UiTheme.GOLD_INK);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, (float) UiTheme.SUBHEADING));
        add(heading, constraints);

        for (int i = 0; i < MAX_TOPICS; i++) {
            int index = i;
            JLabel label = new JLabel("Preference " + (i + 1));
            DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>();
            model.addElement(NO_PREFERENCE);
            catalog.selectableTopics().forEach(model::addElement);
            JComboBox<Object> choice = new JComboBox<>(model);
            choice.setName("topicPreference" + (i + 1));
            choice.setEditable(false);
            NavigationButtonStyle.combo(choice);
            choice.getAccessibleContext().setAccessibleName(label.getText());
            choice.setToolTipText("Choose a topic, or select an existing preference to change its rank.");
            choice.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int row,
                                                               boolean selected, boolean focus) {
                    super.getListCellRendererComponent(list, value, row, selected, focus);
                    if (value instanceof TopicId topic) setText(catalog.label(topic));
                    return this;
                }
            });
            label.setForeground(UiTheme.PLUM);
            label.setLabelFor(choice);
            choices.add(choice);
            choice.addActionListener(event -> changeSelection(index));

            constraints.gridy = i + 1;
            constraints.gridx = 0;
            constraints.gridwidth = 1;
            constraints.weightx = 0;
            constraints.fill = GridBagConstraints.NONE;
            add(label, constraints);
            constraints.gridx = 1;
            constraints.weightx = 1;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            add(choice, constraints);
        }

        clear.setName("clearTopicPreferences");
        clear.addActionListener(event -> applyUserRanking(List.of()));
        constraints.gridx = 0;
        constraints.gridy = MAX_TOPICS + 1;
        constraints.gridwidth = 2;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.NONE;
        add(clear, constraints);
        refreshChoices();
    }

    /** Returns an immutable snapshot in priority order, highest preference first. */
    public List<TopicId> getPreferences() {
        return ranked;
    }

    /** Loads a player's ranking without notifying the user-change callback. */
    public void setPreferences(List<TopicId> preferences) {
        catalog.validatePreferences(preferences);
        ranked = List.copyOf(preferences);
        refreshChoices();
    }

    public void setChangeAction(Consumer<List<TopicId>> handler) {
        changeAction = handler;
    }

    private void changeSelection(int index) {
        if (updating) return;
        Object selected = choices.get(index).getSelectedItem();
        List<TopicId> next = new ArrayList<>(ranked);
        if (selected instanceof TopicId topic && catalog.selectableTopics().contains(topic)) {
            int previous = next.indexOf(topic);
            if (index < next.size()) {
                if (previous >= 0) Collections.swap(next, index, previous);
                else next.set(index, topic);
            } else if (index == next.size()) {
                // Selecting a ranked topic in the next empty slot moves it to the end.
                if (previous >= 0) next.remove(previous);
                next.add(topic);
            }
        } else if (NO_PREFERENCE.equals(selected) && index < next.size()) {
            next.remove(index);
        }
        applyUserRanking(next);
    }

    private void applyUserRanking(List<TopicId> preferences) {
        catalog.validatePreferences(preferences);
        List<TopicId> next = List.copyOf(preferences);
        boolean changed = !ranked.equals(next);
        ranked = next;
        refreshChoices();
        if (changed && changeAction != null) changeAction.accept(ranked);
    }

    private void refreshChoices() {
        updating = true;
        try {
            for (int i = 0; i < choices.size(); i++) {
                JComboBox<Object> choice = choices.get(i);
                choice.setSelectedItem(i < ranked.size() ? ranked.get(i) : NO_PREFERENCE);
                // Prevent gaps; an empty slot is available only if another topic exists.
                choice.setEnabled(i < ranked.size()
                        || (i == ranked.size() && ranked.size() < catalog.selectableTopics().size()));
            }
            clear.setEnabled(!ranked.isEmpty());
        } finally {
            updating = false;
        }
    }
}
