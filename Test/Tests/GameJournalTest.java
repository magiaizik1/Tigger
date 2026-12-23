package Tests;

import Model.*;
import Model.BonusContracts.*;
import Model.GameJournal.Entry;
import Model.LearningContracts.TopicStats;
import org.junit.jupiter.api.Test;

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
