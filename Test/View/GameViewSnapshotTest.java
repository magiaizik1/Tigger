package View;

import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GameViewSnapshotTest {
    private static final UUID GAME = new UUID(0,1), OTHER = new UUID(0,2);
    private static final PlayerDto HUMAN = new PlayerDto(new UUID(0,3), "Ofri", PlayerColor.RED, PlayerKind.HUMAN,"a","s",0);
    private static final PlayerDto BOT = new PlayerDto(new UUID(0,4), "Bot", PlayerColor.BLUE, PlayerKind.BOT,"a","s",0);
    private static final RollDto ROLL = new RollDto(5,3,RollKind.SPECIAL,15,5);
    private static final BoardPosition DEST = new BoardPosition("route",1);
    private static final List<TokenDto> TOKENS = List.of(
            new TokenDto(21,PlayerColor.RED,TokenState.CASTLE,null,null,.2,.2),
            new TokenDto(22,PlayerColor.RED,TokenState.CASTLE,null,null,.3,.3));
    private static final List<MoveDto> MOVES = List.of(new MoveDto(22,List.of(DEST),DEST,TokenState.COMMON_PATH));

    @Test void rosterKeepsSnapshotOrderAndClearsTurnOnPause() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setSize(1024,768);
            view.doLayout();
            for (boolean paused : List.of(false,true)) {
                view.renderSnapshot(frame(GAME,paused ? 2 : 1,PlayerColor.BLUE,TurnPhase.WAITING_FOR_ROLL,
                        paused,Set.of(),null),List.of());
                var cards = all(view).stream().filter(c -> c instanceof JTextArea
                        && c.getName()!=null && c.getName().startsWith("player:")).map(JTextArea.class::cast).toList();
                assertEquals(List.of("player:RED","player:BLUE"),cards.stream().map(Component::getName).toList());
                assertTrue(cards.getFirst().getText().contains("Human"));
                assertTrue(cards.getLast().getText().contains("Bot"));
                assertTrue(cards.getLast().getText().contains("○○○○  0/4 finished"));
                assertEquals(!paused,cards.getLast().getText().contains("Current turn"));
                assertFalse(cards.getFirst().getText().contains("Current turn"));
            }
        });
    }

    @Test void renderUsesAuthoritativeRollClockAndTurnIdentity() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_SELECTION,false,
                    Set.of(CommandType.SELECT_TOKEN),ROLL,
                    evidence(1, Difficulty.HARD, CommandType.SPECIAL_ROLL, 5, 4)),List.of());
            assertTrue(visibleLabel(view,"Ofri's turn"));
            assertTrue(visibleLabel(view,"Time: 01:05"));
            assertTrue(visibleLabel(view,"Common path: 15"));
            assertTrue(visibleLabel(view,"Home path: 5"));
            assertTrue(visibleLabel(view,"Difficulty: HARD"));
        });
    }

    @Test void pauseResumeUseSeparateCallbacksAndGateGameInput() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            AtomicInteger pause = new AtomicInteger(), resume = new AtomicInteger(), roll = new AtomicInteger();
            view.setPauseAction(pause::incrementAndGet);
            view.setResumeAction(resume::incrementAndGet);
            view.setRollAction(roll::incrementAndGet);
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,
                    Set.of(CommandType.ROLL,CommandType.PAUSE),null),List.of());
            button(view,"Pause").doClick(0);
            assertEquals(1,pause.get()); assertFalse(button(view,"Resume").isEnabled());
            view.renderSnapshot(frame(GAME,2,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,true,
                    Set.of(CommandType.RESUME),null),List.of());
            assertFalse(button(view,"Pause").isEnabled());
            assertFalse(button(view,"ROLL DICE").isEnabled());
            button(view,"Resume").doClick(0);
            assertEquals(1,resume.get()); assertEquals(0,roll.get());
        });
    }

    @Test void humanCanRollButBotAndRemoteSeatCannot() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            AtomicInteger rolls = new AtomicInteger();
            view.setRollAction(rolls::incrementAndGet);
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,
                    Set.of(CommandType.ROLL),null),List.of());
            button(view,"ROLL DICE").doClick(0); assertEquals(1,rolls.get());
            view.setLocalInputEnabled(false);
            assertFalse(button(view,"ROLL DICE").isEnabled());
            view.setLocalInputEnabled(true);
            view.renderSnapshot(frame(GAME,2,PlayerColor.BLUE,TurnPhase.WAITING_FOR_ROLL,false,
                    Set.of(CommandType.ROLL),null),List.of());
            assertTrue(visibleLabel(view,"Bot (Computer)'s turn"));
            assertFalse(button(view,"ROLL DICE").isEnabled()); assertEquals(1,rolls.get());
        });
    }

    @Test void numberedTokenButtonsDispatchOnlyPermittedId() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            AtomicInteger chosen = new AtomicInteger(-1);
            view.setTokenSelectionAction(chosen::set);
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_SELECTION,false,
                    Set.of(CommandType.SELECT_TOKEN),ROLL),List.of());
            assertFalse(button(view,"1").isEnabled());
            assertTrue(button(view,"2").isEnabled());
            button(view,"2").doClick(0); assertEquals(22,chosen.get());
            view.renderSnapshot(frame(GAME,2,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,
                    Set.of(CommandType.ROLL),null),List.of());
            assertFalse(view.getBoardView().isEnabled());
            assertFalse(button(view,"2").isEnabled());
        });
    }

    @Test void accessibilityAndSaveActionsAreIndependentAndStatusIsScopedToGame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            AtomicInteger saved = new AtomicInteger(), access = new AtomicInteger();
            view.setSaveAction(saved::incrementAndGet); view.setAccessibilityAction(access::incrementAndGet);
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,Set.of(),null),List.of());
            button(view,"Save game").doClick(0); button(view,"Accessibility").doClick(0);
            assertEquals(1,saved.get()); assertEquals(1,access.get());
            view.showSavePending(GAME, 1); assertFalse(button(view,"Save game").isEnabled());
            view.showSaveSuccess(OTHER, 1); assertTrue(view.isSavePending());
            view.showSaveSuccess(GAME, 1); assertFalse(view.isSavePending());
            assertTrue(visibleLabel(view,"Game saved."));
        });
    }

    @Test void terminalRankingAndReplayAreSuppliedByFeedbackPanel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            AtomicInteger replay = new AtomicInteger();
            view.setReplayAction(replay::incrementAndGet);
            view.renderSnapshot(frame(GAME,2,PlayerColor.RED,TurnPhase.GAME_FINISHED,false,Set.of(),ROLL),List.of());
            assertTrue(view.isResultDisplayed());
            assertTrue(visibleLabel(view,"Congratulations! Winner: Ofri (RED)"));
            assertFalse(button(view,"Replay").isEnabled());
            view.showSaveSuccess(GAME, 2);
            button(view,"Replay").doClick(0); assertEquals(1,replay.get());
            view.renderSnapshot(frame(OTHER,0,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,Set.of(),null),List.of());
            assertFalse(view.isResultDisplayed());
            assertTrue(visibleLabel(view,"Ofri's turn"));
        });
    }

    @Test void intermediateSaveStatusIsClearedOnLaterVersionIncludingTerminalState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            view.setReplayAction(() -> {});
            view.renderSnapshot(frame(GAME, 10, PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL,
                    false, Set.of(), null), List.of());
            view.showSaveSuccess(GAME, 10);
            assertTrue(visibleLabel(view, "Game saved."));
            view.renderSnapshot(frame(GAME, 11, PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL,
                    false, Set.of(), null), List.of());
            assertFalse(visibleLabel(view, "Game saved."));
            view.renderSnapshot(frame(GAME, 20, PlayerColor.RED, TurnPhase.GAME_FINISHED,
                    false, Set.of(), ROLL), List.of());
            assertFalse(button(view, "Replay").isEnabled());
        });
    }

    @Test void versionedSaveCallbacksKeepGameplayAndFeedbackStatusInSync() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            view.setSaveAction(() -> {});
            view.setReplayAction(() -> {});
            view.renderSnapshot(frame(GAME, 10, PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL,
                    false, Set.of(), null), List.of());
            view.showSavePending(GAME, 10);
            assertTrue(view.isSavePending());
            view.renderSnapshot(frame(GAME, 11, PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL,
                    false, Set.of(), null), List.of());
            assertFalse(view.isSavePending());
            assertTrue(button(view, "Save game").isEnabled());
            view.showSavePending(GAME, 11);
            view.showSaveSuccess(GAME, 10);
            view.showSaveError(GAME, 10, "old error");
            assertTrue(view.isSavePending());
            assertTrue(visibleLabel(view, "Saving game..."));
            assertFalse(button(view, "Save game").isEnabled());

            view.renderSnapshot(frame(GAME, 20, PlayerColor.RED, TurnPhase.GAME_FINISHED,
                    false, Set.of(), ROLL), List.of());
            assertFalse(view.isSavePending());
            view.showSavePending(GAME, 20);
            view.showSaveSuccess(GAME, 11);
            view.showSaveSuccess(); // legacy MVC callback must not confirm a snapshot save
            assertTrue(view.isSavePending());
            assertFalse(button(view, "Replay").isEnabled());
            assertTrue(visibleLabel(view, "Saving game..."));

            view.showSaveSuccess(GAME, 20);
            assertTrue(button(view, "Replay").isEnabled());
            view.showSaveError(GAME, 11, "late error");
            view.showSavePending(GAME, 11);
            assertFalse(view.isSavePending());
            assertTrue(button(view, "Replay").isEnabled());
            assertTrue(visibleLabel(view, "Game saved."));
        });
    }

    @Test void reopeningSnapshotModeDoesNotReusePreviousDisplayedSaveStatus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            view.setReplayAction(() -> {});
            var finalFrame = frame(GAME, 20, PlayerColor.RED, TurnPhase.GAME_FINISHED, false, Set.of(), ROLL);
            view.renderSnapshot(finalFrame, List.of());
            view.showSaveSuccess(GAME, 20);
            assertTrue(button(view, "Replay").isEnabled());
            view.resetResultDisplay();
            view.renderSnapshot(finalFrame, List.of());
            assertFalse(visibleLabel(view, "Game saved."));
            assertFalse(button(view, "Replay").isEnabled());
        });
    }

    @Test void staleSnapshotCannotReviveDisabledInput() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            view.setRollAction(() -> {});
            view.renderSnapshot(frame(GAME,4,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,true,Set.of(CommandType.RESUME),null),List.of());
            view.renderSnapshot(frame(GAME,3,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,Set.of(CommandType.ROLL),null),List.of());
            assertFalse(button(view,"ROLL DICE").isEnabled());
            assertTrue(visibleLabel(view,"Game paused."));
        });
    }

    @Test void boardZoomIsScrollableAndReversibleWithoutCumulativeScaling() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,false,Set.of(),null),List.of());
            float size = button(view,"Accessibility").getFont().getSize2D();
            AccessProfile profile = profile().withTextPercent(200).withBoardPercent(200);
            view.setAccessProfile(profile); view.setAccessProfile(profile);
            assertEquals(size*2,button(view,"Accessibility").getFont().getSize2D());
            assertEquals(1280,view.getBoardView().getPreferredSize().width);
            assertInstanceOf(JViewport.class,view.getBoardView().getParent());
            view.setAccessProfile(profile());
            assertEquals(640,view.getBoardView().getPreferredSize().width);
            assertFalse(view.getBoardView().getParent() instanceof JViewport);
        });
    }

    @Test void lastRollWinsOverLegalRollEvenWhenTheTurnChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setAccessProfile(profile());
            LastRollDto first = evidence(1, Difficulty.HARD, CommandType.ROLL, 5, 3);
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_SELECTION,
                    false,Set.of(CommandType.SELECT_TOKEN),first.roll(),first),List.of(dice(first)));
            assertTrue(visibleLabel(view,"Regular die: 5"));
            assertTrue(visibleLabel(view,"UltraBoost: 3"));

            // No move: legal roll is cleared, and the active seat already changed.
            LastRollDto second = evidence(2, Difficulty.HARD, CommandType.ROLL, 1, 1);
            view.renderSnapshot(frame(GAME,2,PlayerColor.BLUE,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null,second),List.of(dice(second)));
            assertTrue(visibleLabel(view,"Regular die: 1"));
            assertTrue(visibleLabel(view,"Last roll: RED"));
            assertTrue(visibleLabel(view,"UltraBoost: 1"));
            assertTrue(visibleLabel(view,"Common path: 0"));
            assertFalse(visibleLabel(view,"Regular die: 5"));

            // Third consecutive six can likewise end the turn without a legal roll.
            LastRollDto third = evidence(3, Difficulty.HARD, CommandType.ROLL, 6, 5);
            view.renderSnapshot(frame(GAME,3,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null,third),List.of(dice(third)));
            assertTrue(visibleLabel(view,"Regular die: 6"));
            assertTrue(visibleLabel(view,"UltraBoost: 5"));
            // Pause and a duplicate notification do not lose the confirmed evidence.
            view.renderSnapshot(frame(GAME,4,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    true,Set.of(CommandType.RESUME),null,third),List.of(dice(third)));
            assertTrue(visibleLabel(view,"Regular die: 6"));
        });
    }

    @Test void restoredOpponentRollUsesOneDieAndMissingEvidenceClearsDisplay() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            LastRollDto opponent = evidence(5, Difficulty.EASY, CommandType.OPPONENT_ROLL, 3, null);
            view.renderSnapshot(frame(GAME,6,PlayerColor.RED,TurnPhase.WAITING_FOR_SELECTION,
                    false,Set.of(CommandType.SELECT_TOKEN),ROLL,opponent),List.of());
            assertTrue(visibleLabel(view,"Regular die: 3"));
            assertFalse(visibleLabel(view,"UltraBoost: 3"));
            assertFalse(visibleLabel(view,"Boost: 3"));
            assertTrue(visibleLabel(view,"Common path: 3"));
            assertTrue(visibleLabel(view,"Roll result"));

            // A frame with no trustworthy dice evidence must not infer from the legal roll.
            view.renderSnapshot(frame(GAME,7,PlayerColor.RED,TurnPhase.WAITING_FOR_SELECTION,
                    false,Set.of(CommandType.SELECT_TOKEN),ROLL),List.of());
            assertTrue(visibleLabel(view,"No roll yet"));
            assertTrue(visibleLabel(view,"Regular die: —"));
            view.renderSnapshot(frame(OTHER,0,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null),List.of());
            assertTrue(visibleLabel(view,"No roll yet"));
        });
    }

    @Test void equalDiceEventsAnimateOnceEachAndReplaySettlesImmediately() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            LastRollDto first = evidence(1, Difficulty.HARD, CommandType.ROLL, 4, 2);
            view.renderSnapshot(frame(GAME,0,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null),List.of());
            var firstFrame = frame(GAME,1,PlayerColor.BLUE,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null,first);
            view.renderSnapshot(firstFrame,List.of(dice(first)));
            assertTrue(visibleLabel(view,"Showing roll..."));
            view.setAccessProfile(profile()); // reduce motion settles the first event
            assertTrue(visibleLabel(view,"Roll result"));
            view.setAccessProfile(AccessProfile.defaults());
            view.renderSnapshot(firstFrame,List.of(dice(first)));
            assertTrue(visibleLabel(view,"Roll result"));

            LastRollDto second = evidence(2, Difficulty.HARD, CommandType.ROLL, 4, 2);
            view.renderSnapshot(frame(GAME,2,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null,second),List.of(dice(second)));
            assertTrue(visibleLabel(view,"Showing roll..."));
            view.setAccessProfile(profile());
            assertTrue(visibleLabel(view,"Regular die: 4"));

            GameView restored = new GameView();
            restored.renderSnapshot(frame(GAME,2,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null,second),List.of(dice(second)));
            assertTrue(visibleLabel(restored,"Roll result"));
        });
    }

    @Test void highContrastAndScalingApplyToDetachedMultiplierAndRestoreColors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.renderSnapshot(frame(GAME,1,PlayerColor.RED,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null),List.of());
            view.setAccessProfile(new AccessProfile(200,100,AccessProfile.ColorMode.STANDARD,
                    true,false,false,true,true,AccessProfile.TimingMode.STANDARD));
            LastRollDto evidence = evidence(2,Difficulty.HARD,CommandType.ROLL,4,3);
            view.renderSnapshot(frame(GAME,2,PlayerColor.BLUE,TurnPhase.WAITING_FOR_ROLL,
                    false,Set.of(CommandType.ROLL),null,evidence),List.of(dice(evidence)));
            JLabel multiplier = all(view).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast)
                    .filter(label -> "UltraBoost: 3".equals(label.getText())).findFirst().orElseThrow();
            assertEquals(28f,multiplier.getFont().getSize2D());
            assertEquals(java.awt.Color.WHITE,multiplier.getForeground());
            assertEquals(java.awt.Color.BLACK,view.getBackground());
            view.setAccessProfile(AccessProfile.defaults());
            assertEquals(14f,multiplier.getFont().getSize2D());
            assertEquals(UiTheme.PLUM,multiplier.getForeground());
            assertEquals(UiTheme.CREAM,view.getBackground());
        });
    }

    @Test void highContrastKeepsMotionCheckboxReadableAndRestoresActionStates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            view.setRollAction(() -> {});
            view.setPauseAction(() -> {});
            view.setResumeAction(() -> {});
            view.renderSnapshot(frame(GAME, 1, PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL,
                    false, Set.of(CommandType.ROLL, CommandType.PAUSE), null), List.of());
            JCheckBox motion = all(view).stream().filter(JCheckBox.class::isInstance)
                    .map(JCheckBox.class::cast).filter(c -> "Reduce motion".equals(c.getText()))
                    .findFirst().orElseThrow();
            var originalColor = motion.getForeground();
            var originalFont = motion.getFont();
            JButton pause = button(view, "Pause"), resume = button(view, "Resume");
            assertTrue(pause.isEnabled());
            assertFalse(resume.isEnabled());

            view.setAccessProfile(new AccessProfile(200, 100, AccessProfile.ColorMode.STANDARD,
                    true, false, false, false, true, AccessProfile.TimingMode.STANDARD));
            assertEquals(java.awt.Color.WHITE, motion.getForeground());
            assertEquals(originalFont.getSize2D() * 2, motion.getFont().getSize2D());
            assertEquals(java.awt.Color.WHITE, pause.getForeground());
            assertEquals(UiTheme.CONTRAST_DISABLED, resume.getForeground());
            motion.doClick(0);
            assertTrue(motion.isSelected());

            view.renderSnapshot(frame(GAME, 2, PlayerColor.RED, TurnPhase.WAITING_FOR_ROLL,
                    true, Set.of(CommandType.RESUME), null), List.of());
            assertFalse(pause.isEnabled());
            assertTrue(resume.isEnabled());
            assertEquals(UiTheme.CONTRAST_DISABLED, pause.getForeground());
            assertEquals(java.awt.Color.WHITE, resume.getForeground());
            assertEquals(java.awt.Color.WHITE, motion.getForeground());

            view.setAccessProfile(AccessProfile.defaults());
            assertEquals(originalColor, motion.getForeground());
            assertEquals(originalFont, motion.getFont());
            assertTrue(motion.isSelected());
            assertEquals(UiTheme.LIGHT_SURFACE, pause.getBackground());
            assertEquals(UiTheme.DARK_MUTED, pause.getForeground());
            assertEquals(UiTheme.ROYAL_BLUE, resume.getBackground());
            assertEquals(java.awt.Color.WHITE, resume.getForeground());
        });
    }

    private static LastRollDto evidence(long version, Difficulty difficulty, CommandType command,
                                        int regular, Integer multiplier) {
        RollKind kind = command == CommandType.SPECIAL_ROLL ? RollKind.SPECIAL : RollKind.NORMAL;
        var model = new DiceRollResult(difficulty, regular, multiplier, kind);
        return new LastRollDto(UUID.randomUUID(),version,PlayerColor.RED,command,difficulty,
                new RollDto(regular,multiplier,kind,model.getCommonPathSteps(),model.getHomePathSteps()));
    }

    private static GameEvent dice(LastRollDto roll) {
        return new GameEvent(roll.eventId(),EventKind.DICE,roll.actor(),null,null,"Dice rolled",null);
    }

    private static AccessProfile profile() {
        return new AccessProfile(100,100,AccessProfile.ColorMode.DEUTAN,false,false,false,true,true,
                AccessProfile.TimingMode.FLEXIBLE);
    }
    private static GameSnapshot frame(UUID id,long version,PlayerColor active,TurnPhase phase,boolean paused,
                                      Set<CommandType> allowed,RollDto roll) {
        return frame(id,version,active,phase,paused,allowed,roll,null);
    }
    private static GameSnapshot frame(UUID id,long version,PlayerColor active,TurnPhase phase,boolean paused,
                                      Set<CommandType> allowed,RollDto roll,LastRollDto lastRoll) {
        return new GameSnapshot(id,version,Difficulty.HARD,List.of(HUMAN,BOT),List.of(),TOKENS,active,phase,roll,
                phase == TurnPhase.WAITING_FOR_SELECTION ? MOVES : List.of(),allowed,null,null,null,
                phase == TurnPhase.GAME_FINISHED ? List.of(PlayerColor.RED,PlayerColor.BLUE) : List.of(),
                paused,false,65000,null,Instant.EPOCH,lastRoll,null);
    }
    private static List<Component> all(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component c : root.getComponents()) { result.add(c); if (c instanceof Container n) result.addAll(all(n)); }
        return result;
    }
    private static JButton button(Container view,String name) {
        return all(view).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
                .filter(b -> name.equals(b.getText())).findFirst().orElseThrow();
    }
    private static boolean visibleLabel(Container view,String text) {
        return all(view).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast)
                .anyMatch(label -> text.equals(label.getText()) && visibleToRoot(label,view));
    }
    private static boolean visibleToRoot(Component child, Container root) {
        Component c = child;
        while (c != null && c != root) { if (!c.isVisible()) return false; c = c.getParent(); }
        return c == root;
    }
}
