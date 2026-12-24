package Tests;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class BotPolicyTest {

    private static final UUID GAME = new UUID(0, 100);
    private static final UUID EVENT = new UUID(0, 101);
    private static final Instant START = Instant.parse("2026-12-23T12:00:00Z");
    private static final long VERSION = 17;
    private static final PlayerColor BOT = PlayerColor.RED;
    private static final PlayerColor HUMAN = PlayerColor.BLUE;
    private static final PlayerColor OTHER = PlayerColor.GREEN;
    private static final PlayerColor ABSENT = PlayerColor.YELLOW;
    private static final List<PlayerDto> PLAYERS = List.of(
            new PlayerDto(id(1), "Computer", BOT, PlayerKind.BOT, "avatar-r", "style-r", 0),
            new PlayerDto(id(2), "Human", HUMAN, PlayerKind.HUMAN, "avatar-b", "style-b", 0),
            new PlayerDto(id(3), "Second computer", OTHER, PlayerKind.BOT, "avatar-g", "style-g", 0));

    private static final List<TokenDto> TOKENS = List.of(
            new TokenDto(10, BOT, TokenState.CASTLE, null, null, .1, .1),
            new TokenDto(11, BOT, TokenState.COMMON_PATH, "common", 1, .2, .2),
            new TokenDto(12, BOT, TokenState.FINISHED, null, null, .3, .3),
            new TokenDto(20, HUMAN, TokenState.COMMON_PATH, "common", 4, .4, .4),
            new TokenDto(21, HUMAN, TokenState.CASTLE, null, null, .5, .5),
            new TokenDto(22, HUMAN, TokenState.FINISHED, null, null, .6, .6),
            new TokenDto(30, OTHER, TokenState.HOME_PATH, "home-green", 1, .7, .7));

    private static final List<MoveDto> MOVES = List.of(
            move(11, 2), move(10, 3));

    @Test
    void normalRollIsAvailableOnlyToTheActiveComputerSeat() {
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.ROLL, CommandType.PAUSE, CommandType.ABANDON), null, List.of());
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(1, commands.size());
        verify(commands.getFirst(), CommandType.ROLL, null, null);
        assertTrue(BotPolicy.legalCommands(snapshot, HUMAN).isEmpty());
        assertTrue(BotPolicy.legalCommands(snapshot, OTHER).isEmpty());
        assertTrue(BotPolicy.legalCommands(snapshot, ABSENT).isEmpty());
    }

    @Test
    void specialRollIsNeverReplacedByANormalRoll() {
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.SPECIAL_ROLL, CommandType.PAUSE), null, List.of());
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(1, commands.size());
        verify(commands.getFirst(), CommandType.SPECIAL_ROLL, null, null);
    }

    @Test
    void normalSelectionUsesRealMoveIdsInSnapshotOrder() {
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN, CommandType.PAUSE), null, MOVES);
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(List.of(11, 10), commands.stream().map(Command::value).toList());
        commands.forEach(command -> verify(command, CommandType.SELECT_TOKEN, command.value(), null));
        assertThrows(UnsupportedOperationException.class, commands::clear);
    }

    @Test
    void duplicatedForeignFinishedAndUnknownMoveIdsAreNotValidCandidates() {
        List<MoveDto> moves = new ArrayList<>(MOVES);
        moves.add(move(11, 5));
        moves.add(move(20, 6));
        moves.add(move(12, 7));
        moves.add(move(999, 8));
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN), null, moves);
        assertEquals(List.of(11, 10),
                BotPolicy.legalCommands(snapshot, BOT).stream().map(Command::value).toList());
    }

    @Test
    void noMoveIsInventedWhenLegalMovesAreEmptyOrSelectionIsNotPermitted() {
        assertTrue(BotPolicy.legalCommands(snapshot(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN), null, List.of()), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(snapshot(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.PAUSE), null, MOVES), BOT).isEmpty());
    }

    @Test
    void botsCannotInitiateGlobalSessionControls() {
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.PAUSE, CommandType.RESUME, CommandType.ABANDON), null, List.of());
        assertTrue(BotPolicy.legalCommands(snapshot, BOT).isEmpty());
    }

    @Test
    void pausedAndTerminalSnapshotsNeverGenerateCommandsEvenWithStaleHints() {
        GameSnapshot active = snapshot(TurnPhase.WAITING_FOR_ROLL, Set.of(CommandType.ROLL), null, List.of());
        assertTrue(BotPolicy.legalCommands(withStatus(active, BOT, TurnPhase.WAITING_FOR_ROLL, true, false), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(withStatus(active, BOT, TurnPhase.WAITING_FOR_ROLL, false, true), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(withStatus(active, BOT, TurnPhase.GAME_FINISHED, false, false), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(withStatus(active, null, TurnPhase.WAITING_FOR_ROLL, false, false), BOT).isEmpty());
    }

    @Test
    void humanAndFinishedComputerSeatsCannotUseThePolicy() {
        GameSnapshot active = snapshot(TurnPhase.WAITING_FOR_ROLL, Set.of(CommandType.ROLL), null, List.of());
        assertTrue(BotPolicy.legalCommands(withStatus(active, HUMAN, TurnPhase.WAITING_FOR_ROLL, false, false), HUMAN).isEmpty());
        List<PlayerDto> players = List.of(
                new PlayerDto(id(1), "Computer", BOT, PlayerKind.BOT, "avatar-r", "style-r", 4),
                PLAYERS.get(1), PLAYERS.get(2));
        GameSnapshot finished = new GameSnapshot(GAME, VERSION, Difficulty.HARD, players, List.of(), TOKENS,
                BOT, TurnPhase.WAITING_FOR_ROLL, null, List.of(), Set.of(CommandType.ROLL),
                null, null, null, List.of(BOT), false, false, 0, null, START);
        assertTrue(BotPolicy.legalCommands(finished, BOT).isEmpty());
    }

    @Test
    void finishedBotMayAcknowledgeItsPendingFeedbackInThreePlayerGame() {
        PendingDto gate = new PendingDto(EVENT, null, BOT, null, List.of(), List.of(), true);
        GameSnapshot state = finishedBotSnapshot(TurnPhase.WAITING_FOR_EVENT, OTHER,
                Set.of(CommandType.ACK, CommandType.ROLL, CommandType.SELECT_TOKEN), gate, false, false);
        List<Command> legal = BotPolicy.legalCommands(state, BOT);
        assertEquals(1, legal.size());
        verify(legal.getFirst(), CommandType.ACK, null, null);
        verify(new EasyBotPolicy().choose(state, BOT, new Random(1)), CommandType.ACK, null, null);
        verify(new TacticalBotPolicy(BotLevel.MEDIUM).choose(state, BOT, new Random(1)), CommandType.ACK, null, null);
        verify(new TacticalBotPolicy(BotLevel.HARD).choose(state, BOT, new Random(1)), CommandType.ACK, null, null);
        assertTrue(BotPolicy.legalCommands(state, OTHER).isEmpty());
    }

    @Test
    void finishedBotCannotActAfterAckOrWhenAckNotAuthorized() {
        PendingDto gate = new PendingDto(EVENT, null, BOT, null, List.of(), List.of(), true);
        assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(TurnPhase.WAITING_FOR_EVENT, BOT,
                Set.of(CommandType.ROLL), gate, false, false), BOT).isEmpty());
        for (TurnPhase phase : List.of(TurnPhase.WAITING_FOR_ROLL, TurnPhase.WAITING_FOR_SELECTION)) {
            assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(phase, BOT,
                    Set.of(CommandType.ROLL, CommandType.SPECIAL_ROLL, CommandType.SELECT_TOKEN),
                    null, false, false), BOT).isEmpty());
        }
        PendingDto question = new PendingDto(EVENT, PendingEventType.QUESTION, BOT,
                new QuestionDto(7, TopicId.REQUIREMENTS, Difficulty.EASY,
                        "Question?", List.of("A", "B", "C", "D")), List.of(), List.of(), false);
        assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(TurnPhase.WAITING_FOR_EVENT, BOT,
                Set.of(CommandType.ANSWER, CommandType.ACK), question, false, false), BOT).isEmpty());
    }

    @Test
    void finishedBotCannotAckForAnotherActorOrDuringPausedOrTerminalGame() {
        PendingDto otherGate = new PendingDto(EVENT, null, OTHER, null, List.of(), List.of(), true);
        assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(TurnPhase.WAITING_FOR_EVENT, BOT,
                Set.of(CommandType.ACK), otherGate, false, false), BOT).isEmpty());
        PendingDto gate = new PendingDto(EVENT, null, BOT, null, List.of(), List.of(), true);
        assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(TurnPhase.WAITING_FOR_EVENT, BOT,
                Set.of(CommandType.ACK), gate, true, false), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(TurnPhase.WAITING_FOR_EVENT, BOT,
                Set.of(CommandType.ACK), gate, false, true), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(finishedBotSnapshot(TurnPhase.GAME_FINISHED, BOT,
                Set.of(CommandType.ACK), gate, false, false), BOT).isEmpty());
    }

    private static GameSnapshot finishedBotSnapshot(TurnPhase phase, PlayerColor active,
                                                    Set<CommandType> allowed, PendingDto pending,
                                                    boolean paused, boolean abandoned) {
        List<PlayerDto> players = List.of(new PlayerDto(id(1), "Computer", BOT, PlayerKind.BOT,
                "avatar-r", "style-r", 4), PLAYERS.get(1), PLAYERS.get(2));
        List<TokenDto> tokens = new ArrayList<>();
        for (int i = 0; i < 4; i++)
            tokens.add(new TokenDto(10+i, BOT, TokenState.FINISHED, null, null, .1+i*.05, .2));
        tokens.addAll(TOKENS.stream().filter(t -> t.owner() != BOT).toList());
        return new GameSnapshot(GAME, VERSION, Difficulty.HARD, players, List.of(), tokens,
                active, phase, null, List.of(), allowed, pending, null, null, List.of(BOT),
                paused, abandoned, 0, null, START);
    }

    @Test
    void questionContainsExactlyFourUnbiasedAnswerProposals() {
        QuestionDto question = new QuestionDto(7, TopicId.DESIGN_PATTERNS, Difficulty.HARD,
                "Which pattern?", List.of("One", "Two", "Three", "Four"));
        PendingDto pending = new PendingDto(EVENT, PendingEventType.QUESTION, BOT, question,
                List.of(), List.of(), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.ANSWER, CommandType.PAUSE), pending, List.of());
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(List.of(0, 1, 2, 3), commands.stream().map(Command::value).toList());
        commands.forEach(command -> verify(command, CommandType.ANSWER, command.value(), null));
    }

    @Test
    void answerChoicesNeverDependOnPreviousAnswerFeedback() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.QUESTION, BOT,
                new QuestionDto(7, TopicId.DESIGN_PATTERNS, Difficulty.HARD,
                        "Which pattern?", List.of("One", "Two", "Three", "Four")),
                List.of(), List.of(), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT, Set.of(CommandType.ANSWER), pending, List.of());
        GameSnapshot answeredBefore = new GameSnapshot(snapshot.gameId(), snapshot.version(), snapshot.difficulty(),
                snapshot.players(), snapshot.cells(), snapshot.tokens(), snapshot.activePlayer(), snapshot.phase(),
                snapshot.roll(), snapshot.legalMoves(), snapshot.allowedCommands(), snapshot.pending(),
                new AnswerDto(7, 3, 3, true, 3), id(77), snapshot.ranking(), false, false, 0, null, START);
        assertEquals(BotPolicy.legalCommands(snapshot, BOT).stream().map(Command::value).toList(),
                BotPolicy.legalCommands(answeredBefore, BOT).stream().map(Command::value).toList());
    }

    @Test
    void pendingActorIsTheOnlySeatAllowedToRespond() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.QUESTION, OTHER,
                new QuestionDto(7, TopicId.REQUIREMENTS, Difficulty.EASY,
                        "Question?", List.of("A", "B", "C", "D")),
                List.of(), List.of(), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT, Set.of(CommandType.ANSWER), pending, List.of());
        assertTrue(BotPolicy.legalCommands(snapshot, BOT).isEmpty());
        List<Command> commands = BotPolicy.legalCommands(snapshot, OTHER);
        assertEquals(4, commands.size());
        assertTrue(commands.stream().allMatch(command -> command.actor() == OTHER));
    }

    @Test
    void ackGateTakesPrecedenceOverOtherExposedInputs() {
        PendingDto gate = new PendingDto(EVENT, PendingEventType.QUESTION, BOT,
                new QuestionDto(7, TopicId.REQUIREMENTS, Difficulty.EASY,
                        "Question?", List.of("A", "B", "C", "D")),
                List.of(), List.of(), true);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.ACK, CommandType.ANSWER, CommandType.ROLL), gate, MOVES);
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(1, commands.size());
        verify(commands.getFirst(), CommandType.ACK, null, null);
    }

    @Test
    void untypedFeedbackGateAllowsAckDuringResolutionAndNothingElse() {
        PendingDto gate = new PendingDto(EVENT, null, BOT, null, List.of(), List.of(), true);
        List<Command> commands = BotPolicy.legalCommands(snapshot(TurnPhase.RESOLVING,
                Set.of(CommandType.ACK), gate, List.of()), BOT);
        assertEquals(1, commands.size());
        verify(commands.getFirst(), CommandType.ACK, null, null);
        assertTrue(BotPolicy.legalCommands(snapshot(TurnPhase.RESOLVING,
                Set.of(CommandType.ROLL), gate, List.of()), BOT).isEmpty());
    }

    @Test
    void opponentSelectionUsesOnlyTheEligibleParticipatingOpponents() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_SELECTION, BOT, null,
                List.of(OTHER, HUMAN, OTHER, BOT, ABSENT), List.of(), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT, Set.of(CommandType.SELECT_OPPONENT), pending, List.of());
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(List.of(OTHER, HUMAN), commands.stream().map(Command::targetColor).toList());
        commands.forEach(command -> verify(command, CommandType.SELECT_OPPONENT, null, command.targetColor()));
    }

    @Test
    void opponentRollDoesNotProduceADiceValueOrANormalTurnRoll() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_ROLL, BOT, null,
                List.of(), List.of(), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.OPPONENT_ROLL, CommandType.ROLL), pending, List.of());
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(1, commands.size());
        verify(commands.getFirst(), CommandType.OPPONENT_ROLL, null, null);
    }

    @Test
    void opponentTokenSelectionUsesEligibleIdsWithoutSelectingOwnCastleOrFinishedTokens() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_TOKEN_SELECTION, BOT, null,
                List.of(), List.of(30, 20, 20, 11, 21, 22, 999), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN), pending, MOVES);
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(List.of(30, 20), commands.stream().map(Command::value).toList());
        commands.forEach(command -> verify(command, CommandType.SELECT_OPPONENT_TOKEN, command.value(), null));
    }

    @Test
    void specialTurnSelectionIntersectsEligibleIdsWithActualLegalMoves() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.SPECIAL_TURN, BOT, null,
                List.of(), List.of(10, 999), false);
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN, CommandType.SPECIAL_ROLL), pending, MOVES);
        List<Command> commands = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(1, commands.size());
        verify(commands.getFirst(), CommandType.SELECT_TOKEN, 10, null);
    }

    @Test
    void waitingAndResolvingPhasesNeverInventInputWithoutPendingEvent() {
        for (TurnPhase phase : List.of(TurnPhase.WAITING_FOR_EVENT, TurnPhase.RESOLVING)) {
            GameSnapshot snapshot = snapshot(phase, Set.of(CommandType.ROLL, CommandType.ACK,
                    CommandType.ANSWER, CommandType.SELECT_TOKEN), null, MOVES);
            assertTrue(BotPolicy.legalCommands(snapshot, BOT).isEmpty());
        }
    }

    @Test
    void wrongPendingPhaseAndDisabledCommandsAreNotAcceptedAsHints() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_SELECTION, BOT, null,
                List.of(HUMAN), List.of(), false);
        assertTrue(BotPolicy.legalCommands(snapshot(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.SELECT_OPPONENT), pending, List.of()), BOT).isEmpty());
        assertTrue(BotPolicy.legalCommands(snapshot(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.ABANDON), pending, List.of()), BOT).isEmpty());
    }

    @Test
    void eachCandidateHasAFreshIdAndRetainsItsSnapshotVersionAndActor() {
        GameSnapshot snapshot = snapshot(TurnPhase.WAITING_FOR_SELECTION, Set.of(CommandType.SELECT_TOKEN), null, MOVES);
        List<Command> one = BotPolicy.legalCommands(snapshot, BOT);
        List<Command> two = BotPolicy.legalCommands(snapshot, BOT);
        assertEquals(one.stream().map(Command::value).toList(), two.stream().map(Command::value).toList());
        assertEquals(4, java.util.stream.Stream.concat(one.stream(), two.stream()).map(Command::commandId).distinct().count());
        java.util.stream.Stream.concat(one.stream(), two.stream()).forEach(command -> {
            assertEquals(VERSION, command.expectedVersion());
            assertEquals(BOT, command.actor());
        });
        assertEquals(MOVES, snapshot.legalMoves());
    }

    @Test
    void generatedCandidatesMatchTheExistingMovementModelOnARealBoard() {
        SessionSpec spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
                new PlayerSpec(id(1), "Computer", BOT, PlayerKind.BOT, BotLevel.EASY, List.of(), "a", "s"),
                new PlayerSpec(id(2), "Human", HUMAN, PlayerKind.HUMAN, null, List.of(), "b", "s")));
        ActiveGameClock clock = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC), new AtomicLong()::get, START);
        Board board = new BoardGenerator(new Random(37)).createBoard(Difficulty.EASY);
        MovementService movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
        Game game = new Game(List.of(new Player("Computer", BOT, 10), new Player("Human", HUMAN, 20)),
                board, Difficulty.EASY, movement, clock.gameClock(), GAME, START);
        QuestionService questions = new QuestionService(new QuestionRepository() {
            @Override public List<Question> loadAll() { throw new AssertionError("No bank read required"); }
            @Override public void saveAll(List<Question> ignored) { throw new AssertionError("No bank writes"); }
        }, new Random(38));
        questions.setGameQuestions(List.of());
        LandingResolver landings = new LandingResolver(movement, questions, new SurpriseService(new Random(39), movement));
        SnapshotMapper mapper = new SnapshotMapper(new BoardLayoutMapper(), movement, landings);

        GameSnapshot before = mapper.map(game, spec, VERSION, clock, null, null, null, false, null);
        verify(BotPolicy.legalCommands(before, BOT).getFirst(), CommandType.ROLL, null, null);
        DiceRollResult roll = new DiceRollResult(Difficulty.EASY, 6, null);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, game.getTurnManager().registerRoll(game, roll));
        GameSnapshot selection = mapper.map(game, spec, VERSION + 1, clock, null, null, null, false, null);
        List<Command> commands = BotPolicy.legalCommands(selection, BOT);
        assertEquals(movement.getLegalMoves(game, roll).stream().map(move -> move.getToken().getId()).toList(),
                commands.stream().map(Command::value).toList());
        assertTrue(commands.stream().allMatch(command -> command.expectedVersion() == VERSION + 1));
        assertEquals(selection, mapper.map(game, spec, VERSION + 1, clock, null, null, null, false, null));
        assertTrue(game.getCurrentPlayer().getTokens().stream().allMatch(Token::isInCastle));
    }

    private static UUID id(long value) { return new UUID(0, value); }

    private static MoveDto move(int token, int index) {
        BoardPosition position = new BoardPosition("common", index);
        return new MoveDto(token, List.of(position), position, TokenState.COMMON_PATH);
    }

    private static GameSnapshot snapshot(TurnPhase phase, Set<CommandType> commands,
                                         PendingDto pending, List<MoveDto> moves) {
        return new GameSnapshot(GAME, VERSION, Difficulty.HARD, PLAYERS, List.of(), TOKENS,
                BOT, phase, null, moves, commands, pending, null, null, List.of(),
                false, false, 0, null, START);
    }

    private static GameSnapshot withStatus(GameSnapshot s, PlayerColor active, TurnPhase phase,
                                           boolean paused, boolean abandoned) {
        return new GameSnapshot(s.gameId(), s.version(), s.difficulty(), s.players(), s.cells(), s.tokens(),
                active, phase, s.roll(), s.legalMoves(), s.allowedCommands(), s.pending(), s.lastAnswer(),
                s.lastAnswerEventId(), s.ranking(), paused, abandoned, s.elapsedMillis(), s.notice(), s.startedAt());
    }

    private static void verify(Command command, CommandType type, Integer value, PlayerColor target) {
        assertEquals(type, command.type());
        assertEquals(value, command.value());
        assertEquals(target, command.targetColor());
        assertEquals(BOT, command.actor());
        assertEquals(VERSION, command.expectedVersion());
        assertNotNull(command.commandId());
    }
}
