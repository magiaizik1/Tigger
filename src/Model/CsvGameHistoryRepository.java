
package Model;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PushbackReader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Stores the eight-column UTF-8 game history defined in SRS section 3.6.1. */
public final class CsvGameHistoryRepository implements GameHistoryRepository {

    private static final List<String> HEADER = List.of(
            "gameID", "difficulty", "timestamp(DD/MM/YYYY; HH:MM:SS)",
            "1st_place_name", "2nd_place_name", "3rd_place_name", "4rd_place_name",
            "game_duration(HH:MM:SS)");

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter
            .ofPattern("dd/MM/uuuu;HH:mm:ss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    // Accept the optional space used in history files written by earlier versions.
    private static final DateTimeFormatter READ_TIMESTAMP = DateTimeFormatter
            .ofPattern("dd/MM/uuuu;[ ]HH:mm:ss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    private static final Pattern LEGACY_GAME_ID = Pattern.compile("[0-9]+");

    private static final Pattern DURATION = Pattern.compile("[0-9]{2,}:[0-5][0-9]:[0-5][0-9]");

    private static final String MISSING_PLACE = "N/A";

    // The OS file lock covers separate processes. This monitor prevents
    // overlapping file locks when multiple repository instances share a JVM.
    private static final Object WRITE_MONITOR = new Object();

    private final Path filePath;
    private final ZoneId zone;

    public CsvGameHistoryRepository(Path filePath, ZoneId zone) {

        this.filePath = Objects.requireNonNull(filePath, "filePath is required")
                .toAbsolutePath().normalize();

        this.zone = Objects.requireNonNull(zone, "zone is required");

        if (this.filePath.getFileName() == null) {
            throw new IllegalArgumentException("A history file name is required");
        }
    }

    @Override
    public List<GameResult> loadAll() {

        try (PushbackReader reader = new PushbackReader(Files.newBufferedReader(filePath))) {

            List<Field> record = readRecord(reader);

            if (record == null) {
                throw new IllegalArgumentException("Missing history header");
            }

            if (!record.stream().map(Field::value).toList().equals(HEADER)) {
                throw new IllegalArgumentException("Unexpected history header");
            }

            List<GameResult> results = new ArrayList<>();
            Set<String> ids = new HashSet<>();

            while ((record = readRecord(reader)) != null) {

                GameResult result = parseRecord(record);

                if (!ids.add(result.getHistoryGameId())) {
                    throw new IllegalArgumentException("Duplicate game ID in history");
                }

                results.add(result);
            }

            return List.copyOf(results);

        } catch (NoSuchFileException missing) {

            return List.of();

        } catch (IOException | RuntimeException failure) {

            throw new StorageException("Could not read game history: " + filePath, failure);
        }
    }

    @Override
    public void append(GameResult result) {

        Objects.requireNonNull(result, "result is required");

        synchronized (WRITE_MONITOR) {

            try {

                Path directory = Files.createDirectories(filePath.getParent());

                Path lockPath = directory.resolve(filePath.getFileName() + ".lock");

                // Keep this lock file in place so all writers lock the same file.
                try (FileChannel channel = FileChannel.open(lockPath,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     FileLock lock = channel.lock()) {

                    appendLocked(result, directory);
                }

            } catch (StorageException failure) {

                throw failure;

            } catch (IOException | RuntimeException failure) {

                throw new StorageException("Could not save game history: " + filePath, failure);
            }
        }
    }

    private void appendLocked(GameResult result, Path directory) throws IOException {

        List<GameResult> previous = loadAll();

        String row = serialize(result);
        String gameId = result.getHistoryGameId();

        for (GameResult existing : previous) {

            if (existing.getHistoryGameId().equals(gameId)) {

                if (!serialize(existing).equals(row)) {
                    throw new StorageException("Conflicting result for game " + gameId);
                }

                return;
            }
        }

        Path temporary = Files.createTempFile(directory, ".game-history-", ".tmp");

        try {

            try (BufferedWriter writer = Files.newBufferedWriter(temporary)) {

                writer.write(String.join(",", HEADER));
                writer.write("\r\n");

                for (GameResult existing : previous) {

                    writer.write(serialize(existing));
                    writer.write("\r\n");
                }

                writer.write(row);
                writer.write("\r\n");
            }

            Files.move(temporary, filePath,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);

        } finally {

            Files.deleteIfExists(temporary);
        }
    }

    private String serialize(GameResult result) {

        List<String> fields = new ArrayList<>(8);

        String gameId = result.getHistoryGameId();

        fields.add(gameId);

        String difficulty = result.getDifficulty().name();

        fields.add(LEGACY_GAME_ID.matcher(gameId).matches()
                ? difficulty.toLowerCase(Locale.ROOT) : difficulty);

        fields.add(TIMESTAMP.format(result.getStartedAt().atZone(zone)));

        List<String> names = result.getRankedPlayerNames();

        for (int index = 0; index < 4; index++) {

            fields.add(index < names.size()
                    ? escapeName(names.get(index)) : MISSING_PLACE);
        }

        Duration duration = result.getDuration();

        fields.add(String.format(Locale.ROOT, "%02d:%02d:%02d",
                duration.toHours(),
                duration.toMinutesPart(),
                duration.toSecondsPart()));

        return String.join(",", fields);
    }

    private GameResult parseRecord(List<Field> fields) {

        if (fields.size() != HEADER.size()) {
            throw new IllegalArgumentException("History record must contain eight fields");
        }

        String idText = fields.get(0).value();

        boolean legacyId = LEGACY_GAME_ID.matcher(idText).matches();

        UUID id = parseGameId(idText, legacyId);

        Difficulty difficulty = Difficulty.valueOf(
                fields.get(1).value().toUpperCase(Locale.ROOT));

        LocalDateTime timestamp = LocalDateTime.parse(
                fields.get(2).value().stripTrailing(), READ_TIMESTAMP);

        if (zone.getRules().getValidOffsets(timestamp).isEmpty()) {
            throw new IllegalArgumentException("History timestamp is in a clock gap");
        }

        List<String> names = new ArrayList<>(4);

        boolean omittedPlace = false;

        for (int index = 3; index <= 6; index++) {

            Field field = fields.get(index);

            if (!field.quoted() && MISSING_PLACE.equals(field.value())) {

                if (index < 5) {
                    throw new IllegalArgumentException(
                            "The first two ranking positions are required");
                }

                omittedPlace = true;

            } else if (omittedPlace
                    || !PlayerConfig.hasVisibleName(field.value())) {

                throw new IllegalArgumentException(
                        "Invalid ranking in history record");

            } else {

                names.add(field.value());
            }
        }

        String duration = fields.get(7).value();

        if (!DURATION.matcher(duration).matches()) {
            throw new IllegalArgumentException("Invalid game duration");
        }

        String[] parts = duration.split(":");

        Duration elapsed = Duration.ofHours(Long.parseLong(parts[0]))
                .plusMinutes(Integer.parseInt(parts[1]))
                .plusSeconds(Integer.parseInt(parts[2]));

        return new GameResult(
                id,
                difficulty,
                timestamp.atZone(zone).toInstant(),
                names,
                elapsed,
                legacyId ? idText : null);
    }

    private static UUID parseGameId(String idText, boolean legacyId) {

        if (legacyId) {

            // Give imported rows a stable internal UUID while keeping the original CSV ID.
            return UUID.nameUUIDFromBytes(
                    ("tigger:legacy-history:" + idText).getBytes(StandardCharsets.UTF_8));
        }

        UUID id = UUID.fromString(idText);

        if (!id.toString().equalsIgnoreCase(idText)) {
            throw new IllegalArgumentException("Invalid game ID");
        }

        return id;
    }

    private static String escapeName(String name) {

        // Quoted "N/A" is a literal name, while bare N/A fills a vacant rank.
        if (MISSING_PLACE.equals(name) || name.indexOf(',') >= 0
                || name.indexOf('"') >= 0
                || name.indexOf('\r') >= 0
                || name.indexOf('\n') >= 0) {

            return '"' + name.replace("\"", "\"\"") + '"';
        }

        return name;
    }

    private static List<Field> readRecord(PushbackReader reader) throws IOException {

        int first = reader.read();

        if (first == -1) {
            return null;
        }

        List<Field> fields = new ArrayList<>(8);

        while (true) {

            StringBuilder value = new StringBuilder();

            boolean quoted = first == '"';

            int separator = quoted
                    ? readQuoted(reader, value)
                    : readUnquoted(reader, first, value);

            fields.add(new Field(value.toString(), quoted));

            if (separator == ',') {

                first = reader.read();

            } else {

                if (separator == '\r') {

                    int next = reader.read();

                    if (next != -1 && next != '\n') {
                        reader.unread(next);
                    }

                } else if (separator != -1 && separator != '\n') {

                    throw new IllegalArgumentException(
                            "Unexpected character after quoted field");
                }

                return fields;
            }
        }
    }

    private static int readQuoted(PushbackReader reader, StringBuilder value)
            throws IOException {

        for (int character; (character = reader.read()) != -1;) {

            if (character == '"') {

                int next = reader.read();

                if (next != '"') {
                    return next;
                }
            }

            value.append((char) character);
        }

        throw new IllegalArgumentException("Unclosed quoted history field");
    }

    private static int readUnquoted(PushbackReader reader, int first,
                                    StringBuilder value) throws IOException {

        int character = first;

        while (character != -1 && character != ','
                && character != '\r' && character != '\n') {

            if (character == '"') {
                throw new IllegalArgumentException("Unexpected quote in history field");
            }

            value.append((char) character);

            character = reader.read();
        }

        return character;
    }

    private record Field(String value, boolean quoted) {}
}
