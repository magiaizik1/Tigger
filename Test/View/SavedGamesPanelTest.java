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
