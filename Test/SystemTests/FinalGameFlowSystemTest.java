package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import Model.*;
import View.GameView;

/** Exercises completion through the real movement and event controllers. */
@Tag("system")
@Tag("iteration3")
class FinalGameFlowSystemTest {

    @Test
    void normalMoveFourthTokenEndsGameAndAppendsOnce() throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            HistorySpy history = new HistorySpy(false);
            attachHistory(f, history);
            f.start();
            finishOnHomeSquare(f, f.red());
            assertCompleted(f, List.of(f.red(), f.blue()));
            assertTrue(history.appended.await(5, TimeUnit.SECONDS));
            edt(() -> {
                f.controller.handleDiceRoll();
                f.controller.handleTokenSelection(f.blueToken().getId());
                f.controller.refreshGameView();
                return null;
            });

            assertEquals(1, history.attempts.get());
            assertFalse(history.calledOnEdt);
            assertEquals(List.of("RED", "BLUE"), history.result.getRankedPlayerNames());
            assertEquals(f.game().getGameId(), history.result.getGameId());
            f.assertHealthy();
        }
    }

    @Test
    void directFinishSurpriseFreezesGameBeforeNoticeAcknowledgement() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start();
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 48);
            f.surprise(0);
            f.roll(1, 2);
            f.select(last);

            assertTrue(last.isFinished());
            var end = f.game().getEndTime();
            assertNotNull(end, "Completion time must exclude the time spent reading feedback");
            assertTrue(f.eventText().contains("directly to finish"));
            f.acknowledge();

            assertCompleted(f, List.of(f.red(), f.blue()));
            assertEquals(end, f.game().getEndTime());
            f.assertHealthy();
        }
    }

    @Test
    void specialUltraBoostLandingCanFinishGameWithoutAnotherRoll() {
        Difficulty level = Difficulty.MEDIUM;
        Board board = eventBoard(level, Difficulty.EASY);
        BoardPosition otherSurprise = board.getCommonPaths().stream()
                .flatMap(path -> path.getSquares().stream())
                .filter(square -> square.getType() == SquareType.SURPRISE)
                .map(Square::getPosition)
                .filter(position -> !position.equals(pos(level, 49)))
                .findFirst().orElseThrow();

        try (Fixture f = new Fixture(level, swap(board, otherSurprise, pos(level, 54)))) {
            f.start();
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 48);
            f.surprise(90);
            f.surprise(0);
            f.roll(1, 2);
            f.select(last);
            f.acknowledge();
            assertTrue(f.game().getTurnManager().isSpecialTurnActive());

            f.roll(1, 6);
            f.acknowledge();
            f.select(last);
            f.acknowledge();

            assertTrue(last.isFinished());
            assertCompleted(f, List.of(f.red(), f.blue()));
            assertFalse(f.game().getTurnManager().isSpecialTurnActive());
            assertFalse(f.game().getTurnManager().isSpecialTurnPending());
            f.assertHealthy();
        }
    }

    @Test
    void specialUltraBoostSelectedHomeMoveCanFinishGame() {
        Difficulty level = Difficulty.MEDIUM;
        try (Fixture f = new Fixture(level, eventBoard(level, Difficulty.EASY))) {
            f.start();
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 48);
            f.surprise(90);
            f.roll(1, 2);
            f.select(last);
            f.acknowledge();

            // Set the boundary input for the selected special move: a queued
            // UltraBoost and the fourth token one step from the finish.
            assertTrue(f.game().getTurnManager().isSpecialTurnActive());
            f.home(last, 4);
            f.roll(1, 6);
            f.acknowledge();
            f.select(last);
            f.acknowledge();

            assertTrue(last.isFinished());
            assertCompleted(f, List.of(f.red(), f.blue()));
            assertFalse(f.game().getTurnManager().isSpecialTurnActive());
            f.assertHealthy();
        }
    }

    @Test
    void threePlayerGameContinuesAfterFirstFinisherEvenOnSix() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(3);
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 38); // RED arrow, six steps from the Easy finish.
            f.roll(6, null);
            f.select(last);
            f.acknowledge();

            assertFalse(f.game().isFinished());
            assertEquals(List.of(f.red()), f.game().getFinishedPlayers());
            f.assertBlueTurn();
            assertFalse(f.game().getTurnManager().hasExtraRoll());
            f.assertHealthy();
        }
    }

    @Test
    void fourPlayerGameRanksByCompletionOrder() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            f.start(4);
            List<Player> players = f.game().getPlayers();
            f.roll(1, null); // RED has only tokens in castle and passes.
            for (Player player : players.subList(1, 4)) {
                assertSame(player, f.game().getCurrentPlayer());
                finishOnHomeSquare(f, player);
            }
            assertCompleted(f, List.of(players.get(1), players.get(2), players.get(3), players.get(0)));
            f.assertHealthy();
        }
    }

    @Test
    void staleNoticeCannotFinishOrAdvanceNewGame() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            HistorySpy history = new HistorySpy(false);
            attachHistory(f, history);
            f.start();
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 48);
            f.surprise(0);
            f.roll(1, 2);
            f.select(last);
            JButton oldContinue = edt(() -> button(f.eventHost, "Continue"));
            f.acknowledge();
            assertCompleted(f, List.of(f.red(), f.blue()));
            f.start();
            Game newGame = f.game();

            edt(() -> {
                oldContinue.doClick(0);
                return null;
            });

            assertSame(newGame, f.game());
            assertEquals(TurnPhase.WAITING_FOR_ROLL, f.phase());
            assertTrue(f.game().getFinishedPlayers().isEmpty());
            f.assertRedTurn();
            f.assertHealthy();
        }
    }

    @Test
    void abandoningUnfinishedGameDoesNotAppend() {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            HistorySpy history = new HistorySpy(false);
            attachHistory(f, history);
            f.start();
            edt(() -> {
                f.controller.abandonGame();
                return null;
            });

            assertNull(f.game());
            assertEquals(0, history.attempts.get());
        }
    }

    @Test
    void failedSaveStillPresentsFinalResultAndReportsFailure() throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            HistorySpy history = new HistorySpy(true);
            ResultViewSpy view = edt(ResultViewSpy::new);
            attachHistory(f, history);
            f.view = view;
            edt(() -> {
                f.publisher.addListener(view.getBoardView());
                f.publisher.addListener(view);
                f.controller.setGameView(view);
                return null;
            });
            f.start();
            finishOnHomeSquare(f, f.red());

            assertTrue(view.failureDisplayed.await(5, TimeUnit.SECONDS));
            assertEquals(List.of("RED", "BLUE"), view.result.getRankedPlayerNames());
            assertEquals(1, history.attempts.get());
            assertFalse(history.calledOnEdt);
            assertCompleted(f, List.of(f.red(), f.blue()));
        }
    }

    private static void attachHistory(Fixture f, HistorySpy history) {
        edt(() -> {
            f.controller.setGameHistoryRepository(history);
            return null;
        });
    }

    private static Token leaveFirstToken(Fixture f, Player player) {
        f.arrange(() -> player.getTokens().subList(1, 4).forEach(Token::finish));
        return player.getTokens().getFirst();
    }

    private static void finishOnHomeSquare(Fixture f, Player player) {
        Token last = leaveFirstToken(f, player);
        f.home(last, 4);
        f.roll(1, null);
        f.select(last);
        f.acknowledge();
        assertTrue(last.isFinished());
    }

    private static void assertCompleted(Fixture f, List<Player> ranking) {
        assertTrue(f.game().isFinished());
        assertEquals(TurnPhase.GAME_FINISHED, f.phase());
        assertEquals(ranking, f.game().getFinalRanking());
        assertFalse(f.game().getTurnManager().canRoll());
        assertNull(f.game().getCurrentRoll());
        assertTrue(f.landings.getPendingEvent().isEmpty());
    }

    private static final class HistorySpy implements GameHistoryRepository {
        private final boolean fail;
        private final AtomicInteger attempts = new AtomicInteger();
        private final CountDownLatch appended = new CountDownLatch(1);
        private boolean calledOnEdt;
        private GameResult result;

        private HistorySpy(boolean fail) {
            this.fail = fail;
        }

        @Override public List<GameResult> loadAll() {
            return List.of();
        }

        @Override public void append(GameResult result) {
            this.result = result;
            calledOnEdt = SwingUtilities.isEventDispatchThread();
            attempts.incrementAndGet();
            appended.countDown();
            if (fail) {
                throw new StorageException("Fixture storage failure");
            }
        }
    }

    private static final class ResultViewSpy extends GameView {
        private static final long serialVersionUID = 1L;
        private final CountDownLatch failureDisplayed = new CountDownLatch(1);
        private GameResult result;

        @Override public void showGameResult(GameResult result) {
            this.result = result;
        }

        @Override public void showSaveError(String message) {
            assertTrue(SwingUtilities.isEventDispatchThread());
            assertNotNull(result, "Result must be presented before the error");
            failureDisplayed.countDown();
        }
    }
}
