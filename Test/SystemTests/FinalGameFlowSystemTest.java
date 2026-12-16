package SystemTests;

import static org.junit.jupiter.api.Assertions.*;
import static SystemTests.SystemTestSupport.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
            var terminal = new AtomicReference<LandingResolution>();
            edt(() -> {
                f.controller.setStateChangedAction(() -> {
                    Game game = f.controller.getGame();
                    if (game != null) {
                        f.landings.getCurrentResolution(game)
                                .filter(result -> result.getStatus() == LandingStatus.NO_EVENT
                                        || result.getStatus() == LandingStatus.CHAIN_COMPLETED)
                                .ifPresent(terminal::set);
                        f.publisher.publish(game);
                    }
                });
                return null;
            });
            f.start();
            finishOnHomeSquare(f, f.red());
            assertCompleted(f, List.of(f.red(), f.blue()));

            LandingResolution completed = terminal.get();
            assertNotNull(completed, "Capture the actual completion resolution");
            edt(() -> {
                f.controller.handleLandingResolution(completed);
                f.controller.handleLandingResolution(completed);
                return null;
            });

            assertTrue(history.appended.await(5, TimeUnit.SECONDS));
            assertFalse(history.duplicateAppend.await(250, TimeUnit.MILLISECONDS));
            assertEquals(1, history.attempts.get());
            assertFalse(history.calledOnEdt);
            assertEquals(List.of("RED", "BLUE"), history.result.getRankedPlayerNames());
            assertEquals(f.game().getGameId(), history.result.getGameId());
            f.assertHealthy();
        }
    }

    @Test
    void identicalNamesUseRankedColorsOnScreenAndOriginalNamesInHistory(@TempDir Path directory)
            throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            Path csv = directory.resolve("Game.csv");
            var history = new CsvGameHistoryRepository(csv, ZoneOffset.UTC);
            ResultViewSpy view = attachResultView(f);
            edt(() -> {
                f.controller.setGameHistoryRepository(history);
                f.controller.startGame(new GameSettings(List.of(
                        new PlayerConfig("Dana", PlayerColor.RED),
                        new PlayerConfig("Dana", PlayerColor.BLUE)), Difficulty.EASY));
                return null;
            });

            f.roll(1, null);
            assertSame(f.blue(), f.game().getCurrentPlayer());
            finishOnHomeSquare(f, f.blue());

            assertCompleted(f, List.of(f.blue(), f.red()));
            assertTrue(f.messages().contains("Winner: Dana (BLUE)\n\nFinal ranking:\n"
                    + "1. Dana (BLUE)\n2. Dana (RED)\n"));
            assertTrue(view.successDisplayed.await(5, TimeUnit.SECONDS));
            assertEquals(List.of("Dana", "Dana"), history.loadAll().getFirst().getRankedPlayerNames());
            List<String> rows = Files.readAllLines(csv);
            assertEquals(2, rows.size());
            List<String> fields = List.of(rows.get(1).split(",", -1));
            assertEquals(8, fields.size());
            assertEquals(List.of("Dana", "Dana", "N/A", "N/A"), fields.subList(3, 7));
            f.assertHealthy();
        }
    }

    @Test
    void generatedColorSuffixCannotHideTheWinnerBehindAnIdenticalLabel(@TempDir Path directory)
            throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            Path csv = directory.resolve("Game.csv");
            var history = new CsvGameHistoryRepository(csv, ZoneOffset.UTC);
            ResultViewSpy view = attachResultView(f);
            edt(() -> {
                f.controller.setGameHistoryRepository(history);
                f.controller.startGame(new GameSettings(List.of(
                        new PlayerConfig("Dana", PlayerColor.RED),
                        new PlayerConfig("Dana", PlayerColor.BLUE),
                        new PlayerConfig("Dana (BLUE)", PlayerColor.GREEN)), Difficulty.EASY));
                return null;
            });
            Player green = f.game().getPlayers().get(2);

            f.roll(1, null); // RED passes, then BLUE finishes first.
            assertSame(f.blue(), f.game().getCurrentPlayer());
            finishOnHomeSquare(f, f.blue());
            assertSame(green, f.game().getCurrentPlayer());
            f.roll(1, null);
            assertSame(f.red(), f.game().getCurrentPlayer());
            finishOnHomeSquare(f, f.red());

            assertCompleted(f, List.of(f.blue(), f.red(), green));
            assertTrue(view.successDisplayed.await(5, TimeUnit.SECONDS));
            String summary = f.messages();
            assertTrue(summary.contains("Winner: BLUE: Dana\n\nFinal ranking:\n"
                    + "1. BLUE: Dana\n2. RED: Dana\n3. GREEN: Dana (BLUE)\n"), summary);
            List<String> originalNames = List.of("Dana", "Dana", "Dana (BLUE)");
            assertEquals(originalNames, history.loadAll().getFirst().getRankedPlayerNames());
            List<String> rows = Files.readAllLines(csv);
            assertEquals(2, rows.size());
            List<String> fields = List.of(rows.get(1).split(",", -1));
            assertEquals(8, fields.size());
            assertEquals(originalNames, fields.subList(3, 6));
            f.assertHealthy();
        }
    }

    @Test
    void directFinishSurpriseAppliesOnlyAfterNoticeAcknowledgement() {
        try (Fixture f = new Fixture(Difficulty.MEDIUM, eventBoard(Difficulty.MEDIUM, Difficulty.EASY))) {
            f.start();
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 48);
            f.surprise(0);
            f.roll(1, 2);
            f.select(last);

            assertFalse(last.isFinished());
            assertNull(f.game().getEndTime());
            f.assertPosition(last, 49);
            assertTrue(f.eventText().contains("directly to finish"));
            f.acknowledge();

            assertTrue(last.isFinished());
            assertCompleted(f, List.of(f.red(), f.blue()));
            assertNotNull(f.game().getEndTime());
            f.assertHealthy();
        }
    }

    @Test
    void questionThenDirectFinishEndsGameAndAppendsOnce() throws Exception {
        Difficulty level = Difficulty.MEDIUM;
        Board board = eventBoard(level, Difficulty.EASY);
        board = swap(board, pos(level, 49), pos(level, 45));

        try (Fixture f = new Fixture(level, board)) {
            HistorySpy history = new HistorySpy(false);
            attachHistory(f, history);
            var terminal = new AtomicReference<LandingResolution>();
            edt(() -> {
                f.controller.setStateChangedAction(() -> {
                    Game game = f.controller.getGame();
                    if (game != null) {
                        f.landings.getCurrentResolution(game)
                                .filter(result -> result.getStatus() == LandingStatus.CHAIN_COMPLETED)
                                .ifPresent(terminal::set);
                        f.publisher.publish(game);
                    }
                });
                return null;
            });
            f.start();
            Token last = leaveFirstToken(f, f.red());
            f.common(last, 43);
            f.surprise(0);
            f.roll(1, 2);
            f.select(last);

            assertTrue(f.hasQuestion());
            f.assertPosition(last, 44);
            f.click("B");
            f.assertPosition(last, 45);
            f.click("Continue");

            assertTrue(f.eventText().contains("directly to finish"));
            assertFalse(last.isFinished());
            assertNull(f.game().getEndTime());
            assertEquals(0, history.attempts.get());
            f.acknowledge();

            assertTrue(last.isFinished());
            assertCompleted(f, List.of(f.red(), f.blue()));
            assertNotNull(f.game().getEndTime());
            LandingResolution completed = terminal.get();
            assertNotNull(completed, "Capture the actual completion resolution");
            edt(() -> {
                f.controller.handleLandingResolution(completed);
                return null;
            });

            assertTrue(history.appended.await(5, TimeUnit.SECONDS));
            assertFalse(history.duplicateAppend.await(250, TimeUnit.MILLISECONDS));
            assertEquals(1, history.attempts.get());
            assertEquals(f.game().getGameId(), history.result.getGameId());
            assertEquals(level, history.result.getDifficulty());
            assertEquals(List.of("RED", "BLUE"), history.result.getRankedPlayerNames());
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
    void exitDuringTerminalPublicationPreservesAndSavesCompletedGame() throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            HistorySpy history = new HistorySpy(false);
            attachHistory(f, history);
            ResultViewSpy view = attachResultView(f);
            AtomicBoolean attemptedExit = new AtomicBoolean();
            edt(() -> {
                f.controller.setStateChangedAction(() -> {
                    Game game = f.controller.getGame();
                    if (game != null && game.isFinished()
                            && attemptedExit.compareAndSet(false, true)) {
                        assertTrue(game.getTurnManager().isGameFinished());
                        assertFalse(f.controller.tryAbandonGame());
                        assertSame(game, f.controller.getGame());
                        // SwingWorker.done cannot execute before this EDT callback returns.
                        assertFalse(f.controller.tryAbandonGame());
                        assertSame(game, f.controller.getGame());
                    }
                    if (game != null) {
                        f.publisher.publish(game);
                    }
                });
                return null;
            });
            f.start();
            finishOnHomeSquare(f, f.red());

            assertTrue(attemptedExit.get());
            assertCompleted(f, List.of(f.red(), f.blue()));
            assertTrue(view.successDisplayed.await(5, TimeUnit.SECONDS));
            assertEquals(1, history.attempts.get());
            assertTrue(edt(f.controller::tryAbandonGame));
            assertNull(f.game());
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
            attachHistory(f, history);
            ResultViewSpy view = attachResultView(f);
            f.start();
            finishOnHomeSquare(f, f.red());

            assertTrue(view.failureDisplayed.await(5, TimeUnit.SECONDS));
            assertEquals(List.of("RED", "BLUE"), view.result.getRankedPlayerNames());
            assertEquals(1, history.attempts.get());
            assertFalse(history.calledOnEdt);
            assertCompleted(f, List.of(f.red(), f.blue()));
        }
    }

    @Test
    void uncertainSaveDoesNotDuplicateCompletedGame(@TempDir Path directory) throws Exception {
        try (Fixture f = new Fixture(Difficulty.EASY)) {
            var csv = new CsvGameHistoryRepository(directory.resolve("Game.csv"), ZoneOffset.UTC);
            var appendAttempts = new AtomicInteger();
            var terminal = new AtomicReference<LandingResolution>();
            ResultViewSpy view = attachResultView(f);
            edt(() -> {
                f.controller.setGameHistoryRepository(new GameHistoryRepository() {
                    @Override public void append(GameResult result) {
                        appendAttempts.incrementAndGet();
                        csv.append(result);
                        throw new StorageException("Save acknowledgement lost after writing history");
                    }

                    @Override public List<GameResult> loadAll() {
                        return csv.loadAll();
                    }
                });
                f.controller.setStateChangedAction(() -> {
                    Game game = f.controller.getGame();
                    if (game != null) {
                        f.landings.getCurrentResolution(game)
                                .filter(result -> result.getStatus() == LandingStatus.NO_EVENT
                                        || result.getStatus() == LandingStatus.CHAIN_COMPLETED)
                                .ifPresent(terminal::set);
                        f.publisher.publish(game);
                    }
                });
                return null;
            });
            f.start();
            finishOnHomeSquare(f, f.red());

            assertCompleted(f, List.of(f.red(), f.blue()));
            assertTrue(view.failureDisplayed.await(5, TimeUnit.SECONDS),
                    "Wait for the original save to finish and report its error on the EDT");
            assertTrue(edt(view::isResultDisplayed));
            assertTrue(f.messages().contains("1. RED\n2. BLUE\n"));
            assertTrue(f.labels().stream().anyMatch(s -> s != null && s.startsWith("Result not saved:")));
            assertEquals(1, appendAttempts.get());

            LandingResolution completed = terminal.get();
            assertNotNull(completed, "Replay the resolution that finished this game");
            edt(() -> {
                f.controller.handleLandingResolution(completed);
                // A new save would enter the pending state before its completion can run on the EDT.
                assertFalse(view.isSavePending(), "Replaying completion must not start another save");
                assertTrue(f.controller.tryAbandonGame(), "The completed game must remain safe to leave");
                return null;
            });

            assertNull(f.game());
            assertEquals(1, appendAttempts.get());
            List<GameResult> saved = csv.loadAll();
            assertEquals(1, saved.size());
            assertEquals(view.result.getGameId(), saved.getFirst().getGameId());
            assertEquals(view.result.getRankedPlayerNames(), saved.getFirst().getRankedPlayerNames());
            f.assertHealthy();
        }
    }

    private static ResultViewSpy attachResultView(Fixture f) {
        return edt(() -> {
            ResultViewSpy view = new ResultViewSpy();
            f.publisher.removeListener(f.view.getBoardView());
            f.publisher.removeListener(f.view);
            f.view = view;
            f.publisher.addListener(view.getBoardView());
            f.publisher.addListener(view);
            f.controller.setGameView(view);
            return view;
        });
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
        private final CountDownLatch duplicateAppend = new CountDownLatch(1);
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
            if (attempts.incrementAndGet() > 1) {
                duplicateAppend.countDown();
            }
            appended.countDown();
            if (fail) {
                throw new StorageException("Fixture storage failure");
            }
        }
    }

    private static final class ResultViewSpy extends GameView {
        private static final long serialVersionUID = 1L;
        private final CountDownLatch successDisplayed = new CountDownLatch(1);
        private final CountDownLatch failureDisplayed = new CountDownLatch(1);
        private GameResult result;

        @Override public void showGameResult(GameResult result, List<PlayerColor> rankedColors) {
            super.showGameResult(result, rankedColors);
            this.result = result;
        }

        @Override public void showSaveSuccess() {
            assertTrue(SwingUtilities.isEventDispatchThread());
            assertNotNull(result, "Result must be presented before confirming the save");
            super.showSaveSuccess();
            successDisplayed.countDown();
        }

        @Override public void showSaveError(String message) {
            assertTrue(SwingUtilities.isEventDispatchThread());
            assertNotNull(result, "Result must be presented before the error");
            super.showSaveError(message);
            failureDisplayed.countDown();
        }
    }
}
