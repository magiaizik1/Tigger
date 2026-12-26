package Tests;

import Model.*;
import Model.BonusContracts.*;
import Web.OnlineJsonCodec;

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

    private static final UUID GAME_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_GAME_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID DICE_EVENT_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final List<PlayerDto> SEATS = List.of(
            new PlayerDto(UUID.fromString("30000000-0000-0000-0000-000000000001"), "Red", PlayerColor.RED,
                    PlayerKind.HUMAN, "default", "classic", 0),
            new PlayerDto(UUID.fromString("30000000-0000-0000-0000-000000000002"), "Blue", PlayerColor.BLUE,
                    PlayerKind.BOT, "default", "classic", 0));
    private static final RollDto REGULAR = new RollDto(4, null, RollKind.NORMAL, 4, 4);
    private static final RollDto BOOST = new RollDto(4, 3, RollKind.NORMAL, 8, 4);
    private static final RollDto ULTRA_BOOST = new RollDto(6, 6, RollKind.NORMAL, 30, 6);
    private static final RollDto SPECIAL = new RollDto(6, 6, RollKind.SPECIAL, 30, 6);

    private static LastRollDto lastRoll(long version, PlayerColor actor, CommandType command,
                                       Difficulty difficulty, RollDto value) {
        return new LastRollDto(DICE_EVENT_ID, version, actor, command, difficulty, value);
    }

    /** Both active-selection and cleared-roll frames retain the same public DTO shape. */
    private static GameSnapshot frame(long version, Difficulty difficulty, RollDto current,
                                      LastRollDto last, SaveStatusDto save) {
        var start = new BoardPosition("COMMON_0", 1);
        var destination = new BoardPosition("COMMON_0", 5);
        var cells = List.of(new CellDto("COMMON_0", 1, SquareType.NORMAL, null, null, .1, .1, .1, .1));
        var tokens = List.of(new TokenDto(1, PlayerColor.RED, TokenState.COMMON_PATH,
                start.pathId(), start.squareIndex(), .15, .15));
        var moves = current == null ? List.<MoveDto>of()
                : List.of(new MoveDto(1, List.of(destination), destination, TokenState.COMMON_PATH));
        var commands = current == null ? Set.of(CommandType.ROLL) : Set.of(CommandType.SELECT_TOKEN);
        return new GameSnapshot(GAME_ID, version, difficulty, SEATS, cells, tokens,
                current == null ? PlayerColor.BLUE : PlayerColor.RED,
                current == null ? TurnPhase.WAITING_FOR_ROLL : TurnPhase.WAITING_FOR_SELECTION,
                current, moves, commands, null, new AnswerDto(12, 1, 1, true, 3),
                UUID.fromString("40000000-0000-0000-0000-000000000001"), List.of(),
                false, false, 1250, "Previous answer", Instant.EPOCH, last, save);
    }

    @Test void lastRollAcceptsAllPhysicalDiceValuesForEachSupportedCommand() {
        for (Difficulty difficulty : Difficulty.values()) {
            for (int regular = 1; regular <= 6; regular++) {
                // EASY has no normal multiplier; MEDIUM and HARD have different die sizes.
                if (difficulty == Difficulty.EASY) {
                    assertDiceEvidence(CommandType.ROLL, difficulty, regular, null, RollKind.NORMAL, regular);
                } else {
                    int sides = difficulty == Difficulty.MEDIUM ? 3 : 6;
                    for (int multiplier = 1; multiplier <= sides; multiplier++) {
                        assertDiceEvidence(CommandType.ROLL, difficulty, regular, multiplier,
                                RollKind.NORMAL, regular * (multiplier - 1));
                    }
                }
                // A special turn always has a six-sided UltraBoost, including EASY/MEDIUM.
                for (int multiplier = 1; multiplier <= 6; multiplier++) {
                    assertDiceEvidence(CommandType.SPECIAL_ROLL, difficulty, regular, multiplier,
                            RollKind.SPECIAL, regular * (multiplier - 1));
                }
            }
        }
        for (int regular = 1; regular <= 6; regular++) {
            assertDiceEvidence(CommandType.OPPONENT_ROLL, Difficulty.EASY, regular, null,
                    RollKind.NORMAL, regular);
        }
    }

    private static void assertDiceEvidence(CommandType command, Difficulty difficulty, int regular,
                                           Integer multiplier, RollKind kind, int commonSteps) {
        var value = new RollDto(regular, multiplier, kind, commonSteps, regular);
        var evidence = lastRoll(42, PlayerColor.RED, command, difficulty, value);
        assertEquals(DICE_EVENT_ID, evidence.eventId());
        assertEquals(42, evidence.version());
        assertEquals(PlayerColor.RED, evidence.actor());
        assertEquals(command, evidence.commandType());
        assertEquals(difficulty, evidence.diceDifficulty());
        assertSame(value, evidence.roll());
    }

    @Test void lastRollRequiresStableIdentityPositiveVersionAndCompleteMetadata() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new LastRollDto(null, 1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(0,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(-1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        null, CommandType.ROLL, Difficulty.EASY, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, null, Difficulty.EASY, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, null, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, null)));
        var first = lastRoll(1, PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR);
        var repeatedValue = new LastRollDto(UUID.fromString("20000000-0000-0000-0000-000000000002"),
                2, PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR);
        assertEquals(first.roll(), repeatedValue.roll());
        assertNotEquals(first, repeatedValue);
        assertEquals(first, lastRoll(1, PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR));
        assertEquals(Long.MAX_VALUE, lastRoll(Long.MAX_VALUE, PlayerColor.BLUE,
                CommandType.ROLL, Difficulty.EASY, REGULAR).version());
    }

    @Test void lastRollRejectsNonDiceCommandsAndWrongRollKinds() {
        for (CommandType command : CommandType.values()) {
            if (command != CommandType.ROLL && command != CommandType.SPECIAL_ROLL
                    && command != CommandType.OPPONENT_ROLL) {
                assertThrows(IllegalArgumentException.class,
                        () -> lastRoll(1, PlayerColor.RED, command, Difficulty.EASY, REGULAR), command.name());
            }
        }
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.HARD, SPECIAL)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.SPECIAL_ROLL, Difficulty.EASY, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.EASY, SPECIAL)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.MEDIUM, BOOST)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.HARD, ULTRA_BOOST)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.EASY, BOOST)));
    }

    @Test void lastRollRejectsInconsistentMultiplierAndMovementEvenWhenRollDtoIsStructurallyValid() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, BOOST)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.MEDIUM, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.HARD, REGULAR)),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.MEDIUM, new RollDto(4, 4, RollKind.NORMAL, 12, 4))),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, new RollDto(4, null, RollKind.NORMAL, 3, 4))),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.ROLL, Difficulty.HARD, new RollDto(6, 6, RollKind.NORMAL, 30, 30))),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.SPECIAL_ROLL, Difficulty.MEDIUM, new RollDto(6, 6, RollKind.SPECIAL, 6, 6))),
                () -> assertThrows(IllegalArgumentException.class, () -> lastRoll(1,
                        PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.EASY, new RollDto(4, null, RollKind.NORMAL, 4, 5))));
    }

    @Test void legalRollAndLastPhysicalThrowRemainSeparateAcrossTurnChange() {
        var last = lastRoll(2, PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR);
        var choosing = frame(2, Difficulty.EASY, REGULAR, last, null);
        assertEquals(REGULAR, choosing.roll());
        assertEquals(last, choosing.lastRoll());
        assertFalse(choosing.legalMoves().isEmpty());
        assertEquals(Set.of(CommandType.SELECT_TOKEN), choosing.allowedCommands());

        var afterTurn = frame(5, Difficulty.EASY, null, last, null);
        assertNull(afterTurn.roll());
        assertEquals(last, afterTurn.lastRoll());
        assertEquals(PlayerColor.BLUE, afterTurn.activePlayer());
        assertEquals(PlayerColor.RED, afterTurn.lastRoll().actor());
        assertEquals(2, afterTurn.lastRoll().version());
        assertTrue(afterTurn.legalMoves().isEmpty());
        assertEquals(Set.of(CommandType.ROLL), afterTurn.allowedCommands());

        // An opponent throw and the legal movement roll are independent contract values.
        var opponent = lastRoll(3, PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.EASY, REGULAR);
        var hard = frame(3, Difficulty.HARD, ULTRA_BOOST, opponent, null);
        assertEquals(ULTRA_BOOST, hard.roll());
        assertEquals(REGULAR, hard.lastRoll().roll());
        assertNotEquals(hard.roll(), hard.lastRoll().roll());
        assertEquals(Difficulty.HARD, hard.difficulty());
        assertEquals(Difficulty.EASY, hard.lastRoll().diceDifficulty());
    }

    @Test void snapshotScopesLatestDiceEventToParticipantVersionAndSessionDifficulty() {
        var regular = lastRoll(2, PlayerColor.RED, CommandType.ROLL, Difficulty.EASY, REGULAR);
        assertThrows(IllegalArgumentException.class, () -> frame(1, Difficulty.EASY, null, regular, null));
        var foreign = lastRoll(1, PlayerColor.GREEN, CommandType.ROLL, Difficulty.EASY, REGULAR);
        assertThrows(IllegalArgumentException.class, () -> frame(2, Difficulty.EASY, null, foreign, null));
        assertThrows(IllegalArgumentException.class, () -> frame(2, Difficulty.HARD, null, regular, null));
        var special = lastRoll(2, PlayerColor.RED, CommandType.SPECIAL_ROLL, Difficulty.EASY, SPECIAL);
        assertThrows(IllegalArgumentException.class, () -> frame(2, Difficulty.MEDIUM, null, special, null));
        assertEquals(special, frame(2, Difficulty.EASY, null, special, null).lastRoll());
        var opponent = lastRoll(2, PlayerColor.RED, CommandType.OPPONENT_ROLL, Difficulty.EASY, REGULAR);
        for (Difficulty difficulty : Difficulty.values()) {
            assertEquals(opponent, frame(4, difficulty, null, opponent, null).lastRoll());
        }
    }

    @Test void saveStatusOnlyConfirmsSuccessForTheExactGameAndVersion() {
        for (SaveState state : SaveState.values()) {
            var receipt = new SaveStatusDto(GAME_ID, 5, state);
            assertTrue(receipt.matches(GAME_ID, 5));
            assertEquals(state == SaveState.SUCCESS, receipt.confirmedFor(GAME_ID, 5));
            assertFalse(receipt.matches(OTHER_GAME_ID, 5));
            assertFalse(receipt.matches(GAME_ID, 4));
            assertFalse(receipt.matches(GAME_ID, 6));
            assertFalse(receipt.confirmedFor(OTHER_GAME_ID, 5));
            assertFalse(receipt.confirmedFor(GAME_ID, 4));
            assertFalse(receipt.confirmedFor(GAME_ID, 6));
            assertFalse(receipt.confirmedFor(null, 5));
            assertEquals(receipt, frame(5, Difficulty.EASY, null, null, receipt).saveStatus());
            assertThrows(IllegalArgumentException.class, () -> frame(4, Difficulty.EASY, null, null, receipt));
            assertThrows(IllegalArgumentException.class, () -> frame(6, Difficulty.EASY, null, null, receipt));
            var foreign = new SaveStatusDto(OTHER_GAME_ID, 5, state);
            assertThrows(IllegalArgumentException.class, () -> frame(5, Difficulty.EASY, null, null, foreign));
        }
        assertTrue(new SaveStatusDto(GAME_ID, 0, SaveState.SUCCESS).confirmedFor(GAME_ID, 0));
        assertEquals(Long.MAX_VALUE, new SaveStatusDto(GAME_ID, Long.MAX_VALUE, SaveState.PENDING).version());
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new SaveStatusDto(null, 0, SaveState.SUCCESS)),
                () -> assertThrows(IllegalArgumentException.class, () -> new SaveStatusDto(GAME_ID, -1, SaveState.SUCCESS)),
                () -> assertThrows(IllegalArgumentException.class, () -> new SaveStatusDto(GAME_ID, 0, null)));
    }

    @Test void attachingSaveEvidenceIsImmutableAndDoesNotAlterTheExistingJournalDigest() {
        var last = lastRoll(5, PlayerColor.RED, CommandType.ROLL, Difficulty.MEDIUM, BOOST);
        var original = frame(5, Difficulty.MEDIUM, BOOST, last, null);
        var legacyGameplay = frame(5, Difficulty.MEDIUM, BOOST, null, null);
        assertEquals(GameJournal.digest(legacyGameplay), GameJournal.digest(original));
        var previous = original;
        for (SaveState state : List.of(SaveState.PENDING, SaveState.ERROR, SaveState.SUCCESS)) {
            var status = new SaveStatusDto(GAME_ID, 5, state);
            var next = previous.withSaveStatus(status);
            assertEquals(frame(5, Difficulty.MEDIUM, BOOST, last, status), next);
            assertEquals(original, next.withSaveStatus(null));
            assertEquals(last, next.lastRoll());
            assertEquals(GameJournal.digest(original), GameJournal.digest(next));
            assertNotSame(previous, next);
            assertNotEquals(previous.saveStatus(), next.saveStatus());
            previous = next;
        }
        assertNull(original.saveStatus());
        assertThrows(IllegalArgumentException.class, () -> original.withSaveStatus(
                new SaveStatusDto(GAME_ID, 4, SaveState.SUCCESS)));
        assertThrows(IllegalArgumentException.class, () -> original.withSaveStatus(
                new SaveStatusDto(OTHER_GAME_ID, 5, SaveState.SUCCESS)));
    }

    @Test void existingSnapshotConstructorAndFinishedPhaseDoNotInventNewEvidence() {
        var current = frame(5, Difficulty.EASY, REGULAR, null, null);
        var legacy = new GameSnapshot(current.gameId(), current.version(), current.difficulty(), current.players(),
                current.cells(), current.tokens(), current.activePlayer(), current.phase(), current.roll(),
                current.legalMoves(), current.allowedCommands(), current.pending(), current.lastAnswer(),
                current.lastAnswerEventId(), current.ranking(), current.paused(), current.abandoned(),
                current.elapsedMillis(), current.notice(), current.startedAt());
        assertEquals(current, legacy);
        assertEquals(REGULAR, legacy.roll());
        assertNull(legacy.lastRoll());
        assertNull(legacy.saveStatus());
        var terminal = new GameSnapshot(GAME_ID, 9, Difficulty.EASY, SEATS, List.of(), List.of(),
                null, TurnPhase.GAME_FINISHED, null, List.of(), Set.of(), null, null, null,
                List.of(PlayerColor.RED, PlayerColor.BLUE), false, false, 5000, "", Instant.EPOCH);
        assertNull(terminal.lastRoll());
        assertNull(terminal.saveStatus());
        assertFalse(new SaveStatusDto(GAME_ID, 9, SaveState.PENDING).confirmedFor(GAME_ID, 9));

        // Existing web consumers must still carry explicit nulls without inferring success
        // or a display roll. Non-null and omitted-field decoding belongs to OnlineJsonCodecTest.
        var codec = new OnlineJsonCodec();
        String json = codec.encode(legacy);
        assertTrue(json.contains("\"lastRoll\":null"));
        assertTrue(json.contains("\"saveStatus\":null"));
        assertEquals(legacy, codec.decode(json, GameSnapshot.class));
    }

    @Test void presentationContractsExposeOnlyTheAgreedPublicFields() {
        assertEquals(List.of("eventId", "version", "actor", "commandType", "diceDifficulty", "roll"),
                Arrays.stream(LastRollDto.class.getRecordComponents()).map(component -> component.getName()).toList());
        assertEquals(List.of("gameId", "version", "state"),
                Arrays.stream(SaveStatusDto.class.getRecordComponents()).map(component -> component.getName()).toList());
    }
}
