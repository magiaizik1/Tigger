package View;

import Model.*;
import Model.BonusContracts.*;
import Model.SavedGameRepository.SaveInfo;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class SavedGamesPanelTest {
    private static final UUID FIRST = new UUID(0,1), SECOND = new UUID(0,2);
    private static final SaveInfo ACTIVE = new SaveInfo(FIRST, Instant.EPOCH, Difficulty.EASY, false, 4);
    private static final SaveInfo FINISHED = new SaveInfo(SECOND, Instant.EPOCH, Difficulty.HARD, true, 12);

    @Test void replayRequiresCompletionEvenWhenTheSameSaveIsRefreshed() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SavedGamesPanel();
            var requests = new ArrayList<UUID>();
            panel.setReplayAction(requests::add);
            panel.render(List.of(ACTIVE));
            panel.selectGame(FIRST);
            var replay = button(panel, "Replay");
            replay.doClick(0);
            boolean enabledBeforeFinish = replay.isEnabled();
            var prematureRequests = List.copyOf(requests);
            requests.clear();

            var completed = new SaveInfo(FIRST, Instant.EPOCH, Difficulty.EASY, true, 12);
            panel.render(List.of(completed));
            assertTrue(replay.isEnabled());
            replay.doClick(0);
            assertEquals(List.of(FIRST), requests);
            panel.showFrames(List.of(frame(FIRST, 0), frame(FIRST, 1)));
            button(panel, "Next").doClick(0);
            assertTrue(labelContains(panel, "Version 1"));
            assertTrue(find(panel, BoardView.class).getAccessibleContext()
                    .getAccessibleDescription().contains("Read-only"));
            assertAll("In-progress saves must not start replay",
                    () -> assertFalse(enabledBeforeFinish, "Replay enabled before completion"),
                    () -> assertTrue(prematureRequests.isEmpty(), "Replay dispatched before completion"));
        });
    }

    @Test void resumeUsesSelectedIdAndCompletedGameIsReplayOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel(info -> true);
            AtomicReference<UUID> resumed = new AtomicReference<>(), replayed = new AtomicReference<>();
            panel.setResumeAction(resumed::set); panel.setReplayAction(replayed::set);
            panel.render(List.of(ACTIVE,FINISHED));
            list(panel).setSelectedIndex(0);
            button(panel,"Resume").doClick(0);
            assertEquals(FIRST,resumed.get());
            list(panel).setSelectedIndex(1);
            assertFalse(button(panel,"Resume").isEnabled());
            button(panel,"Replay").doClick(0);
            assertEquals(SECOND,replayed.get());
        });
    }

    @Test void catalogRefreshPreservesUuidAndClearsMissingSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel();
            panel.setResumeAction(id -> {});
            panel.render(List.of(ACTIVE,FINISHED));
            list(panel).setSelectedIndex(0);
            panel.render(List.of(FINISHED,ACTIVE));
            assertEquals(ACTIVE,list(panel).getSelectedValue());
            panel.render(List.of(FINISHED));
            assertNull(list(panel).getSelectedValue());
            assertFalse(button(panel,"Resume").isEnabled());
        });
    }

    @Test void directReplaySelectsTheRequestedUuidRatherThanFirstCatalogEntry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel();
            panel.render(List.of(ACTIVE, FINISHED));
            panel.selectGame(SECOND);
            assertEquals(FINISHED, list(panel).getSelectedValue());
            panel.showFrames(List.of(frame(SECOND, 0), frame(SECOND, 1)));
            assertTrue(labelContains(panel, "Version 0"));
            panel.selectGame(UUID.randomUUID());
            assertNull(list(panel).getSelectedValue());
        });
    }

    @Test void deleteRespectsConfirmationAndNeverMutatesCatalog() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<UUID> deleted = new AtomicReference<>();
            for (boolean confirm : List.of(false,true)) {
                SavedGamesPanel panel = new SavedGamesPanel(info -> confirm);
                panel.setDeleteAction(deleted::set);
                panel.render(List.of(ACTIVE));
                list(panel).setSelectedIndex(0);
                button(panel,"Delete").doClick(0);
                assertEquals(confirm ? FIRST : null,deleted.get());
                assertEquals(1,list(panel).getModel().getSize());
            }
        });
    }

    @Test void replaySeeksBothDirectionsAndRemainsReadOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel();
            panel.render(List.of(ACTIVE)); list(panel).setSelectedIndex(0);
            panel.showFrames(List.of(frame(FIRST,0),frame(FIRST,2),frame(FIRST,4)));
            assertTrue(labelContains(panel,"Version 0"));
            button(panel,"Next").doClick(0);
            assertTrue(labelContains(panel,"Version 2"));
            find(panel,JSlider.class).setValue(2);
            assertTrue(labelContains(panel,"Version 4"));
            assertFalse(button(panel,"Next").isEnabled());
            button(panel,"Previous").doClick(0);
            assertTrue(labelContains(panel,"Version 2"));
            assertTrue(find(panel,BoardView.class).getAccessibleContext().getAccessibleDescription().contains("Read-only"));
        });
    }

    @Test void staleFramesCannotReplaceAnotherSelectedGame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel();
            panel.render(List.of(ACTIVE,FINISHED)); list(panel).setSelectedIndex(0);
            panel.showFrame(frame(FIRST,1));
            assertTrue(find(panel,BoardView.class).isVisible());
            list(panel).setSelectedIndex(1);
            assertFalse(find(panel,BoardView.class).isVisible());
            panel.showFrame(frame(FIRST,2));
            assertFalse(find(panel,BoardView.class).isVisible());
            panel.showFrame(frame(SECOND,3));
            assertTrue(labelContains(panel,"Version 3"));
        });
    }

    @Test void invalidReplaySequencesAreRejectedAndEmptyListIsHandled() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel();
            panel.render(List.of(ACTIVE)); list(panel).setSelectedIndex(0);
            assertThrows(IllegalArgumentException.class, () -> panel.showFrames(List.of(frame(FIRST,2),frame(FIRST,1))));
            assertThrows(IllegalArgumentException.class, () -> panel.showFrames(List.of(frame(FIRST,1),frame(SECOND,2))));
            panel.showFrames(List.of());
            assertFalse(find(panel,BoardView.class).isVisible());
            assertFalse(button(panel,"Play").isEnabled());
        });
    }

    @Test void accessibilityScalingIsAbsoluteRatherThanCumulative() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SavedGamesPanel panel = new SavedGamesPanel();
            float initial = button(panel,"Resume").getFont().getSize2D();
            AccessProfile profile = AccessProfile.defaults().withTextPercent(200).withBoardPercent(150);
            panel.setAccessProfile(profile); panel.setAccessProfile(profile);
            assertEquals(initial*2,button(panel,"Resume").getFont().getSize2D());
            assertEquals(960,find(panel,BoardView.class).getPreferredSize().width);
        });
    }

    @Test void recordedDiceSeekUsesEventIdentityAndNeverAnimatesOrDispatches() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SavedGamesPanel();
            var requests = new ArrayList<UUID>();
            panel.setResumeAction(requests::add);
            panel.setReplayAction(requests::add);
            panel.setDeleteAction(requests::add);
            panel.render(List.of(new SaveInfo(FIRST, Instant.EPOCH, Difficulty.HARD, true, 4), FINISHED));
            panel.selectGame(FIRST);
            var first = recordedFrame(FIRST, 1, Difficulty.HARD, CommandType.ROLL, Difficulty.HARD, 3, 2);
            var second = recordedFrame(FIRST, 2, Difficulty.HARD, CommandType.SPECIAL_ROLL, Difficulty.HARD, 6, 4);
            var opponent = recordedFrame(FIRST, 3, Difficulty.HARD, CommandType.OPPONENT_ROLL, Difficulty.EASY, 5, null);
            panel.showFrames(List.of(frame(FIRST, 0), first, second, opponent));
            var dice = find(panel, DiceAnimationPanel.class);
            assertEquals("No roll yet.", dice.getAccessibleContext().getAccessibleDescription());
            button(panel, "Next").doClick(0);
            String firstSummary = dice.getAccessibleContext().getAccessibleDescription();
            assertTrue(firstSummary.contains("Regular die: 3"), firstSummary);
            assertTrue(firstSummary.contains("UltraBoost: 2"), firstSummary);
            button(panel, "Next").doClick(0);
            String special = dice.getAccessibleContext().getAccessibleDescription();
            assertTrue(special.contains("Special roll"), special);
            assertTrue(special.contains("Regular die: 6"), special);
            assertTrue(special.contains("UltraBoost: 4"), special);
            button(panel, "Next").doClick(0);
            String easy = dice.getAccessibleContext().getAccessibleDescription();
            assertTrue(easy.contains("Regular die: 5"), easy);
            assertFalse(easy.contains("Boost"), easy);
            button(panel, "Previous").doClick(0);
            assertEquals(special, dice.getAccessibleContext().getAccessibleDescription());
            button(panel, "Previous").doClick(0);
            assertEquals(firstSummary, dice.getAccessibleContext().getAccessibleDescription());
            button(panel, "Previous").doClick(0);
            assertEquals("No roll yet.", dice.getAccessibleContext().getAccessibleDescription());
            assertFalse(labelContains(panel, "Showing roll"));
            assertTrue(requests.isEmpty());
            panel.selectGame(SECOND);
            assertEquals("No roll yet.", dice.getAccessibleContext().getAccessibleDescription());
        });
    }

    @Test void replayMediumBoostAndLegacyFrameDoNotInventOrRetainDice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SavedGamesPanel();
            panel.render(List.of(new SaveInfo(FIRST, Instant.EPOCH, Difficulty.MEDIUM, true, 2)));
            panel.selectGame(FIRST);
            panel.showFrames(List.of(recordedFrame(FIRST, 1, Difficulty.MEDIUM, CommandType.ROLL,
                    Difficulty.MEDIUM, 4, 2), frame(FIRST, 2)));
            var dice = find(panel, DiceAnimationPanel.class);
            String summary = dice.getAccessibleContext().getAccessibleDescription();
            assertTrue(summary.contains("Boost: 2"), summary);
            assertFalse(summary.contains("UltraBoost"), summary);
            button(panel, "Next").doClick(0);
            assertEquals("No roll yet.", dice.getAccessibleContext().getAccessibleDescription());
            button(panel, "Previous").doClick(0);
            assertEquals(summary, dice.getAccessibleContext().getAccessibleDescription());
        });
    }

    @Test void replayDiceApplyContrastAndAbsoluteScaleToBothDiceAndAlwaysRemainSettled() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SavedGamesPanel();
            panel.render(List.of(new SaveInfo(FIRST, Instant.EPOCH, Difficulty.HARD, true, 3)));
            panel.selectGame(FIRST);
            var normal = recordedFrame(FIRST, 1, Difficulty.HARD, CommandType.ROLL, Difficulty.HARD, 3, 2);
            var opponent = recordedFrame(FIRST, 2, Difficulty.HARD, CommandType.OPPONENT_ROLL, Difficulty.EASY, 5, null);
            panel.showFrames(List.of(frame(FIRST, 0), normal, opponent));
            var dice = find(panel, DiceAnimationPanel.class);
            JLabel empty = diceLabel(dice, "Regular die: —");
            var initialForeground = empty.getForeground();
            var initialBackground = dice.getBackground();
            float initialSize = empty.getFont().getSize2D();
            var profile = new AccessProfile(200, 100, AccessProfile.ColorMode.STANDARD,
                    true, false, false, false, true, AccessProfile.TimingMode.STANDARD);
            // Set contrast while the multiplier is detached, then seek to reveal it.
            panel.setAccessProfile(profile);
            panel.setAccessProfile(profile);
            assertEquals(java.awt.Color.BLACK, dice.getBackground());
            assertEquals(java.awt.Color.WHITE, empty.getForeground());
            assertEquals(initialSize * 2, empty.getFont().getSize2D());
            button(panel, "Next").doClick(0);
            JLabel multiplier = diceLabel(dice, "UltraBoost: 2");
            assertEquals(java.awt.Color.WHITE, multiplier.getForeground());
            assertEquals(28f, multiplier.getFont().getSize2D());
            assertFalse(labelContains(dice, "Showing roll"));
            button(panel, "Next").doClick(0);
            assertFalse(labelContains(dice, "UltraBoost"));
            button(panel, "Previous").doClick(0);
            assertEquals(java.awt.Color.WHITE, diceLabel(dice, "UltraBoost: 2").getForeground());
            panel.setAccessProfile(AccessProfile.defaults());
            assertEquals(initialBackground, dice.getBackground());
            assertEquals(initialForeground, diceLabel(dice, "Regular die: 3").getForeground());
            assertEquals(initialSize, diceLabel(dice, "Regular die: 3").getFont().getSize2D());
            assertEquals(14f, diceLabel(dice, "UltraBoost: 2").getFont().getSize2D());
            // Even the animated presentation entry point must settle in replay.
            var evidence = normal.lastRoll();
            dice.showRoll(evidence.roll(), evidence.diceDifficulty(), UUID.randomUUID());
            assertTrue(labelContains(dice, "Roll result"));
            assertFalse(labelContains(dice, "Showing roll"));
        });
    }

    private static JLabel diceLabel(Container root, String text) {
        return all(root).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast)
                .filter(label -> text.equals(label.getText())).findFirst().orElseThrow();
    }

    private static GameSnapshot recordedFrame(UUID id, long version, Difficulty difficulty,
            CommandType command, Difficulty diceDifficulty, int regular, Integer multiplier) {
        var kind = command == CommandType.SPECIAL_ROLL ? RollKind.SPECIAL : RollKind.NORMAL;
        var roll = new DiceRollResult(diceDifficulty, regular, multiplier, kind);
        var dto = new RollDto(regular, multiplier, kind, roll.getCommonPathSteps(), roll.getHomePathSteps());
        var actor = command == CommandType.OPPONENT_ROLL ? PlayerColor.BLUE : PlayerColor.RED;
        var players = List.of(new PlayerDto(FIRST, "Red", PlayerColor.RED, PlayerKind.HUMAN, "default", "default", 0),
                new PlayerDto(SECOND, "Blue", PlayerColor.BLUE, PlayerKind.HUMAN, "default", "default", 0));
        return new GameSnapshot(id, version, difficulty, players, List.of(), List.of(), PlayerColor.RED,
                TurnPhase.WAITING_FOR_ROLL, null, List.of(), Set.of(), null, null, null, List.of(),
                false, false, version * 1000, "Recorded state", Instant.EPOCH,
                new LastRollDto(UUID.randomUUID(), version, actor, command, diceDifficulty, dto), null);
    }

    private static GameSnapshot frame(UUID id, long version) {
        return new GameSnapshot(id,version,Difficulty.EASY,List.of(),List.of(),List.of(),PlayerColor.RED,
                TurnPhase.WAITING_FOR_ROLL,null,List.of(),Set.of(),null,null,null,List.of(),false,false,
                version*1000,"Recorded state",Instant.EPOCH);
    }
    private static List<Component> all(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component c : root.getComponents()) { result.add(c); if (c instanceof Container nested) result.addAll(all(nested)); }
        return result;
    }
    private static <T extends Component> T find(Container root, Class<T> type) {
        return all(root).stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }
    private static JList<?> list(Container root) { return find(root,JList.class); }
    private static JButton button(Container root, String text) {
        return all(root).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
    }
    private static boolean labelContains(Container root, String text) {
        return all(root).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast)
                .anyMatch(label -> label.getText() != null && label.getText().contains(text));
    }
}
