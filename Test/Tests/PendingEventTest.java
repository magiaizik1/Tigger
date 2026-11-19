package Tests;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import Model.Difficulty;
import Model.PendingEvent;
import Model.PendingEventPhase;
import Model.PendingEventType;
import Model.Player;
import Model.PlayerColor;
import Model.Question;
import java.util.List;

/** Tests the event state machine independently of its internal implementation. */
class PendingEventTest {

    private final Player actor = new Player("Actor", PlayerColor.RED, 0);
    private final Player opponent = new Player("Opponent", PlayerColor.BLUE, 4);
    private final Question question = new Question(1, "Question?",
            List.of("A", "B", "C", "D"), 1, Difficulty.EASY);

    private PendingEvent event(PendingEventType type, Question question, Player chosen, Integer roll) {
        return new PendingEvent(type, actor, actor.getTokens().get(0), question, chosen, roll);
    }

    @Test
    void allEventTypesStartWaitingForInputAndExposeTheCorrectContext() {
        for (PendingEventType type : PendingEventType.values()) {
            Question q = type == PendingEventType.QUESTION ? question : null;
            Player selected = type == PendingEventType.OPPONENT_ROLL
                    || type == PendingEventType.OPPONENT_TOKEN_SELECTION ? opponent : null;
            Integer roll = type == PendingEventType.OPPONENT_TOKEN_SELECTION ? 4 : null;
            PendingEvent event = event(type, q, selected, roll);
            assertEquals(PendingEventPhase.WAITING_FOR_INPUT, event.getPhase());
            assertEquals(type, event.getEventType());
            assertSame(actor, event.getActingPlayer());
            assertSame(actor.getTokens().get(0), event.getSourceToken());
            assertSame(q, event.getQuestion());
            assertSame(selected, event.getSelectedOpponent());
            assertEquals(roll, event.getOpponentRoll());
        }
    }

    @Test
    void aQuestionEventRequiresExactlyOneQuestionAndOtherEventsDoNotAcceptOne() {
        assertThrows(IllegalArgumentException.class,
                () -> event(PendingEventType.QUESTION, null, null, null));
        for (PendingEventType type : PendingEventType.values()) {
            if (type == PendingEventType.QUESTION) continue;
            assertThrows(IllegalArgumentException.class,
                    () -> event(type, question, null, null));
        }
    }

    @Test
    void opponentSelectionMustChooseSomeoneOtherThanTheActingPlayer() {
        PendingEvent event = event(PendingEventType.OPPONENT_SELECTION, null, null, null);
        assertThrows(IllegalStateException.class, event::markResolving);
        assertThrows(IllegalArgumentException.class, () -> event.selectOpponent(actor));
        event.selectOpponent(opponent);
        assertSame(opponent, event.getSelectedOpponent());
        assertThrows(IllegalStateException.class, () -> event.selectOpponent(new Player("Third", PlayerColor.GREEN, 8)));
        event.markResolving();
        event.markCompleted();
        assertEquals(PendingEventPhase.COMPLETED, event.getPhase());
    }

    @Test
    void opponentRollEventRequiresAnOpponentAndAcceptsExactlyOneValidDieRoll() {
        assertThrows(IllegalArgumentException.class,
                () -> event(PendingEventType.OPPONENT_ROLL, null, null, null));
        PendingEvent event = event(PendingEventType.OPPONENT_ROLL, null, opponent, null);
        assertThrows(IllegalStateException.class, event::markResolving);
        for (int invalid : new int[]{-1, 0, 7, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> event.setOpponentRoll(invalid));
        }
        assertNull(event.getOpponentRoll(), "Invalid input must not mutate the event");
        event.setOpponentRoll(6);
        assertEquals(6, event.getOpponentRoll());
        assertThrows(IllegalStateException.class, () -> event.setOpponentRoll(1));
        event.markResolving();
        event.markCompleted();
    }

    @Test
    void tokenSelectionNeedsPriorOpponentAndRecordedValidRoll() {
        assertThrows(IllegalArgumentException.class,
                () -> event(PendingEventType.OPPONENT_TOKEN_SELECTION, null, null, 2));
        assertThrows(IllegalArgumentException.class,
                () -> event(PendingEventType.OPPONENT_TOKEN_SELECTION, null, opponent, null));
        for (int invalid : new int[]{0, 7}) {
            assertThrows(IllegalArgumentException.class,
                    () -> event(PendingEventType.OPPONENT_TOKEN_SELECTION, null, opponent, invalid));
        }
        PendingEvent event = event(PendingEventType.OPPONENT_TOKEN_SELECTION, null, opponent, 1);
        assertEquals(1, event.getOpponentRoll());
        event.markResolving();
        event.markCompleted();
    }

    @Test
    void eventCannotCompleteBeforeResolutionOrResolveTwice() {
        PendingEvent event = event(PendingEventType.QUESTION, question, null, null);
        assertThrows(IllegalStateException.class, event::markCompleted);
        event.markResolving();
        assertEquals(PendingEventPhase.RESOLVING, event.getPhase());
        assertThrows(IllegalStateException.class, event::markResolving);
        event.markCompleted();
        assertEquals(PendingEventPhase.COMPLETED, event.getPhase());
        assertThrows(IllegalStateException.class, event::markCompleted);
        assertThrows(IllegalStateException.class, event::markResolving);
    }

    @Test
    void constructorRejectsMissingMandatoryContextAndSelfAsOpponent() {
        assertThrows(RuntimeException.class,
                () -> new PendingEvent(null, actor, actor.getTokens().get(0), null, null, null));
        assertThrows(RuntimeException.class,
                () -> new PendingEvent(PendingEventType.QUESTION, null, actor.getTokens().get(0), question, null, null));
        assertThrows(RuntimeException.class,
                () -> new PendingEvent(PendingEventType.QUESTION, actor, null, question, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> event(PendingEventType.OPPONENT_ROLL, null, actor, null));
    }
}
