package Model;

import Model.BonusContracts.PlayerSpec;
import Model.LearningContracts.TopicStats;
import java.util.*;

/** One seeded selector per game. Only confirmed presentations advance a player's pool. */
public final class AdaptiveQuestionSelector {
    private final long gameSeed;
    private final Map<UUID, List<TopicStats>> statsAtStart;
    private final Map<UUID, Map<Integer, Integer>> presentations = new HashMap<>();

    public AdaptiveQuestionSelector(Random random, Map<UUID, List<TopicStats>> statsAtStart) {
        this.gameSeed = Objects.requireNonNull(random).nextLong();
        var snapshot = new HashMap<UUID, List<TopicStats>>();
        statsAtStart.forEach((id, rows) -> snapshot.put(id, List.copyOf(rows)));
        this.statsAtStart = Map.copyOf(snapshot);
    }

    /**
     * sessionStats contains one cumulative row per topic for this game only.
     * The frozen history is added once per selection. Neither input is mutated.
     */
    public Optional<Question> choose(List<Question> frozenBank, Difficulty difficulty,
                                     PlayerSpec player, List<TopicStats> sessionStats) {
        return select(frozenBank, difficulty, player, sessionStats).map(Selection::question);
    }

    record Selection(Question question, boolean preferredUnavailable) {}

    synchronized Optional<Selection> select(List<Question> bank, Difficulty difficulty,
                                            PlayerSpec player, List<TopicStats> sessionStats) {
        Objects.requireNonNull(difficulty);
        Objects.requireNonNull(sessionStats);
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

        // Recreate the draw from committed state. A discarded preview cannot
        // consume randomness for this player or for another player's turn.
        long confirmed = counts.values().stream().mapToLong(Integer::longValue).sum();
        UUID profile = player.profileId();
        long playerSeed = gameSeed ^ profile.getMostSignificantBits() ^ Long.rotateLeft(profile.getLeastSignificantBits(), 32);
        var random = new SplittableRandom(playerSeed + confirmed);

        var legacy = pool.remove(TopicId.UNCLASSIFIED);
        var ranking = player.preferredTopics();
        var preferred = ranking.stream().filter(pool::containsKey).toList();
        boolean fallback = !ranking.isEmpty() && preferred.isEmpty();
        if (pool.isEmpty()) return Optional.of(new Selection(pick(legacy, random), fallback));

        var other = pool.keySet().stream().filter(topic -> !ranking.contains(topic)).toList();
        TopicId topic;
        if (!preferred.isEmpty() && (other.isEmpty() || random.nextDouble() < 0.70)) {
            topic = weighted(preferred, random, id -> 3 - ranking.indexOf(id));
        } else {
            var history = byTopic(statsAtStart.getOrDefault(profile, List.of()));
            var session = byTopic(sessionStats);
            topic = weighted(other, random, id -> weakness(history.get(id), session.get(id)));
        }
        return Optional.of(new Selection(pick(pool.get(topic), random), fallback));
    }

    private static Map<TopicId, TopicStats> byTopic(List<TopicStats> rows) {
        var result = new EnumMap<TopicId, TopicStats>(TopicId.class);
        for (var row : rows) {
            if (result.put(row.topic(), row) != null) {
                throw new IllegalArgumentException("Duplicate statistics for " + row.topic());
            }
        }
        return result;
    }

    private static double weakness(TopicStats history, TopicStats session) {
        long attempts = history == null ? 0 : history.attempts();
        long correct = history == null ? 0 : history.correct();
        if (session != null) {
            attempts += session.attempts();
            correct += session.correct();
        }
        // Apply one prior success and failure to the combined counts.
        return (attempts - correct + 1.0) / (attempts + 2.0);
    }

    private TopicId weighted(List<TopicId> topics, SplittableRandom random,
                             java.util.function.ToDoubleFunction<TopicId> weight) {
        double draw = random.nextDouble() * topics.stream().mapToDouble(weight).sum();
        for (TopicId topic : topics) {
            draw -= weight.applyAsDouble(topic);
            if (draw < 0) return topic;
        }
        return topics.getLast();
    }

    private Question pick(List<Question> candidates, SplittableRandom random) {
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
