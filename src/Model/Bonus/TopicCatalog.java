package Model.Bonus;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import Model.Bonus.LearningContracts.SourceRef;
import Model.TextValidation;

/** A snapshot of labels and verified references supplied by the course corpus. */
public final class TopicCatalog {
    private final Map<TopicId, String> labels;
    private final Map<TopicId, List<SourceRef>> sources;
    private final List<TopicId> selectable;

    public TopicCatalog(Map<TopicId, String> labels, Map<TopicId, List<SourceRef>> sources) {
        if (labels.values().stream().anyMatch(label -> !TextValidation.hasVisibleContent(label))) {
            throw new IllegalArgumentException("Topic labels must contain text.");
        }
        this.labels = Map.copyOf(labels);
        var copy = new EnumMap<TopicId, List<SourceRef>>(TopicId.class);
        sources.forEach((topic, refs) -> copy.put(topic, List.copyOf(refs)));
        this.sources = Map.copyOf(copy);
        selectable = Arrays.stream(TopicId.values())
                .filter(topic -> topic != TopicId.UNCLASSIFIED)
                .filter(this.labels::containsKey)
                .filter(topic -> !sources(topic).isEmpty())
                .toList();
    }

    public List<TopicId> selectableTopics() {
        return selectable;
    }

    public String label(TopicId id) {
        Objects.requireNonNull(id);
        return labels.getOrDefault(id, id == TopicId.UNCLASSIFIED ? "Unclassified" : id.name());
    }

    public List<SourceRef> sources(TopicId id) {
        return sources.getOrDefault(Objects.requireNonNull(id), List.of());
    }

    /** An empty ranking means the player has no topic preference. */
    public void validatePreferences(List<TopicId> ranked) {
        if (ranked == null || ranked.size() > 3
                || ranked.stream().anyMatch(topic -> topic == null || !selectable.contains(topic))
                || ranked.stream().distinct().count() != ranked.size()) {
            throw new IllegalArgumentException("Choose up to three different available topics.");
        }
    }
}
