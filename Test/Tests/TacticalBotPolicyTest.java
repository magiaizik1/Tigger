package Tests;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TacticalBotPolicyTest {
    private static final PlayerColor RED = PlayerColor.RED, BLUE = PlayerColor.BLUE;
    private static final String PATH = BoardPath.COMMON_52;
    private static final List<PlayerDto> PLAYERS = List.of(
            new PlayerDto(new UUID(0, 1), "Bot", RED, PlayerKind.BOT, "a", "s", 0),
            new PlayerDto(new UUID(0, 2), "Opponent", BLUE, PlayerKind.HUMAN, "b", "s", 0));
    private final TacticalBotPolicy medium = new TacticalBotPolicy(BotLevel.MEDIUM);
    private final TacticalBotPolicy hard = new TacticalBotPolicy(BotLevel.HARD);

    @Test void rejectsInvalidLevel() {
        assertThrows(IllegalArgumentException.class, () -> new TacticalBotPolicy(BotLevel.EASY));
        assertThrows(NullPointerException.class, () -> new TacticalBotPolicy(null));
    }

    @Test void finishingBeatsOrdinaryProgress() {
        MoveDto finish = new MoveDto(1, List.of(pos(9)), null, TokenState.FINISHED);
        MoveDto advance = move(2, 20);
        GameSnapshot s = state(Difficulty.HARD, List.of(token(1, RED, 8), token(2, RED, 19)), List.of(finish, advance), Set.of(), null);
        assertTrue(medium.score(finish, s) > medium.score(advance, s));
        assertEquals(1, hard.choose(s, RED, new Random(1)).value());
    }

    @Test void captureBeatsOrdinaryProgress() {
        MoveDto capture = move(1, 10), advance = move(2, 30);
        GameSnapshot s = state(Difficulty.HARD, List.of(token(1, RED, 9), token(2, RED, 29),
                token(3, BLUE, 10)), List.of(capture, advance), Set.of(), null);
        assertTrue(medium.score(capture, s) > medium.score(advance, s));
        assertEquals(1, hard.choose(s, RED, new Random(1)).value());
    }

    @Test void safeSquareEliminatesExposureAndIsNotScoredAsCapture() {
        MoveDto exposed = move(1, 10), safe = move(2, 30);
        GameSnapshot s = state(Difficulty.HARD, List.of(token(1, RED, 9), token(2, RED, 29),
                token(3, BLUE, 4)), List.of(exposed, safe), Set.of(30), null);
        assertTrue(hard.score(safe, s) > hard.score(exposed, s));
        assertEquals(2, hard.choose(s, RED, new Random(1)).value());
        GameSnapshot protectedOpponent = state(Difficulty.HARD, List.of(token(1, RED, 9),
                token(2, RED, 29), token(3, BLUE, 10)), List.of(exposed, safe), Set.of(10, 30), null);
        assertEquals(hard.score(safe, protectedOpponent), hard.score(exposed, protectedOpponent), .001);
    }

    @Test void hardConsidersMultiplierThreatThatMediumDoesNot() {
        MoveDto exposed = move(1, 16);
        GameSnapshot s = state(Difficulty.HARD, List.of(token(1, RED, 15), token(3, BLUE, 4)),
                List.of(exposed), Set.of(), null);
        assertTrue(hard.score(exposed, s) < medium.score(exposed, s));
    }

    @Test void doubleBlockReducesThreat() {
        MoveDto block = move(1, 10), alone = move(2, 20);
        GameSnapshot s = state(Difficulty.HARD, List.of(token(1, RED, 9), token(2, RED, 19),
                token(4, RED, 10), token(3, BLUE, 4)), List.of(block, alone), Set.of(), null);
        assertTrue(hard.score(block, s) > hard.score(alone, s));
    }

    @Test void castleExitReceivesPositivePriority() {
        MoveDto exit = move(1, 0), normal = move(2, 20);
        TokenDto castle = new TokenDto(1, RED, TokenState.CASTLE, null, null, .1, .1);
        GameSnapshot s = state(Difficulty.EASY, List.of(castle, token(2, RED, 19)), List.of(exit, normal), Set.of(0), null);
        assertEquals(1, medium.choose(s, RED, new Random(2)).value());
    }

    @Test void randomTieIsReproducibleAndQuestionDoesNotUseHiddenKnowledge() {
        PendingDto question = new PendingDto(new UUID(0, 3), PendingEventType.QUESTION, RED,
                new QuestionDto(1, TopicId.REQUIREMENTS, Difficulty.HARD, "Question?", List.of("A","B","C","D")),
                List.of(), List.of(), false);
        GameSnapshot s = state(Difficulty.HARD, List.of(), List.of(), Set.of(), question);
        Random a = new Random(123), b = new Random(123);
        for (int i = 0; i < 20; i++) {
            Command c = hard.choose(s, RED, a);
            assertEquals(CommandType.ANSWER, c.type());
            assertEquals(b.nextInt(4), c.value());
            assertEquals(5, c.expectedVersion());
        }
    }

    @Test void pendingOpponentTokenSelectionUsesOnlyEligibleIds() {
        PendingDto pending = new PendingDto(new UUID(0, 3), PendingEventType.OPPONENT_TOKEN_SELECTION, RED,
                null, List.of(), List.of(3), false);
        GameSnapshot s = state(Difficulty.HARD, List.of(token(3, BLUE, 4), token(4, BLUE, 20)),
                List.of(), Set.of(), pending);
        assertEquals(3, hard.choose(s, RED, new Random(1)).value());
    }

    @Test void rejectsNoLegalActionAndDoesNotChangeSnapshot() {
        GameSnapshot s = state(Difficulty.HARD, List.of(token(1, RED, 2)), List.of(), Set.of(), null);
        assertThrows(IllegalStateException.class, () -> hard.choose(s, RED, new Random(1)));
        assertTrue(s.legalMoves().isEmpty());
        assertEquals(2, s.tokens().getFirst().index());
    }

    private static BoardPosition pos(int i) { return new BoardPosition(PATH, i); }
    private static TokenDto token(int id, PlayerColor color, int i) {
        return new TokenDto(id, color, TokenState.COMMON_PATH, PATH, i, .2, .2);
    }
    private static MoveDto move(int id, int destination) {
        return new MoveDto(id, List.of(pos(destination)), pos(destination), TokenState.COMMON_PATH);
    }
    private static GameSnapshot state(Difficulty difficulty, List<TokenDto> tokens, List<MoveDto> moves,
                                      Set<Integer> safe, PendingDto pending) {
        List<CellDto> cells = new ArrayList<>();
        for (int i = 0; i < 52; i++) cells.add(new CellDto(PATH, i, safe.contains(i) ? SquareType.SAFE : SquareType.NORMAL,
                null, null, (i % 10) * .05, (i / 10) * .05, .05, .05));
        CommandType type = pending == null ? CommandType.SELECT_TOKEN
                : pending.type() == PendingEventType.QUESTION ? CommandType.ANSWER : CommandType.SELECT_OPPONENT_TOKEN;
        return new GameSnapshot(new UUID(0, 10), 5, difficulty, PLAYERS, cells, tokens, RED,
                pending == null ? TurnPhase.WAITING_FOR_SELECTION : TurnPhase.WAITING_FOR_EVENT,
                null, moves, Set.of(type), pending, null, null, List.of(), false, false, 0, null, Instant.EPOCH);
    }
}
