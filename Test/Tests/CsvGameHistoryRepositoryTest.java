package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import Model.CsvGameHistoryRepository;
import Model.Difficulty;
import Model.GameResult;
import Model.StorageException;
import View.GameHistoryTableModel;

class CsvGameHistoryRepositoryTest {

    private static final String HEADER = "gameID,difficulty,timestamp(DD/MM/YYYY; HH:MM:SS),"
            + "1st_place_name,2nd_place_name,3rd_place_name,4rd_place_name,game_duration(HH:MM:SS)";
    private static final String STAFF_ROW = "1,hard,19/10/2026;12:01:00 ,Mor,Noy,Safa,Muhammed,01:05:04";
    private static final Instant START = Instant.parse("2026-12-07T12:00:00Z");

    @TempDir Path directory;
    private Path file;
    private CsvGameHistoryRepository repository;

    @BeforeEach
    void setUp() {
        file = directory.resolve("Game.csv");
        repository = new CsvGameHistoryRepository(file, ZoneOffset.UTC);
    }

    @Test
    void missingFileReturnsEmpty() {
        assertTrue(repository.loadAll().isEmpty());
        assertFalse(Files.exists(file));
    }

    @Test
    void firstAppendCreatesExactHeaderAndEightFields() throws Exception {
        GameResult result = result(List.of("A", "B"), Duration.ofSeconds(75));
        repository.append(result);

        assertEquals(List.of(HEADER, result.getGameId()
                + ",EASY,07/12/2026;12:00:00,A,B,N/A,N/A,00:01:15"), Files.readAllLines(file));
    }

    @Test
    void readsAndPreservesLegacyHistoryWhenAppending() throws Exception {
        GameResult existing = result(List.of("A", "B"), Duration.ofSeconds(75));
        Files.write(file, List.of(HEADER, existing.getGameId()
                + ",EASY,07/12/2026; 12:00:00,A,B,N/A,N/A,00:01:15"));
        assertEquals(List.of(existing), repository.loadAll());

        GameResult next = result(List.of("C", "D"), Duration.ZERO);
        repository.append(next);

        assertEquals(List.of(existing, next), repository.loadAll());
        assertEquals(List.of(HEADER,
                existing.getGameId() + ",EASY,07/12/2026;12:00:00,A,B,N/A,N/A,00:01:15",
                next.getGameId() + ",EASY,07/12/2026;12:00:00,C,D,N/A,N/A,00:00:00"),
                Files.readAllLines(file));
    }

    @Test
    void readsStaffTemplateAndDisplaysItsOriginalGameId() throws Exception {
        Files.writeString(file, HEADER + "\n" + STAFF_ROW + "\n");

        List<GameResult> results = repository.loadAll();
        assertEquals(1, results.size());
        GameResult result = results.getFirst();
        assertEquals("1", result.getHistoryGameId());
        assertEquals(Difficulty.HARD, result.getDifficulty());
        assertEquals(Instant.parse("2026-10-19T12:01:00Z"), result.getStartedAt());
        assertEquals(List.of("Mor", "Noy", "Safa", "Muhammed"), result.getRankedPlayerNames());
        assertEquals(Duration.ofHours(1).plusMinutes(5).plusSeconds(4), result.getDuration());

        SwingUtilities.invokeAndWait(() -> {
            var table = new GameHistoryTableModel(ZoneOffset.UTC);
            table.setResults(results);
            assertEquals(1, table.getRowCount());
            assertEquals("1", table.getValueAt(0, 0));
        });
    }

    @Test
    void appendPreservesNumericAndUuidIdentifiersAndRemainsIdempotent() throws Exception {
        GameResult previous = result(List.of("A", "B"), Duration.ZERO);
        String previousRow = previous.getGameId() + ",EASY,07/12/2026;12:00:00,A,B,N/A,N/A,00:00:00";
        Files.write(file, List.of(HEADER, STAFF_ROW, previousRow));
        GameResult imported = repository.loadAll().getFirst();
        GameResult next = result(List.of("C", "D"), Duration.ofSeconds(75));

        repository.append(next);
        var reopened = new CsvGameHistoryRepository(file, ZoneOffset.UTC);
        assertEquals(List.of(imported, previous, next), reopened.loadAll());
        assertEquals(List.of(HEADER, "1,hard,19/10/2026;12:01:00,Mor,Noy,Safa,Muhammed,01:05:04",
                previousRow, next.getGameId() + ",EASY,07/12/2026;12:00:00,C,D,N/A,N/A,00:01:15"),
                Files.readAllLines(file));

        byte[] saved = Files.readAllBytes(file);
        reopened.append(imported);
        reopened.append(next);
        assertArrayEquals(saved, Files.readAllBytes(file));
    }

    @Test
    void appendKeepsPriorRowsAndRoundTripsTwoThreeAndFourPlayers() {
        List<GameResult> expected = List.of(
                result(List.of("Dana", "Dana"), Duration.ZERO),
                result(List.of("C", "D", "E"), Duration.ofHours(1)),
                result(List.of("F", "G", "H", "I"), Duration.ofSeconds(2)));
        expected.forEach(repository::append);

        assertEquals(expected, new CsvGameHistoryRepository(file, ZoneOffset.UTC).loadAll());
        assertThrows(UnsupportedOperationException.class, () -> repository.loadAll().clear());
    }

    @Test
    void roundTripsCommaQuoteHebrewNewlineAndLiteralPlaceholder() {
        GameResult result = result(List.of("N/A", "רוני, מדמון", "שם \"כפול\"\r\nא", "N/A"),
                Duration.ofHours(28).plusSeconds(65));
        repository.append(result);

        assertEquals(List.of(result), repository.loadAll());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4})
    void literalPlaceholderAtEveryOccupiedRank(int playerCount) throws Exception {
        List<String> plainNames = List.of("A", "B", "C", "D").subList(0, playerCount);
        List<String> literalNames = List.of("N/A", "רוני, מדמון", "שם \"כפול\"", "שורה\r\nשנייה");
        List<String> quotedFields = List.of("\"N/A\"", "\"רוני, מדמון\"", "\"שם \"\"כפול\"\"\"",
                "\"שורה\r\nשנייה\"");
        List<GameResult> expected = new ArrayList<>();
        StringBuilder expectedCsv = new StringBuilder(HEADER).append("\r\n");

        for (int rank = 0; rank < playerCount; rank++) {
            for (int example = 0; example < literalNames.size(); example++) {
                List<String> names = new ArrayList<>(plainNames);
                names.set(rank, literalNames.get(example));
                GameResult game = result(names, Duration.ofSeconds(75));
                repository.append(game);
                expected.add(game);

                List<String> ranks = new ArrayList<>(plainNames);
                for (int empty = playerCount; empty < 4; empty++) {
                    ranks.add("N/A");
                }
                ranks.set(rank, quotedFields.get(example));
                expectedCsv.append(String.join(",", game.getHistoryGameId(), "EASY",
                        "07/12/2026;12:00:00", ranks.get(0), ranks.get(1), ranks.get(2),
                        ranks.get(3), "00:01:15")).append("\r\n");
            }
        }

        assertEquals(expected, repository.loadAll());
        assertEquals(expectedCsv.toString(), Files.readString(file));
        Files.writeString(file, "2,easy,07/12/2026;12:00:00,A,B,N/A,D,00:01:15\r\n",
                StandardOpenOption.APPEND);
        byte[] corruptHistory = Files.readAllBytes(file);
        assertThrows(StorageException.class, repository::loadAll);
        assertThrows(StorageException.class, () -> repository.append(result(plainNames, Duration.ZERO)));
        assertArrayEquals(corruptHistory, Files.readAllBytes(file));
    }

    @Test
    void duplicateUsesCsvPrecisionAndConflictingResultLeavesFileUnchanged() throws Exception {
        GameResult result = result(List.of("A", "B"), Duration.ofSeconds(75));
        repository.append(result);
        String original = Files.readString(file);
        repository.append(new GameResult(result.getGameId(), Difficulty.EASY,
                START.plusMillis(100), List.of("A", "B"), Duration.ofMillis(75_901)));
        assertEquals(original, Files.readString(file));

        GameResult conflict = new GameResult(result.getGameId(), Difficulty.EASY,
                START, List.of("B", "A"), Duration.ofSeconds(75));
        assertThrows(StorageException.class, () -> repository.append(conflict));
        assertEquals(original, Files.readString(file));
    }

    @Test
    void rejectsCorruptHistoryWithoutReturningPartialResultsOrOverwritingFile() throws Exception {
        String timestamp = "07/12/2026;12:00:00";
        String valid = UUID.randomUUID() + ",EASY," + timestamp + ",A,B,N/A,N/A,00:01:15";
        UUID nextId = UUID.randomUUID();
        String prefix = nextId + ",EASY,";
        String validHistory = HEADER + "\n" + valid + "\n";
        List<String> invalidFiles = List.of(
                "",
                "wrong,header\n",
                validHistory + valid + "\n",
                HEADER + "\n" + STAFF_ROW + "\n" + STAFF_ROW + "\n",
                validHistory + prefix + "31/02/2026;12:00:00,A,B,N/A,N/A,00:01:15",
                validHistory + prefix + timestamp + ",A,B,N/A,D,00:01:15",
                validHistory + prefix + timestamp + ",N/A,B,N/A,N/A,00:01:15",
                validHistory + prefix + timestamp + ",A,N/A,N/A,N/A,00:01:15",
                validHistory + prefix + timestamp + ",\"unclosed",
                validHistory + "invalid-uuid,EASY," + timestamp + ",A,B,N/A,N/A,00:01:15",
                validHistory + nextId + ",EXPERT," + timestamp + ",A,B,N/A,N/A,00:01:15",
                validHistory + prefix + timestamp + ",A,B,N/A,N/A",
                validHistory + prefix + timestamp + ",A,B,N/A,N/A,00:01:15,extra",
                validHistory + prefix + timestamp + ",,B,N/A,N/A,00:01:15",
                validHistory + prefix + timestamp + ",A,,N/A,N/A,00:01:15",
                validHistory + prefix + timestamp + ",A,B,N/A,N/A,00:60:00",
                validHistory + prefix + timestamp + ",A,B,N/A,N/A,-01:00:00");
        for (String invalid : invalidFiles) {
            Files.writeString(file, invalid);
            assertThrows(StorageException.class, repository::loadAll,
                    () -> "Expected the entire history to be rejected: " + invalid);
            assertThrows(StorageException.class,
                    () -> repository.append(result(List.of("A", "B"), Duration.ZERO)));
            assertEquals(invalid, Files.readString(file));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\u00A0", "\u2003", " \u00A0\u2003 ",
            "\"\u00A0\"", "\"\u2003\"", "\" \u00A0\u2003 \""
    })
    void unicodeWhitespaceOnlyRankingFieldIsRejectedWithoutChangingHistory(String csvField) throws Exception {
        var existing = result(List.of("A", "B"), Duration.ofSeconds(75));
        repository.append(existing);
        String invalidRow = UUID.randomUUID() + ",EASY,07/12/2026;12:00:00,A,"
                + csvField + ",N/A,N/A,00:01:15\r\n";
        Files.writeString(file, invalidRow, StandardOpenOption.APPEND);
        byte[] original = Files.readAllBytes(file);

        assertThrows(StorageException.class, repository::loadAll);
        assertThrows(StorageException.class,
                () -> repository.append(result(List.of("C", "D"), Duration.ZERO)));
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void independentRepositoriesCanAppendToTheSameFileConcurrently() throws Exception {
        GameResult first = result(List.of("A", "B"), Duration.ZERO);
        GameResult second = result(List.of("C", "D"), Duration.ZERO);
        var other = new CsvGameHistoryRepository(file, ZoneOffset.UTC);
        var start = new CountDownLatch(1);

        try (var workers = Executors.newFixedThreadPool(2)) {
            var firstWrite = workers.submit(() -> {
                start.await();
                repository.append(first);
                return null;
            });
            var secondWrite = workers.submit(() -> {
                start.await();
                other.append(second);
                return null;
            });
            start.countDown();
            firstWrite.get(5, TimeUnit.SECONDS);
            secondWrite.get(5, TimeUnit.SECONDS);
        }

        List<GameResult> saved = repository.loadAll();
        assertEquals(2, saved.size());
        assertTrue(saved.containsAll(List.of(first, second)));
    }

    @Test
    void storageFailureLeavesExistingHistoryUnchanged() throws Exception {
        GameResult result = result(List.of("A", "B"), Duration.ZERO);
        repository.append(result);
        String original = Files.readString(file);

        Path lock = directory.resolve("Game.csv.lock");
        Files.delete(lock);
        Files.createDirectory(lock);

        assertThrows(StorageException.class,
                () -> repository.append(result(List.of("C", "D"), Duration.ZERO)));
        assertEquals(original, Files.readString(file));
    }

    @Test
    void temporaryFileWriteFailureLeavesExistingHistoryUnchanged() throws Exception {
        GameResult saved = result(List.of("A", "B"), Duration.ZERO);
        repository.append(saved);
        byte[] original = Files.readAllBytes(file);

        // UTF-8 encoding fails in the temporary file writer on an unpaired surrogate.
        String malformedName = "A".repeat(16_384) + Character.MIN_HIGH_SURROGATE;
        GameResult malformed = result(List.of(malformedName, "D"), Duration.ZERO);
        StorageException failure = assertThrows(StorageException.class,
                () -> repository.append(malformed));

        assertInstanceOf(MalformedInputException.class, failure.getCause());
        assertArrayEquals(original, Files.readAllBytes(file));
        assertEquals(List.of(saved), repository.loadAll());
    }

    private static GameResult result(List<String> names, Duration duration) {
        return new GameResult(UUID.randomUUID(), Difficulty.EASY, START, names, duration);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u200B", "\u200E", "\uFEFF", "\uFE0F", "\u034F"})
    void visuallyBlankRankInRawHistoryRejectsEntireFileAndPreservesBytes(String invisible) throws Exception {
        String malformed = "2,EASY,07/12/2026;12:00:00,A," + invisible + ",N/A,N/A,00:00:10";
        Files.writeString(file, HEADER + "\n" + STAFF_ROW + "\n" + malformed + "\n");
        byte[] original = Files.readAllBytes(file);
        assertThrows(StorageException.class, repository::loadAll);
        assertThrows(StorageException.class, () -> repository.append(result(List.of("New", "Game"), Duration.ZERO)));
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void hebrewNamesWithDirectionMarkersRoundTripUnchanged() {
        List<String> names = List.of("\u200Eדנה", "דָנָה", "רוני");
        GameResult completed = result(names, Duration.ofSeconds(65));
        repository.append(completed);
        GameResult loaded = new CsvGameHistoryRepository(file, ZoneOffset.UTC).loadAll().getFirst();
        assertEquals(names, loaded.getRankedPlayerNames());
        assertEquals(completed.getGameId(), loaded.getGameId());
        assertEquals(completed.getDuration(), loaded.getDuration());
    }

}
