package Model.Bonus;

import Model.Question;
import Model.Difficulty;
import Model.StorageException;
import Model.Bonus.LearningContracts.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Immutable offline course material. Each passage row contains an ID, topic,
 * summary, file name, one-based PDF page and heading. An explanation row holds
 * the original eight seed fields, comma-separated passage IDs and the rationale.
 * Full question content is the fingerprint. An ID alone never selects an answer.
 */
public final class CourseCorpus {
    private static final Map<TopicId, String> LABELS = Map.of(
            TopicId.REQUIREMENTS, "Requirements", TopicId.LIFECYCLE_AGILE, "Life Cycle & Agile",
            TopicId.REVIEWS, "Reviews", TopicId.MODELING_ARCHITECTURE, "Modeling & Architecture",
            TopicId.DESIGN_PATTERNS, "Design Patterns", TopicId.UI_DESIGN, "User Interface Design",
            TopicId.WHITE_BLACK_TESTING, "White/Black Box Testing",
            TopicId.TESTING_LIFECYCLE, "Testing During Life Cycle",
            TopicId.SOFTWARE_EVOLUTION, "Software Evolution");
    private final List<Passage> passages;
    private final Map<Integer, QuestionDraft> explanations;
    private final Map<Integer, Passage> examples;
    private final TopicCatalog catalog;
    private final List<QuestionDraft> templates;

    List<QuestionDraft> suggestionTemplates() { return templates; }

    private CourseCorpus(List<String> texts, List<String> answers, List<String> suggestions) {
        Map<String, Passage> indexed = new LinkedHashMap<>();
        Map<TopicId, List<SourceRef>> sources = new EnumMap<>(TopicId.class);
        for (String line : texts) {
            String[] f = fields(line, 6);
            var ref = new SourceRef(f[3], Integer.parseInt(f[4]), f[5]);
            var passage = new Passage(f[0], TopicId.valueOf(f[1]), f[2], ref);
            if (f[0].contains(",") || indexed.putIfAbsent(f[0], passage) != null) {
                throw new IllegalArgumentException("Invalid or duplicate passage ID.");
            }
            var list = sources.computeIfAbsent(passage.topic(), ignored -> new ArrayList<>());
            if (!list.contains(ref)) list.add(ref);
        }
        Map<Integer, QuestionDraft> drafts = new HashMap<>();
        Map<Integer, Passage> anchors = new HashMap<>();
        for (String line : answers) {
            String[] f = fields(line, 10);
            int id = Integer.parseInt(f[0]);
            List<Passage> links = Arrays.stream(f[8].split(",", -1)).map(indexed::get).toList();
            if (id <= 0 || drafts.containsKey(id) || links.contains(null)
                    || links.stream().map(Passage::topic).distinct().count() != 1) {
                throw new IllegalArgumentException("Invalid explanation or references for question " + id);
            }
            Passage first = links.getFirst();
            anchors.put(id, first);
            drafts.put(id, new QuestionDraft(first.topic(), Difficulty.valueOf(f[1]), f[3],
                    List.of(f[4], f[5], f[6], f[7]), Integer.parseInt(f[2]), f[9],
                    links.stream().map(Passage::source).distinct().toList()));
        }
        if (drafts.isEmpty()) throw new IllegalArgumentException("No explanations available.");
        // Templates carry no database IDs. Resolve their evidence against the same corpus.
        var reviewed = new ArrayList<QuestionDraft>();
        for (var line : suggestions) {
            var f = fields(line, 9);
            var anchor = indexed.get(f[0]);
            if (anchor == null) throw new IllegalArgumentException("Unknown suggestion source.");
            reviewed.add(new QuestionDraft(anchor.topic(), Difficulty.valueOf(f[1]), f[3],
                    List.of(f[4], f[5], f[6], f[7]), Integer.parseInt(f[2]), f[8], List.of(anchor.source())));
        }
        templates = List.copyOf(reviewed);
        passages = List.copyOf(indexed.values());
        explanations = Map.copyOf(drafts);
        examples = Map.copyOf(anchors);
        catalog = new TopicCatalog(LABELS, sources);
    }

    private static String[] fields(String line, int count) {
        String[] parts = line.split("\t", -1);
        if (parts.length != count) throw new IllegalArgumentException("Invalid course TSV row.");
        return parts;
    }

    public static CourseCorpus load(Path resourceDirectory) {
        Objects.requireNonNull(resourceDirectory);
        return read(name -> {
            var file = resourceDirectory.resolve(name);
            if (name.equals("suggestions.tsv") && Files.notExists(file)) return null;
            return Files.newInputStream(file);
        });
    }

    public static CourseCorpus loadBundled() {
        return read(name -> CourseCorpus.class.getResourceAsStream("corpus/" + name));
    }

    @FunctionalInterface
    private interface Resources {
        InputStream open(String name) throws IOException;
    }

    private static CourseCorpus read(Resources resources) {
        try {
            return new CourseCorpus(lines(resources, "passages.tsv"), lines(resources, "explanations.tsv"),
                    lines(resources, "suggestions.tsv"));
        } catch (IOException | IllegalArgumentException failure) {
            throw new StorageException("Course material is unavailable or invalid.", failure);
        }
    }

    private static List<String> lines(Resources resources, String name) throws IOException {
        try (var input = resources.open(name)) {
            if (input == null && name.equals("suggestions.tsv")) return List.of();
            if (input == null) throw new FileNotFoundException(name);
            var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()));
            var result = new ArrayList<String>();
            for (String line; (line = reader.readLine()) != null;) {
                if (!line.isBlank()) result.add(line);
            }
            return result;
        }
    }

    public TopicCatalog catalog() {
        return catalog;
    }

    public List<Passage> byTopic(TopicId topic) {
        return passages.stream().filter(p -> p.topic() == topic).toList();
    }

    public Optional<QuestionDraft> explanationFor(Question q) {
        return Optional.ofNullable(explanations.get(q.getId())).filter(d ->
                d.text().equals(q.getText()) && d.options().equals(q.getOptions())
                && d.correctIndex() == q.getCorrectOptionIndex() && d.difficulty() == q.getDifficulty()
                && (q.getTopic() == TopicId.UNCLASSIFIED
                    || (d.topic() == q.getTopic() && d.sources().equals(q.getSources()))));
    }

    Optional<Passage> exampleFor(Question q) {
        return explanationFor(q).map(ignored -> examples.get(q.getId()));
    }

    static Set<String> terms(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(word -> word.length() > 1).collect(Collectors.toSet());
    }

    /** Rank by distinct keyword matches within a single topic. Break ties by file order. */
    public List<Passage> search(TopicId topic, String query, int limit) {
        if (limit < 0) throw new IllegalArgumentException("Negative search limit.");
        Set<String> words = terms(query);
        Map<Passage, Integer> scores = new LinkedHashMap<>();
        for (Passage p : byTopic(topic)) {
            var tokens = terms(p.summary() + " " + p.source().heading());
            tokens.retainAll(words);
            if (!tokens.isEmpty()) scores.put(p, tokens.size());
        }
        return scores.entrySet().stream().sorted(Map.Entry.<Passage, Integer>comparingByValue().reversed())
                .limit(limit).map(Map.Entry::getKey).toList();
    }
}
