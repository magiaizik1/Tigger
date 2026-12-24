package Tests;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class EasyBotPolicyTest {

    private static final UUID GAME = id(10);
    private static final UUID EVENT = id(11);
    private static final Instant START = Instant.parse("2026-12-23T14:00:00Z");
    private static final long VERSION = 38;
    private static final PlayerColor BOT = PlayerColor.RED;
    private static final PlayerColor HUMAN = PlayerColor.BLUE;
    private static final PlayerColor OTHER = PlayerColor.GREEN;
    private static final List<PlayerDto> PLAYERS = List.of(
            new PlayerDto(id(1), "Bot", BOT, PlayerKind.BOT, "a", "s", 0),
            new PlayerDto(id(2), "Human", HUMAN, PlayerKind.HUMAN, "b", "s", 0),
            new PlayerDto(id(3), "Other", OTHER, PlayerKind.BOT, "c", "s", 0));
    private static final List<TokenDto> TOKENS = List.of(
            new TokenDto(10, BOT, TokenState.CASTLE, null, null, .1, .1),
            new TokenDto(11, BOT, TokenState.COMMON_PATH, "common", 2, .2, .2),
            new TokenDto(12, BOT, TokenState.COMMON_PATH, "common", 5, .3, .3),
            new TokenDto(20, HUMAN, TokenState.COMMON_PATH, "common", 8, .4, .4),
            new TokenDto(30, OTHER, TokenState.HOME_PATH, "home-green", 1, .5, .5));
    private static final List<MoveDto> MOVES = List.of(move(11, 3), move(12, 6), move(10, 1));
    private final BotPolicy policy = new EasyBotPolicy();

    @Test
    void forcedNormalRollDoesNotConsumeStrategyRandomness() {
        assertCommand(policy.choose(state(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.ROLL, CommandType.PAUSE), null, List.of()), BOT, noRandom()),
                CommandType.ROLL, null, null);
    }

    @Test
    void forcedSpecialRollIsNotTreatedAsANormalRoll() {
        assertCommand(policy.choose(state(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.SPECIAL_ROLL), null, List.of()), BOT, noRandom()),
                CommandType.SPECIAL_ROLL, null, null);
    }

    @Test
    void everyDistinctLegalTokenCanBeChosenWithExactlyOneUniformDraw() {
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN), null, MOVES);
        List<Integer> expected = List.of(11, 12, 10);
        for (int i = 0; i < expected.size(); i++) {
            assertCommand(policy.choose(snapshot, BOT, chooseIndex(3, i)),
                    CommandType.SELECT_TOKEN, expected.get(i), null);
        }
    }

    @Test
    void duplicateMoveHintsDoNotGiveOneTokenExtraProbability() {
        List<MoveDto> duplicated = new ArrayList<>(MOVES);
        duplicated.add(MOVES.getFirst());
        duplicated.add(move(20, 9));
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN), null, duplicated);
        for (int i = 0; i < MOVES.size(); i++) {
            assertCommand(policy.choose(snapshot, BOT, chooseIndex(3, i)),
                    CommandType.SELECT_TOKEN, MOVES.get(i).tokenId(), null);
        }
    }

    @Test
    void injectedSeedProducesTheExpectedDecisionSequenceWithoutReusingCommandIds() {
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN), null, MOVES);
        Random first = new Random(7241);
        Random second = new Random(7241);
        Random reference = new Random(7241);
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 30; i++) {
            int expected = MOVES.get(reference.nextInt(MOVES.size())).tokenId();
            Command a = policy.choose(snapshot, BOT, first);
            Command b = new EasyBotPolicy().choose(snapshot, BOT, second);
            assertCommand(a, CommandType.SELECT_TOKEN, expected, null);
            assertCommand(b, CommandType.SELECT_TOKEN, expected, null);
            assertTrue(ids.add(a.commandId()));
            assertTrue(ids.add(b.commandId()));
        }
    }

    @Test
    void allFourQuestionAnswersAreUniformCandidatesWithoutAnswerKnowledge() {
        PendingDto question = question(false);
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.ANSWER, CommandType.PAUSE), question, List.of());
        for (int index = 0; index < 4; index++) {
            assertCommand(policy.choose(snapshot, BOT, chooseIndex(4, index)),
                    CommandType.ANSWER, index, null);
        }
    }

    @Test
    void acknowledgeBlocksAnswerAndRollUntilTheGateIsCleared() {
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.ACK, CommandType.ANSWER, CommandType.ROLL), question(true), MOVES);
        assertCommand(policy.choose(snapshot, BOT, noRandom()), CommandType.ACK, null, null);
        GameSnapshot feedback = state(TurnPhase.RESOLVING, Set.of(CommandType.ACK),
                new PendingDto(EVENT, null, BOT, null, List.of(), List.of(), true), List.of());
        assertCommand(policy.choose(feedback, BOT, noRandom()), CommandType.ACK, null, null);
    }

    @Test
    void opponentChoiceIsLimitedToEligibleSeats() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_SELECTION, BOT,
                null, List.of(OTHER, HUMAN), List.of(), false);
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.SELECT_OPPONENT), pending, List.of());
        assertCommand(policy.choose(snapshot, BOT, chooseIndex(2, 0)), CommandType.SELECT_OPPONENT, null, OTHER);
        assertCommand(policy.choose(snapshot, BOT, chooseIndex(2, 1)), CommandType.SELECT_OPPONENT, null, HUMAN);
    }

    @Test
    void opponentRollRequestsAnEngineRollWithoutInventingADiceResult() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_ROLL, BOT,
                null, List.of(), List.of(), false);
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.OPPONENT_ROLL), pending, List.of());
        assertCommand(policy.choose(snapshot, BOT, noRandom()), CommandType.OPPONENT_ROLL, null, null);
    }

    @Test
    void opponentTokenChoiceDoesNotSelectOwnTokenOrUnknownId() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_TOKEN_SELECTION, BOT,
                null, List.of(), List.of(30, 20, 12, 999), false);
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.SELECT_OPPONENT_TOKEN), pending, List.of());
        assertCommand(policy.choose(snapshot, BOT, chooseIndex(2, 0)), CommandType.SELECT_OPPONENT_TOKEN, 30, null);
        assertCommand(policy.choose(snapshot, BOT, chooseIndex(2, 1)), CommandType.SELECT_OPPONENT_TOKEN, 20, null);
    }

    @Test
    void ultraBoostSelectionChoosesOnlyAnEligibleLegalMove() {
        PendingDto pending = new PendingDto(EVENT, PendingEventType.SPECIAL_TURN, BOT,
                null, List.of(), List.of(12, 11, 999), false);
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN, CommandType.SPECIAL_ROLL), pending, MOVES);
        assertCommand(policy.choose(snapshot, BOT, chooseIndex(2, 0)), CommandType.SELECT_TOKEN, 11, null);
        assertCommand(policy.choose(snapshot, BOT, chooseIndex(2, 1)), CommandType.SELECT_TOKEN, 12, null);
    }

    @Test
    void noLegalMoveOrBlockedPhaseFailsWithoutDrawingRandomness() {
        assertThrows(IllegalStateException.class, () -> policy.choose(state(TurnPhase.WAITING_FOR_SELECTION,
                Set.of(CommandType.SELECT_TOKEN), null, List.of()), BOT, noRandom()));
        assertThrows(IllegalStateException.class, () -> policy.choose(state(TurnPhase.RESOLVING,
                Set.of(CommandType.ROLL), null, MOVES), BOT, noRandom()));
        assertThrows(IllegalStateException.class, () -> policy.choose(state(TurnPhase.WAITING_FOR_ROLL,
                Set.of(CommandType.PAUSE, CommandType.ABANDON), null, List.of()), BOT, noRandom()));
    }

    @Test
    void anotherSeatsTurnOrPendingInputCannotBeHijacked() {
        GameSnapshot active = state(TurnPhase.WAITING_FOR_ROLL, Set.of(CommandType.ROLL), null, List.of());
        assertThrows(IllegalStateException.class, () -> policy.choose(active, OTHER, noRandom()));
        assertThrows(IllegalStateException.class, () -> policy.choose(active, HUMAN, noRandom()));
        assertThrows(IllegalStateException.class, () -> policy.choose(active, PlayerColor.YELLOW, noRandom()));
        PendingDto pending = new PendingDto(EVENT, PendingEventType.OPPONENT_ROLL, OTHER,
                null, List.of(), List.of(), false);
        assertThrows(IllegalStateException.class, () -> policy.choose(state(TurnPhase.WAITING_FOR_EVENT,
                Set.of(CommandType.OPPONENT_ROLL), pending, List.of()), BOT, noRandom()));
    }

    @Test
    void pauseAbandonmentAndFinalRankingPreventFurtherCommands() {
        GameSnapshot active = state(TurnPhase.WAITING_FOR_ROLL, Set.of(CommandType.ROLL), null, List.of());
        assertThrows(IllegalStateException.class, () -> policy.choose(status(active, TurnPhase.WAITING_FOR_ROLL, true, false), BOT, noRandom()));
        assertThrows(IllegalStateException.class, () -> policy.choose(status(active, TurnPhase.WAITING_FOR_ROLL, false, true), BOT, noRandom()));
        assertThrows(IllegalStateException.class, () -> policy.choose(status(active, TurnPhase.GAME_FINISHED, false, false), BOT, noRandom()));
    }

    @Test
    void allRequiredInputsAreValidatedWithoutRandomDraws() {
        GameSnapshot snapshot = state(TurnPhase.WAITING_FOR_ROLL, Set.of(CommandType.ROLL), null, List.of());
        assertThrows(NullPointerException.class, () -> policy.choose(null, BOT, noRandom()));
        assertThrows(NullPointerException.class, () -> policy.choose(snapshot, null, noRandom()));
        assertThrows(NullPointerException.class, () -> policy.choose(snapshot, BOT, null));
    }

    @Test
    void onARealBoardPolicyOnlyProposesAMoveAndDoesNotExecuteIt() {
        SessionSpec spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
                new PlayerSpec(id(1), "Bot", BOT, PlayerKind.BOT, BotLevel.EASY, List.of(), "a", "s"),
                new PlayerSpec(id(2), "Human", HUMAN, PlayerKind.HUMAN, null, List.of(), "b", "s")));
        ActiveGameClock clock = new ActiveGameClock(Clock.fixed(START, ZoneOffset.UTC), new AtomicLong()::get, START);
        Board board = new BoardGenerator(new Random(123)).createBoard(Difficulty.EASY);
        MovementService movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
        Game game = new Game(List.of(new Player("Bot", BOT, 10), new Player("Human", HUMAN, 20)),
                board, Difficulty.EASY, movement, clock.gameClock(), GAME, START);
        QuestionService questions = new QuestionService(new QuestionRepository() {
            @Override public List<Question> loadAll() { throw new AssertionError("Policy cannot read the bank"); }
            @Override public void saveAll(List<Question> ignored) { throw new AssertionError("Policy cannot write the bank"); }
        }, new Random(456));
        questions.setGameQuestions(List.of());
        LandingResolver landings = new LandingResolver(movement, questions, new SurpriseService(new Random(789), movement));
        SnapshotMapper mapper = new SnapshotMapper(new BoardLayoutMapper(), movement, landings);

        GameSnapshot before = mapper.map(game, spec, VERSION, clock, null, null, null, false, null);
        assertCommand(policy.choose(before, BOT, noRandom()), CommandType.ROLL, null, null);
        assertNull(game.getCurrentRoll());

        DiceRollResult roll = new DiceRollResult(Difficulty.EASY, 6, null);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, game.getTurnManager().registerRoll(game, roll));
        GameSnapshot selection = mapper.map(game, spec, VERSION + 1, clock, null, null, null, false, null);
        Command chosen = policy.choose(selection, BOT, new Random(55));
        assertEquals(VERSION + 1, chosen.expectedVersion());
        assertEquals(CommandType.SELECT_TOKEN, chosen.type());
        assertEquals(BOT, chosen.actor());
        assertEquals(selection, mapper.map(game, spec, VERSION + 1, clock, null, null, null, false, null));

        Move legal = movement.getLegalMoves(game, roll).stream()
                .filter(move -> move.getToken().getId() == chosen.value()).findFirst().orElseThrow();
        assertTrue(legal.getToken().isInCastle(), "Proposing the move did not move the token");
        MoveResult executed = movement.executeMove(game, legal);
        game.getTurnManager().registerCompletedMovement(game, executed);
        assertEquals(TokenState.COMMON_PATH, executed.getResultingState());
    }

    private static Random chooseIndex(int expectedBound, int selected) {
        return new Random() {
            private boolean used;
            @Override public int nextInt(int bound) {
                assertFalse(used, "Exactly one draw is needed for a multi-choice decision");
                used = true;
                assertEquals(expectedBound, bound);
                return selected;
            }
        };
    }

    private static Random noRandom() {
        return new Random() {
            @Override public int nextInt(int bound) {
                throw new AssertionError("No strategy draw is needed");
            }
        };
    }

    private static GameSnapshot state(TurnPhase phase, Set<CommandType> allowed, PendingDto pending, List<MoveDto> moves) {
        return new GameSnapshot(GAME, VERSION, Difficulty.HARD, PLAYERS, List.of(), TOKENS, BOT, phase,
                null, moves, allowed, pending, null, null, List.of(), false, false, 0, null, START);
    }

    private static GameSnapshot status(GameSnapshot s, TurnPhase phase, boolean paused, boolean abandoned) {
        return new GameSnapshot(s.gameId(), s.version(), s.difficulty(), s.players(), s.cells(), s.tokens(),
                s.activePlayer(), phase, s.roll(), s.legalMoves(), s.allowedCommands(), s.pending(), s.lastAnswer(),
                s.lastAnswerEventId(), s.ranking(), paused, abandoned, s.elapsedMillis(), s.notice(), s.startedAt());
    }

    private static PendingDto question(boolean ack) {
        return new PendingDto(EVENT, PendingEventType.QUESTION, BOT,
                new QuestionDto(7, TopicId.DESIGN_PATTERNS, Difficulty.HARD, "Which pattern?",
                        List.of("A", "B", "C", "D")), List.of(), List.of(), ack);
    }

    private static MoveDto move(int token, int index) {
        BoardPosition p = new BoardPosition("common", index);
        return new MoveDto(token, List.of(p), p, TokenState.COMMON_PATH);
    }

    private static UUID id(long value) { return new UUID(0, value); }

    private static void assertCommand(Command command, CommandType type, Integer value, PlayerColor target) {
        assertEquals(type, command.type());
        assertEquals(value, command.value());
        assertEquals(target, command.targetColor());
        assertEquals(BOT, command.actor());
        assertEquals(VERSION, command.expectedVersion());
        assertNotNull(command.commandId());
    }
}
