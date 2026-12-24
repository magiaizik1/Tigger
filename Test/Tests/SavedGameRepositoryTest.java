package Tests;

import Model.*;
import Model.BonusContracts.*;
import Model.GameJournal.Entry;
import Model.LearningContracts.SourceRef;
import Model.LearningContracts.TopicStats;
import Model.SavedGameRepository.SaveInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SavedGameRepositoryTest {

    @TempDir Path temporary;

    private static final UUID GAME = id(100);
    private static final UUID RED = id(101);
    private static final UUID BLUE = id(102);
    private static final Instant START = Instant.parse("2026-12-23T12:10:55.123456789Z");
    private static final long SEED = -986513L;
    private static final String DIGEST = "a3".repeat(32);
    private static final List<SourceRef> SOURCES = List.of(
            new SourceRef("Lecture 4.pdf", 17, "Architecture \u2014 patterns"),
            new SourceRef("תרגול.pdf", 3, "בדיקות"));
    private static final SessionSpec SPEC = new SessionSpec(GameMode.ONLINE, Difficulty.HARD, List.of(
            new PlayerSpec(RED, "Alex ♟", PlayerColor.RED, PlayerKind.HUMAN, null,
                    List.of(TopicId.REQUIREMENTS, TopicId.MODELING_ARCHITECTURE, TopicId.DESIGN_PATTERNS),
                    "avatar-a", "style-a"),
            new PlayerSpec(BLUE, "Alex ♟", PlayerColor.BLUE, PlayerKind.BOT, BotLevel.HARD,
                    List.of(TopicId.UI_DESIGN), "avatar-b", "style-b"),
            new PlayerSpec(id(103), "Maya", PlayerColor.GREEN, PlayerKind.BOT, BotLevel.EASY,
                    List.of(), "avatar-c", "style-c"),
            new PlayerSpec(id(104), "נועה", PlayerColor.YELLOW, PlayerKind.BOT, BotLevel.MEDIUM,
                    List.of(TopicId.TESTING_LIFECYCLE), "avatar-d", "style-d")));
    private static final List<Question> BANK = List.of(
            new Question(14, "Which pattern? 🧩\nChoose one.", List.of("First", "Second", "Third", "Fourth"),
                    2, Difficulty.HARD, TopicId.DESIGN_PATTERNS, SOURCES),
            new Question(3, "Legacy question", List.of("A", "B", "C", "D"), 0, Difficulty.EASY),
            new Question(9, "Explain architecture", List.of("One", "Two", "Three", "Four"),
                    3, Difficulty.MEDIUM, TopicId.MODELING_ARCHITECTURE, SOURCES));
    private static final Map<UUID, List<TopicStats>> STATS = Map.of(
            RED, List.of(new TopicStats(TopicId.REQUIREMENTS, 13, 9),
                    new TopicStats(TopicId.DESIGN_PATTERNS, 6, 0)),
            BLUE, List.of(), id(104), List.of(new TopicStats(TopicId.TESTING_LIFECYCLE, 2, 2)));

    @Test
    void missingDirectoryAndUnknownGameAreNotErrors() {
        SavedGameRepository repository = repository();
        assertFalse(Files.exists(temporary.resolve("saves")));
        assertTrue(repository.list().isEmpty());
        assertTrue(repository.load(GAME).isEmpty());
        assertDoesNotThrow(() -> repository.delete(GAME));
        assertFalse(Files.exists(temporary.resolve("saves")));
    }

    @Test
    void emptyEasyGameCanBeSavedWithoutAQuestionBankOrLearningHistory() {
        SessionSpec easy = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, SPEC.players().subList(0, 2));
        GameJournal fresh = new GameJournal(1, GAME, START, SEED, easy, List.of(), Map.of());
        SavedGameRepository repository = repository();
        repository.save(fresh);
        GameJournal loaded = repository.load(GAME).orElseThrow();
        equivalent(fresh, loaded);
        assertEquals(List.of(new SaveInfo(GAME, START, Difficulty.EASY, false, 0)), repository.list());
    }

    @Test
    void allFrozenInputsAndEveryCommandFieldSurviveAcrossRepositoryInstances() {
        GameJournal original = journal(GAME, START);
        record(original, CommandType.ROLL, PlayerColor.RED, null, null, 10);
        record(original, CommandType.SELECT_TOKEN, PlayerColor.RED, 12, null, 20);
        record(original, CommandType.ANSWER, PlayerColor.RED, 2, null, 30);
        record(original, CommandType.ACK, PlayerColor.RED, null, null, 31);
        record(original, CommandType.SELECT_OPPONENT, PlayerColor.RED, null, PlayerColor.BLUE, 40);
        record(original, CommandType.OPPONENT_ROLL, PlayerColor.RED, null, null, 50);
        record(original, CommandType.SELECT_OPPONENT_TOKEN, PlayerColor.RED, 31, null, 60);
        record(original, CommandType.SPECIAL_ROLL, PlayerColor.RED, null, null, 70);
        record(original, CommandType.PAUSE, null, null, null, 80);
        record(original, CommandType.RESUME, null, null, null, 80);
        record(original, CommandType.PAUSE, PlayerColor.BLUE, null, null, 90);

        repository().save(original);
        GameJournal loaded = repository().load(GAME).orElseThrow();
        equivalent(original, loaded);
        assertEquals(CommandType.PAUSE, loaded.entries().getLast().command().type());
        assertFalse(loaded.isFinished(), "Paused games must remain resumable");
        assertEquals(3, loaded.spec().players().getFirst().preferredTopics().size());
        assertEquals(List.of(14, 3, 9), loaded.frozenBank().stream().map(Question::getId).toList());
    }

    @Test
    void winningGameIsListedAsReplayOnlyAndItsJournalCannotBeExtended() {
        GameJournal original = journal(GAME, START);
        record(original, CommandType.ROLL, PlayerColor.RED, null, null, 1);
        original.append(new Entry(new Command(id(999), 1, PlayerColor.RED,
                CommandType.SELECT_TOKEN, 12, null), 2, DIGEST), true);

        SavedGameRepository repository = repository();
        repository.save(original);
        GameJournal loaded = repository.load(GAME).orElseThrow();
        equivalent(original, loaded);
        assertEquals(List.of(new SaveInfo(GAME, START, Difficulty.HARD, true, 2)), repository.list());
        assertThrows(IllegalStateException.class, () -> record(loaded, CommandType.ROLL, PlayerColor.RED, null, null, 3));
        assertFalse(loaded.copyThrough(1).isFinished());
    }

    @Test
    void abandonedGameIsReplayOnlyAndStillAvailableForInspection() {
        GameJournal journal = journal(GAME, START);
        record(journal, CommandType.ABANDON, null, null, null, 7200);
        SavedGameRepository repository = repository();
        repository.save(journal);
        assertTrue(repository.list().getFirst().finished());
        assertTrue(repository.load(GAME).orElseThrow().isFinished());
        equivalent(journal, repository.load(GAME).orElseThrow());
    }

    @Test
    void completedSaveRejectsStalePrefixAndDifferentTerminalJournalButAllowsIdenticalRetries() throws IOException {
        var writer = repository();
        var other = repository();
        GameJournal completed = journal(GAME, START);
        record(completed, CommandType.ROLL, PlayerColor.RED, null, null, 10);
        GameJournal stale = completed.copyThrough(1);
        completed.append(new Entry(new Command(id(999), 1, PlayerColor.RED,
                CommandType.SELECT_TOKEN, 12, null), 20, DIGEST), true);
        writer.save(completed);
        byte[] original = Files.readAllBytes(onlySave());

        assertThrows(StorageException.class, () -> writer.save(stale));
        assertThrows(StorageException.class, () -> other.save(stale));
        // Same game ID and terminal version are not sufficient to prove an identical retry.
        GameJournal conflictingTerminal = stale.copyThrough(1);
        conflictingTerminal.append(new Entry(new Command(id(998), 1, PlayerColor.RED,
                CommandType.SELECT_TOKEN, 13, null), 20, DIGEST), true);
        assertThrows(StorageException.class, () -> other.save(conflictingTerminal));
        other.save(other.load(GAME).orElseThrow());
        writer.save(completed);
        assertArrayEquals(original, Files.readAllBytes(onlySave()));
        equivalent(completed, other.load(GAME).orElseThrow());
        assertTrue(other.list().getFirst().finished());
        try (var files = Files.list(temporary.resolve("saves"))) {
            assertEquals(1, files.count(), "A rejected write or identical retry must leave no temporary files");
        }
    }

    @Test
    void abandonedSaveCannotBeReopenedByOlderWriter() throws IOException {
        var writer = repository();
        var other = repository();
        GameJournal abandoned = journal(GAME, START);
        record(abandoned, CommandType.ROLL, PlayerColor.RED, null, null, 10);
        GameJournal stale = abandoned.copyThrough(1);
        record(abandoned, CommandType.ABANDON, null, null, null, 20);
        writer.save(abandoned);
        byte[] bytes = Files.readAllBytes(onlySave());
        assertThrows(StorageException.class, () -> other.save(stale));
        other.save(abandoned);
        assertArrayEquals(bytes, Files.readAllBytes(onlySave()));
        var loaded = writer.load(GAME).orElseThrow();
        assertTrue(loaded.isFinished());
        assertEquals(CommandType.ABANDON, loaded.entries().getLast().command().type());
        assertTrue(writer.list().getFirst().finished());
    }

    @Test
    void concurrentRepositoryInstancesCannotReplaceTerminalSaveWithUnfinishedVersion() throws Exception {
        var writer = repository();
        var staleWriter = repository();
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 12; i++) {
                UUID gameId = id(500 + i);
                GameJournal completed = journal(gameId, START);
                record(completed, CommandType.ROLL, PlayerColor.RED, null, null, 10);
                GameJournal stale = completed.copyThrough(1);
                if (i % 2 == 0) {
                    completed.append(new Entry(new Command(id(999), 1, PlayerColor.RED,
                            CommandType.SELECT_TOKEN, 12, null), 20, DIGEST), true);
                } else {
                    record(completed, CommandType.ABANDON, null, null, null, 20);
                }
                CountDownLatch start = new CountDownLatch(1);
                var terminalWrite = executor.submit(() -> {
                    start.await();
                    writer.save(completed);
                    return null;
                });
                var staleWrite = executor.submit(() -> {
                    start.await();
                    try {
                        staleWriter.save(stale);
                    } catch (StorageException rejected) {
                        // A stale write after the terminal write must be rejected.
                        assertTrue(staleWriter.load(gameId).orElseThrow().isFinished());
                    }
                    return null;
                });
                start.countDown();
                terminalWrite.get(10, TimeUnit.SECONDS);
                staleWrite.get(10, TimeUnit.SECONDS);
                equivalent(completed, staleWriter.load(gameId).orElseThrow());
                assertTrue(staleWriter.load(gameId).orElseThrow().isFinished());
            }
        }
    }

    @Test
    void savingAgainAtomicallyReplacesTheOldVersionWithoutDuplicatingEntries() throws IOException {
        SavedGameRepository repository = repository();
        GameJournal journal = journal(GAME, START);
        repository.save(journal);
        GameJournal before = repository.load(GAME).orElseThrow();
        record(journal, CommandType.ROLL, PlayerColor.RED, null, null, 10);
        repository.save(journal);
        repository.save(journal);
        assertTrue(before.entries().isEmpty());
        equivalent(journal, repository.load(GAME).orElseThrow());
        assertEquals(1, repository.list().size());
        try (var files = Files.list(temporary.resolve("saves"))) {
            assertEquals(1, files.count(), "Successful replacement leaves no temporary files");
        }
    }

    @Test
    void loadedJournalIsIndependentUntilExplicitlySavedAgain() {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        GameJournal loaded = repository.load(GAME).orElseThrow();
        record(loaded, CommandType.PAUSE, null, null, null, 0);
        assertTrue(repository.load(GAME).orElseThrow().entries().isEmpty());
        repository.save(loaded);
        assertEquals(loaded.entries(), repository.load(GAME).orElseThrow().entries());
    }

    @Test
    void listsNewestStartFirstWithStableTieOrderAndIgnoresUnrelatedFiles() throws IOException {
        SavedGameRepository repository = repository();
        UUID first = id(1), later = id(2), sameDate = id(3);
        repository.save(journal(first, START.minusSeconds(10)));
        repository.save(journal(sameDate, START));
        repository.save(journal(later, START));
        Files.writeString(temporary.resolve("saves").resolve("history.csv"), "keep this");
        Files.writeString(temporary.resolve("saves").resolve("interrupted.tmp"), "partial write");
        Files.writeString(temporary.resolve("saves").resolve("not-a-uuid.tgrsave"), "not a save");
        List<SaveInfo> list = repository.list();
        assertEquals(List.of(later, sameDate, first), list.stream().map(SaveInfo::gameId).toList());
        assertThrows(UnsupportedOperationException.class, list::clear);
    }

    @Test
    void deletionIsIdempotentAndDoesNotTouchOtherGamesOrHistory() throws IOException {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        repository.save(journal(id(2), START));
        Path history = temporary.resolve("saves").resolve("history.csv");
        Files.writeString(history, "separate history");
        repository.delete(GAME);
        repository.delete(GAME);
        assertTrue(repository.load(GAME).isEmpty());
        assertTrue(repository.load(id(2)).isPresent());
        assertEquals("separate history", Files.readString(history));
    }

    @Test
    void roomAndDesktopDirectoriesAreIsolatedEvenForTheSameGameId() {
        SavedGameRepository desktop = repository();
        SavedGameRepository rooms = new SavedGameRepository(temporary.resolve("rooms"));
        GameJournal journal = journal(GAME, START);
        desktop.save(journal);
        assertTrue(rooms.load(GAME).isEmpty());
        record(journal, CommandType.PAUSE, null, null, null, 20);
        rooms.save(journal);
        assertTrue(desktop.load(GAME).orElseThrow().entries().isEmpty());
        assertEquals(1, rooms.load(GAME).orElseThrow().entries().size());
        desktop.delete(GAME);
        assertTrue(rooms.load(GAME).isPresent());
    }

    @Test
    void truncatedOrAppendedBytesAreReportedAsCorruption() throws IOException {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path file = onlySave();
        byte[] good = Files.readAllBytes(file);
        Files.write(file, Arrays.copyOf(good, good.length - 1));
        assertThrows(StorageException.class, () -> repository.load(GAME));
        byte[] extra = Arrays.copyOf(good, good.length + 1);
        Files.write(file, extra);
        assertThrows(StorageException.class, () -> repository.load(GAME));
        Files.write(file, good);
        assertTrue(repository.load(GAME).isPresent());
    }

    @Test
    void alteredButOtherwiseParseablePayloadFailsTheChecksum() throws IOException {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path file = onlySave();
        byte[] bytes = Files.readAllBytes(file);
        // The seed is a fixed-width field; changing it does not invalidate a domain constructor.
        bytes[47] ^= 1;
        Files.write(file, bytes);
        assertThrows(StorageException.class, () -> repository.load(GAME));
    }

    @Test
    void unknownFormatVersionIsRejectedEvenWithAValidChecksum() throws Exception {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path file = onlySave();
        byte[] bytes = Files.readAllBytes(file);
        ByteBuffer.wrap(bytes).putInt(4, Integer.MAX_VALUE);
        rewriteChecksum(bytes);
        Files.write(file, bytes);
        assertThrows(StorageException.class, () -> repository.load(GAME));
    }

    @Test
    void invalidTimestampIsRejectedEvenWithAValidChecksum() throws Exception {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path file = onlySave();
        byte[] bytes = Files.readAllBytes(file);
        // Header, rules version, UUID, epoch second, then nanoseconds.
        ByteBuffer.wrap(bytes).putInt(36, 1_000_000_000);
        rewriteChecksum(bytes);
        Files.write(file, bytes);
        assertThrows(StorageException.class, () -> repository.load(GAME));
    }

    @Test
    void terminalMarkerOnAnEmptyJournalIsInvalidEvenWithAValidChecksum() throws Exception {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path file = onlySave();
        byte[] bytes = Files.readAllBytes(file);
        bytes[48] = 1;
        rewriteChecksum(bytes);
        Files.write(file, bytes);
        assertThrows(StorageException.class, () -> repository.load(GAME));
    }

    @Test
    void aValidSaveCannotBeLoadedUnderAnotherGameId() throws IOException {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path original = onlySave();
        UUID other = id(900);
        Files.copy(original, original.resolveSibling(other + ".tgrsave"), StandardCopyOption.REPLACE_EXISTING);
        assertThrows(StorageException.class, () -> repository.load(other));
        assertTrue(repository.load(GAME).isPresent());
        assertEquals(List.of(GAME), repository.list().stream().map(SaveInfo::gameId).toList());
    }

    @Test
    void corruptedSaveDoesNotHideOtherGamesOrGetSilentlyDeleted() throws IOException {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path corrupted = onlySave();
        Files.writeString(corrupted, "broken");
        repository.save(journal(id(2), START));
        assertEquals(List.of(id(2)), repository.list().stream().map(SaveInfo::gameId).toList());
        assertTrue(Files.isRegularFile(corrupted));
        assertThrows(StorageException.class, () -> repository.load(GAME));
        repository.delete(GAME);
        assertFalse(Files.exists(corrupted));
    }

    @Test
    void symbolicLinkAtGamePathCannotReadOverwriteOrDeleteAnExternalFile() throws IOException {
        SavedGameRepository repository = repository();
        repository.save(journal(GAME, START));
        Path file = onlySave();
        Files.delete(file);
        Path external = temporary.resolve("external.txt");
        Files.writeString(external, "do not touch");
        try {
            Files.createSymbolicLink(file, external);
        } catch (IOException | UnsupportedOperationException unsupported) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "Symbolic links unavailable");
        }
        assertThrows(StorageException.class, () -> repository.load(GAME));
        assertThrows(StorageException.class, () -> repository.save(journal(GAME, START)));
        assertThrows(StorageException.class, () -> repository.delete(GAME));
        assertEquals("do not touch", Files.readString(external));
        assertTrue(Files.isSymbolicLink(file));
    }

    @Test
    void failedEncodingPreservesPreviousValidSaveAndCleansTemporaryFile() throws IOException {
        SavedGameRepository repository = repository();
        GameJournal original = journal(GAME, START);
        repository.save(original);
        Path file = onlySave();
        byte[] previousBytes = Files.readAllBytes(file);
        Question tooLarge = new Question(1, "x".repeat(1_000_001),
                List.of("a", "b", "c", "d"), 0, Difficulty.EASY);
        GameJournal oversized = new GameJournal(1, GAME, START, SEED, SPEC, List.of(tooLarge), STATS);
        assertThrows(StorageException.class, () -> repository.save(oversized));
        assertArrayEquals(previousBytes, Files.readAllBytes(file));
        equivalent(original, repository.load(GAME).orElseThrow());
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void unicodeAndLongTextRoundTripWithoutModifiedUtfTruncation() {
        String text = "α🚀".repeat(24_000);
        Question longQuestion = new Question(1, text, List.of("First", "Second", "Third", "Fourth"),
                1, Difficulty.EASY);
        GameJournal journal = new GameJournal(1, GAME, START, SEED, SPEC, List.of(longQuestion), Map.of());
        repository().save(journal);
        assertEquals(text, repository().load(GAME).orElseThrow().frozenBank().getFirst().getText());
    }

    @Test
    void concurrentReadersObserveCompleteOldOrNewSavesNotPartialWrites() throws Exception {
        SavedGameRepository writer = repository();
        SavedGameRepository reader = repository();
        GameJournal previous = journal(GAME, START);
        GameJournal next = journal(GAME, START);
        record(next, CommandType.ROLL, PlayerColor.RED, null, null, 12);
        writer.save(previous);

        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var writing = executor.submit(() -> {
                start.await();
                for (int i = 0; i < 20; i++) writer.save(i % 2 == 0 ? next : previous);
                writer.save(next);
                return null;
            });
            var reading = executor.submit(() -> {
                start.await();
                for (int i = 0; i < 30; i++) {
                    GameJournal loaded = reader.load(GAME).orElseThrow();
                    assertTrue(loaded.entries().equals(previous.entries()) || loaded.entries().equals(next.entries()));
                    assertEquals(SPEC, loaded.spec());
                }
                return null;
            });
            start.countDown();
            writing.get(10, TimeUnit.SECONDS);
            reading.get(10, TimeUnit.SECONDS);
        }
        equivalent(next, reader.load(GAME).orElseThrow());
    }

    @Test
    void actualBoardRollMovementAndPausedSnapshotDigestsStillVerifyAfterReload() {
        SessionSpec spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, SPEC.players().subList(0, 2));
        GameJournal journal = new GameJournal(1, GAME, START, SEED, spec, List.of(), Map.of());
        AtomicLong nanos = new AtomicLong();
        ActiveGameClock clock = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC), nanos::get, START);
        MovementService movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
        Board board = new BoardGenerator(new Random(SEED)).createBoard(Difficulty.EASY);
        List<Player> players = List.of(new Player(spec.players().getFirst().name(), PlayerColor.RED, 10),
                new Player(spec.players().get(1).name(), PlayerColor.BLUE, 30));
        Game game = new Game(players, board, Difficulty.EASY, movement, clock.gameClock(), GAME, START);
        QuestionService questions = new QuestionService(new QuestionRepository() {
            @Override public List<Question> loadAll() { throw new AssertionError("Frozen bank must be used"); }
            @Override public void saveAll(List<Question> ignored) { throw new AssertionError("No bank writes"); }
        }, new Random(SEED));
        questions.setGameQuestions(List.of());
        LandingResolver landings = new LandingResolver(movement, questions, new SurpriseService(new Random(SEED), movement));
        SnapshotMapper mapper = new SnapshotMapper(new BoardLayoutMapper(), movement, landings);

        nanos.set(100_000_000);
        DiceRollResult roll = new DiceRollResult(Difficulty.EASY, 6, null);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, game.getTurnManager().registerRoll(game, roll));
        GameSnapshot rolled = mapper.map(game, spec, 1, clock, null, null, null, false, null);
        journal.append(new Command(id(501), 0, PlayerColor.RED, CommandType.ROLL, null, null), rolled);

        nanos.set(200_000_000);
        Move move = movement.getLegalMoves(game, roll).stream()
                .filter(candidate -> candidate.getToken().getId() == 10).findFirst().orElseThrow();
        MoveResult completed = movement.executeMove(game, move);
        game.getTurnManager().registerCompletedMovement(game, completed);
        assertEquals(LandingStatus.NO_EVENT, landings.resolveMovement(game, completed).getStatus());
        game.getTurnManager().completeSpecialEvents(game);
        GameSnapshot moved = mapper.map(game, spec, 2, clock, null, null, null, false, null);
        journal.append(new Command(id(502), 1, PlayerColor.RED, CommandType.SELECT_TOKEN, 10, null), moved);

        nanos.set(300_000_000);
        clock.pause();
        GameSnapshot paused = mapper.map(game, spec, 3, clock, null, null, null, false, null);
        journal.append(new Command(id(503), 2, null, CommandType.PAUSE, null, null), paused);
        repository().save(journal);
        GameJournal restored = repository().load(GAME).orElseThrow();
        restored.verifyState(1, rolled);
        restored.verifyState(2, moved);
        restored.verifyState(3, paused);
        assertEquals(300, restored.entries().getLast().activeMillis());
        assertFalse(restored.isFinished());
    }

    private SavedGameRepository repository() {
        return new SavedGameRepository(temporary.resolve("saves"));
    }

    private Path onlySave() throws IOException {
        try (var files = Files.list(temporary.resolve("saves"))) {
            return files.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
    }

    private static UUID id(long value) { return new UUID(0, value); }

    private static GameJournal journal(UUID game, Instant startedAt) {
        return new GameJournal(7, game, startedAt, SEED, SPEC, BANK, STATS);
    }

    private static void record(GameJournal journal, CommandType type, PlayerColor actor,
                               Integer value, PlayerColor target, long time) {
        int version = journal.entries().size();
        journal.append(new Entry(new Command(id(1000 + version), version, actor, type, value, target), time, DIGEST));
    }

    private static void rewriteChecksum(byte[] bytes) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(bytes, 0, bytes.length - 32);
        System.arraycopy(sha.digest(), 0, bytes, bytes.length - 32, 32);
    }

    private static void equivalent(GameJournal expected, GameJournal actual) {
        assertEquals(expected.rulesVersion(), actual.rulesVersion());
        assertEquals(expected.gameId(), actual.gameId());
        assertEquals(expected.startedAt(), actual.startedAt());
        assertEquals(expected.seed(), actual.seed());
        assertEquals(expected.spec(), actual.spec());
        assertEquals(expected.statsAtStart(), actual.statsAtStart());
        assertEquals(expected.entries(), actual.entries());
        assertEquals(expected.isFinished(), actual.isFinished());
        assertEquals(expected.frozenBank().size(), actual.frozenBank().size());
        for (int i = 0; i < expected.frozenBank().size(); i++) {
            Question e = expected.frozenBank().get(i);
            Question a = actual.frozenBank().get(i);
            assertAll(() -> assertEquals(e.getId(), a.getId()),
                    () -> assertEquals(e.getText(), a.getText()),
                    () -> assertEquals(e.getOptions(), a.getOptions()),
                    () -> assertEquals(e.getCorrectOptionIndex(), a.getCorrectOptionIndex()),
                    () -> assertEquals(e.getDifficulty(), a.getDifficulty()),
                    () -> assertEquals(e.getTopic(), a.getTopic()),
                    () -> assertEquals(e.getSources(), a.getSources()));
        }
    }
}
