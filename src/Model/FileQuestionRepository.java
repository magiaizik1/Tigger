package Model;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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

    private Question parseQuestion(String line, int lineNumber) {
        // Preserve trailing empty fields so Question can reject a missing final option.
        String[] fields = line.split("\t", -1);

        if (fields.length != 8) {
            throw new StorageException(
                    "Expected eight columns on line " + lineNumber + ".");
        }

        try {
            int id = Integer.parseInt(fields[0]);
            Difficulty difficulty = Difficulty.valueOf(fields[1]);
            int correctOptionIndex = Integer.parseInt(fields[2]);

            return new Question(
                    id,
                    fields[3],
                    List.of(fields[4], fields[5], fields[6], fields[7]),
                    correctOptionIndex,
                    difficulty);
        } catch (IllegalArgumentException failure) {
            throw new StorageException(
                    "Invalid question on line " + lineNumber + ".", failure);
        }
    }
}