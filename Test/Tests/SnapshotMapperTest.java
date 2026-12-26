package Tests;

import Model.*;
import Model.ActiveGameClock;
import Model.BoardLayoutMapper;
import Model.SnapshotMapper;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotMapperTest {

    private static final Instant START = Instant.parse("2026-12-23T10:00:00Z");
    private static final UUID GAME_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");
    private static final UUID PENDING_ID = UUID.fromString("00000000-0000-0000-0000-000000000124");
    private static final UUID ANSWER_ID = UUID.fromString("00000000-0000-0000-0000-000000000125");
    private static final UUID DICE_ID = UUID.fromString("00000000-0000-0000-0000-000000000126");
    private static final long VERSION = 19;

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void initialSnapshotPreservesIdentitySeatsBoardAndRollBoundary(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        f.advance(1_250);

        GameSnapshot snapshot = f.snapshot();
        assertEquals(GAME_ID, snapshot.gameId());
        assertEquals(VERSION, snapshot.version());
        assertEquals(difficulty, snapshot.difficulty());
        assertEquals(START, snapshot.startedAt());
        assertEquals(1_250, snapshot.elapsedMillis());
        assertEquals("Notice", snapshot.notice());
        assertEquals(f.game.getCurrentPlayer().getColor(), snapshot.activePlayer());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, snapshot.phase());
        assertEquals(Set.of(CommandType.ROLL, CommandType.PAUSE, CommandType.ABANDON),
                snapshot.allowedCommands());
        assertNull(snapshot.roll());
        assertNull(snapshot.pending());
        assertNull(snapshot.lastAnswer());
        assertNull(snapshot.lastAnswerEventId());
        assertTrue(snapshot.legalMoves().isEmpty());
        assertTrue(snapshot.ranking().isEmpty());
        assertFalse(snapshot.paused());
        assertFalse(snapshot.abandoned());

        // The spec is intentionally in a different order from the model.
        // Duplicate names must not merge two players or misattribute profiles.
        assertEquals(f.players.size(), snapshot.players().size());
        for (int i = 0; i < f.players.size(); i++) {
            Player player = f.players.get(i);
            PlayerSpec seat = f.spec.players().stream()
                    .filter(p -> p.color() == player.getColor()).findFirst().orElseThrow();
            PlayerDto dto = snapshot.players().get(i);
            assertEquals(player.getName(), dto.name());
            assertEquals(seat.profileId(), dto.profileId());
            assertEquals(seat.kind(), dto.kind());
            assertEquals(seat.avatarId(), dto.avatarId());
            assertEquals(seat.tokenStyle(), dto.tokenStyle());
            assertEquals(player.getColor(), dto.color());
            assertEquals(0, dto.finishedTokens());
        }
        assertEquals(new BoardLayoutMapper().cells(f.board), snapshot.cells());
        assertEquals(new BoardLayoutMapper().tokens(f.board, f.players), snapshot.tokens());
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void normalRollAndLegalMovesExactlyMatchTheExistingMovementRules(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        DiceRollResult roll = f.normal(6);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, f.turns.registerRoll(f.game, roll));

        GameSnapshot snapshot = f.snapshot();
        assertEquals(TurnPhase.WAITING_FOR_SELECTION, snapshot.phase());
        assertEquals(Set.of(CommandType.SELECT_TOKEN, CommandType.PAUSE, CommandType.ABANDON),
                snapshot.allowedCommands());
        assertEquals(expectedRoll(roll), snapshot.roll());
        assertEquals(expectedMoves(f), snapshot.legalMoves());
        assertFalse(snapshot.legalMoves().isEmpty());
        for (MoveDto move : snapshot.legalMoves()) {
            assertSame(f.game.getCurrentPlayer(), f.game.findTokenById(move.tokenId()).getOwner());
            assertEquals(TokenState.COMMON_PATH, move.destinationState());
            assertEquals(f.board.getStartPosition(f.game.getCurrentPlayer().getColor()), move.destination());
        }
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void oneSnapshotCanContainCastleCommonHomeAndFinishedTokens(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        Player player = f.players.getFirst();
        player.getTokens().get(1).enterCommonPath(f.board.getStartPosition(player.getColor()));
        player.getTokens().get(2).enterHomePath(f.board.getHomePath(player.getColor()).getSquare(2).getPosition());
        player.getTokens().get(3).finish();

        GameSnapshot snapshot = f.snapshot();
        assertEquals(1, snapshot.players().getFirst().finishedTokens());
        assertEquals(List.of(TokenState.CASTLE, TokenState.COMMON_PATH,
                        TokenState.HOME_PATH, TokenState.FINISHED),
                snapshot.tokens().stream().filter(t -> t.owner() == player.getColor())
                        .map(TokenDto::state).toList());
        assertNull(snapshot.tokens().getFirst().pathId());
        assertNull(snapshot.tokens().get(3).pathId());
        assertTrue(snapshot.ranking().isEmpty(), "Finishing one token does not rank a player");
    }

    @Test
    void noLegalMoveDoesNotLeaveStaleDiceOrSelectionHints() {
        Fixture f = new Fixture(Difficulty.EASY);
        PlayerColor previous = f.game.getCurrentPlayer().getColor();
        assertEquals(TurnOutcome.NEXT_PLAYER, f.turns.registerRoll(f.game, f.normal(2)));
        GameSnapshot snapshot = f.snapshot();
        assertNotEquals(previous, snapshot.activePlayer());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, snapshot.phase());
        assertNull(snapshot.roll());
        assertTrue(snapshot.legalMoves().isEmpty());
        assertTrue(snapshot.allowedCommands().contains(CommandType.ROLL));
        assertFalse(snapshot.allowedCommands().contains(CommandType.SELECT_TOKEN));
    }

    @Test
    void finishedDestinationPreservesTheTraversedPathWithoutInventingAPosition() {
        Fixture f = new Fixture(Difficulty.HARD);
        Token token = f.actorToken();
        token.enterHomePath(f.board.getHomePath(token.getOwner().getColor()).getSquare(4).getPosition());
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, f.turns.registerRoll(f.game, f.normal(1)));
        GameSnapshot snapshot = f.snapshot();
        MoveDto finish = snapshot.legalMoves().stream()
                .filter(m -> m.tokenId() == token.getId()).findFirst().orElseThrow();
        assertEquals(TokenState.FINISHED, finish.destinationState());
        assertNull(finish.destination());
        assertEquals(expectedMoves(f), snapshot.legalMoves());
        assertEquals(TokenState.HOME_PATH, token.getState(), "Mapping never executes the move");
    }

    @Test
    void resolvingPhaseOffersNoUnapprovedGameplayInputUntilAcknowledgement() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.moveTo(SquareType.NORMAL);
        GameSnapshot resolving = f.snapshot();
        assertEquals(TurnPhase.RESOLVING, resolving.phase());
        assertEquals(Set.of(CommandType.PAUSE, CommandType.ABANDON), resolving.allowedCommands());
        assertTrue(resolving.legalMoves().isEmpty());

        PendingDto gate = f.ack(null);
        GameSnapshot acknowledgement = f.snapshot(gate);
        assertEquals(PENDING_ID, acknowledgement.pending().eventId());
        assertEquals(f.game.getCurrentPlayer().getColor(), acknowledgement.pending().actor());
        assertTrue(acknowledgement.pending().requiresAck());
        assertEquals(Set.of(CommandType.ACK, CommandType.PAUSE, CommandType.ABANDON),
                acknowledgement.allowedCommands());
        assertTrue(acknowledgement.legalMoves().isEmpty());
    }

    @Test
    void questionProjectionUsesTheRealQuestionAndDoesNotRevealItsCorrectAnswer() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        PendingEvent event = f.openQuestion();
        Question question = event.getQuestion();
        QuestionDto fake = new QuestionDto(900, question.getTopic(), question.getDifficulty(),
                "Unrelated input", List.of("X", "Y", "Z", "W"));
        PendingDto supplied = new PendingDto(PENDING_ID, PendingEventType.QUESTION,
                event.getActingPlayer().getColor(), fake, List.of(PlayerColor.BLUE),
                List.of(999), false);
        GameSnapshot snapshot = f.snapshot(supplied);

        assertEquals(TurnPhase.WAITING_FOR_EVENT, snapshot.phase());
        assertEquals(Set.of(CommandType.ANSWER, CommandType.PAUSE, CommandType.ABANDON),
                snapshot.allowedCommands());
        assertEquals(PENDING_ID, snapshot.pending().eventId());
        assertEquals(event.getActingPlayer().getColor(), snapshot.pending().actor());
        assertEquals(questionView(question), snapshot.pending().question());
        assertTrue(snapshot.pending().opponents().isEmpty());
        assertTrue(snapshot.pending().eligibleTokenIds().isEmpty());
        assertNull(snapshot.lastAnswer());
        assertTrue(snapshot.legalMoves().isEmpty());

        // Two models with the same displayed question and different correct
        // options must project the same unanswered question.
        Fixture other = new Fixture(Difficulty.MEDIUM, 3);
        PendingEvent otherEvent = other.openQuestion();
        assertNotEquals(question.getCorrectOptionIndex(), otherEvent.getQuestion().getCorrectOptionIndex());
        assertEquals(snapshot.pending().question(), other.snapshot(other.pending(otherEvent)).pending().question());
    }

    @Test
    void acceptedAnswerFeedbackRetainsItsSeparateStableEventIdAndAckGate() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        PendingEvent event = f.openQuestion();
        Question question = event.getQuestion();
        int correct = question.getCorrectOptionIndex();
        LandingResolution result = f.landings.submitAnswer(f.game, event, correct);
        assertNotNull(result.getAnswerResult());
        AnswerDto answer = new AnswerDto(question.getId(), correct, correct,
                result.getAnswerResult().isCorrect(), result.getAnswerResult().getMovementDelta());
        PendingDto gate = new PendingDto(PENDING_ID, PendingEventType.QUESTION,
                event.getActingPlayer().getColor(), questionView(question), List.of(), List.of(), true);

        GameSnapshot snapshot = f.snapshot(gate, answer, ANSWER_ID, false);
        assertEquals(answer, snapshot.lastAnswer());
        assertEquals(ANSWER_ID, snapshot.lastAnswerEventId());
        assertNotEquals(snapshot.pending().eventId(), snapshot.lastAnswerEventId());
        assertEquals(questionView(question), snapshot.pending().question());
        assertTrue(snapshot.pending().requiresAck());
        assertTrue(snapshot.allowedCommands().contains(CommandType.ACK));
        assertFalse(snapshot.allowedCommands().contains(CommandType.ANSWER));
        assertTrue(snapshot.legalMoves().isEmpty());
    }

    @Test
    void repeatedUnansweredQuestionNeverExposesPreviousCorrectIndex() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        PendingEvent event = f.openQuestion();
        Question question = event.getQuestion();
        AnswerDto previous = new AnswerDto(question.getId(), question.getCorrectOptionIndex(),
                question.getCorrectOptionIndex(), true, 1);
        GameSnapshot snapshot = f.snapshot(f.pending(event), previous, ANSWER_ID, false);
        assertNull(snapshot.lastAnswer());
        assertNull(snapshot.lastAnswerEventId());
        assertEquals(questionView(question), snapshot.pending().question());
        var last = evidence(VERSION - 1, event.getActingPlayer().getColor(), CommandType.ROLL, f.normal(1));
        var receipt = new SaveStatusDto(GAME_ID, VERSION, SaveState.PENDING);
        var projected = f.enriched(f.pending(event), previous, ANSWER_ID, false, last, receipt);
        assertPresentation(snapshot, projected, last, receipt);
        assertNull(projected.lastAnswer());
        assertNull(projected.lastAnswerEventId());
        assertEquals(questionView(question), projected.pending().question());
    }

    @Test
    void opponentSequenceUsesActualEligiblePlayersAndTokensAndRetainsTheActingPlayer() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        f.moveTo(SquareType.SURPRISE);
        Player opponent = f.players.get(1);
        f.placeBackwardCandidate(opponent.getTokens().getFirst());
        // The third player and remaining tokens are still in their castles.
        LandingResolution surprise = f.landings.resolveMovement(f.game, f.completedMove);
        assertEquals(LandingStatus.CONTINUE_CHAIN, surprise.getStatus());
        LandingResolution selection = f.landings.continueChain(f.game, surprise);
        PendingEvent chooseOpponent = selection.getPendingEvent();
        assertEquals(PendingEventType.OPPONENT_SELECTION, chooseOpponent.getEventType());
        GameSnapshot choose = f.snapshot(f.pending(chooseOpponent));
        assertEquals(List.of(opponent.getColor()), choose.pending().opponents());
        assertEquals(Set.of(CommandType.SELECT_OPPONENT, CommandType.PAUSE, CommandType.ABANDON),
                choose.allowedCommands());
        assertEquals(f.game.getCurrentPlayer().getColor(), choose.pending().actor());

        PendingEvent roll = f.landings.submitOpponentChoice(f.game, chooseOpponent, opponent).getPendingEvent();
        GameSnapshot rollSnapshot = f.snapshot(f.pending(roll));
        assertEquals(PendingEventType.OPPONENT_ROLL, rollSnapshot.pending().type());
        assertEquals(Set.of(CommandType.OPPONENT_ROLL, CommandType.PAUSE, CommandType.ABANDON),
                rollSnapshot.allowedCommands());
        assertNull(rollSnapshot.roll(), "Opponent die is not the normal turn roll");
        assertTrue(rollSnapshot.pending().opponents().isEmpty());
        assertEquals(choose.pending().actor(), rollSnapshot.pending().actor());

        PendingEvent selectToken = f.landings.submitOpponentRoll(f.game, roll, 2).getPendingEvent();
        GameSnapshot target = f.snapshot(f.pending(selectToken));
        assertEquals(Set.of(CommandType.SELECT_OPPONENT_TOKEN, CommandType.PAUSE, CommandType.ABANDON),
                target.allowedCommands());
        assertEquals(List.of(opponent.getTokens().getFirst().getId()), target.pending().eligibleTokenIds());
        assertTrue(target.legalMoves().isEmpty(), "Opponent selection does not reuse own-turn moves");
        assertEquals(choose.pending().actor(), target.pending().actor());
        assertEquals(f.game.getCurrentPlayer().getColor(), target.activePlayer());

        var opponentDie = new DiceRollResult(Difficulty.EASY, 2, null);
        var display = evidence(VERSION, choose.pending().actor(), CommandType.OPPONENT_ROLL, opponentDie);
        var projected = f.enriched(f.pending(selectToken), null, null, false, display, null);
        assertPresentation(target, projected, display, null);
        assertEquals(Difficulty.MEDIUM, projected.difficulty());
        assertEquals(Difficulty.EASY, projected.lastRoll().diceDifficulty());
        assertNull(projected.lastRoll().roll().multiplier());
        assertNull(projected.roll());
        assertEquals(target.pending().eligibleTokenIds(), projected.pending().eligibleTokenIds());
        assertEquals(target.allowedCommands(), projected.allowedCommands());
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void specialTurnAdvertisesSpecialRollAndThenOnlyItsLegalTokenIds(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        f.moveTo(SquareType.NORMAL);
        f.turns.scheduleSpecialTurn();
        assertEquals(TurnOutcome.EXTRA_ROLL, f.turns.completeSpecialEvents(f.game));

        GameSnapshot before = f.snapshot();
        assertEquals(Set.of(CommandType.SPECIAL_ROLL, CommandType.PAUSE, CommandType.ABANDON),
                before.allowedCommands());
        DiceRollResult special = new DiceRollResult(difficulty, 6, 2, RollKind.SPECIAL);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, f.turns.registerRoll(f.game, special));
        PendingEvent pending = f.landings.beginSpecialTurnSelection(f.game).getPendingEvent();

        GameSnapshot after = f.snapshot(f.pending(pending));
        assertEquals(TurnPhase.WAITING_FOR_SELECTION, after.phase());
        assertEquals(expectedRoll(special), after.roll());
        assertEquals(expectedMoves(f), after.legalMoves());
        assertEquals(after.legalMoves().stream().map(MoveDto::tokenId).toList(),
                after.pending().eligibleTokenIds());
        assertEquals(Set.of(CommandType.SELECT_TOKEN, CommandType.PAUSE, CommandType.ABANDON),
                after.allowedCommands());
        assertEquals(PendingEventType.SPECIAL_TURN, after.pending().type());

        var display = evidence(VERSION, pending.getActingPlayer().getColor(), CommandType.SPECIAL_ROLL, special);
        var projected = f.enriched(f.pending(pending), null, null, false, display, null);
        assertPresentation(after, projected, display, null);
        assertEquals(difficulty, projected.lastRoll().diceDifficulty());
        assertEquals(RollKind.SPECIAL, projected.lastRoll().roll().kind());
        assertEquals(expectedRoll(special), projected.lastRoll().roll());
        assertEquals(expectedMoves(f), projected.legalMoves());
    }

    @Test
    void specialRollWithNoLegalMoveDoesNotAdvertiseNewGameplayInput() {
        Fixture f = new Fixture(Difficulty.EASY);
        f.moveTo(SquareType.NORMAL);
        f.actorToken().returnToCastle();
        f.turns.scheduleSpecialTurn();
        f.turns.completeSpecialEvents(f.game);
        assertEquals(TurnOutcome.WAIT_FOR_EVENT, f.turns.registerRoll(f.game,
                new DiceRollResult(Difficulty.EASY, 1, 1, RollKind.SPECIAL)));
        GameSnapshot snapshot = f.snapshot();
        assertEquals(TurnPhase.WAITING_FOR_EVENT, snapshot.phase());
        assertEquals(RollKind.SPECIAL, snapshot.roll().kind());
        assertTrue(snapshot.legalMoves().isEmpty());
        assertEquals(Set.of(CommandType.PAUSE, CommandType.ABANDON), snapshot.allowedCommands());
        var display = evidence(VERSION, f.game.getCurrentPlayer().getColor(), CommandType.SPECIAL_ROLL,
                f.game.getCurrentRoll());
        assertPresentation(snapshot, f.enriched(null, null, null, false, display, null), display, null);
    }

    @Test
    void pausedSelectionFreezesTimeAndSuppressesLegalHintsUntilResume() {
        Fixture f = new Fixture(Difficulty.HARD);
        f.advance(500);
        f.turns.registerRoll(f.game, f.normal(6));
        GameSnapshot before = f.snapshot();
        f.clock.pause();
        f.advance(50_000);
        GameSnapshot paused = f.snapshot();
        assertTrue(paused.paused());
        assertEquals(500, paused.elapsedMillis());
        assertEquals(before.phase(), paused.phase());
        assertEquals(before.roll(), paused.roll());
        assertTrue(paused.legalMoves().isEmpty());
        assertEquals(Set.of(CommandType.RESUME, CommandType.ABANDON), paused.allowedCommands());

        f.clock.resume();
        f.advance(250);
        GameSnapshot resumed = f.snapshot();
        assertFalse(resumed.paused());
        assertEquals(750, resumed.elapsedMillis());
        assertEquals(before.legalMoves(), resumed.legalMoves());
        assertEquals(before.allowedCommands(), resumed.allowedCommands());

        var display = evidence(VERSION - 1, f.game.getCurrentPlayer().getColor(), CommandType.ROLL,
                f.game.getCurrentRoll());
        assertPresentation(resumed, f.enriched(null, null, null, false, display, null), display, null);
        f.clock.pause();
        var pausedWithEvidence = f.enriched(null, null, null, false, display,
                new SaveStatusDto(GAME_ID, VERSION, SaveState.SUCCESS));
        assertTrue(pausedWithEvidence.paused());
        assertSame(display, pausedWithEvidence.lastRoll());
        assertEquals(Set.of(CommandType.RESUME, CommandType.ABANDON), pausedWithEvidence.allowedCommands());
        assertTrue(pausedWithEvidence.legalMoves().isEmpty());
    }

    @Test
    void pausedQuestionAndAckAreVisibleButCannotBeAnsweredOrAcknowledged() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        PendingEvent event = f.openQuestion();
        f.clock.pause();
        GameSnapshot paused = f.snapshot(f.pending(event));
        assertTrue(paused.paused());
        assertEquals(questionView(event.getQuestion()), paused.pending().question());
        assertEquals(Set.of(CommandType.RESUME, CommandType.ABANDON), paused.allowedCommands());
        assertNull(paused.lastAnswer());

        GameSnapshot duringAck = f.snapshot(f.ack(null));
        assertTrue(duringAck.pending().requiresAck());
        assertFalse(duringAck.allowedCommands().contains(CommandType.ACK));
        f.clock.resume();
        assertTrue(f.snapshot(f.ack(null)).allowedCommands().contains(CommandType.ACK));
        assertFalse(f.snapshot(f.ack(null)).allowedCommands().contains(CommandType.ANSWER));
        assertSame(event, f.landings.getPendingEvent().orElseThrow());
    }

    @Test
    void rankingIsPartialBeforeCompletionAndCompleteAndFrozenAfterwards() {
        Fixture f = new Fixture(Difficulty.EASY);
        Player first = f.players.get(1);
        Player second = f.players.getFirst();
        Player remaining = f.players.get(2);
        first.getTokens().forEach(Token::finish);
        f.game.registerFinishedPlayer(first);

        GameSnapshot partial = f.snapshot();
        assertEquals(List.of(first.getColor()), partial.ranking());
        assertEquals(4, partial.players().stream().filter(p -> p.color() == first.getColor())
                .findFirst().orElseThrow().finishedTokens());
        second.getTokens().forEach(Token::finish);
        f.game.registerFinishedPlayer(second);
        f.advance(3_000);
        f.turns.markGameFinished(f.game);

        GameSnapshot finished = f.snapshot();
        f.advance(30_000);
        GameSnapshot later = f.snapshot();
        assertEquals(finished, later, "Finish time cannot increase, even before the engine freezes the clock");
        assertEquals(List.of(first.getColor(), second.getColor(), remaining.getColor()), finished.ranking());
        assertEquals(TurnPhase.GAME_FINISHED, finished.phase());
        assertNull(finished.activePlayer());
        assertNull(finished.pending());
        assertNull(finished.roll());
        assertFalse(finished.paused());
        assertTrue(finished.allowedCommands().isEmpty());
        assertTrue(finished.legalMoves().isEmpty());
        assertEquals(3_000, finished.elapsedMillis());

        // A terminal game still needs externally supplied evidence; the mapper
        // cannot infer either a successful disk write or a last roll from ranking.
        assertNull(finished.lastRoll());
        assertNull(finished.saveStatus());
        var last = evidence(VERSION - 1, first.getColor(), CommandType.ROLL, f.normal(4));
        assertPresentation(finished, f.enriched(null, null, null, false, last, null), last, null);
        for (SaveState stage : SaveState.values()) {
            var receipt = new SaveStatusDto(GAME_ID, VERSION, stage);
            assertPresentation(finished, f.enriched(null, null, null, false, last, receipt), last, receipt);
            assertEquals(stage == SaveState.SUCCESS, receipt.confirmedFor(GAME_ID, VERSION));
        }
    }

    @Test
    void abandonmentSuppressesAllInputWithoutClaimingAFinalRanking() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        PendingEvent event = f.openQuestion();
        f.clock.pause();
        f.clock.finish();
        GameSnapshot abandoned = f.snapshot(f.pending(event), null, null, true);
        assertTrue(abandoned.abandoned());
        assertFalse(abandoned.paused());
        assertNull(abandoned.activePlayer());
        assertNull(abandoned.pending());
        assertTrue(abandoned.ranking().isEmpty());
        assertTrue(abandoned.allowedCommands().isEmpty());
        assertTrue(abandoned.legalMoves().isEmpty());
        assertFalse(f.game.isFinished(), "Abandonment does not manufacture a ranked finish");
        var last = evidence(VERSION - 1, event.getActingPlayer().getColor(), CommandType.ROLL, f.normal(1));
        var projected = f.enriched(f.pending(event), null, null, true, last, null);
        assertPresentation(abandoned, projected, last, null);
        assertNull(projected.saveStatus());
        assertTrue(projected.allowedCommands().isEmpty());
        assertTrue(projected.legalMoves().isEmpty());
    }

    @Test
    void rejectsMismatchedSessionOrPendingStateRatherThanOfferingIllegalCommands() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        SessionSpec wrongDifficulty = new SessionSpec(GameMode.LOCAL, Difficulty.HARD, f.spec.players());
        assertThrows(IllegalArgumentException.class, () -> f.mapper.map(f.game, wrongDifficulty, VERSION,
                f.clock, null, null, null, false, null));
        assertThrows(IllegalArgumentException.class, () -> f.mapper.map(f.game, f.spec, -1,
                f.clock, null, null, null, false, null));
        PendingDto phantom = new PendingDto(PENDING_ID, PendingEventType.OPPONENT_SELECTION,
                f.game.getCurrentPlayer().getColor(), null, List.of(), List.of(), false);
        assertThrows(IllegalArgumentException.class, () -> f.snapshot(phantom));

        PendingEvent event = f.openQuestion();
        assertThrows(IllegalArgumentException.class, f::snapshot,
                "The engine must supply its stable event ID");
        assertThrows(IllegalArgumentException.class, () -> f.snapshot(phantom));
        PendingDto wrongActor = new PendingDto(PENDING_ID, PendingEventType.QUESTION,
                f.players.get(1).getColor(), questionView(event.getQuestion()),
                List.of(), List.of(), false);
        assertThrows(IllegalArgumentException.class, () -> f.snapshot(wrongActor));
        assertThrows(IllegalArgumentException.class, () -> f.snapshot(f.pending(event),
                null, ANSWER_ID, false));
        assertSame(event, f.landings.getPendingEvent().orElseThrow());
    }

    @Test
    void repeatedMappingDoesNotRollMoveConsumeAnEventOrAlterTheReturnedSnapshots() {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        PendingEvent event = f.openQuestion();
        List<BoardPosition> beforePositions = f.players.stream().flatMap(p -> p.getTokens().stream())
                .map(Token::getPosition).toList();
        List<TokenState> beforeStates = f.players.stream().flatMap(p -> p.getTokens().stream())
                .map(Token::getState).toList();
        TurnPhase phase = f.turns.getPhase();
        Player player = f.game.getCurrentPlayer();
        int sixes = f.turns.getConsecutiveSixes();
        GameSnapshot before = f.snapshot(f.pending(event));

        var display = evidence(VERSION - 1, player.getColor(), CommandType.ROLL, f.normal(1));
        var receipt = new SaveStatusDto(GAME_ID, VERSION, SaveState.PENDING);
        var enriched = f.enriched(f.pending(event), null, null, false, display, receipt);
        assertPresentation(before, enriched, display, receipt);
        for (int i = 0; i < 5; i++) {
            assertEquals(before, f.snapshot(f.pending(event)));
            assertEquals(enriched, f.enriched(f.pending(event), null, null, false, display, receipt));
        }
        assertEquals(beforePositions, f.players.stream().flatMap(p -> p.getTokens().stream())
                .map(Token::getPosition).toList());
        assertEquals(beforeStates, f.players.stream().flatMap(p -> p.getTokens().stream())
                .map(Token::getState).toList());
        assertSame(event, f.landings.getPendingEvent().orElseThrow());
        assertEquals(PendingEventPhase.WAITING_FOR_INPUT, event.getPhase());
        assertEquals(phase, f.turns.getPhase());
        assertSame(player, f.game.getCurrentPlayer());
        assertEquals(sixes, f.turns.getConsecutiveSixes());
        assertThrows(UnsupportedOperationException.class, () -> before.allowedCommands().clear());
        assertThrows(UnsupportedOperationException.class, () -> before.tokens().clear());
        assertThrows(UnsupportedOperationException.class, () -> before.cells().clear());
        assertThrows(UnsupportedOperationException.class, () -> before.pending().question().options().clear());
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void diceEvidencePreservesEveryBoardCellProfileAndLegalRoute(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        DiceRollResult roll = f.normal(6);
        assertEquals(TurnOutcome.WAIT_FOR_SELECTION, f.turns.registerRoll(f.game, roll));
        var baseline = f.snapshot();
        var display = evidence(VERSION, f.game.getCurrentPlayer().getColor(), CommandType.ROLL, roll);
        var projected = f.enriched(null, null, null, false, display, null);
        assertPresentation(baseline, projected, display, null);
        assertEquals(expectedRoll(roll), projected.roll());
        assertEquals(expectedMoves(f), projected.legalMoves());

        // Check the mapped cells directly against the frozen model, rather than
        // another invocation of BoardLayoutMapper that could repeat a mapping bug.
        int expectedCellCount = f.board.getCommonPaths().stream().mapToInt(BoardPath::size).sum();
        for (PlayerColor color : PlayerColor.values()) expectedCellCount += f.board.getHomePath(color).size();
        var positions = new HashSet<BoardPosition>();
        for (var cell : projected.cells()) {
            var position = new BoardPosition(cell.pathId(), cell.index());
            assertTrue(positions.add(position), "Duplicate logical cell " + position);
            Square actual = f.board.getSquare(position);
            assertEquals(actual.getType(), cell.type());
            assertEquals(actual.getOwnerColor(), cell.owner());
            assertEquals(actual.getQuestionDifficulty(), cell.questionDifficulty());
        }
        assertEquals(expectedCellCount, positions.size());
        assertTrue(projected.cells().stream().anyMatch(cell -> cell.type() == SquareType.SAFE));
        var questionLevels = Set.copyOf(projected.cells().stream().filter(cell -> cell.type() == SquareType.QUESTION)
                .map(CellDto::questionDifficulty).toList());
        assertEquals(difficulty == Difficulty.EASY ? Set.of() : Set.of(Difficulty.values()), questionLevels);
        for (PlayerDto player : projected.players()) {
            var seat = f.spec.players().stream().filter(spec -> spec.color() == player.color())
                    .findFirst().orElseThrow();
            assertEquals(seat.profileId(), player.profileId());
            assertEquals(seat.avatarId(), player.avatarId());
            assertEquals(seat.tokenStyle(), player.tokenStyle());
            assertEquals(seat.kind(), player.kind());
        }
        assertSame(roll, f.game.getCurrentRoll());
        assertEquals(baseline, f.snapshot(), "Projection must not mutate the model or cache evidence");
    }

    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void noLegalMoveKeepsDiceEventAfterTurnChangeWithoutRestoringSelection(Difficulty difficulty) {
        Fixture f = new Fixture(difficulty);
        PlayerColor actor = f.game.getCurrentPlayer().getColor();
        DiceRollResult actual = f.normal(2);
        assertEquals(TurnOutcome.NEXT_PLAYER, f.turns.registerRoll(f.game, actual));
        var before = f.snapshot();
        var display = evidence(VERSION - 1, actor, CommandType.ROLL, actual);
        var projected = f.enriched(null, null, null, false, display, null);
        assertPresentation(before, projected, display, null);
        assertNull(projected.roll());
        assertEquals(actor, projected.lastRoll().actor());
        assertNotEquals(actor, projected.activePlayer());
        assertEquals(VERSION - 1, projected.lastRoll().version());
        assertTrue(projected.legalMoves().isEmpty());
        assertTrue(projected.allowedCommands().contains(CommandType.ROLL));
        assertFalse(projected.allowedCommands().contains(CommandType.SELECT_TOKEN));
        assertNull(f.game.getCurrentRoll());
        assertNull(f.snapshot().lastRoll(), "Legacy callers must not infer display evidence");
        assertNull(f.snapshot().saveStatus());
    }

    @Test
    void saveEvidenceIsProjectedOnlyForExactVersionWithoutChangingInput() {
        Fixture f = new Fixture(Difficulty.HARD);
        var roll = f.normal(6);
        f.turns.registerRoll(f.game, roll);
        var display = evidence(VERSION, f.game.getCurrentPlayer().getColor(), CommandType.ROLL, roll);
        var baseline = f.snapshot();
        for (SaveState stage : SaveState.values()) {
            var receipt = new SaveStatusDto(GAME_ID, VERSION, stage);
            var projected = f.enriched(null, null, null, false, display, receipt);
            assertPresentation(baseline, projected, display, receipt);
            assertEquals(stage == SaveState.SUCCESS, projected.saveStatus().confirmedFor(GAME_ID, VERSION));
            assertEquals(baseline.legalMoves(), projected.legalMoves());
            assertEquals(baseline.allowedCommands(), projected.allowedCommands());
            assertNull(f.snapshot().saveStatus());
        }
        var stale = new SaveStatusDto(GAME_ID, VERSION - 1, SaveState.SUCCESS);
        var future = new SaveStatusDto(GAME_ID, VERSION + 1, SaveState.SUCCESS);
        var foreign = new SaveStatusDto(PENDING_ID, VERSION, SaveState.SUCCESS);
        for (var invalid : List.of(stale, future, foreign)) {
            assertThrows(IllegalArgumentException.class,
                    () -> f.enriched(null, null, null, false, display, invalid));
        }
        assertEquals(baseline, f.snapshot());
        assertSame(roll, f.game.getCurrentRoll());
    }

    @Test
    void mismatchedDiceEvidenceFailsWithoutChangingModelOrGeneratingFallbackEvent() {
        Fixture f = new Fixture(Difficulty.EASY);
        var roll = f.normal(2);
        var actor = f.game.getCurrentPlayer().getColor();
        assertEquals(TurnOutcome.NEXT_PLAYER, f.turns.registerRoll(f.game, roll));
        var baseline = f.snapshot();
        var future = evidence(VERSION + 1, actor, CommandType.ROLL, roll);
        var foreignActor = evidence(VERSION, PlayerColor.GREEN, CommandType.ROLL, roll);
        var wrongDifficulty = evidence(VERSION, actor, CommandType.ROLL,
                new DiceRollResult(Difficulty.HARD, 4, 2));
        for (LastRollDto invalid : List.of(future, foreignActor, wrongDifficulty)) {
            assertThrows(IllegalArgumentException.class,
                    () -> f.enriched(null, null, null, false, invalid, null));
        }
        assertEquals(baseline, f.snapshot());
        assertEquals(baseline, f.enriched(null, null, null, false, null, null));
        assertNull(baseline.lastRoll());
        assertNull(baseline.saveStatus());
    }

    @Test
    void engineEventIdentityAndProjectedFrameSurviveReplayAndResume(@TempDir Path dir) {
        Fixture f = new Fixture(Difficulty.MEDIUM);
        var bank = List.of(new Question(1, "Question", List.of("A", "B", "C", "D"), 1, Difficulty.EASY));
        QuestionRepository repository = new QuestionRepository() {
            public List<Question> loadAll() { throw new AssertionError("Restore must use the journal bank"); }
            public void saveAll(List<Question> ignored) { throw new AssertionError("Mapping must not write questions"); }
        };
        var factory = new EngineFactory(repository, Clock.fixed(START, ZoneOffset.UTC), () -> 0L,
                new LearningAnalyticsService(dir.resolve("projection.db")));
        var engine = factory.restore(new GameJournal(EngineFactory.RULES_VERSION, GAME_ID, START, 43,
                f.spec, bank, Map.of()));
        assertNull(engine.snapshot().lastRoll());
        var actor = engine.snapshot().activePlayer();
        var accepted = engine.dispatch(new Command(DICE_ID, 0, actor, CommandType.ROLL, null, null));
        assertTrue(accepted.accepted(), accepted.message());
        var event = accepted.events().stream().filter(e -> e.kind() == EventKind.DICE).findFirst().orElseThrow();
        var display = accepted.snapshot().lastRoll();
        assertNotNull(display);
        assertEquals(event.eventId(), display.eventId());
        assertEquals(event.actor(), display.actor());
        assertEquals(accepted.snapshot().version(), display.version());
        assertEquals(CommandType.ROLL, display.commandType());
        assertEquals(Difficulty.MEDIUM, display.diceDifficulty());
        assertEquals(engine.lastRoll().orElseThrow().roll(), display.roll());
        assertEquals(accepted.snapshot(), engine.snapshot());

        var paused = engine.dispatch(new Command(PENDING_ID, 1, null, CommandType.PAUSE, null, null));
        assertTrue(paused.accepted());
        assertEquals(display, paused.snapshot().lastRoll());
        assertNull(paused.snapshot().saveStatus());
        var journal = engine.journal();
        assertEquals(accepted.snapshot(), factory.replay(journal, 1).snapshot());
        var replay = factory.replay(journal, 2);
        assertEquals(paused.snapshot(), replay.snapshot());
        assertFalse(replay.live());
        var restored = factory.restore(journal);
        assertEquals(paused.snapshot(), restored.snapshot());
        assertTrue(restored.live());
        assertEquals(event, restored.event(display.eventId()).orElseThrow());
        assertNull(restored.snapshot().saveStatus());
        var resumed = restored.dispatch(new Command(ANSWER_ID, 2, null, CommandType.RESUME, null, null));
        assertTrue(resumed.accepted());
        assertEquals(display, resumed.snapshot().lastRoll());
        assertEquals(accepted.snapshot().legalMoves(), resumed.snapshot().legalMoves());
        assertEquals(accepted.snapshot().allowedCommands(), resumed.snapshot().allowedCommands());
    }

    private static LastRollDto evidence(long version, PlayerColor actor, CommandType command, DiceRollResult roll) {
        return new LastRollDto(DICE_ID, version, actor, command, roll.getDifficulty(), expectedRoll(roll));
    }

    /** Compare every pre-existing snapshot field, not just the new presentation fields. */
    private static void assertPresentation(GameSnapshot baseline, GameSnapshot projected,
                                           LastRollDto display, SaveStatusDto receipt) {
        assertSame(display, projected.lastRoll());
        assertSame(receipt, projected.saveStatus());
        var gameplayOnly = new GameSnapshot(projected.gameId(), projected.version(), projected.difficulty(),
                projected.players(), projected.cells(), projected.tokens(), projected.activePlayer(),
                projected.phase(), projected.roll(), projected.legalMoves(), projected.allowedCommands(),
                projected.pending(), projected.lastAnswer(), projected.lastAnswerEventId(), projected.ranking(),
                projected.paused(), projected.abandoned(), projected.elapsedMillis(), projected.notice(), projected.startedAt());
        assertEquals(baseline, gameplayOnly);
        assertEquals(GameJournal.digest(baseline), GameJournal.digest(projected));
    }

    private static RollDto expectedRoll(DiceRollResult roll) {
        return new RollDto(roll.getRegularValue(), roll.getMultiplierValue(), roll.getRollKind(),
                roll.getCommonPathSteps(), roll.getHomePathSteps());
    }

    private static QuestionDto questionView(Question question) {
        return new QuestionDto(question.getId(), question.getTopic(), question.getDifficulty(),
                question.getText(), question.getOptions());
    }

    private static List<MoveDto> expectedMoves(Fixture f) {
        return f.movement.getLegalMoves(f.game, f.game.getCurrentRoll()).stream().map(move -> {
            MovePath path = move.getPath();
            return new MoveDto(move.getToken().getId(), path.getTraversedPositions(),
                    path.getDestinationPosition(), path.getDestinationState());
        }).toList();
    }

    private static final class Fixture {
        private final Difficulty difficulty;
        private final AtomicLong nanos = new AtomicLong();
        private final ActiveGameClock clock = new ActiveGameClock(
                Clock.fixed(START, ZoneOffset.UTC), nanos::get, START);
        private final List<Player> players = List.of(
                new Player("Same name", PlayerColor.RED, 10),
                new Player("Same name", PlayerColor.BLUE, 30),
                new Player("Third", PlayerColor.YELLOW, 50));
        private final Board board;
        private final MovementService movement = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        private final Game game;
        private final TurnManager turns;
        private final SessionSpec spec;
        private final LandingResolver landings;
        private final SnapshotMapper mapper;
        private MoveResult completedMove;

        private Fixture(Difficulty difficulty) { this(difficulty, 1); }

        private Fixture(Difficulty difficulty, int correctIndex) {
            this.difficulty = difficulty;
            board = new BoardGenerator(new Random(18)).createBoard(difficulty);
            game = new Game(players, board, difficulty, movement, clock.gameClock(), GAME_ID, START);
            turns = game.getTurnManager();

            List<PlayerSpec> seats = new ArrayList<>();
            for (Player player : players) {
                PlayerKind kind = player.getColor() == PlayerColor.BLUE ? PlayerKind.BOT : PlayerKind.HUMAN;
                seats.add(new PlayerSpec(UUID.nameUUIDFromBytes(player.getColor().name()
                        .getBytes(StandardCharsets.UTF_8)), player.getName(), player.getColor(), kind,
                        kind == PlayerKind.BOT ? BotLevel.MEDIUM : null, List.of(),
                        "avatar-" + player.getColor(), "style-" + player.getColor()));
            }
            Collections.reverse(seats);
            spec = new SessionSpec(GameMode.LOCAL, difficulty, seats);

            List<Question> bank = List.of(
                    new Question(1, "Easy question", List.of("A", "B", "C", "D"), correctIndex, Difficulty.EASY),
                    new Question(2, "Middle question", List.of("A", "B", "C", "D"), correctIndex, Difficulty.MEDIUM),
                    new Question(3, "Hard question", List.of("A", "B", "C", "D"), correctIndex, Difficulty.HARD));
            QuestionService questions = new QuestionService(new QuestionRepository() {
                @Override public List<Question> loadAll() {
                    throw new AssertionError("No repository read in an active frozen game");
                }

                @Override public void saveAll(List<Question> questions) {
                    throw new AssertionError("Snapshots and landings must not write questions");
                }
            }, new Random(21));
            questions.setGameQuestions(bank);
            SurpriseService surprises = new SurpriseService(new Random() {
                @Override public int nextInt(int bound) {
                    assertEquals(100, bound);
                    return 15; // Select the real MOVE_OPPONENT_BACK strategy.
                }
            }, movement);
            landings = new LandingResolver(movement, questions, surprises);
            mapper = new SnapshotMapper(new BoardLayoutMapper(), movement, landings);
        }

        private void advance(long millis) { nanos.addAndGet(millis * 1_000_000); }

        private Token actorToken() { return game.getCurrentPlayer().getTokens().getFirst(); }

        private DiceRollResult normal(int regular) {
            return new DiceRollResult(difficulty, regular, difficulty == Difficulty.EASY ? null : 2);
        }

        private GameSnapshot snapshot() { return snapshot(null); }

        private GameSnapshot snapshot(PendingDto pending) {
            return snapshot(pending, null, null, false);
        }

        private GameSnapshot snapshot(PendingDto pending, AnswerDto answer, UUID eventId, boolean abandoned) {
            return mapper.map(game, spec, VERSION, clock, pending, answer, eventId, abandoned, "Notice");
        }

        private GameSnapshot enriched(PendingDto pending, AnswerDto answer, UUID answerId, boolean abandoned,
                                      LastRollDto roll, SaveStatusDto receipt) {
            return mapper.map(game, spec, VERSION, clock, pending, answer, answerId, abandoned,
                    "Notice", roll, receipt);
        }

        private PendingDto pending(PendingEvent event) {
            return new PendingDto(PENDING_ID, event.getEventType(), event.getActingPlayer().getColor(),
                    event.getQuestion() == null ? null : questionView(event.getQuestion()),
                    List.of(), List.of(), false);
        }

        private PendingDto ack(PendingEventType type) {
            return new PendingDto(PENDING_ID, type, game.getCurrentPlayer().getColor(),
                    null, List.of(), List.of(), true);
        }

        private PendingEvent openQuestion() {
            moveTo(SquareType.QUESTION);
            LandingResolution result = landings.resolveMovement(game, completedMove);
            assertEquals(LandingStatus.WAITING_FOR_INPUT, result.getStatus());
            assertEquals(PendingEventType.QUESTION, result.getPendingEvent().getEventType());
            return result.getPendingEvent();
        }

        private void moveTo(SquareType type) {
            Token token = actorToken();
            DiceRollResult roll = normal(1);
            for (BoardPosition position : commonRoute(token)) {
                token.enterCommonPath(position);
                Move move = movement.getLegalMoves(game, roll).stream()
                        .filter(candidate -> candidate.getToken() == token)
                        .filter(candidate -> candidate.getPath().getDestinationPosition() != null)
                        .filter(candidate -> board.getSquare(candidate.getPath().getDestinationPosition())
                                .getType() == type)
                        .findFirst().orElse(null);
                if (move != null) {
                    assertEquals(TurnOutcome.WAIT_FOR_SELECTION, turns.registerRoll(game, roll));
                    completedMove = movement.executeMove(game, move);
                    turns.registerCompletedMovement(game, completedMove);
                    assertEquals(TurnPhase.RESOLVING, turns.getPhase());
                    return;
                }
            }
            throw new AssertionError("No path can reach a " + type + " square");
        }

        private void placeBackwardCandidate(Token token) {
            for (BoardPosition position : commonRoute(token)) {
                if (position.equals(actorToken().getPosition())) continue;
                token.enterCommonPath(position);
                if (landings.getEligibleOpponentTokens(game, token.getOwner()).contains(token)) return;
            }
            throw new AssertionError("No backward candidate");
        }

        private List<BoardPosition> commonRoute(Token token) {
            RouteResolver routes = new RouteResolver();
            BoardPosition start = board.getStartPosition(token.getOwner().getColor());
            token.enterCommonPath(start);
            List<BoardPosition> route = new ArrayList<>();
            route.add(start);
            route.addAll(routes.resolveForward(board, token, routes.stepsToFinish(board, token))
                    .getTraversedPositions().stream()
                    .filter(position -> !board.getPath(position.pathId()).isHomePath()).toList());
            return route;
        }
    }
}
