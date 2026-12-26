package Model;

import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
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

    private record Fixture(GameEngine engine, AtomicLong nanos, GameJournal journal) {}

    private Fixture engine(long seed) {
        return engine(seed, Difficulty.HARD, new Dice(new Random(seed + 3)));
    }

    private Fixture engine(long seed, Difficulty difficulty, Dice dice) {
        var spec = new SessionSpec(GameMode.LOCAL, difficulty,
                spec(PlayerKind.HUMAN, PlayerKind.HUMAN).players());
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
        return new Fixture(new GameEngine(game, movement, landings, dice,
                questions, spec, clock, journal), nanos, journal);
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

    /** A physical die stream that fails on an extra draw or a wrong die size. */
    private record Die(int sides, int value) {}

    private static Dice dice(Die... sequence) {
        return new Dice(new Random(0) {
            private int index;

            @Override public int nextInt(int bound) {
                assertTrue(index < sequence.length, "Unexpected extra dice draw");
                Die die = sequence[index++];
                assertEquals(die.sides(), bound, "Wrong dice size");
                assertTrue(die.value() >= 1 && die.value() <= bound);
                return die.value() - 1;
            }
        });
    }

    private static LastRollDto verifyDiceFrame(GameEngine engine, Command command, Result result) {
        assertTrue(result.accepted(), result.message());
        var diceEvents = result.events().stream().filter(event -> event.kind() == EventKind.DICE).toList();
        assertEquals(1, diceEvents.size());
        var event = diceEvents.getFirst();
        var frame = result.snapshot();
        var roll = frame.lastRoll();
        assertNotNull(roll, "Accepted dice command did not expose its throw");
        assertEquals(event.eventId(), roll.eventId());
        assertEquals(event.actor(), roll.actor());
        assertEquals(command.actor(), roll.actor());
        assertEquals(frame.version(), roll.version());
        assertEquals(command.type(), roll.commandType());
        assertEquals(event, engine.event(roll.eventId()).orElseThrow());
        var latest = engine.lastRoll().orElseThrow();
        assertEquals(new LastRollDto(latest.eventId(), latest.version(), latest.actor(),
                latest.commandType(), latest.diceDifficulty(), latest.roll()), roll);
        assertEquals(frame, engine.snapshot());
        assertNull(frame.saveStatus(), "An engine action cannot confirm durable storage");
        return roll;
    }

    @Test void noMoveRollSurvivesTurnChangeWithoutBecomingLegalMovement() {
        for (Difficulty difficulty : Difficulty.values()) {
            Integer multiplier = switch (difficulty) {
                case EASY -> null;
                case MEDIUM -> 3;
                case HARD -> 6;
            };
            Die regular = new Die(6, 2);
            Dice scripted = multiplier == null ? dice(regular) :
                    dice(regular, new Die(multiplier, multiplier));
            var e = engine(8, difficulty, scripted).engine();
            var before = e.snapshot();
            assertNull(before.lastRoll());
            assertNull(before.saveStatus());
            var observed = new ArrayList<Result>();
            e.addListener(observed::add);
            var cmd = command(before, CommandType.ROLL, null, null);
            var result = e.dispatch(cmd);
            var display = verifyDiceFrame(e, cmd, result);
            assertEquals(difficulty, display.diceDifficulty());
            assertEquals(new RollDto(2, multiplier, RollKind.NORMAL,
                    multiplier == null ? 2 : 2 * (multiplier - 1), 2), display.roll());
            var frame = result.snapshot();
            assertNotEquals(before.activePlayer(), frame.activePlayer());
            assertEquals(before.activePlayer(), display.actor());
            assertNull(frame.roll());
            assertTrue(frame.legalMoves().isEmpty());
            assertFalse(frame.allowedCommands().contains(CommandType.SELECT_TOKEN));
            assertTrue(frame.allowedCommands().contains(CommandType.ROLL));
            assertEquals(before.tokens(), frame.tokens());
            assertEquals(List.of(result), observed);
            assertSame(result, e.dispatch(cmd)); // No additional random draw or publication.
            assertEquals(List.of(result), observed);
            e.journal().verifyState(Math.toIntExact(frame.version()), frame);
        }
    }

    @Test void equalDiceValuesHaveDistinctEventsAndOldRetryCannotReplaceLatestThrow() {
        var e = engine(8, Difficulty.EASY, dice(new Die(6, 2), new Die(6, 2))).engine();
        var observed = new ArrayList<LastRollDto>();
        e.addListener(result -> {
            assertEquals(result.snapshot().lastRoll(), e.snapshot().lastRoll());
            observed.add(result.snapshot().lastRoll());
        });
        var firstCommand = command(e.snapshot(), CommandType.ROLL, null, null);
        var first = e.dispatch(firstCommand);
        var firstRoll = verifyDiceFrame(e, firstCommand, first);
        var secondCommand = command(e.snapshot(), CommandType.ROLL, null, null);
        var second = e.dispatch(secondCommand);
        var secondRoll = verifyDiceFrame(e, secondCommand, second);
        assertEquals(firstRoll.roll(), secondRoll.roll());
        assertNotEquals(firstRoll.eventId(), secondRoll.eventId());
        assertNotEquals(firstRoll.actor(), secondRoll.actor());
        assertEquals(firstRoll.version() + 1, secondRoll.version());
        assertEquals(List.of(firstRoll, secondRoll), observed);
        assertSame(first, e.dispatch(firstCommand));
        assertEquals(second.snapshot(), e.snapshot());
        assertEquals(List.of(firstRoll, secondRoll), observed);
        assertEquals(2, e.journal().entries().size());
        var stale = new Command(UUID.randomUUID(), firstCommand.expectedVersion(), firstCommand.actor(),
                CommandType.ROLL, null, null);
        assertEquals("STALE_VERSION", e.dispatch(stale).errorCode());
        assertEquals(secondRoll, e.snapshot().lastRoll());
    }

    @Test void selectionPauseResumeAndAbandonRetainTheSameDiceEvent() {
        var e = engine(8, Difficulty.EASY, dice(new Die(6, 6))).engine();
        var cmd = command(e.snapshot(), CommandType.ROLL, null, null);
        var result = e.dispatch(cmd);
        var display = verifyDiceFrame(e, cmd, result);
        assertEquals(display.roll(), result.snapshot().roll());
        assertFalse(result.snapshot().legalMoves().isEmpty());
        var move = result.snapshot().legalMoves().getFirst();
        var selected = e.dispatch(command(e.snapshot(), CommandType.SELECT_TOKEN, move.tokenId(), null));
        assertTrue(selected.accepted());
        assertNotEquals(result.snapshot().tokens(), selected.snapshot().tokens());
        assertEquals(display, selected.snapshot().lastRoll());
        var paused = e.dispatch(command(e.snapshot(), CommandType.PAUSE, null, null));
        assertTrue(paused.accepted());
        assertEquals(display, paused.snapshot().lastRoll());
        var rejected = e.dispatch(command(e.snapshot(), CommandType.ROLL, null, null));
        assertFalse(rejected.accepted());
        assertEquals(display, rejected.snapshot().lastRoll());
        var resumed = e.dispatch(command(e.snapshot(), CommandType.RESUME, null, null));
        assertTrue(resumed.accepted());
        assertEquals(display, resumed.snapshot().lastRoll());
        var abandoned = e.dispatch(new Command(UUID.randomUUID(), e.snapshot().version(),
                null, CommandType.ABANDON, null, null));
        assertTrue(abandoned.accepted());
        assertEquals(display, abandoned.snapshot().lastRoll());
        assertNull(abandoned.snapshot().saveStatus());
    }

    @Test void thirdConsecutiveSixIsDisplayedButCannotMoveAnyToken() {
        var e = engine(8, Difficulty.EASY, dice(new Die(6, 6), new Die(6, 6), new Die(6, 6))).engine();
        PlayerColor actor = e.snapshot().activePlayer();
        LastRollDto previous = null;
        for (int i = 0; i < 2; i++) {
            var cmd = command(e.snapshot(), CommandType.ROLL, null, null);
            previous = verifyDiceFrame(e, cmd, e.dispatch(cmd));
            var frame = e.snapshot();
            // Leave a different token in each of the first two moves at castle exit.
            var castleExit = frame.legalMoves().stream().filter(move -> frame.tokens().stream()
                    .anyMatch(token -> token.tokenId() == move.tokenId() && token.state() == TokenState.CASTLE))
                    .findFirst().orElseThrow();
            assertTrue(e.dispatch(command(frame, CommandType.SELECT_TOKEN, castleExit.tokenId(), null)).accepted());
            assertEquals(actor, e.snapshot().activePlayer());
            assertTrue(e.snapshot().allowedCommands().contains(CommandType.ROLL));
            assertEquals(previous, e.snapshot().lastRoll());
        }
        var before = e.snapshot();
        var cmd = command(before, CommandType.ROLL, null, null);
        var result = e.dispatch(cmd);
        var third = verifyDiceFrame(e, cmd, result);
        assertEquals(6, third.roll().regular());
        assertNotEquals(previous.eventId(), third.eventId());
        assertEquals(actor, third.actor());
        assertNotEquals(actor, result.snapshot().activePlayer());
        assertTrue(result.snapshot().notice().contains("Third consecutive six"));
        assertNull(result.snapshot().roll());
        assertTrue(result.snapshot().legalMoves().isEmpty());
        assertEquals(before.tokens(), result.snapshot().tokens());
        assertFalse(result.snapshot().allowedCommands().contains(CommandType.SELECT_TOKEN));
    }

    @Test void failedJournalAppendLeavesLastCommittedFrameAndNoNewPublishedEvent() {
        var fixture = engine(8, Difficulty.EASY, dice(new Die(6, 2), new Die(6, 3)));
        var e = fixture.engine();
        var firstCommand = command(e.snapshot(), CommandType.ROLL, null, null);
        var result = e.dispatch(firstCommand);
        var previous = verifyDiceFrame(e, firstCommand, result);
        var before = e.snapshot();
        var observed = new ArrayList<Result>();
        e.addListener(observed::add);
        var next = command(before, CommandType.ROLL, null, null);
        // The real injected journal, not the detached host copy: force the next append
        // to fail after the dice have been consumed and the candidate frame calculated.
        fixture.journal().append(new GameJournal.Entry(next, before.elapsedMillis(), GameJournal.digest(before)));
        assertThrows(IllegalStateException.class, () -> e.dispatch(next));
        assertEquals(before, e.snapshot());
        assertEquals(previous.eventId(), e.lastRoll().orElseThrow().eventId());
        UUID uncommittedId = UUID.nameUUIDFromBytes((before.gameId() + ":" + (before.version() + 1) + ":0")
                .getBytes(StandardCharsets.UTF_8));
        assertTrue(e.event(uncommittedId).isEmpty());
        assertTrue(observed.isEmpty());
        var rejected = e.dispatch(next);
        assertEquals("SESSION_ERROR", rejected.errorCode());
        assertEquals(before, rejected.snapshot());
        assertSame(result, e.dispatch(firstCommand));
        assertTrue(observed.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"HARD, 2, 1000", "MEDIUM, 4, 450"})
    void specialAndOpponentRollsReplayWithTheirOriginalEventIdentity(
            Difficulty difficulty, int playerCount, int maxCommands, @TempDir Path dir) {
        List<Question> questions = bank();
        var repository = new QuestionRepository() {
            public List<Question> loadAll() { return questions; }
            public void saveAll(List<Question> ignored) { throw new AssertionError("Replay must not write questions"); }
        };
        var factory = new EngineFactory(repository, Clock.fixed(START, ZoneOffset.UTC), () -> 0L,
                new LearningAnalyticsService(dir.resolve("rolls.db")));
        long seed = 43;
        // Fixed seed, players and policies: both games encounter special and
        // opponent rolls through actual question/landing chains, not fabricated events.
        String key = difficulty + ":" + playerCount + ":" + seed;
        var colors = List.of(PlayerColor.RED, PlayerColor.GREEN, PlayerColor.YELLOW, PlayerColor.BLUE);
        var levels = List.of(BotLevel.EASY, BotLevel.MEDIUM, BotLevel.HARD);
        var seats = new ArrayList<PlayerSpec>();
        for (int i = 0; i < playerCount; i++) {
            seats.add(new PlayerSpec(namedId(key + ":seat:" + i), "Seat " + i, colors.get(i),
                    PlayerKind.BOT, levels.get(i % levels.size()), List.of(), "default", "default"));
        }
        var spec = new SessionSpec(GameMode.LOCAL, difficulty, seats);
        var start = new GameJournal(1, namedId(key), START, seed, spec, questions, Map.of());
        var e = factory.restore(start);
        var random = new Random(seed);
        Map<PlayerColor, BotPolicy> policies = new EnumMap<>(PlayerColor.class);
        for (PlayerSpec seat : spec.players()) {
            policies.put(seat.color(), seat.botLevel() == BotLevel.EASY
                    ? new EasyBotPolicy() : new TacticalBotPolicy(seat.botLevel()));
        }
        var frames = new ArrayList<GameSnapshot>();
        frames.add(e.snapshot());
        assertNull(e.snapshot().lastRoll());
        LastRollDto latest = null;
        boolean special = false;
        boolean opponent = false;
        for (int i = 0; i < maxCommands && e.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
            var before = e.snapshot();
            var actor = before.pending() == null ? before.activePlayer() : before.pending().actor();
            var chosen = policies.get(actor).choose(before, actor, random);
            var cmd = new Command(namedId(key + ":command:" + before.version()), before.version(),
                    chosen.actor(), chosen.type(), chosen.value(), chosen.targetColor());
            var result = e.dispatch(cmd);
            assertTrue(result.accepted(), result.message());
            boolean diceCommand = switch (cmd.type()) {
                case ROLL, SPECIAL_ROLL, OPPONENT_ROLL -> true;
                default -> false;
            };
            if (diceCommand) {
                var display = verifyDiceFrame(e, cmd, result);
                if (latest != null) assertNotEquals(latest.eventId(), display.eventId());
                assertEquals(display.roll().regular(), display.roll().homeSteps());
                if (cmd.type() == CommandType.OPPONENT_ROLL) {
                    opponent = true;
                    assertEquals(Difficulty.EASY, display.diceDifficulty());
                    assertEquals(RollKind.NORMAL, display.roll().kind());
                    assertNull(display.roll().multiplier());
                    assertEquals(display.roll().regular(), display.roll().commonSteps());
                } else {
                    assertEquals(difficulty, display.diceDifficulty());
                    boolean specialCommand = cmd.type() == CommandType.SPECIAL_ROLL;
                    assertEquals(specialCommand ? RollKind.SPECIAL : RollKind.NORMAL, display.roll().kind());
                    assertNotNull(display.roll().multiplier());
                    int sides = specialCommand || difficulty == Difficulty.HARD ? 6 : 3;
                    assertTrue(display.roll().multiplier() >= 1 && display.roll().multiplier() <= sides);
                    assertEquals(display.roll().regular() * (display.roll().multiplier() - 1),
                            display.roll().commonSteps());
                    if (cmd.type() == CommandType.SPECIAL_ROLL) special = true;
                    if (result.snapshot().roll() != null) assertEquals(display.roll(), result.snapshot().roll());
                }
                latest = display;
            } else {
                assertTrue(result.events().stream().noneMatch(event -> event.kind() == EventKind.DICE));
                assertEquals(latest, result.snapshot().lastRoll());
            }
            assertEquals(result.snapshot().lastRoll(), e.snapshot().lastRoll());
            assertNull(result.snapshot().saveStatus());
            frames.add(result.snapshot());
            assertSame(result, e.dispatch(cmd));
            assertEquals(latest, e.snapshot().lastRoll());
        }
        assertTrue(special, "Fixture must include a special roll");
        assertTrue(opponent, "Fixture must include an opponent roll");
        if (difficulty == Difficulty.HARD) assertEquals(TurnPhase.GAME_FINISHED, e.snapshot().phase());
        GameJournal journal = e.journal();
        assertEquals(frames, factory.replayFrames(journal), "Every replay frame must preserve its displayed throw");
        var restored = factory.restore(journal);
        assertEquals(frames.getLast(), restored.snapshot());
        assertEquals(e.lastRoll(), restored.lastRoll());
        var replay = factory.replay(journal, journal.entries().size());
        assertFalse(replay.live());
        assertEquals(frames.getLast(), replay.snapshot());
        assertEquals(e.lastRoll(), replay.lastRoll());
    }

    private static UUID namedId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
