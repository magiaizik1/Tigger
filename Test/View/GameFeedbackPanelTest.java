package View;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import javax.swing.*;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class GameFeedbackPanelTest {
    private static final UUID GAME = new UUID(0, 10);
    private static final List<PlayerColor> COLORS = List.of(PlayerColor.RED, PlayerColor.BLUE, PlayerColor.GREEN, PlayerColor.YELLOW);
    @Test void botOnlyReportRemainsUnavailableBeforeAndAfterSaveIncludingStaleHandler() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new GameFeedbackPanel();
            AtomicInteger calls = new AtomicInteger();
            panel.setReportAction(calls::incrementAndGet);
            JButton report = button(panel, "Learning report");
            // Start with a valid human session and retain the original listener.
            panel.render(snapshot(GAME, 1, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            assertTrue(report.isEnabled());
            report.doClick(0);
            assertEquals(1, calls.get());
            var oldHandler = report.getActionListeners()[0];
            UUID bots = new UUID(0, 50);
            panel.render(withHumans(snapshot(bots, 1, 3, TurnPhase.WAITING_FOR_ROLL, false, false), 0), List.of());
            assertFalse(report.isEnabled());
            oldHandler.actionPerformed(new java.awt.event.ActionEvent(report, 0, "stale"));
            assertEquals(1, calls.get());
            panel.render(withHumans(snapshot(bots, 2, 3, TurnPhase.GAME_FINISHED, false, false), 0), List.of());
            panel.showSavePending(bots, 2);
            assertFalse(report.isEnabled());
            panel.showSaveError(bots, 2, "disk error");
            assertFalse(report.isEnabled());
            panel.showSaveSuccess(bots, 2);
            assertFalse(report.isEnabled());
            // Even manually changing the Swing flag cannot bypass the current session guard.
            report.setEnabled(true);
            oldHandler.actionPerformed(new java.awt.event.ActionEvent(report, 0, "stale"));
            assertEquals(1, calls.get());
        });
    }

    @Test void mixedGameReportRequiresCurrentConfirmedTerminalSaveAndRemainsAccessible() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new GameFeedbackPanel();
            AtomicInteger calls = new AtomicInteger();
            panel.setReportAction(calls::incrementAndGet);
            var report = button(panel, "Learning report");
            panel.render(withHumans(snapshot(GAME, 3, 4, TurnPhase.WAITING_FOR_ROLL, false, false), 1), List.of());
            assertTrue(report.isEnabled());
            panel.render(withHumans(snapshot(GAME, 4, 4, TurnPhase.GAME_FINISHED, false, false), 1), List.of());
            panel.showSavePending(GAME, 4);
            panel.showSaveSuccess(GAME, 3); // delayed acknowledgement, not this version
            assertFalse(report.isEnabled());
            panel.showSaveError(GAME, 4, "retry");
            assertFalse(report.isEnabled());
            panel.showSaveSuccess(GAME, 4);
            panel.setAccessProfile(new AccessProfile(200, 100, AccessProfile.ColorMode.MONOCHROME,
                    true, false, false, true, true, AccessProfile.TimingMode.STANDARD));
            assertTrue(report.isEnabled());
            assertTrue(report.isFocusable());
            report.doClick(0);
            assertEquals(1, calls.get());
        });
    }

    private static GameSnapshot withHumans(GameSnapshot frame, int humans) {
        List<PlayerDto> players = new ArrayList<>();
        for (int i = 0; i < frame.players().size(); i++) {
            PlayerDto player = frame.players().get(i);
            players.add(new PlayerDto(player.profileId(), player.name(), player.color(),
                    i < humans ? PlayerKind.HUMAN : PlayerKind.BOT,
                    player.avatarId(), player.tokenStyle(), player.finishedTokens()));
        }
        return new GameSnapshot(frame.gameId(), frame.version(), frame.difficulty(), players,
                frame.cells(), frame.tokens(), frame.activePlayer(), frame.phase(), frame.roll(),
                frame.legalMoves(), frame.allowedCommands(), frame.pending(), frame.lastAnswer(),
                frame.lastAnswerEventId(), frame.ranking(), frame.paused(), frame.abandoned(),
                frame.elapsedMillis(), frame.notice(), frame.startedAt(), frame.lastRoll(), frame.saveStatus());
    }

    @Test void podiumRespectsRecordedOrderAndSkipsIncompleteOrAbandonedResults() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int count = 2; count <= 4; count++) {
                var panel = new GameFeedbackPanel();
                var frame = snapshot(GAME, VERSION, count, TurnPhase.GAME_FINISHED, false, false);
                var order = frame.ranking().reversed();
                panel.render(presentation(frame, order, null, 12000, null), List.of());
                panel.setAccessProfile(new AccessProfile(200, 100, AccessProfile.ColorMode.MONOCHROME,
                        true, false, false, true, true, AccessProfile.TimingMode.STANDARD));
                var podium = all(panel).stream().filter(c -> "Victory podium".equals(c.getName()))
                        .map(Container.class::cast).findFirst().orElseThrow();
                assertEquals(Math.min(count, 3), podium.getComponentCount());
                for (int i = 0; i < count; i++) {
                    String name = "Alex (" + order.get(i) + ")";
                    assertTrue(labels(panel).contains((i + 1) + ". " + name));
                    if (i < 3) assertTrue(labels(podium).contains("Place " + (i + 1) + " · " + name));
                }
                panel.clearSession();
                panel.render(presentation(frame, List.of(PlayerColor.BLUE), null, 0, null), List.of());
                assertFalse(labels(panel).stream().anyMatch(t -> t.contains("Winner:")));
                assertFalse(all(panel).stream().anyMatch(c -> "Victory podium".equals(c.getName())));
                panel.clearSession();
                panel.render(snapshot(GAME, VERSION, count, TurnPhase.GAME_FINISHED, false, true), List.of());
                assertFalse(labels(panel).stream().anyMatch(t -> t.contains("Winner:")));
            }
        });
    }

    @Test void resultActionsAndBackgroundFollowHighContrastAndRestoreTheme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            bindActions(panel);
            panel.render(snapshot(GAME, VERSION, 4, TurnPhase.GAME_FINISHED, false, false), List.of());
            panel.showSaveSuccess(GAME, VERSION);
            var actions = List.of(button(panel, "Replay"), button(panel, "Learning report"), button(panel, "Return"));
            var normalBackground = actions.stream().map(Component::getBackground).toList();
            var normalForeground = actions.stream().map(Component::getForeground).toList();
            var scroll = all(panel).stream().filter(JScrollPane.class::isInstance)
                    .map(JScrollPane.class::cast).findFirst().orElseThrow();
            var normalPanel = panel.getBackground();
            panel.setAccessProfile(new AccessProfile(200, 100, AccessProfile.ColorMode.MONOCHROME,
                    true, false, false, true, true, AccessProfile.TimingMode.STANDARD));
            assertEquals(Color.BLACK, panel.getBackground());
            assertEquals(Color.BLACK, scroll.getViewport().getBackground());
            for (JButton action : actions) {
                assertEquals(Color.BLACK, action.getBackground(), action.getText());
                assertEquals(Color.WHITE, action.getForeground(), action.getText());
                assertTrue(action.isEnabled());
                assertTrue(action.isFocusable());
                // Inspect the actual shared border's contrast on a painted image.
                var image = new java.awt.image.BufferedImage(300, 80, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                var graphics = image.createGraphics();
                try { action.getBorder().paintBorder(action, graphics, 0, 0, 300, 80); }
                finally { graphics.dispose(); }
                assertEquals(Color.WHITE.getRGB(), image.getRGB(150, 0), action.getText());
            }
            panel.setAccessProfile(AccessProfile.defaults());
            assertEquals(normalPanel, panel.getBackground());
            assertEquals(normalPanel, scroll.getViewport().getBackground());
            assertEquals(normalBackground, actions.stream().map(Component::getBackground).toList());
            assertEquals(normalForeground, actions.stream().map(Component::getForeground).toList());
            for (JButton action : actions) assertTrue(action.isEnabled());
        });
    }

    @Test void enlargedLongNamesWrapAt1024By768AndKeepAllActionsReachable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            bindActions(panel);
            List<PlayerDto> players = new ArrayList<>();
            // Exercise both word wrapping and an unbroken player name.
            for (int i = 0; i < 4; i++) {
                String name = i % 2 == 0 ? "Very long player name ".repeat(5).strip()
                        : "LongUnbrokenPlayerName".repeat(5);
                players.add(new PlayerDto(new UUID(0, i + 1), name, COLORS.get(i),
                        PlayerKind.HUMAN, "tiger", "s", 4));
            }
            var frame = new GameSnapshot(GAME, VERSION, Difficulty.HARD, players, List.of(), List.of(),
                    null, TurnPhase.GAME_FINISHED, null, List.of(), Set.of(), null, null, null,
                    COLORS, false, false, 3661000, null, Instant.EPOCH);
            panel.setAccessProfile(new AccessProfile(200, 100, AccessProfile.ColorMode.STANDARD,
                    false, false, false, true, true, AccessProfile.TimingMode.STANDARD));
            panel.render(frame, List.of());
            panel.showSaveSuccess(GAME, VERSION);
            panel.setSize(1024, 768);
            for (int i = 0; i < 4; i++) layoutTree(panel);
            var scroll = all(panel).stream().filter(JScrollPane.class::isInstance)
                    .map(JScrollPane.class::cast).findFirst().orElseThrow();
            var viewport = scroll.getViewport();
            assertEquals(viewport.getExtentSize().width, viewport.getViewSize().width,
                    "results must track the viewport width rather than requiring horizontal scrolling");
            assertFalse(scroll.getHorizontalScrollBar().isVisible());
            for (int i = 0; i < 4; i++) {
                String name = players.get(i).name() + " (" + COLORS.get(i) + ")";
                JLabel row = label(panel, (i + 1) + ". " + name);
                assertTrue(row.getHeight() > row.getFontMetrics(row.getFont()).getHeight()
                        + row.getInsets().top + row.getInsets().bottom, "long ranking must wrap");
                assertTrue(row.getWidth() <= viewport.getExtentSize().width);
                if (i < 3) {
                    JLabel step = label(panel, "Place " + (i + 1) + " · " + name);
                    assertNotNull(step.getIcon());
                    assertTrue(step.getWidth() <= viewport.getExtentSize().width);
                    assertTrue(step.getHeight() >= step.getPreferredSize().height, "podium text must not be clipped");
                }
            }
            JLabel heading = label(panel, "Congratulations! Winner: " + players.getFirst().name() + " (RED)");
            assertTrue(heading.getHeight() > heading.getFontMetrics(heading.getFont()).getHeight());
            var view = (JComponent) viewport.getView();
            for (String text : List.of("Replay", "Learning report", "Return")) {
                JButton action = button(panel, text);
                assertTrue(action.isEnabled());
                var bounds = SwingUtilities.convertRectangle(action.getParent(), action.getBounds(), view);
                assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= viewport.getExtentSize().width);
                assertTrue(bounds.y >= 0 && bounds.y + bounds.height <= view.getHeight());
                view.scrollRectToVisible(bounds);
                assertTrue(viewport.getViewRect().contains(bounds), "action reachable by vertical scrolling: " + text);
            }
        });
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents())
            if (child instanceof Container nested) layoutTree(nested);
    }

    @Test void rankingsForTwoThroughFourKeepDuplicateNamesDistinct() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int count = 2; count <= 4; count++) {
                GameFeedbackPanel p = new GameFeedbackPanel();
                p.render(snapshot(GAME, 1, count, TurnPhase.GAME_FINISHED, false, false), List.of());
                List<String> labels = labels(p);
                assertTrue(labels.stream().anyMatch(s -> s.contains("Winner: Alex (RED)")));
                for (int i = 0; i < count; i++) assertTrue(labels.contains((i + 1) + ". Alex (" + COLORS.get(i) + ")"));
                assertTrue(labels.stream().anyMatch(s -> s.contains("01:01:01")));
            }
        });
    }

    @Test void replayWaitsForStorageSuccessAndFailureIsShown() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            AtomicInteger calls = new AtomicInteger();
            p.setReplayAction(calls::incrementAndGet);
            p.render(snapshot(GAME, 1, 2, TurnPhase.GAME_FINISHED, false, false), List.of());
            assertFalse(button(p, "Replay").isEnabled());
            p.showSavePending(GAME, 1);
            assertFalse(button(p, "Replay").isEnabled());
            p.showSaveError(GAME, 1, "disk unavailable");
            assertTrue(labels(p).contains("Game not saved: disk unavailable"));
            assertFalse(button(p, "Replay").isEnabled());
            p.showSaveSuccess(GAME, 1);
            button(p, "Replay").doClick(0);
            assertEquals(1, calls.get());
        });
    }

    @Test void intermediateSaveDoesNotEnableReplayForAnUnsavedTerminalVersion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean abandoned : List.of(false, true)) {
                GameFeedbackPanel panel = new GameFeedbackPanel();
                panel.setReplayAction(() -> {});
                panel.render(snapshot(GAME, 10, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
                panel.showSaveSuccess(GAME, 10);
                assertTrue(labels(panel).contains("Game saved."));
                panel.render(snapshot(GAME, 20, 2,
                        abandoned ? TurnPhase.RESOLVING : TurnPhase.GAME_FINISHED, false, abandoned), List.of());
                assertFalse(labels(panel).contains("Game saved."));
                assertFalse(button(panel, "Replay").isEnabled());
                panel.showSaveSuccess(GAME, 20);
                assertTrue(button(panel, "Replay").isEnabled());
            }
        });
    }

    @Test void lateCallbacksCannotConfirmOrOverwriteTheCurrentTerminalSave() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            panel.setReplayAction(() -> {});
            panel.render(snapshot(GAME, 10, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            panel.showSavePending(GAME, 10);
            panel.render(snapshot(GAME, 20, 2, TurnPhase.GAME_FINISHED, false, false), List.of());
            panel.showSavePending(GAME, 20);
            // Old success must not unlock Replay or clear a newer pending save.
            panel.showSaveSuccess(GAME, 10);
            panel.showSaveError(GAME, 10, "old error");
            panel.showSaveSuccess(GAME, 21);  // unexpected future callback
            assertTrue(labels(panel).contains("Saving game..."));
            assertFalse(button(panel, "Replay").isEnabled());

            panel.showSaveError(GAME, 20, "final error");
            assertTrue(labels(panel).contains("Game not saved: final error"));
            panel.showSavePending(GAME, 10);
            assertTrue(labels(panel).contains("Game not saved: final error"));
            panel.showSaveSuccess(GAME, 20);
            assertTrue(button(panel, "Replay").isEnabled());

            panel.showSaveError(GAME, 10, "late error");
            panel.showSavePending(GAME, 10);
            assertTrue(labels(panel).contains("Game saved."));
            assertTrue(button(panel, "Replay").isEnabled());
        });
    }

    @Test void sameVersionRefreshPreservesSaveConfirmationAndOlderSnapshotCannotClearIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            panel.setReplayAction(() -> {});
            var finalFrame = snapshot(GAME, 20, 2, TurnPhase.GAME_FINISHED, false, false);
            panel.render(finalFrame, List.of());
            panel.showSaveSuccess(GAME, 20);
            panel.render(finalFrame, List.of());
            panel.render(snapshot(GAME, 19, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            assertTrue(labels(panel).contains("Game saved."));
            assertTrue(button(panel, "Replay").isEnabled());
        });
    }

    @Test void oldGameSaveCallbackCannotChangeNewSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            p.setReplayAction(() -> {});
            p.render(snapshot(GAME, 1, 2, TurnPhase.GAME_FINISHED, false, false), List.of());
            p.render(snapshot(new UUID(0, 11), 0, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            p.showSaveSuccess(GAME, 1);
            assertFalse(labels(p).contains("Game saved."));
            assertFalse(button(p, "Replay").isEnabled());
        });
    }

    @Test void pauseAndAnswerFeedbackAreReadableWithoutAnimation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            p.setAccessProfile(new AccessProfile(200,100,AccessProfile.ColorMode.MONOCHROME,true,false,false,true,true,
                    AccessProfile.TimingMode.FLEXIBLE));
            p.render(snapshot(GAME, 1, 2, TurnPhase.WAITING_FOR_EVENT, true, false), List.of());
            assertTrue(labels(p).contains("Game paused"));
            GameEvent answer = new GameEvent(new UUID(0, 12), EventKind.ANSWERED, PlayerColor.RED, null, 3,
                    "Correct", new AnswerDto(3,0,0,true,1));
            p.render(snapshot(GAME, 2, 2, TurnPhase.WAITING_FOR_EVENT, false, false), List.of(answer));
            assertTrue(labels(p).contains("Correct answer! Well done!"));
        });
    }

    @Test void actionsAreReboundWithoutMultipleCallbacks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel p = new GameFeedbackPanel();
            AtomicInteger old = new AtomicInteger(), next = new AtomicInteger();
            p.setReportAction(old::incrementAndGet);
            p.setReportAction(next::incrementAndGet);
            p.render(snapshot(GAME, 1, 2, TurnPhase.WAITING_FOR_ROLL, false, false), List.of());
            button(p, "Learning report").doClick(0);
            assertEquals(0, old.get()); assertEquals(1, next.get());
        });
    }

    private static final UUID OTHER = new UUID(0, 11);
    private static final long VERSION = 20;
    private static final String FIRST_ERROR = "disk unavailable";
    private static final String SECOND_ERROR = "retry failed";

    private enum FrameCase {
        ACTIVE_ROLL(TurnPhase.WAITING_FOR_ROLL, false, false),
        ACTIVE_SELECTION(TurnPhase.WAITING_FOR_SELECTION, false, false),
        ACTIVE_RESOLVING(TurnPhase.RESOLVING, false, false),
        ACTIVE_EVENT(TurnPhase.WAITING_FOR_EVENT, false, false),
        PAUSED_ROLL(TurnPhase.WAITING_FOR_ROLL, true, false),
        PAUSED_SELECTION(TurnPhase.WAITING_FOR_SELECTION, true, false),
        PAUSED_RESOLVING(TurnPhase.RESOLVING, true, false),
        PAUSED_EVENT(TurnPhase.WAITING_FOR_EVENT, true, false),
        WON(TurnPhase.GAME_FINISHED, false, false),
        ABANDONED(TurnPhase.RESOLVING, false, true);

        final TurnPhase phase;
        final boolean paused;
        final boolean abandoned;
        FrameCase(TurnPhase phase, boolean paused, boolean abandoned) {
            this.phase = phase;
            this.paused = paused;
            this.abandoned = abandoned;
        }
        boolean terminal() { return phase == TurnPhase.GAME_FINISHED || abandoned; }
        GameSnapshot frame(UUID game, long version) {
            return snapshot(game, version, 2, phase, paused, abandoned);
        }
    }

    private enum Checkpoint { UNCONFIRMED, PENDING, FAILED, CONFIRMED }

    private static Stream<Arguments> saveTransitions() {
        return Arrays.stream(FrameCase.values()).flatMap(frame ->
                Arrays.stream(Checkpoint.values()).flatMap(initial ->
                        Stream.of(Checkpoint.PENDING, Checkpoint.FAILED, Checkpoint.CONFIRMED)
                                .map(next -> Arguments.of(frame, initial, next))));
    }

    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @MethodSource("saveTransitions")
    void allSaveTransitionsKeepReplayReportReturnAndRetryConsistent(
            FrameCase frame, Checkpoint initial, Checkpoint next) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            var actions = bindActions(panel);
            panel.render(frame.frame(GAME, VERSION), List.of());
            apply(panel, GAME, VERSION, initial, FIRST_ERROR);
            assertFeedback(panel, frame, initial, FIRST_ERROR, actions);

            // A callback can be repeated, fail again, or succeed immediately.
            // Confirmed is absorbing for that exact game and version.
            apply(panel, GAME, VERSION, next, SECOND_ERROR);
            Checkpoint expected = initial == Checkpoint.CONFIRMED ? initial : next;
            assertFeedback(panel, frame, expected, SECOND_ERROR, actions);
        });
    }

    private static Stream<Arguments> refreshCases() {
        return Stream.of(FrameCase.ACTIVE_ROLL, FrameCase.PAUSED_SELECTION, FrameCase.WON, FrameCase.ABANDONED)
                .flatMap(frame -> Arrays.stream(Checkpoint.values()).map(state -> Arguments.of(frame, state)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("refreshCases")
    void staleFutureForeignAndNullScopeCallbacksCannotChangeAnyCheckpoint(
            FrameCase kind, Checkpoint state) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            var actions = bindActions(panel);
            GameSnapshot frame = kind.frame(GAME, VERSION);
            panel.render(frame, List.of());
            apply(panel, GAME, VERSION, state, FIRST_ERROR);

            for (Checkpoint callback : List.of(Checkpoint.PENDING, Checkpoint.FAILED, Checkpoint.CONFIRMED)) {
                apply(panel, GAME, VERSION - 1, callback, SECOND_ERROR);
                apply(panel, GAME, VERSION + 1, callback, SECOND_ERROR);
                apply(panel, OTHER, VERSION, callback, SECOND_ERROR);
                apply(panel, null, VERSION, callback, SECOND_ERROR);
                assertFeedback(panel, kind, state, FIRST_ERROR, actions);
            }

            GameSnapshot refreshed = presentation(frame, frame.ranking(), frame.activePlayer(), 3662000, "Updated notice");
            panel.render(refreshed, List.of());
            assertTrue(labels(panel).contains("Active time: 01:01:02  •  HARD"));
            assertFeedback(panel, kind, state, FIRST_ERROR, actions);
            panel.render(FrameCase.ACTIVE_ROLL.frame(GAME, VERSION - 1), List.of());
            assertTrue(labels(panel).contains("Active time: 01:01:02  •  HARD"));
            assertFeedback(panel, kind, state, FIRST_ERROR, actions);
        });
    }

    @ParameterizedTest
    @MethodSource("refreshCases")
    void newerVersionAlwaysRequiresItsOwnEvidence(FrameCase nextFrame, Checkpoint previous) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            var actions = bindActions(panel);
            panel.render(FrameCase.ACTIVE_ROLL.frame(GAME, VERSION), List.of());
            apply(panel, GAME, VERSION, previous, FIRST_ERROR);
            panel.render(nextFrame.frame(GAME, VERSION + 1), List.of());
            assertFeedback(panel, nextFrame, Checkpoint.UNCONFIRMED, FIRST_ERROR, actions);
            for (Checkpoint oldCallback : List.of(Checkpoint.PENDING, Checkpoint.FAILED, Checkpoint.CONFIRMED)) {
                apply(panel, GAME, VERSION, oldCallback, SECOND_ERROR);
                assertFeedback(panel, nextFrame, Checkpoint.UNCONFIRMED, FIRST_ERROR, actions);
            }
            panel.showSavePending(GAME, VERSION + 1);
            assertFeedback(panel, nextFrame, Checkpoint.PENDING, FIRST_ERROR, actions);
            panel.showSaveError(GAME, VERSION + 1, FIRST_ERROR);
            assertFeedback(panel, nextFrame, Checkpoint.FAILED, FIRST_ERROR, actions);
            panel.showSavePending(GAME, VERSION + 1);
            assertFeedback(panel, nextFrame, Checkpoint.PENDING, FIRST_ERROR, actions);
            panel.showSaveSuccess(GAME, VERSION + 1);
            assertFeedback(panel, nextFrame, Checkpoint.CONFIRMED, FIRST_ERROR, actions);
        });
    }

    @Test void sameVersionCannotInventCompletionChangeRankingOrReopenTerminalGame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            var actions = bindActions(panel);
            panel.render(FrameCase.ACTIVE_ROLL.frame(GAME, VERSION), List.of());
            panel.showSaveSuccess(GAME, VERSION);
            panel.render(FrameCase.WON.frame(GAME, VERSION), List.of());
            panel.render(FrameCase.ABANDONED.frame(GAME, VERSION), List.of());
            assertFeedback(panel, FrameCase.ACTIVE_ROLL, Checkpoint.CONFIRMED, FIRST_ERROR, actions);
            assertTrue(labels(panel).contains("Turn: Alex (RED)"));

            var won = FrameCase.WON.frame(GAME, VERSION + 1);
            panel.render(won, List.of());
            panel.showSaveSuccess(GAME, VERSION + 1);
            List<String> ranked = labels(panel);
            panel.render(presentation(won, List.of(PlayerColor.BLUE, PlayerColor.RED), null, 0, null), List.of());
            panel.render(FrameCase.ACTIVE_ROLL.frame(GAME, VERSION + 1), List.of());
            panel.render(FrameCase.ABANDONED.frame(GAME, VERSION + 1), List.of());
            assertEquals(ranked, labels(panel));
            assertFeedback(panel, FrameCase.WON, Checkpoint.CONFIRMED, FIRST_ERROR, actions);

            GameFeedbackPanel abandoned = new GameFeedbackPanel();
            var otherActions = bindActions(abandoned);
            abandoned.render(FrameCase.ABANDONED.frame(GAME, VERSION), List.of());
            abandoned.showSaveSuccess(GAME, VERSION);
            abandoned.render(FrameCase.WON.frame(GAME, VERSION), List.of());
            abandoned.render(FrameCase.ACTIVE_ROLL.frame(GAME, VERSION), List.of());
            assertTrue(labels(abandoned).contains("Game ended — replay only"));
            assertFeedback(abandoned, FrameCase.ABANDONED, Checkpoint.CONFIRMED, FIRST_ERROR, otherActions);
        });
    }

    @Test void sessionReplacementAndClearDiscardOldEvidenceButAllowLegitimateResume() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (Checkpoint state : Checkpoint.values()) {
                GameFeedbackPanel panel = new GameFeedbackPanel();
                var actions = bindActions(panel);
                panel.render(FrameCase.WON.frame(GAME, VERSION), List.of());
                apply(panel, GAME, VERSION, state, FIRST_ERROR);
                panel.render(FrameCase.ABANDONED.frame(OTHER, VERSION), List.of());
                assertFeedback(panel, FrameCase.ABANDONED, Checkpoint.UNCONFIRMED, FIRST_ERROR, actions);
                panel.showSaveError(OTHER, VERSION, SECOND_ERROR);
                // A retired game is rejected even with a numerically newer version.
                panel.render(FrameCase.WON.frame(GAME, VERSION + 100), List.of());
                panel.showSaveSuccess(GAME, VERSION + 100);
                assertFeedback(panel, FrameCase.ABANDONED, Checkpoint.FAILED, SECOND_ERROR, actions);
                assertTrue(labels(panel).contains("Game ended — replay only"));

                panel.clearSession();
                panel.showSaveSuccess(OTHER, VERSION);
                panel.showSaveError(GAME, VERSION, FIRST_ERROR);
                assertTrue(labels(panel).contains("Waiting for game"));
                assertTrue(labels(panel).contains("Active time: 00:00"));
                assertFalse(labels(panel).stream().anyMatch(text -> text.contains("/4 tokens") || text.startsWith("1. ")));
                assertDisabledWithoutCallbacks(panel, actions);
                panel.render(FrameCase.WON.frame(GAME, VERSION), List.of());
                assertFeedback(panel, FrameCase.WON, Checkpoint.UNCONFIRMED, FIRST_ERROR, actions);
                panel.showSaveSuccess(GAME, VERSION);
                assertFeedback(panel, FrameCase.WON, Checkpoint.CONFIRMED, FIRST_ERROR, actions);
            }
        });
    }

    @Test void missingActionsAndRebindingNeverAllowDisabledOrDuplicateCallbacks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = new GameFeedbackPanel();
            var old = new ActionCalls();
            var next = new ActionCalls();
            panel.showSaveSuccess(GAME, VERSION); // Nothing is rendered yet.
            assertDisabledWithoutCallbacks(panel, old);
            panel.render(FrameCase.WON.frame(GAME, VERSION), List.of());
            panel.showSaveSuccess(GAME, VERSION);
            assertDisabledWithoutCallbacks(panel, old);

            panel.setReplayAction(old.replay()::incrementAndGet);
            panel.setReportAction(old.report()::incrementAndGet);
            panel.setReturnAction(old.back()::incrementAndGet);
            panel.setReplayAction(next.replay()::incrementAndGet);
            panel.setReportAction(next.report()::incrementAndGet);
            panel.setReturnAction(next.back()::incrementAndGet);
            assertFeedback(panel, FrameCase.WON, Checkpoint.CONFIRMED, FIRST_ERROR, next);
            assertEquals(0, old.replay().get() + old.report().get() + old.back().get());
            panel.setReplayAction(null);
            panel.setReportAction(null);
            panel.setReturnAction(null);
            assertDisabledWithoutCallbacks(panel, next);
            assertTrue(labels(panel).contains("Game saved."), "Removing a callback does not revoke durable evidence");
        });
    }

    @Test void workerThreadUpdatesAreQueuedInOrderAndRenderDefensivelyCopiesEvents() throws Exception {
        GameFeedbackPanel[] holder = new GameFeedbackPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            GameFeedbackPanel panel = holder[0] = new GameFeedbackPanel();
            var events = new ArrayList<GameEvent>();
            events.add(new GameEvent(new UUID(0, 99), EventKind.NOTICE, PlayerColor.RED, null, null,
                    "Notification from worker", null));
            // Hold the EDT while a worker submits calls. No sleeps or timing races:
            // render has copied the list before the worker clears it.
            CompletableFuture.runAsync(() -> {
                panel.render(FrameCase.ACTIVE_ROLL.frame(GAME, VERSION), events);
                events.clear();
                panel.showSavePending(GAME, VERSION);
            }).join();
        });
        SwingUtilities.invokeAndWait(() -> {
            var panel = holder[0];
            assertTrue(labels(panel).contains("Notification from worker"));
            assertTrue(labels(panel).contains("Saving game..."));
            var actions = bindActions(panel);
            CompletableFuture.runAsync(() -> {
                panel.render(FrameCase.WON.frame(GAME, VERSION + 1), List.of());
                panel.showSavePending(GAME, VERSION + 1);
                panel.showSaveSuccess(GAME, VERSION); // Late callback.
                panel.showSaveError(GAME, VERSION + 1, FIRST_ERROR);
                panel.showSavePending(GAME, VERSION + 1);
                panel.showSaveSuccess(GAME, VERSION + 1);
                panel.showSaveError(GAME, VERSION + 1, SECOND_ERROR);
            }).join();
            assertEquals(0, actions.replay().get());
        });
        SwingUtilities.invokeAndWait(() -> {
            var panel = holder[0];
            assertTrue(labels(panel).contains("Game saved."));
            assertTrue(button(panel, "Replay").isEnabled());
            CompletableFuture.runAsync(() -> {
                panel.clearSession();
                panel.showSaveSuccess(GAME, VERSION + 1);
            }).join();
        });
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(labels(holder[0]).contains("Waiting for game"));
            assertFalse(button(holder[0], "Replay").isEnabled());
        });
    }

    @Test void repeatedAccessibilityChangesRetainEvidenceAndDoNotCompoundFontScale() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new GameFeedbackPanel();
            var actions = bindActions(panel);
            panel.render(FrameCase.WON.frame(GAME, VERSION), List.of());
            panel.showSaveError(GAME, VERSION, FIRST_ERROR);
            for (int percent : new int[]{100, 125, 150, 175, 200, 125, 100}) {
                var access = new AccessProfile(percent, 100, AccessProfile.ColorMode.MONOCHROME,
                        true, false, false, true, true, AccessProfile.TimingMode.FLEXIBLE);
                panel.setAccessProfile(access);
                JLabel winner = label(panel, "Congratulations! Winner: Alex (RED)");
                JLabel saved = label(panel, "Game not saved: " + FIRST_ERROR);
                assertEquals(20f * percent / 100f, winner.getFont().getSize2D(), .01f);
                assertEquals(13f * percent / 100f, saved.getFont().getSize2D(), .01f);
                assertEquals(20f * percent / 100f, label(panel, "1. Alex (RED)").getFont().getSize2D(), .01f);
                assertEquals(15f * percent / 100f, label(panel, "2. Alex (BLUE)").getFont().getSize2D(), .01f);
                assertEquals(14f * percent / 100f, button(panel, "Retry save").getFont().getSize2D(), .01f);
                assertEquals(Color.WHITE, winner.getForeground());
                assertFeedback(panel, FrameCase.WON, Checkpoint.FAILED, FIRST_ERROR, actions);
            }
            panel.showSaveSuccess(GAME, VERSION);
            panel.setAccessProfile(AccessProfile.defaults());
            assertFeedback(panel, FrameCase.WON, Checkpoint.CONFIRMED, FIRST_ERROR, actions);
        });
    }

    @Test void feedbackPrioritizesTerminalAndPauseThenAnswerEventNoticeAndTurnWithoutInterpretingHtml() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new GameFeedbackPanel();
            var frame = FrameCase.ACTIVE_EVENT.frame(GAME, VERSION);
            var wrong = new GameEvent(new UUID(0, 91), EventKind.ANSWERED, PlayerColor.RED, null, 3,
                    "Wrong", new AnswerDto(3, 0, 1, false, -2));
            panel.render(frame, List.of(wrong));
            assertTrue(labels(panel).contains("Incorrect answer — keep learning."));
            var notice = new GameEvent(new UUID(0, 92), EventKind.NOTICE, PlayerColor.RED, null, null,
                    "<html>Do not interpret</html>", null);
            panel.render(frame, List.of(wrong, notice));
            JLabel text = label(panel, notice.message());
            assertEquals(Boolean.TRUE, text.getClientProperty("html.disable"));
            assertEquals(notice.message(), text.getToolTipText());
            var empty = new GameEvent(new UUID(0, 93), EventKind.NOTICE, PlayerColor.RED, null, null, "", null);
            panel.render(presentation(frame, List.of(), PlayerColor.RED, 0, "Board notice"), List.of(empty));
            assertTrue(labels(panel).contains("Board notice"));
            panel.render(frame, List.of(empty));
            assertTrue(labels(panel).contains("Turn: Alex (RED)"));
            panel.render(presentation(frame, List.of(), null, 0, null), List.of());
            assertTrue(labels(panel).contains("Waiting for game"));
            panel.render(FrameCase.PAUSED_EVENT.frame(GAME, VERSION), List.of(wrong));
            assertTrue(labels(panel).contains("Game paused"));
            panel.render(FrameCase.WON.frame(GAME, VERSION + 1), List.of(wrong));
            assertTrue(labels(panel).contains("Congratulations! Winner: Alex (RED)"));
        });
    }

    private record ActionCalls(AtomicInteger replay, AtomicInteger report, AtomicInteger back) {
        ActionCalls() { this(new AtomicInteger(), new AtomicInteger(), new AtomicInteger()); }
    }

    private static ActionCalls bindActions(GameFeedbackPanel panel) {
        var calls = new ActionCalls();
        panel.setReplayAction(calls.replay()::incrementAndGet);
        panel.setReportAction(calls.report()::incrementAndGet);
        panel.setReturnAction(calls.back()::incrementAndGet);
        return calls;
    }

    private static void apply(GameFeedbackPanel panel, UUID game, long version, Checkpoint state, String error) {
        switch (state) {
            case UNCONFIRMED -> { }
            case PENDING -> panel.showSavePending(game, version);
            case FAILED -> panel.showSaveError(game, version, error);
            case CONFIRMED -> panel.showSaveSuccess(game, version);
        }
    }

    private static void assertFeedback(GameFeedbackPanel panel, FrameCase frame, Checkpoint state,
                                       String error, ActionCalls calls) {
        boolean confirmed = state == Checkpoint.CONFIRMED;
        boolean retry = frame.terminal() && state == Checkpoint.FAILED;
        boolean canReplay = frame.terminal() && confirmed;
        boolean canReport = !frame.terminal() || confirmed;
        boolean canReturn = state != Checkpoint.PENDING && (!frame.terminal() || confirmed || retry);
        String expected = switch (state) {
            case UNCONFIRMED -> " ";
            case PENDING -> "Saving game...";
            case FAILED -> "Game not saved: " + error;
            case CONFIRMED -> "Game saved.";
        };
        JLabel saved = label(panel, expected);
        assertEquals(state == Checkpoint.UNCONFIRMED ? null : expected, saved.getToolTipText());
        // No second conflicting save status should be visible.
        assertEquals(state == Checkpoint.UNCONFIRMED ? 0 : 1, labels(panel).stream()
                .filter(value -> value != null && (value.equals("Game saved.") || value.equals("Saving game...")
                        || value.startsWith("Game not saved:"))).count());
        JButton replay = button(panel, "Replay");
        JButton report = button(panel, "Learning report");
        JButton back = button(panel, retry ? "Retry save" : "Return");
        assertEquals(retry ? "Retry saving this result before returning."
                : frame.terminal() && !confirmed ? "Wait for the final save to finish." : null,
                back.getToolTipText());
        assertClick(replay, canReplay, calls.replay());
        assertClick(report, canReport, calls.report());
        assertClick(back, canReturn, calls.back());
    }

    private static void assertDisabledWithoutCallbacks(GameFeedbackPanel panel, ActionCalls calls) {
        assertClick(button(panel, "Replay"), false, calls.replay());
        assertClick(button(panel, "Learning report"), false, calls.report());
        assertClick(button(panel, "Return"), false, calls.back());
    }

    private static void assertClick(JButton button, boolean expectedEnabled, AtomicInteger calls) {
        assertEquals(expectedEnabled, button.isEnabled(), button.getText());
        int before = calls.get();
        button.doClick(0);
        assertEquals(before + (expectedEnabled ? 1 : 0), calls.get(), "Unexpected callback: " + button.getText());
    }

    private static GameSnapshot presentation(GameSnapshot frame, List<PlayerColor> ranking,
                                             PlayerColor active, long elapsed, String notice) {
        return new GameSnapshot(frame.gameId(), frame.version(), frame.difficulty(), frame.players(),
                frame.cells(), frame.tokens(), active, frame.phase(), frame.roll(), frame.legalMoves(),
                frame.allowedCommands(), frame.pending(), frame.lastAnswer(), frame.lastAnswerEventId(),
                ranking, frame.paused(), frame.abandoned(), elapsed, notice, frame.startedAt(),
                frame.lastRoll(), frame.saveStatus());
    }

    private static JLabel label(Container root, String title) {
        return all(root).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast)
                .filter(label -> title.equals(label.getText())).findFirst().orElseThrow(
                        () -> new AssertionError("Missing label: " + title + "; actual: " + labels(root)));
    }

    private static GameSnapshot snapshot(UUID game, long version, int count, TurnPhase phase, boolean paused, boolean abandoned) {
        List<PlayerDto> players = new ArrayList<>();
        for (int i = 0; i < count; i++)
            players.add(new PlayerDto(new UUID(0, i+1), "Alex", COLORS.get(i), PlayerKind.HUMAN,"a","s",0));
        return new GameSnapshot(game, version, Difficulty.HARD, players,List.of(),List.of(),phase == TurnPhase.GAME_FINISHED || abandoned ? null : PlayerColor.RED,phase,
                null,List.of(),Set.of(),null,null,null,phase == TurnPhase.GAME_FINISHED ? COLORS.subList(0,count) : List.of(),
                paused,abandoned,3661000,null,Instant.EPOCH);
    }
    private static List<Component> all(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component c : root.getComponents()) { result.add(c); if (c instanceof Container n) result.addAll(all(n)); }
        return result;
    }
    private static List<String> labels(Container p) { return all(p).stream().filter(JLabel.class::isInstance)
            .map(JLabel.class::cast).map(JLabel::getText).toList(); }
    private static JButton button(Container p, String title) { return all(p).stream().filter(JButton.class::isInstance)
            .map(JButton.class::cast).filter(b -> title.equals(b.getText())).findFirst().orElseThrow(); }
}
