package Model;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import Model.LearningContracts.SourceRef;

/**
 * Reads a UTF-8 question bank from a packaged resource or a supplied file.
 * Used for initial SQLite database seeding, importing and testing.
 * This repository is read-only.
 */
public final class FileQuestionRepository implements QuestionRepository {

    private static final String RESOURCE_NAME = "questions.tsv";

    private final Path path;

    public FileQuestionRepository() {
        this.path = null;
    }

    public FileQuestionRepository(Path path) {
        this.path = Objects.requireNonNull(path, "Question bank path is required.");
    }

    @Override
    public List<Question> loadAll() {
        List<Question> questions = new ArrayList<>();
        Set<Integer> ids = new HashSet<>();

        try (BufferedReader reader = openReader()) {
            int lineNumber = 0;
            String line;

            while ((line = reader.readLine()) != null) {
                lineNumber++;

                if (line.isBlank()) {
                    continue;
                }

                Question question = parseQuestion(line, lineNumber);

                if (!ids.add(question.getId())) {
                    throw new StorageException(
                            "Duplicate question ID on line " + lineNumber + ".");
                }

                questions.add(question);
            }
        } catch (IOException failure) {
            String source = path == null ? "Model/" + RESOURCE_NAME : path.toString();
            throw new StorageException("Cannot read question bank: " + source, failure);
        }

        return List.copyOf(questions);
    }

    @Override
    public void saveAll(List<Question> questions) {
        throw new UnsupportedOperationException(
                "The TSV question repository is read-only.");
    }

    private BufferedReader openReader() throws IOException {
        if (path != null) {
            return Files.newBufferedReader(path, StandardCharsets.UTF_8);
        }

        // Use the classpath so the same resource can be read from Eclipse or a JAR.
        InputStream resource =
                FileQuestionRepository.class.getResourceAsStream(RESOURCE_NAME);

        if (resource == null) {
            throw new IOException("Packaged question bank is missing.");
        }

        return new BufferedReader(
                new InputStreamReader(resource, StandardCharsets.UTF_8.newDecoder()));
    }

    /**
     * Exact eight-field variants from historical bundled seeds, not a playable bank.
     * IDs can repeat across revisions; every full row must be distinct.
     */
    static Map<Integer, List<Question>> loadLegacyVariants() {
        String resource = "legacy-question-variants.tsv";
        try (InputStream input = FileQuestionRepository.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("Historical question variants are missing.");
            var variants = new HashMap<Integer, List<Question>>();
            var seen = new HashSet<String>();
            try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()))) {
                int lineNumber = 0;
                for (String line; (line = reader.readLine()) != null;) {
                    lineNumber++;
                    if (line.isBlank()) continue;
                    if (line.split("\t", -1).length != 8 || !seen.add(line))
                        throw new StorageException("Invalid historical question variant on line " + lineNumber);
                    Question question = parseQuestion(line, lineNumber);
                    variants.computeIfAbsent(question.getId(), ignored -> new ArrayList<>()).add(question);
                }
            }
            if (variants.isEmpty()) throw new StorageException("Historical question variants are empty.");
            variants.replaceAll((id, questions) -> List.copyOf(questions));
            return Map.copyOf(variants);
        } catch (IOException failure) {
            throw new StorageException("Cannot read historical question variants.", failure);
        }
    }

    private static Question parseQuestion(String line, int lineNumber) {
        // Preserve trailing empty fields so Question can reject a missing final option.
        String[] fields = line.split("\t", -1);

        if (fields.length != 8 && fields.length != 10) {
            throw new StorageException(
                    "Expected eight or ten columns on line " + lineNumber + ".");
        }

        try {
            int id = Integer.parseInt(fields[0]);
            Difficulty difficulty = Difficulty.valueOf(fields[1]);
            int correctOptionIndex = Integer.parseInt(fields[2]);

            var options = List.of(fields[4], fields[5], fields[6], fields[7]);
            if (fields.length == 8) {
                return new Question(id, fields[3], options, correctOptionIndex, difficulty);
            }
            TopicId topic = TopicId.valueOf(fields[8]);
            if (topic == TopicId.UNCLASSIFIED) {
                throw new IllegalArgumentException("An enriched seed row requires a course topic.");
            }
            return new Question(id, fields[3], options, correctOptionIndex, difficulty,
                    topic, decodeSources(fields[9]));
        } catch (IllegalArgumentException failure) {
            throw new StorageException(
                    "Invalid question on line " + lineNumber + ".", failure);
        }
    }

    /**
     * Shared TSV/SQLite format: file:page:heading separated by semicolons.
     * Each text field uses UTF-8 form encoding so delimiters and tabs round-trip.
     * An empty field is reserved for legacy database rows.
     */
    static String encodeSources(List<SourceRef> sources) {
        return sources.stream().map(ref ->
                URLEncoder.encode(ref.fileName(), StandardCharsets.UTF_8) + ":" + ref.page() + ":"
                        + URLEncoder.encode(ref.heading(), StandardCharsets.UTF_8))
                .collect(Collectors.joining(";"));
    }

    static List<SourceRef> decodeSources(String value) {
        if (value.isEmpty()) return List.of();
        List<SourceRef> sources = new ArrayList<>();
        for (String item : value.split(";", -1)) {
            String[] parts = item.split(":", -1);
            if (parts.length != 3) throw new IllegalArgumentException("Invalid source reference.");
            sources.add(new SourceRef(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    Integer.parseInt(parts[1]), URLDecoder.decode(parts[2], StandardCharsets.UTF_8)));
        }
        if (!encodeSources(sources).equals(value)) {
            throw new IllegalArgumentException("Invalid source reference encoding.");
        }
        return List.copyOf(sources);
    }
}