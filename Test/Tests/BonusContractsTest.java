package Tests;

import Model.*;
import Model.Bonus.BonusContracts.*;
import Model.Bonus.TopicId;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BonusContractsTest {
    private static PlayerSpec player(PlayerColor color, PlayerKind kind, BotLevel level, List<TopicId> topics) {
        return new PlayerSpec(UUID.randomUUID(), "Player", color, kind, level, topics, "default", "classic");
    }

    @Test void preferencesPreserveOrderAndCannotBeMutated() {
        var input = new ArrayList<>(List.of(TopicId.REVIEWS, TopicId.REQUIREMENTS, TopicId.UI_DESIGN));
        var player = player(PlayerColor.RED, PlayerKind.HUMAN, null, input);
        input.clear();
        assertEquals(List.of(TopicId.REVIEWS, TopicId.REQUIREMENTS, TopicId.UI_DESIGN), player.preferredTopics());
        assertThrows(UnsupportedOperationException.class, () -> player.preferredTopics().clear());
    }

    @Test void invalidPreferencesAndBotLevelsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> player(PlayerColor.RED, PlayerKind.HUMAN, BotLevel.EASY, List.of()));
        assertThrows(IllegalArgumentException.class, () -> player(PlayerColor.RED, PlayerKind.BOT, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> player(PlayerColor.RED, PlayerKind.HUMAN, null, List.of(TopicId.UNCLASSIFIED)));
        assertThrows(IllegalArgumentException.class, () -> player(PlayerColor.RED, PlayerKind.HUMAN, null, List.of(TopicId.REVIEWS, TopicId.REVIEWS)));
        assertThrows(IllegalArgumentException.class, () -> player(PlayerColor.RED, PlayerKind.HUMAN, null,
                List.of(TopicId.REVIEWS, TopicId.REQUIREMENTS, TopicId.UI_DESIGN, TopicId.DESIGN_PATTERNS)));
        assertEquals(BotLevel.HARD, player(PlayerColor.BLUE, PlayerKind.BOT, BotLevel.HARD, List.of()).botLevel());
    }

    @Test void sessionsUseUniqueProfilesAndColorsButPermitDuplicateNames() {
        var red = player(PlayerColor.RED, PlayerKind.HUMAN, null, List.of());
        var blue = player(PlayerColor.BLUE, PlayerKind.HUMAN, null, List.of());
        var players = new ArrayList<>(List.of(red, blue));
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.MEDIUM, players);
        players.clear(); assertEquals(2, spec.players().size());
        assertEquals(red.name(), blue.name());
        assertThrows(IllegalArgumentException.class, () -> new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(red)));
        assertThrows(IllegalArgumentException.class, () -> new SessionSpec(GameMode.LOCAL, Difficulty.EASY,
                List.of(red, player(PlayerColor.RED, PlayerKind.HUMAN, null, List.of()))));
        var sameId = new PlayerSpec(red.profileId(), "Other", PlayerColor.GREEN, PlayerKind.HUMAN, null, List.of(), "default", "classic");
        assertThrows(IllegalArgumentException.class, () -> new SessionSpec(GameMode.ONLINE, Difficulty.HARD, List.of(red, sameId)));
    }

    @Test void commandsKeepTheirStableIdentityAndValidatePayloadShape() {
        UUID id = UUID.randomUUID();
        var answer = new Command(id, 4, PlayerColor.RED, CommandType.ANSWER, 0, null);
        assertEquals(answer, new Command(id, 4, PlayerColor.RED, CommandType.ANSWER, 0, null));
        assertNotEquals(answer, new Command(id, 4, PlayerColor.RED, CommandType.ANSWER, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new Command(id, 4, PlayerColor.RED, CommandType.ROLL, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new Command(id, 4, PlayerColor.RED, CommandType.ANSWER, 4, null));
        assertThrows(IllegalArgumentException.class, () -> new Command(id, 4, null, CommandType.ROLL, null, null));
        assertThrows(IllegalArgumentException.class, () -> new Command(id, 4, PlayerColor.RED, CommandType.SELECT_OPPONENT, null, null));
        assertNull(new Command(id, 4, null, CommandType.PAUSE, null, null).actor());
        assertEquals(0, new Command(id, 4, PlayerColor.RED, CommandType.SELECT_TOKEN, 0, null).value());
    }

    @Test void rollsExposeModelCalculatedStepsAndNoDifficultyGuess() {
        assertEquals(new RollDto(4, 2, RollKind.NORMAL, 4, 4), new RollDto(4, 2, RollKind.NORMAL, 4, 4));
        assertEquals(0, new RollDto(6, 1, RollKind.NORMAL, 0, 6).commonSteps());
        assertNull(new RollDto(3, null, RollKind.NORMAL, 3, 3).multiplier());
        assertThrows(IllegalArgumentException.class, () -> new RollDto(7, null, RollKind.NORMAL, 7, 7));
        assertThrows(IllegalArgumentException.class, () -> new RollDto(2, null, RollKind.SPECIAL, 2, 2));
        assertThrows(IllegalArgumentException.class, () -> new RollDto(2, 1, RollKind.NORMAL, -1, 2));
    }

    @Test void boardPositionsAndGeometryValidateStructuralBounds() {
        assertEquals(0, new TokenDto(0, PlayerColor.RED, TokenState.CASTLE, null, null, .1, .2).tokenId());
        assertThrows(IllegalArgumentException.class, () -> new TokenDto(0, PlayerColor.RED, TokenState.FINISHED, "COMMON_0", 1, .1, .2));
        assertThrows(IllegalArgumentException.class, () -> new TokenDto(0, PlayerColor.RED, TokenState.COMMON_PATH, null, null, .1, .2));
        assertThrows(IllegalArgumentException.class, () -> new CellDto("COMMON_0", 0, SquareType.NORMAL, null, null, .9, .9, .2, .2));
        assertEquals(Difficulty.HARD, new CellDto("COMMON_0", 1, SquareType.QUESTION, null, Difficulty.HARD, .1, .2, .1, .1).questionDifficulty());
    }

    @Test void movePathIsDefensivelyCopiedAndFinishHasNoPosition() {
        var position = new BoardPosition("COMMON_0", 1);
        var path = new ArrayList<>(List.of(position));
        var move = new MoveDto(0, path, position, TokenState.COMMON_PATH);
        path.clear(); assertEquals(List.of(position), move.path());
        assertThrows(UnsupportedOperationException.class, () -> move.path().clear());
        assertNull(new MoveDto(0, List.of(position), null, TokenState.FINISHED).destination());
    }

    @Test void questionPayloadDoesNotExposeTheCorrectIndex() {
        var options = new ArrayList<>(List.of("A", "B", "C", "D"));
        var q = new QuestionDto(12, TopicId.REVIEWS, Difficulty.MEDIUM, "Question?", options);
        options.clear(); assertEquals(4, q.options().size());
        assertFalse(Arrays.stream(QuestionDto.class.getRecordComponents()).anyMatch(c -> c.getName().equals("correctIndex")));
        assertThrows(IllegalArgumentException.class, () -> new QuestionDto(1, TopicId.REVIEWS, Difficulty.EASY, "Question", List.of("A","A","C","D")));
        assertThrows(IllegalArgumentException.class, () -> new AnswerDto(12, 1, 2, true, 0));
        assertEquals(-3, new AnswerDto(12, 1, 2, false, -3).movementDelta());
    }

    @Test void pendingAndAnswerEventsHaveSeparateStableIdsAndImmutableCollections() {
        var id = UUID.randomUUID(); var answerId = UUID.randomUUID();
        var q = new QuestionDto(12, TopicId.REVIEWS, Difficulty.MEDIUM, "Question?", List.of("A","B","C","D"));
        var eligible = new ArrayList<>(List.of(0, 1));
        var pending = new PendingDto(id, PendingEventType.QUESTION, PlayerColor.RED, q, List.of(), eligible, false);
        eligible.clear(); assertEquals(List.of(0,1), pending.eligibleTokenIds());
        var answer = new AnswerDto(12, 1, 1, true, 3);
        var event = new GameEvent(answerId, EventKind.ANSWERED, PlayerColor.RED, null, 12, "Correct", answer);
        assertNotEquals(pending.eventId(), event.eventId());
        assertThrows(IllegalArgumentException.class, () -> new GameEvent(answerId, EventKind.QUESTION_SHOWN, PlayerColor.RED, null, 12, "Question", answer));
        assertTrue(new PendingDto(id, null, PlayerColor.RED, null, List.of(), List.of(), true).requiresAck());
    }

    @Test void snapshotsAndResultsFreezeListsAndAllowedCommands() {
        var commands = EnumSet.of(CommandType.ROLL);
        var ranking = new ArrayList<PlayerColor>();
        var snapshot = new GameSnapshot(UUID.randomUUID(), 0, Difficulty.EASY, List.of(), List.of(), List.of(),
                PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL, null, List.of(), commands, null, null, null,
                ranking, false, false, 0, null, Instant.EPOCH);
        commands.clear(); ranking.add(PlayerColor.RED);
        assertEquals(Set.of(CommandType.ROLL), snapshot.allowedCommands()); assertTrue(snapshot.ranking().isEmpty());
        var events = new ArrayList<GameEvent>();
        var result = new Result(true, null, "OK", snapshot, events);
        assertTrue(result.accepted()); assertEquals(snapshot, result.snapshot());
        assertThrows(IllegalArgumentException.class, () -> new Result(true, "INVALID_COMMAND", "", snapshot, List.of()));
        assertEquals("UNAUTHORIZED", new Result(false, "UNAUTHORIZED", "Denied", null, List.of()).errorCode());
    }
}
