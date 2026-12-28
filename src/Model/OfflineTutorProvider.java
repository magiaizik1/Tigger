package Model;

import java.util.*;

import Model.LearningContracts.*;

/** Retrieves reviewed explanations and examples locally, without a network or model key. */
public final class OfflineTutorProvider implements TutorProvider {
    private final CourseCorpus corpus;
    private static final Set<String> PROMPT_WORDS = Set.of("what", "is", "are", "the", "why",
            "an", "example", "examples", "show", "give", "me", "please", "can", "you", "my",
            "explain", "this", "that", "it", "answer", "correct", "wrong", "how", "does",
            "work", "more", "about", "tell", "compare", "and", "with", "to", "of", "vs",
            "between", "difference", "term", "mean", "for", "another", "one", "again");

    public OfflineTutorProvider(CourseCorpus corpus) {
        this.corpus = Objects.requireNonNull(corpus);
    }

    @Override
    public TutorReply answer(Question answeredQuestion, TutorRequest request, List<Turn> history) {
        return reply(answeredQuestion, request, history.stream().map(Turn::reply).toList());
    }

    public TutorReply reply(Question answeredQuestion, TutorRequest request, List<TutorReply> conversation) {
        var match = corpus.explanationFor(answeredQuestion);
        if (match.isEmpty()) return unavailable(request);
        var draft = match.get();
        var words = CourseCorpus.terms(request.message());
        boolean example = words.contains("example") || words.contains("examples");
        boolean compare = words.contains("compare") || words.contains("difference") || words.contains("vs");
        boolean refersBack = words.contains("that") || words.contains("it");
        words.removeAll(PROMPT_WORDS);
        if (!words.isEmpty()) {
            var passages = corpus.search(draft.topic(), String.join(" ", words), 8);
            var selected = new ArrayList<Passage>();
            var remaining = new HashSet<>(words);
            for (Passage p : passages) {
                var tokens = CourseCorpus.terms(p.summary() + " " + p.source().heading());
                if (remaining.removeAll(tokens)) selected.add(p);
                if (remaining.isEmpty() || selected.size() == 2) break;
            }
            if (!remaining.isEmpty() || (compare && selected.size() < 2)) return unavailable(request);
            return passages(request, selected);
        }
        if (compare || CourseCorpus.terms(request.message()).isEmpty()) return unavailable(request);
        if (example) {
            return passages(request, List.of(corpus.exampleFor(answeredQuestion).orElseThrow()));
        }
        if (refersBack && !conversation.isEmpty()) {
            var previous = conversation.getLast();
            if (previous.grounded() && !previous.sources().equals(draft.sources())) {
                return new TutorReply(request.conversationId(), previous.answer(), previous.sources(),
                        true, previous.followUps());
            }
        }
        int index = draft.correctIndex();
        String answer = (char) ('A' + index) + ". " + draft.options().get(index) + "\n" + draft.explanation();
        return new TutorReply(request.conversationId(), answer, draft.sources(), true,
                List.of("Show an example", "Why is this correct?"));
    }

    private static TutorReply passages(TutorRequest request, List<Passage> passages) {
        String text = String.join("\n", passages.stream().map(Passage::summary).toList());
        return new TutorReply(request.conversationId(), text,
                passages.stream().map(Passage::source).distinct().toList(), true, List.of("Explain the answer"));
    }

    private static TutorReply unavailable(TutorRequest request) {
        return new TutorReply(request.conversationId(), "I could not find this in the course material.",
                List.of(), false, List.of());
    }
}
