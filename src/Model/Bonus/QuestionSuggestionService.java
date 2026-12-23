package Model.Bonus;

import Model.*;
import Model.Bonus.LearningContracts.*;
import java.util.*;

/** Read-only recommendations. Only the existing admin CRUD service may save a draft. */
public final class QuestionSuggestionService {
    private final CourseCorpus corpus;
    private final QuestionRepository repo;
    private final AdminAuthService auth;
    private final LearningAnalyticsService analytics;

    public QuestionSuggestionService(CourseCorpus corpus, QuestionRepository repo,
                                     AdminAuthService auth, LearningAnalyticsService analytics) {
        this.corpus = Objects.requireNonNull(corpus);
        this.repo = Objects.requireNonNull(repo);
        this.auth = Objects.requireNonNull(auth);
        this.analytics = Objects.requireNonNull(analytics);
    }

    public record Coverage(TopicId topic, int questions, int attempts, int correct) {
        // Missing topics first, then low accuracy with a neutral prior for small samples.
        private double accuracy() { return (correct + 1.0) / (attempts + 2.0); }
    }

    public record Review(List<Coverage> coverage, List<QuestionDraft> drafts) {
        public Review {
            coverage = List.copyOf(coverage);
            drafts = List.copyOf(drafts);
        }
    }

    /** A null topic requests automatic prioritization across verified topics. */
    public List<QuestionDraft> suggest(AdminSession session, TopicId topic, Difficulty difficulty, int limit) {
        return review(session, topic, difficulty, limit).drafts();
    }

    public Review review(AdminSession session, TopicId topic, Difficulty difficulty, int limit) {
        auth.requireAuthorized(session);
        Objects.requireNonNull(difficulty);
        if (limit < 0 || topic == TopicId.UNCLASSIFIED) throw new IllegalArgumentException("Invalid draft request.");
        var bank = repo.loadAll();
        var counts = new EnumMap<TopicId, Integer>(TopicId.class);
        List<Set<String>> existing = new ArrayList<>();
        for (var q : bank) {
            counts.merge(q.getTopic(), 1, Integer::sum);
            existing.add(tokens(q.getText()));
        }
        auth.requireAuthorized(session);
        var totals = analytics.aggregate();
        var ranked = new ArrayList<Coverage>();
        for (var id : corpus.catalog().selectableTopics()) {
            var stats = totals.get(id);
            ranked.add(new Coverage(id, counts.getOrDefault(id, 0),
                    stats == null ? 0 : stats.attempts(), stats == null ? 0 : stats.correct()));
        }
        ranked.sort(Comparator.comparing((Coverage c) -> c.questions() > 0)
                .thenComparingDouble(Coverage::accuracy).thenComparingInt(Coverage::questions));
        var result = new ArrayList<QuestionDraft>();
        for (var row : ranked) {
            if (topic != null && topic != row.topic()) continue;
            for (var draft : corpus.suggestionTemplates()) {
                if (result.size() == limit) break;
                if (draft.topic() != row.topic() || draft.difficulty() != difficulty) continue;
                var words = tokens(draft.text());
                if (existing.stream().anyMatch(other -> similar(words, other))) continue;
                result.add(draft);
                existing.add(words);
            }
        }
        auth.requireAuthorized(session);
        return new Review(ranked, result);
    }

    private static Set<String> tokens(String text) {
        return new HashSet<>(Arrays.asList(TextValidation.comparisonKey(text)
                .split("[^\\p{L}\\p{N}]+")));
    }

    /** Ignore punctuation and reject near copies with at least 80% token overlap (Jaccard). */
    private static boolean similar(Set<String> a, Set<String> b) {
        long common = a.stream().filter(b::contains).count();
        return 5 * common >= 4 * (a.size() + b.size() - common);
    }
}
