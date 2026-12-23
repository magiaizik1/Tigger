package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import Model.FileQuestionRepository;
import Model.StorageException;
import Model.Bonus.LearningContracts.SourceRef;
import Model.Bonus.TopicId;

class FileQuestionMetadataTest {
    @TempDir Path directory;
    private static final String ROW = "1\tMEDIUM\t2\tQuestion\tA\tB\tC\tD";

    @Test
    void readsLegacyAndSourcedQuestionsInTheSameFile() throws IOException {
        var file = Files.writeString(directory.resolve("questions.tsv"), ROW + "\n"
                + "2\tHARD\t1\tOther\tA\tB\tC\tD\tREVIEWS\t"
                + "Unit+1.pdf:1:A%3AB%3BC;Practice.pdf:3:C%2B%2B");
        var bank = new FileQuestionRepository(file).loadAll();
        assertEquals(2, bank.size());
        assertEquals(TopicId.UNCLASSIFIED, bank.getFirst().getTopic());
        assertEquals(TopicId.REVIEWS, bank.getLast().getTopic());
        assertEquals(List.of(new SourceRef("Unit 1.pdf", 1, "A:B;C"),
                new SourceRef("Practice.pdf", 3, "C++")), bank.getLast().getSources());
        assertTrue(bank.getLast().isCorrect(1));
    }

    @Test
    void malformedOrUnsafeReferencesRejectTheEntireFile() throws IOException {
        for (String metadata : List.of("UNKNOWN\tf.pdf:1:T", "REVIEWS\t", "UNCLASSIFIED\t",
                "REVIEWS\tf.pdf:0:T", "REVIEWS\t..%2Ff.pdf:1:T", "REVIEWS\tf.pdf:3:%FF",
                "REVIEWS\tf.pdf:1:T;", "REVIEWS\tf.pdf:1:T\textra")) {
            var file = Files.writeString(directory.resolve("questions.tsv"), ROW + "\t" + metadata);
            var error = assertThrows(StorageException.class, () -> new FileQuestionRepository(file).loadAll());
            assertTrue(error.getMessage().contains("line 1"));
        }
    }
}
