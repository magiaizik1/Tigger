package Tests;

import Model.*;
import Model.BonusContracts.*;
import Model.GameJournal.Entry;
import Model.LearningContracts.TopicStats;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class GameJournalTest {

    private static final Instant START = Instant.parse("2026-12-23T10:00:00Z");
    private static final long SEED = 1523L;
    private static final UUID GAME = id(100);
    private static final UUID RED_PROFILE = id(101);
    private static final UUID BLUE_PROFILE = id(102);
    private static final UUID EVENT = id(103);
    private static final SessionSpec SPEC = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
            new PlayerSpec(RED_PROFILE, "Alex", PlayerColor.RED, PlayerKind.HUMAN, null,
                    List.of(TopicId.REQUIREMENTS), "avatar-r", "classic"),
            new PlayerSpec(BLUE_PROFILE, "Alex", PlayerColor.BLUE, PlayerKind.BOT, BotLevel.MEDIUM,
                    List.of(TopicId.DESIGN_PATTERNS), "avatar-b", "classic")));
    private static final List<Question> BANK = List.of(
            question(9, Difficulty.EASY), question(2, Difficulty.MEDIUM), question(5, Difficulty.HARD));
    private static final TopicStats STATS = new TopicStats(TopicId.REQUIREMENTS, 5, 2);
    private static final Map<UUID, List<TopicStats>> BASELINE = Map.of(RED_PROFILE, List.of(STATS));

    @Test
    void journalPreservesEverythingNeededToRestartTheSession() {
        GameJournal journal = journal();
        assertEquals(1, journal.rulesVersion());
        assertEquals(GAME, journal.gameId());
        assertEquals(START, journal.startedAt());
        assertEquals(SEED, journal.seed());
        assertEquals(SPEC, journal.spec());
        assertEquals(List.of(9, 2, 5), journal.frozenBank().stream().map(Question::getId).toList());
        assertEquals(BASELINE, journal.statsAtStart());
        assertTrue(journal.entries().isEmpty());
    }

    @Test
    void changesToOriginalBankAndLearningStatisticsCannotChangeFrozenInputs() {
        List<Question> bank = new ArrayList<>(BANK);
        List<TopicStats> rows = new ArrayList<>(List.of(STATS));
        Map<UUID, List<TopicStats>> stats = new LinkedHashMap<>();
        stats.put(RED_PROFILE, rows);
        GameJournal journal = new GameJournal(1, GAME, START, SEED, SPEC, bank, stats);
        bank.clear();
        rows.set(0, new TopicStats(TopicId.REQUIREMENTS, 10, 10));
        stats.clear();
        assertEquals(BANK, journal.frozenBank());
        assertEquals(BASELINE, journal.statsAtStart());
        assertThrows(UnsupportedOperationException.class, () -> journal.frozenBank().clear());
        assertThrows(UnsupportedOperationException.class, () -> journal.statsAtStart().clear());
        assertThrows(UnsupportedOperationException.class, () -> journal.statsAtStart().get(RED_PROFILE).clear());
    }

    @Test
    void duplicatedQuestionOrTopicCannotMakeReplayAmbiguous() {
        assertThrows(IllegalArgumentException.class,
                () -> new GameJournal(1, GAME, START, SEED, SPEC, List.of(BANK.getFirst(), BANK.getFirst()), BASELINE));
        assertThrows(IllegalArgumentException.class,
                () -> new GameJournal(1, GAME, START, SEED, SPEC, BANK,
                        Map.of(RED_PROFILE, List.of(STATS, new TopicStats(STATS.topic(), 6, 4)))));
    }

    @Test
    void rejectsStatisticsBelongingToAnUnrelatedProfile() {
        assertThrows(IllegalArgumentException.class,
                () -> new GameJournal(1, GAME, START, SEED, SPEC, BANK, Map.of(id(999), List.of(STATS))));
    }

    @Test
    void newProfilesCanHaveNoLearningHistoryAndUnknownPositiveRulesVersionIsPreserved() {
        GameJournal journal = new GameJournal(2, GAME, START, SEED, SPEC, BANK, Map.of());
        assertTrue(journal.statsAtStart().isEmpty());
        assertEquals(2, journal.rulesVersion());
        assertThrows(IllegalArgumentException.class,
                () -> new GameJournal(0, GAME, START, SEED, SPEC, BANK, Map.of()));
    }

    @Test
    void recordedVersionAndCommandOrderArePreserved() {
        GameJournal journal = journal();
        Entry roll = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        Entry move = entry(1, 20, CommandType.SELECT_TOKEN, 10, null, PlayerColor.RED);
        journal.append(roll);
        List<Entry> original = journal.entries();
        journal.append(move);
        assertEquals(List.of(roll), original);
        assertEquals(List.of(roll, move), journal.entries());
        assertThrows(UnsupportedOperationException.class, () -> journal.entries().clear());
    }

    @Test
    void rejectsMissingAndStaleVersionsWithoutMutatingJournal() {
        GameJournal journal = journal();
        assertThrows(IllegalArgumentException.class,
                () -> journal.append(entry(2, 10, CommandType.ROLL, null, null, PlayerColor.RED)));
        assertTrue(journal.entries().isEmpty());
        Entry roll = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        journal.append(roll);
        Command stale = new Command(id(987), 0, PlayerColor.RED, CommandType.ACK, null, null);
        assertThrows(IllegalArgumentException.class, () -> journal.append(new Entry(stale, 20, roll.stateDigest())));
        assertEquals(List.of(roll), journal.entries());
    }

    @Test
    void retryingSameCommandWithUpdatedVersionCannotDuplicateAnAction() {
        GameJournal journal = journal();
        Entry roll = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        journal.append(roll);
        Command repeated = new Command(roll.command().commandId(), 1, PlayerColor.RED, CommandType.ROLL, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> journal.append(new Entry(repeated, 10, roll.stateDigest())));
        assertEquals(List.of(roll), journal.entries());
    }

    @Test
    void elapsedTimeNeverMovesBackwardAndIdenticalTimeIsValid() {
        GameJournal journal = journal();
        Entry pause = entry(0, 25, CommandType.PAUSE, null, null, null);
        journal.append(pause);
        assertThrows(IllegalArgumentException.class,
                () -> journal.append(entry(1, 24, CommandType.RESUME, null, null, null)));
        Entry resume = entry(1, 25, CommandType.RESUME, null, null, null);
        journal.append(resume);
        assertEquals(List.of(pause, resume), journal.entries());
        assertEquals(25, journal.entries().getLast().activeMillis());
    }

    @Test
    void outsidersCannotActOrBeSelectedForASurprise() {
        GameJournal journal = journal();
        assertThrows(IllegalArgumentException.class,
                () -> journal.append(entry(0, 0, CommandType.ROLL, null, null, PlayerColor.YELLOW)));
        assertThrows(IllegalArgumentException.class,
                () -> journal.append(entry(0, 0, CommandType.SELECT_OPPONENT, null, PlayerColor.YELLOW, PlayerColor.RED)));
        assertTrue(journal.entries().isEmpty());
        journal.append(entry(0, 0, CommandType.SELECT_OPPONENT, null, PlayerColor.BLUE, PlayerColor.RED));
        assertEquals(PlayerColor.BLUE, journal.entries().getFirst().command().targetColor());
    }

    @Test
    void noMoreCommandsCanBeRecordedAfterAbandonment() {
        GameJournal journal = journal();
        Entry abandoned = entry(0, 10, CommandType.ABANDON, null, null, null);
        journal.append(abandoned);
        assertThrows(IllegalStateException.class,
                () -> journal.append(entry(1, 10, CommandType.ROLL, null, null, PlayerColor.RED)));
        assertEquals(List.of(abandoned), journal.entries());
    }

    @Test
    void copiedPrefixCanBeResumedWithoutChangingOriginal() {
        GameJournal journal = journal();
        Entry roll = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        Entry pause = entry(1, 20, CommandType.PAUSE, null, null, null);
        journal.append(roll);
        journal.append(pause);
        GameJournal prefix = journal.copyThrough(1);
        Entry differentAction = entry(1, 30, CommandType.SELECT_TOKEN, 10, null, PlayerColor.RED);
        prefix.append(differentAction);
        assertEquals(List.of(roll, pause), journal.entries());
        assertEquals(List.of(roll, differentAction), prefix.entries());
        assertEquals(journal.seed(), prefix.seed());
        assertEquals(journal.gameId(), prefix.gameId());
        assertEquals(journal.frozenBank(), prefix.frozenBank());
        assertEquals(journal.statsAtStart(), prefix.statsAtStart());
        assertTrue(journal.copyThrough(0).entries().isEmpty());
        assertEquals(journal.entries(), journal.copyThrough(2).entries());
        assertThrows(IllegalArgumentException.class, () -> journal.copyThrough(-1));
        assertThrows(IllegalArgumentException.class, () -> journal.copyThrough(3));
    }

    @Test
    void entryRejectsInvalidTimeDigestAndSnapshotVersion() {
        Command roll = command(0, CommandType.ROLL, null, null, PlayerColor.RED);
        GameSnapshot committed = new Fixture().snapshot(1, null, null);
        Entry valid = Entry.fromSnapshot(roll, committed);
        assertEquals(0, valid.activeMillis());
        assertEquals(64, valid.stateDigest().length());
        assertThrows(IllegalArgumentException.class, () -> new Entry(roll, -1, valid.stateDigest()));
        assertThrows(IllegalArgumentException.class, () -> new Entry(roll, 0, "not a digest"));
        assertThrows(IllegalArgumentException.class, () -> Entry.fromSnapshot(roll, new Fixture().snapshot(2, null, null)));
    }

    @Test
    void reexecutingRealRollMovementAckPauseAndResumeReproducesTheRecordedStates() {
        List<GameSnapshot> original = new Fixture().playSequence();
        List<GameSnapshot> reproduced = new Fixture().playSequence();
        GameJournal journal = journal();
        List<Command> commands = List.of(
                command(0, CommandType.ROLL, null, null, PlayerColor.RED),
                command(1, CommandType.SELECT_TOKEN, 10, null, PlayerColor.RED),
                command(2, CommandType.ACK, null, null, PlayerColor.RED),
                command(3, CommandType.PAUSE, null, null, null),
                command(4, CommandType.RESUME, null, null, null));
        for (int i = 0; i < commands.size(); i++) {
            journal.append(Entry.fromSnapshot(commands.get(i), original.get(i)));
            journal.verifyState(i + 1, reproduced.get(i));
        }
        assertEquals(300, journal.entries().get(3).activeMillis());
        assertEquals(300, journal.entries().get(4).activeMillis());
        assertTrue(original.get(3).paused());
        assertFalse(original.get(4).paused());
        assertEquals(TokenState.COMMON_PATH, original.get(1).tokens().stream()
                .filter(t -> t.tokenId() == 10).findFirst().orElseThrow().state());
    }

    @Test
    void verificationRejectsDivergentBoardEvenAtTheCorrectVersionAndTime() {
        Fixture actual = new Fixture();
        GameSnapshot correct = actual.playSequence().getFirst();
        GameJournal journal = journal();
        journal.append(Entry.fromSnapshot(command(0, CommandType.ROLL, null, null, PlayerColor.RED), correct));
        Fixture divergent = new Fixture();
        divergent.advance(100);
        divergent.turns.registerRoll(divergent.game, new DiceRollResult(Difficulty.EASY, 3, null));
        GameSnapshot wrong = divergent.snapshot(1, null, null);
        assertEquals(correct.version(), wrong.version());
        assertEquals(correct.elapsedMillis(), wrong.elapsedMillis());
        assertThrows(IllegalStateException.class, () -> journal.verifyState(1, wrong));
        assertDoesNotThrow(() -> journal.verifyState(1, correct));
        assertThrows(IllegalArgumentException.class, () -> journal.verifyState(0, correct));
        assertThrows(IllegalArgumentException.class, () -> journal.verifyState(2, correct));
    }

    @Test
    void unorderedAllowedCommandsDoNotInfluenceDigest() {
        GameSnapshot base = new Fixture().snapshot(1, null, null);
        List<CommandType> order = new ArrayList<>(base.allowedCommands());
        Set<CommandType> first = new LinkedHashSet<>(order);
        Collections.reverse(order);
        Set<CommandType> second = new LinkedHashSet<>(order);
        assertEquals(GameJournal.digest(withAllowed(base, first)), GameJournal.digest(withAllowed(base, second)));
        assertNotEquals(GameJournal.digest(base), GameJournal.digest(withAllowed(base, Set.of(CommandType.ROLL))));
    }

    @Test
    void answerOrderAndAnswerFeedbackArePartOfStateVerification() {
        Fixture fixture = new Fixture();
        PendingDto first = questionEvent(List.of("A", "B", "C", "D"));
        PendingDto changed = questionEvent(List.of("B", "A", "C", "D"));
        GameSnapshot expected = withPending(fixture.snapshot(1, null, null), first);
        GameSnapshot different = withPending(fixture.snapshot(1, null, null), changed);
        assertNotEquals(GameJournal.digest(expected), GameJournal.digest(different));

        AnswerDto correct = new AnswerDto(9, 1, 1, true, 2);
        AnswerDto incorrect = new AnswerDto(9, 0, 1, false, -1);
        assertNotEquals(GameJournal.digest(fixture.snapshot(2, null, correct)),
                GameJournal.digest(fixture.snapshot(2, null, incorrect)));
    }

    @Test
    void changingSurpriseSelectionStateChangesTheDigest() {
        Fixture f = new Fixture();
        PendingDto chooseOpponent = new PendingDto(EVENT, PendingEventType.OPPONENT_SELECTION,
                PlayerColor.RED, null, List.of(PlayerColor.BLUE), List.of(), false);
        PendingDto chooseToken = new PendingDto(EVENT, PendingEventType.OPPONENT_TOKEN_SELECTION,
                PlayerColor.RED, null, List.of(PlayerColor.BLUE), List.of(30), false);
        assertNotEquals(GameJournal.digest(withPending(f.snapshot(2, null, null), chooseOpponent)),
                GameJournal.digest(withPending(f.snapshot(2, null, null), chooseToken)));
    }

    @Test
    void committedWinningSnapshotMakesOnlyTheFullJournalReplayOnly() {
        Fixture fixture = new Fixture();
        GameJournal journal = journal();
        GameSnapshot initialAction = fixture.snapshot(1, null, null);
        journal.append(command(0, CommandType.ROLL, null, null, PlayerColor.RED), initialAction);
        assertFalse(journal.isFinished());

        Player winner = fixture.game.getCurrentPlayer();
        winner.getTokens().forEach(Token::finish);
        fixture.game.registerFinishedPlayer(winner);
        fixture.turns.markGameFinished(fixture.game);
        GameSnapshot won = fixture.snapshot(2, null, null);
        journal.append(command(1, CommandType.SELECT_TOKEN, 10, null, PlayerColor.RED), won);

        assertTrue(journal.isFinished());
        assertDoesNotThrow(() -> journal.verifyState(2, won));
        assertTrue(journal.copyThrough(2).isFinished());
        assertFalse(journal.copyThrough(1).isFinished());
        assertFalse(journal.copyThrough(0).isFinished());
        assertThrows(IllegalStateException.class,
                () -> journal.append(entry(2, 0, CommandType.PAUSE, null, null, null)));
        assertEquals(2, journal.entries().size());
    }

    @Test
    void replayOnlyMarkerMustAgreeWithTheReconstructedSnapshot() {
        Fixture fixture = new Fixture();
        GameSnapshot active = fixture.snapshot(1, null, null);
        GameJournal journal = journal();
        journal.append(Entry.fromSnapshot(command(0, CommandType.ROLL, null, null, PlayerColor.RED), active), true);
        assertThrows(IllegalStateException.class, () -> journal.verifyState(1, active));
    }

    @Test
    void abandonedJournalIsReplayOnlyEvenWithTheOriginalAppendOverload() {
        GameJournal journal = journal();
        journal.append(entry(0, 10, CommandType.ABANDON, null, null, null));
        assertTrue(journal.isFinished());
        assertTrue(journal.copyThrough(1).isFinished());
        assertFalse(journal.copyThrough(0).isFinished());
    }

    @Test
    void liveAppendRejectsAnAbandonCommandWithoutAnAbandonedSnapshot() {
        GameJournal journal = journal();
        GameSnapshot active = new Fixture().snapshot(1, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> journal.append(command(0, CommandType.ABANDON, null, null, null), active));
        assertFalse(journal.isFinished());
        assertTrue(journal.entries().isEmpty());
    }

    @Test
    void confirmationAdvancesOnlyOneAcceptedVersionAndNeverReordersEntries() {
        GameJournal journal = journal();
        assertCheckpoint(journal, 0, List.of());
        assertThrows(IllegalArgumentException.class, () -> journal.confirmEffects(1));
        var first = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        var second = entry(1, 20, CommandType.PAUSE, null, null, null);
        var third = entry(2, 20, CommandType.RESUME, null, null, null);
        journal.append(first);
        journal.append(second);
        journal.append(third);
        var entries = List.of(first, second, third);
        assertCheckpoint(journal, 0, entries);

        for (int invalid : new int[]{-1, 0, 2, 3, 4, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> journal.confirmEffects(invalid));
            assertCheckpoint(journal, 0, entries);
        }
        journal.confirmEffects(1);
        assertCheckpoint(journal, 1, entries);
        assertThrows(IllegalArgumentException.class, () -> journal.confirmEffects(3));
        assertCheckpoint(journal, 1, entries);
        journal.confirmEffects(2);
        journal.confirmEffects(1); // An acknowledgement already applied is harmless.
        journal.confirmEffects(2);
        assertCheckpoint(journal, 2, entries);
        journal.confirmEffects(3);
        journal.confirmEffects(3);
        assertCheckpoint(journal, 3, entries);
        assertFalse(journal.isFinished());
    }

    @Test
    void pendingEffectSuffixIsASnapshotAndCannotMutateOrConfirmTheJournal() {
        GameJournal journal = journal();
        var first = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        var second = entry(1, 20, CommandType.PAUSE, null, null, null);
        var third = entry(2, 20, CommandType.RESUME, null, null, null);
        journal.append(first);
        journal.append(second);
        journal.confirmEffects(1);
        List<Entry> pending = journal.pendingEffectEntries();
        assertEquals(List.of(second), pending);
        assertThrows(UnsupportedOperationException.class, pending::clear);
        journal.append(third);
        assertCheckpoint(journal, 1, List.of(first, second, third));
        journal.confirmEffects(2);
        assertEquals(List.of(second), pending, "A previously returned suffix must remain unchanged");
        assertCheckpoint(journal, 2, List.of(first, second, third));
        journal.confirmEffects(3);
        assertFalse(journal.hasPendingEffects());
        var fourth = entry(3, 30, CommandType.PAUSE, null, null, null);
        journal.append(fourth);
        assertCheckpoint(journal, 3, List.of(first, second, third, fourth));
    }

    @Test
    void historicPrefixesClampWatermarkAndCannotConfirmTheOriginalTerminalJournal() {
        GameJournal journal = journal();
        var first = entry(0, 10, CommandType.ROLL, null, null, PlayerColor.RED);
        var second = entry(1, 20, CommandType.PAUSE, null, null, null);
        var terminal = entry(2, 20, CommandType.ABANDON, null, null, null);
        journal.append(first);
        journal.append(second);
        journal.confirmEffects(1);
        journal.confirmEffects(2);
        journal.append(terminal);
        var entries = List.of(first, second, terminal);
        assertTrue(journal.isFinished());
        assertCheckpoint(journal, 2, entries);

        for (int count = 0; count <= entries.size(); count++) {
            GameJournal prefix = journal.copyThrough(count);
            assertCheckpoint(prefix, Math.min(2, count), entries.subList(0, count));
            assertEquals(count == entries.size(), prefix.isFinished());
            assertEquals(journal.gameId(), prefix.gameId());
            assertEquals(journal.seed(), prefix.seed());
            assertEquals(journal.spec(), prefix.spec());
        }
        GameJournal copy = journal.copyThrough(3);
        copy.confirmEffects(3);
        assertCheckpoint(copy, 3, entries);
        assertTrue(copy.isFinished());
        assertCheckpoint(journal, 2, entries);
        assertThrows(IllegalStateException.class,
                () -> journal.append(entry(3, 20, CommandType.RESUME, null, null, null)));
        journal.confirmEffects(3);
        assertCheckpoint(journal, 3, entries);
        assertTrue(journal.isFinished());
    }

    @Test
    void durableWatermarkSurvivesActiveSaveTerminalExtensionAndRestart(@TempDir Path directory) throws Exception {
        var factory = recoveryFactory(directory);
        var engine = factory.restore(journal());
        var roll = dispatch(engine, CommandType.ROLL);
        var pause = dispatch(engine, CommandType.PAUSE);

        Path saves = directory.resolve("saves");
        var repository = new SavedGameRepository(saves);
        GameJournal active = engine.journal();
        List<Entry> originalPrefix = active.entries();
        active.confirmEffects(1); // In-memory evidence alone is not durable.
        active.confirmEffects(2);
        repository.save(active);
        assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 0, originalPrefix);
        assertEquals(1, repository.confirmEffects(GAME, originalPrefix.getFirst()));
        assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 1, originalPrefix);

        var resume = dispatch(engine, CommandType.RESUME);
        var abandoned = dispatch(engine, CommandType.ABANDON);
        GameJournal finished = engine.journal();
        assertTrue(finished.isFinished());
        var entries = finished.entries();
        assertEquals(originalPrefix, entries.subList(0, 2));
        for (int version = 1; version <= entries.size(); version++) finished.confirmEffects(version);
        repository.save(finished); // Must carry forward only the durable checkpoint (one).
        var restarted = new SavedGameRepository(saves);
        var recovered = restarted.load(GAME).orElseThrow();
        assertTrue(recovered.isFinished());
        assertCheckpoint(recovered, 1, entries);
        assertEquals(List.of(entries.get(1), entries.get(2), entries.get(3)), recovered.pendingEffectEntries());
        assertEquals(List.of(new SavedGameRepository.SaveInfo(GAME, START, Difficulty.EASY, true, 4)),
                restarted.listPendingEffects());

        // Verify every accepted frame before acknowledging the recovered suffix.
        List<GameSnapshot> frames = List.of(roll.snapshot(), pause.snapshot(), resume.snapshot(), abandoned.snapshot());
        for (int i = 0; i < frames.size(); i++) recovered.verifyState(i + 1, frames.get(i));
        Path file = saves.resolve(GAME + ".tgrsave");
        byte[] beforeReplay = Files.readAllBytes(file);
        assertEquals(abandoned.snapshot(), factory.replay(recovered, 4).snapshot());
        assertArrayEquals(beforeReplay, Files.readAllBytes(file));
        assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 1, entries);

        // Confirming the final command early must not hide the unconfirmed middle entries.
        assertThrows(StorageException.class, () -> restarted.confirmEffects(GAME, entries.getLast()));
        assertArrayEquals(beforeReplay, Files.readAllBytes(file));
        for (int i = 1; i < entries.size(); i++) {
            var nextProcess = new SavedGameRepository(saves);
            assertEquals(i + 1, nextProcess.confirmEffects(GAME, entries.get(i)));
            var loaded = new SavedGameRepository(saves).load(GAME).orElseThrow();
            assertCheckpoint(loaded, i + 1, entries);
            assertTrue(loaded.isFinished());
        }
        assertTrue(new SavedGameRepository(saves).listPendingEffects().isEmpty());
        assertEquals(1, restarted.list().size(), "Completed effect recovery must not delete replay history");
        byte[] confirmed = Files.readAllBytes(file);
        assertEquals(4, restarted.confirmEffects(GAME, entries.getFirst()));
        restarted.save(recovered); // An identical history with a stale checkpoint is a no-op.
        assertArrayEquals(confirmed, Files.readAllBytes(file));
    }

    @Test
    void failedAndConflictingAcknowledgementsLeaveTheDurableSuffixRecoverable(@TempDir Path directory) throws Exception {
        var engine = recoveryFactory(directory).restore(journal());
        dispatch(engine, CommandType.ROLL);
        dispatch(engine, CommandType.PAUSE);
        dispatch(engine, CommandType.ABANDON);
        var terminal = engine.journal();
        var entries = terminal.entries();
        Path saves = directory.resolve("saves");
        var repository = new SavedGameRepository(saves);
        repository.save(terminal);
        assertEquals(1, repository.confirmEffects(GAME, entries.getFirst()));
        var pending = entries.get(1);
        var command = pending.command();
        var conflicting = List.of(
                new Entry(new Command(id(9999), command.expectedVersion(), command.actor(), command.type(),
                        command.value(), command.targetColor()), pending.activeMillis(), pending.stateDigest()),
                new Entry(command, pending.activeMillis() + 1, pending.stateDigest()),
                new Entry(command, pending.activeMillis(),
                        pending.stateDigest().equals("0".repeat(64)) ? "1".repeat(64) : "0".repeat(64)));
        Path file = saves.resolve(GAME + ".tgrsave");
        byte[] original = Files.readAllBytes(file);
        for (Entry wrong : conflicting) {
            assertThrows(StorageException.class, () -> repository.confirmEffects(GAME, wrong));
            assertArrayEquals(original, Files.readAllBytes(file));
            assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 1, entries);
        }

        // Simulate unavailable storage after the external operation has succeeded
        // but before a durable acknowledgement: the earlier valid save stays intact.
        Path offline = directory.resolve("offline-saves");
        Files.move(saves, offline);
        try {
            assertThrows(StorageException.class, () -> repository.confirmEffects(GAME, pending));
            assertArrayEquals(original, Files.readAllBytes(offline.resolve(GAME + ".tgrsave")));
        } finally {
            Files.move(offline, saves);
        }
        var restarted = new SavedGameRepository(saves);
        assertCheckpoint(restarted.load(GAME).orElseThrow(), 1, entries);
        assertEquals(pending, restarted.load(GAME).orElseThrow().pendingEffectEntries().getFirst());
        assertThrows(StorageException.class, () -> restarted.confirmEffects(GAME, entries.getLast()));
        assertEquals(2, restarted.confirmEffects(GAME, pending));
        assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 2, entries);
        assertEquals(3, restarted.confirmEffects(GAME, entries.getLast()));
        assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 3, entries);
    }

    @Test
    void realWinningGameRemainsReplayOnlyAndPendingAfterPartialConfirmation(@TempDir Path directory) {
        var factory = recoveryFactory(directory);
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
                new PlayerSpec(RED_PROFILE, "Red", PlayerColor.RED, PlayerKind.BOT, BotLevel.EASY,
                        List.of(), "default", "classic"),
                new PlayerSpec(BLUE_PROFILE, "Green", PlayerColor.GREEN, PlayerKind.BOT, BotLevel.MEDIUM,
                        List.of(), "default", "classic")));
        var engine = factory.restore(new GameJournal(EngineFactory.RULES_VERSION, GAME, START, 7,
                spec, List.of(), Map.of()));
        Random random = new Random(7);
        Map<PlayerColor, BotPolicy> policies = Map.of(PlayerColor.RED, new EasyBotPolicy(),
                PlayerColor.GREEN, new TacticalBotPolicy(BotLevel.MEDIUM));
        for (int i = 0; i < 2000 && engine.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
            var frame = engine.snapshot();
            var actor = frame.pending() == null ? frame.activePlayer() : frame.pending().actor();
            var choice = policies.get(actor).choose(frame, actor, random);
            var result = engine.dispatch(new Command(id(2000L + frame.version()), choice.expectedVersion(),
                    choice.actor(), choice.type(), choice.value(), choice.targetColor()));
            assertTrue(result.accepted(), result.message());
        }
        var won = engine.snapshot();
        assertEquals(TurnPhase.GAME_FINISHED, won.phase());
        assertFalse(won.abandoned());
        assertTrue(engine.finalResult().isPresent());
        assertEquals(Set.of(PlayerColor.RED, PlayerColor.GREEN), Set.copyOf(won.ranking()));
        GameJournal journal = engine.journal();
        assertTrue(journal.isFinished());
        var entries = journal.entries();
        assertTrue(entries.size() > 2);
        Path saves = directory.resolve("saves");
        var repository = new SavedGameRepository(saves);
        repository.save(journal);
        assertEquals(1, repository.confirmEffects(GAME, entries.getFirst()));
        assertEquals(2, repository.confirmEffects(GAME, entries.get(1)));

        var restarted = new SavedGameRepository(saves);
        var recovered = restarted.load(GAME).orElseThrow();
        assertTrue(recovered.isFinished());
        assertCheckpoint(recovered, 2, entries);
        assertEquals(List.of(new SavedGameRepository.SaveInfo(GAME, START, Difficulty.EASY, true, entries.size())),
                restarted.listPendingEffects());
        var replay = factory.replay(recovered, entries.size());
        assertEquals(won, replay.snapshot());
        assertFalse(replay.live());
        assertDoesNotThrow(() -> recovered.verifyState(entries.size(), replay.snapshot()));
        assertThrows(IllegalStateException.class,
                () -> recovered.append(new Entry(new Command(id(9999), entries.size(), null,
                        CommandType.PAUSE, null, null), entries.getLast().activeMillis(), entries.getLast().stateDigest())));
        assertThrows(StorageException.class, () -> restarted.confirmEffects(GAME, entries.getLast()));
        assertCheckpoint(new SavedGameRepository(saves).load(GAME).orElseThrow(), 2, entries);
    }

    private static EngineFactory recoveryFactory(Path directory) {
        QuestionRepository repository = new QuestionRepository() {
            @Override public List<Question> loadAll() { throw new AssertionError("Recovery uses the frozen bank"); }
            @Override public void saveAll(List<Question> ignored) { throw new AssertionError("Replay is read-only"); }
        };
        return new EngineFactory(repository, Clock.fixed(START, ZoneOffset.UTC), () -> 0L,
                new LearningAnalyticsService(directory.resolve("journal-analytics.db")));
    }

    private static Result dispatch(GameEngine engine, CommandType type) {
        GameSnapshot frame = engine.snapshot();
        PlayerColor actor = type == CommandType.ROLL ? frame.activePlayer() : null;
        Result result = engine.dispatch(command(frame.version(), type, null, null, actor));
        assertTrue(result.accepted(), result.message());
        return result;
    }

    private static void assertCheckpoint(GameJournal journal, int confirmed, List<Entry> entries) {
        var actual = journal.entries();
        assertEquals(entries, actual, "Acknowledgement must never change accepted history");
        assertEquals(confirmed, journal.effectsConfirmedThrough());
        assertEquals(confirmed < entries.size(), journal.hasPendingEffects());
        assertEquals(entries.subList(confirmed, entries.size()), journal.pendingEffectEntries());
        assertEquals(entries.size(), entries.stream().map(entry -> entry.command().commandId()).distinct().count());
        for (int i = 0; i < entries.size(); i++) {
            assertEquals(i, actual.get(i).command().expectedVersion());
        }
    }

    private static GameJournal journal() {
        return new GameJournal(1, GAME, START, SEED, SPEC, BANK, BASELINE);
    }

    private static UUID id(long value) { return new UUID(0, value); }

    private static Question question(int id, Difficulty difficulty) {
        return new Question(id, "Question " + id, List.of("A", "B", "C", "D"), 1, difficulty);
    }

    private static Command command(long version, CommandType type, Integer value, PlayerColor target, PlayerColor actor) {
        return new Command(id(version + 1000), version, actor, type, value, target);
    }

    private static Entry entry(long version, long time, CommandType type, Integer value,
                               PlayerColor target, PlayerColor actor) {
        Fixture fixture = new Fixture();
        fixture.advance(time);
        return Entry.fromSnapshot(command(version, type, value, target, actor), fixture.snapshot(version + 1, null, null));
    }

    private static PendingDto questionEvent(List<String> options) {
        return new PendingDto(EVENT, PendingEventType.QUESTION, PlayerColor.RED,
                new QuestionDto(9, TopicId.UNCLASSIFIED, Difficulty.EASY, "Question 9", options),
                List.of(), List.of(), false);
    }

    // Digest-level mutation: hold everything else constant to isolate pending payload changes.
    private static GameSnapshot withPending(GameSnapshot s, PendingDto pending) {
        return new GameSnapshot(s.gameId(), s.version(), s.difficulty(), s.players(), s.cells(), s.tokens(),
                s.activePlayer(), TurnPhase.WAITING_FOR_EVENT, s.roll(), s.legalMoves(), s.allowedCommands(), pending,
                s.lastAnswer(), s.lastAnswerEventId(), s.ranking(), s.paused(), s.abandoned(), s.elapsedMillis(),
                s.notice(), s.startedAt());
    }

    private static GameSnapshot withAllowed(GameSnapshot s, Set<CommandType> allowed) {
        return new GameSnapshot(s.gameId(), s.version(), s.difficulty(), s.players(), s.cells(), s.tokens(),
                s.activePlayer(), s.phase(), s.roll(), s.legalMoves(), allowed, s.pending(), s.lastAnswer(),
                s.lastAnswerEventId(), s.ranking(), s.paused(), s.abandoned(), s.elapsedMillis(), s.notice(), s.startedAt());
    }

    private static final class Fixture {
        private final AtomicLong nanos = new AtomicLong();
        private final ActiveGameClock clock = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC), nanos::get, START);
        private final Board board = new BoardGenerator(new Random(SEED)).createBoard(Difficulty.EASY);
        private final MovementService movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
        private final Game game = new Game(List.of(new Player("Alex", PlayerColor.RED, 10),
                new Player("Alex", PlayerColor.BLUE, 30)), board, Difficulty.EASY, movement, clock.gameClock(), GAME, START);
        private final TurnManager turns = game.getTurnManager();
        private final SnapshotMapper mapper;

        private Fixture() {
            QuestionService questions = new QuestionService(new QuestionRepository() {
                @Override public List<Question> loadAll() { throw new AssertionError("Uses frozen bank"); }
                @Override public void saveAll(List<Question> ignored) { throw new AssertionError("Read only"); }
            }, new Random(SEED));
            questions.setGameQuestions(BANK);
            mapper = new SnapshotMapper(new BoardLayoutMapper(), movement,
                    new LandingResolver(movement, questions, new SurpriseService(new Random(SEED), movement)));
        }

        private void advance(long millis) { nanos.addAndGet(millis * 1_000_000); }

        private GameSnapshot snapshot(long version, PendingDto pending, AnswerDto answer) {
            return mapper.map(game, SPEC, version, clock, pending, answer,
                    answer == null ? null : EVENT, false, "Notice");
        }

        private List<GameSnapshot> playSequence() {
            List<GameSnapshot> states = new ArrayList<>();
            advance(100);
            DiceRollResult roll = new DiceRollResult(Difficulty.EASY, 6, null);
            assertEquals(TurnOutcome.WAIT_FOR_SELECTION, turns.registerRoll(game, roll));
            states.add(snapshot(1, null, null));
            advance(100);
            Move move = movement.getLegalMoves(game, roll).stream()
                    .filter(m -> m.getToken().getId() == 10).findFirst().orElseThrow();
            turns.registerCompletedMovement(game, movement.executeMove(game, move));
            states.add(snapshot(2, new PendingDto(EVENT, null, PlayerColor.RED, null, List.of(), List.of(), true), null));
            turns.completeSpecialEvents(game);
            states.add(snapshot(3, null, null));
            advance(100);
            clock.pause();
            states.add(snapshot(4, null, null));
            advance(5000);
            clock.resume();
            states.add(snapshot(5, null, null));
            return states;
        }
    }
}
