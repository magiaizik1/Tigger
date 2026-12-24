package Model;

import Model.BonusContracts.PlayerSpec;
import Model.LearningContracts.TopicStats;
import java.util.*;

/** One seeded selector per game. Only confirmed presentations advance a player's pool. */
public final class AdaptiveQuestionSelector {
    private final Random random;
    private final Map<UUID, List<TopicStats>> statsAtStart;
    private final Map<UUID, Map<Integer, Integer>> presentations = new HashMap<>();

    public AdaptiveQuestionSelector(Random random, Map<UUID, List<TopicStats>> statsAtStart) {
        this.random = Objects.requireNonNull(random);
        var snapshot = new HashMap<UUID, List<TopicStats>>();
        statsAtStart.forEach((id, rows) -> snapshot.put(id, List.copyOf(rows)));
        this.statsAtStart = Map.copyOf(snapshot);
    }

    public Optional<Question> choose(List<Question> frozenBank, Difficulty difficulty,
                                     PlayerSpec player, List<TopicStats> currentStats) {
        return select(frozenBank, difficulty, player, currentStats).map(Selection::question);
    }

    record Selection(Question question, boolean preferredUnavailable) {}

    synchronized Optional<Selection> select(List<Question> bank, Difficulty difficulty,
                                            PlayerSpec player, List<TopicStats> currentStats) {
        Objects.requireNonNull(difficulty);
        Objects.requireNonNull(currentStats);
        var counts = presentations.getOrDefault(player.profileId(), Map.of());
        // Lowest presentation count starts a new cycle only after every ID at
        // this difficulty was shown. A preview never clears another level's history.
        int minimum = Integer.MAX_VALUE;
        var pool = new EnumMap<TopicId, List<Question>>(TopicId.class);
        for (Question question : bank) {
            if (question.getDifficulty() != difficulty) continue;
            int count = counts.getOrDefault(question.getId(), 0);
            if (count < minimum) {
                pool.clear();
                minimum = count;
            }
            if (count == minimum) {
                pool.computeIfAbsent(question.getTopic(), key -> new ArrayList<>()).add(question);
            }
        }
        if (pool.isEmpty()) return Optional.empty();

        var legacy = pool.remove(TopicId.UNCLASSIFIED);
        var ranking = player.preferredTopics();
        var preferred = ranking.stream().filter(pool::containsKey).toList();
        boolean fallback = !ranking.isEmpty() && preferred.isEmpty();
        if (pool.isEmpty()) return Optional.of(new Selection(pick(legacy), fallback));

        var other = pool.keySet().stream().filter(topic -> !ranking.contains(topic)).toList();
        TopicId topic;
        if (!preferred.isEmpty() && (other.isEmpty() || random.nextDouble() < 0.70)) {
            topic = weighted(preferred, id -> 3 - ranking.indexOf(id));
        } else {
            // Session totals supersede the frozen initial row for that topic.
            var stats = new EnumMap<TopicId, TopicStats>(TopicId.class);
            for (var row : statsAtStart.getOrDefault(player.profileId(), List.of())) stats.put(row.topic(), row);
            for (var row : currentStats) stats.put(row.topic(), row);
            topic = weighted(other, id -> {
                var row = stats.get(id);
                // One prior success and failure keep sparse topics in contention.
                return row == null ? 0.5 : (row.attempts() - row.correct() + 1.0) / (row.attempts() + 2.0);
            });
        }
        return Optional.of(new Selection(pick(pool.get(topic)), fallback));
    }

    private TopicId weighted(List<TopicId> topics, java.util.function.ToDoubleFunction<TopicId> weight) {
        double draw = random.nextDouble() * topics.stream().mapToDouble(weight).sum();
        for (TopicId topic : topics) {
            draw -= weight.applyAsDouble(topic);
            if (draw < 0) return topic;
        }
        return topics.getLast();
    }

    private Question pick(List<Question> candidates) {
        // Replay does not depend on the repository's iteration order.
        candidates.sort(Comparator.comparingInt(Question::getId));
        return candidates.get(random.nextInt(candidates.size()));
    }

    public synchronized void recordPresented(UUID profileId, int questionId) {
        if (questionId <= 0) throw new IllegalArgumentException("Invalid question ID");
        presentations.computeIfAbsent(Objects.requireNonNull(profileId), id -> new HashMap<>())
                .merge(questionId, 1, Integer::sum);
    }

    public synchronized void reset(UUID profileId) {
        presentations.remove(Objects.requireNonNull(profileId));
    }
}
