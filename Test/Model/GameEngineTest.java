package Model;

import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class GameEngineTest {
    private static final Instant START = Instant.parse("2026-12-25T00:00:00Z");

    static SessionSpec spec(PlayerKind first, PlayerKind second) {
        return new SessionSpec(GameMode.LOCAL, Difficulty.HARD, List.of(
                new PlayerSpec(UUID.randomUUID(), "Red", PlayerColor.RED, first,
                        first == PlayerKind.BOT ? BotLevel.EASY : null, List.of(TopicId.REVIEWS), "default", "default"),
                new PlayerSpec(UUID.randomUUID(), "Blue", PlayerColor.BLUE, second,
                        second == PlayerKind.BOT ? BotLevel.HARD : null, List.of(), "default", "default")));
    }

    static List<Question> bank() {
        var bank = new ArrayList<Question>();
        for (Difficulty level : Difficulty.values()) {
            for (int i = 0; i < 14; i++)
                bank.add(new Question(bank.size() + 1, "Test question " + (bank.size() + 1),
                        List.of("One", "Two", "Three", "Four"), i % 4, level,
                        TopicId.REVIEWS, List.of(new LearningContracts.SourceRef("fixture.pdf", 1, "Test fixture"))));
        }
        return List.copyOf(bank);
    }

    private record Fixture(GameEngine engine, AtomicLong nanos) {}

    private Fixture engine(long seed) {
        var spec = spec(PlayerKind.HUMAN, PlayerKind.HUMAN);
        var nanos = new AtomicLong();
        var wall = Clock.fixed(START, ZoneOffset.UTC);
        var clock = new ActiveGameClock(wall, nanos::get, START);
        var board = new BoardGenerator(new Random(seed)).createBoard(spec.difficulty());
        var movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
        var bank = bank();
        var repo = new QuestionRepository() {
            public List<Question> loadAll() { return bank; }
            public void saveAll(List<Question> q) { throw new AssertionError(); }
        };
        var questions = new QuestionService(repo, new Random(seed + 1));
        questions.setGameQuestions(bank);
        questions.setAdaptiveSelector(new AdaptiveQuestionSelector(new Random(seed + 1), Map.of()));
        var landings = new LandingResolver(movement, questions, new SurpriseService(new Random(seed + 2), movement));
        UUID id = UUID.randomUUID();
        var game = new Game(List.of(new Player("Red", PlayerColor.RED, 1),
                new Player("Blue", PlayerColor.BLUE, 5)), board, spec.difficulty(), movement, clock.gameClock(), id, START);
        var journal = new GameJournal(1, id, START, seed, spec, bank, Map.of());
        return new Fixture(new GameEngine(game, movement, landings, new Dice(new Random(seed + 3)),
                questions, spec, clock, journal), nanos);
    }

    static Command command(GameSnapshot frame, CommandType type, Integer value, PlayerColor target) {
        PlayerColor actor = frame.pending() == null ? frame.activePlayer() : frame.pending().actor();
        return new Command(UUID.randomUUID(), frame.version(), actor, type, value, target);
    }

    static Command next(GameSnapshot frame, Random random) {
        Set<CommandType> allowed = frame.allowedCommands();
        for (CommandType type : List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                CommandType.SPECIAL_ROLL, CommandType.ROLL)) {
            if (!allowed.contains(type)) continue;
            Integer value = switch (type) {
                case ANSWER -> random.nextInt(4);
                case SELECT_TOKEN -> frame.legalMoves().get(random.nextInt(frame.legalMoves().size())).tokenId();
                case SELECT_OPPONENT_TOKEN -> frame.pending().eligibleTokenIds().get(
                        random.nextInt(frame.pending().eligibleTokenIds().size()));
                default -> null;
            };
            PlayerColor target = type == CommandType.SELECT_OPPONENT
                    ? frame.pending().opponents().getFirst() : null;
            return command(frame, type, value, target);
        }
        throw new AssertionError("No progress at version " + frame.version() + " " + frame.phase() + " " + allowed);
    }

    @Test void acceptedCommandRecordedAndIdenticalRetryReturnsSameResult() {
        var engine = engine(4).engine();
        var updates = new ArrayList<Result>();
        engine.addListener(updates::add);
        Command roll = command(engine.snapshot(), CommandType.ROLL, null, null);
        Result accepted = engine.dispatch(roll);
        assertTrue(accepted.accepted());
        assertSame(accepted, engine.dispatch(roll));
        assertEquals(1, updates.size());
        assertEquals(1, engine.journal().entries().size());
        engine.journal().verifyState(1, accepted.snapshot());
    }

    @Test void changedPayloadCannotReuseCommandId() {
        var engine = engine(7).engine();
        Command roll = command(engine.snapshot(), CommandType.ROLL, null, null);
        assertTrue(engine.dispatch(roll).accepted());
        assertEquals("COMMAND_ID_CONFLICT", engine.dispatch(new Command(roll.commandId(),
                roll.expectedVersion(), roll.actor(), CommandType.PAUSE, null, null)).errorCode());
        assertEquals(1, engine.snapshot().version());
    }

    @Test void staleAndForeignActorDoNotModifyJournalOrRandomness() {
        var e = engine(19).engine();
        GameSnapshot initial = e.snapshot();
        assertEquals("WRONG_ACTOR", e.dispatch(new Command(UUID.randomUUID(), 0, PlayerColor.BLUE,
                CommandType.ROLL, null, null)).errorCode());
        assertEquals("STALE_VERSION", e.dispatch(new Command(UUID.randomUUID(), 1, PlayerColor.RED,
                CommandType.ROLL, null, null)).errorCode());
        assertEquals(initial, e.snapshot());
        assertTrue(e.journal().entries().isEmpty());
    }

    @Test void illegalSelectionBeforeRollingDoesNotMutate() {
        var e = engine(2).engine();
        assertEquals("ILLEGAL_COMMAND", e.dispatch(command(e.snapshot(), CommandType.SELECT_TOKEN, 1, null)).errorCode());
        assertEquals(0, e.snapshot().version());
        assertTrue(e.journal().entries().isEmpty());
    }

    @Test void pauseExcludesTimeAndRejectsGameplayUntilResume() {
        var fixture = engine(8);
        var e = fixture.engine();
        fixture.nanos().set(5_000_000_000L);
        assertTrue(e.dispatch(command(e.snapshot(), CommandType.PAUSE, null, null)).accepted());
        fixture.nanos().set(9_000_000_000L);
        assertTrue(e.snapshot().paused());
        assertEquals(5000, e.snapshot().elapsedMillis());
        assertFalse(e.dispatch(command(e.snapshot(), CommandType.ROLL, null, null)).accepted());
        assertTrue(e.dispatch(command(e.snapshot(), CommandType.RESUME, null, null)).accepted());
        fixture.nanos().set(10_000_000_000L);
        assertEquals(6000, e.snapshot().elapsedMillis());
    }

    @Test void abandonmentIsTerminalAndNotNormalHistoryResult() {
        var e = engine(8).engine();
        var result = e.dispatch(new Command(UUID.randomUUID(), 0, null, CommandType.ABANDON, null, null));
        assertTrue(result.accepted());
        assertTrue(result.snapshot().abandoned());
        assertTrue(e.journal().isFinished());
        assertTrue(e.finalResult().isEmpty());
        assertFalse(e.dispatch(new Command(UUID.randomUUID(), 1, null, CommandType.RESUME, null, null)).accepted());
    }

    @Test void throwingObserverCannotUndoAcceptedCommand() {
        var e = engine(9).engine();
        var good = new ArrayList<Result>();
        e.addListener(r -> { throw new IllegalStateException("observer unavailable"); });
        e.addListener(good::add);
        var result = e.dispatch(command(e.snapshot(), CommandType.ROLL, null, null));
        assertTrue(result.accepted());
        assertEquals(List.of(result), good);
        assertEquals(1, e.journal().entries().size());
    }

    @Test void reentrantObserverReceivesCommittedVersionsInOrder() {
        var e = engine(9).engine();
        var seen = new ArrayList<Long>();
        e.addListener(r -> {
            assertFalse(Thread.holdsLock(e));
            if (r.snapshot().version() == 1)
                assertTrue(e.dispatch(command(r.snapshot(), CommandType.RESUME, null, null)).accepted());
        });
        e.addListener(r -> seen.add(r.snapshot().version()));
        e.dispatch(command(e.snapshot(), CommandType.PAUSE, null, null));
        assertEquals(List.of(1L, 2L), seen);
    }

    @Test void journalReturnedToHostIsDetachedFromFutureCommands() {
        var e = engine(12).engine();
        GameJournal before = e.journal();
        e.dispatch(command(e.snapshot(), CommandType.ROLL, null, null));
        assertEquals(0, before.entries().size());
        assertEquals(1, e.journal().entries().size());
    }

    @Test void realLandingQuestionFeedbackUsesOccurrenceAndDistinctAnswerEvent() {
        var e = engine(22).engine();
        Random random = new Random(11);
        for (int i = 0; i < 1500; i++) {
            GameSnapshot before = e.snapshot();
            if (before.phase() == TurnPhase.GAME_FINISHED) break;
            Command next = next(before, random);
            Result result = e.dispatch(next);
            assertTrue(result.accepted(), result.message());
            if (next.type() == CommandType.ANSWER) {
                var event = result.events().stream().filter(v -> v.kind() == EventKind.ANSWERED).findFirst().orElseThrow();
                assertNotEquals(before.pending().eventId(), event.eventId());
                assertEquals(event.answer(), result.snapshot().lastAnswer());
                assertEquals(event.eventId(), result.snapshot().lastAnswerEventId());
                assertEquals(before.pending().question().id(), e.answeredQuestion(event.eventId()).orElseThrow().getId());
                if (result.snapshot().phase() != TurnPhase.GAME_FINISHED) {
                    assertEquals(before.pending().eventId(), result.snapshot().pending().eventId());
                    assertTrue(result.snapshot().pending().requiresAck());
                    assertFalse(result.snapshot().allowedCommands().contains(CommandType.ANSWER));
                }
                return;
            }
        }
        fail("Seeded game never encountered a question");
    }
}
