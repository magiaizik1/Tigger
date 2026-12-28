package View;

import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.Profile;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class GameSetupViewTest {
    private static Stream<Component> children(Component c) {
        return c instanceof Container parent
                ? Stream.concat(Stream.of(c), Stream.of(parent.getComponents()).flatMap(GameSetupViewTest::children))
                : Stream.of(c);
    }

    private static <T extends JComponent> T field(GameSetupView view, Class<T> type, String name) {
        return children(view).filter(type::isInstance).map(type::cast)
                .filter(c -> name.equals(c.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();
    }

    private static GameSetupView setup() {
        var view = new GameSetupView();
        view.setProfileOptions(List.of());
        field(view, JTextField.class, "Player 1 name").setText("Alex");
        field(view, JTextField.class, "Player 2 name").setText("Blair");
        return view;
    }

    @Test void botLevelAndSessionLevelAreIndependentAndSlotsSurviveResize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = setup();
            field(view, JComboBox.class, "Player 2 type").setSelectedItem(PlayerKind.BOT);
            field(view, JComboBox.class, "Player 2 bot level").setSelectedItem(BotLevel.HARD);
            var first = view.getSessionSpec();
            assertEquals(GameMode.LOCAL, first.mode());
            assertEquals(Difficulty.EASY, first.difficulty());
            assertEquals(BotLevel.HARD, first.players().get(1).botLevel());
            assertNull(first.players().getFirst().botLevel());
            var count = children(view).filter(c -> c instanceof JComboBox<?> box &&
                    box.getSelectedItem() instanceof Integer).map(c -> (JComboBox<?>) c).findFirst().orElseThrow();
            count.setSelectedItem(4);
            field(view, JTextField.class, "Player 3 name").setText("Cara");
            field(view, JTextField.class, "Player 4 name").setText("Dana");
            assertEquals(4, view.getSessionSpec().players().size());
            count.setSelectedItem(2);
            assertEquals(first, view.getSessionSpec());
            view.setBusy(true);
            assertFalse(field(view, JComboBox.class, "Player 2 bot level").isEnabled());
        });
    }

    @Test void profilesCarryAppearanceAndTopicsWithoutSharingPanels() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = setup();
            var profile = new Profile(UUID.randomUUID(), "Alice", "fox", "ring", List.of(TopicId.REVIEWS));
            view.setProfileOptions(List.of(profile));
            var topics = new AtomicReference<>(List.<TopicId>of());
            var panel = new JPanel();
            view.setTopicPanel(0, panel, topics::get, topics::set);
            assertThrows(IllegalArgumentException.class,
                    () -> view.setTopicPanel(1, panel, topics::get, topics::set));
            field(view, JComboBox.class, "Player 1 profile").setSelectedItem(profile);
            assertEquals(profile.preferredTopics(), topics.get());
            topics.set(List.of(TopicId.UI_DESIGN, TopicId.REVIEWS));
            var spec = view.getSessionSpec();
            assertEquals(profile.profileId(), spec.players().getFirst().profileId());
            assertEquals("fox", spec.players().getFirst().avatarId());
            assertEquals("ring", spec.players().getFirst().tokenStyle());
            assertEquals(topics.get(), spec.players().getFirst().preferredTopics());
            assertTrue(spec.players().getLast().preferredTopics().isEmpty());
            field(view, JComboBox.class, "Player 2 profile").setSelectedItem(profile);
            assertThrows(IllegalArgumentException.class, view::getSessionSpec);
        });
    }

    @Test void duplicateColorsAreRejectedAndCorrectionsAreAccepted() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = setup();
            var color = field(view, JComboBox.class, "Player 2 color");
            color.setSelectedItem(PlayerColor.RED);
            assertThrows(IllegalArgumentException.class, view::getSessionSpec);
            color.setSelectedItem(PlayerColor.BLUE);
            assertEquals(PlayerColor.BLUE, view.getSessionSpec().players().getLast().color());
        });
    }

    @Test void computerSeatHasAutomaticNameColorAndDefaultLevel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = setup();
            var name = field(view, JTextField.class, "Player 2 name");
            var color = field(view, JComboBox.class, "Player 2 color");
            name.setText("");
            field(view, JComboBox.class, "Player 2 type").setSelectedItem(PlayerKind.BOT);
            var bot = view.getSessionSpec().players().get(1);
            assertEquals("Computer 1", bot.name());
            assertEquals(PlayerColor.GREEN, bot.color());
            assertEquals(BotLevel.MEDIUM, bot.botLevel());
            assertTrue(bot.preferredTopics().isEmpty());
            assertEquals("default", bot.avatarId());
            assertEquals("default", bot.tokenStyle());
            assertFalse(name.isEnabled());
            assertFalse(color.isEnabled());
            assertTrue(field(view, JComboBox.class, "Player 2 bot level").isEnabled());
            view.setBusy(true);
            view.setBusy(false);
            assertFalse(name.isEnabled());
            assertFalse(color.isEnabled());
        });
    }

    @Test void humanColorChangesReassignComputersWithoutRequiringManualChoices() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = setup();
            var count = children(view).filter(c -> c instanceof JComboBox<?> box &&
                    box.getSelectedItem() instanceof Integer).map(c -> (JComboBox<?>) c).findFirst().orElseThrow();
            count.setSelectedItem(4);
            for (int i = 2; i <= 4; i++) {
                field(view, JComboBox.class, "Player " + i + " type").setSelectedItem(PlayerKind.BOT);
            }
            var first = view.getSessionSpec().players();
            assertEquals(List.of("Computer 1", "Computer 2", "Computer 3"),
                    first.subList(1, 4).stream().map(PlayerSpec::name).toList());
            var ids = first.subList(1, 4).stream().map(PlayerSpec::profileId).toList();
            field(view, JComboBox.class, "Player 1 color").setSelectedItem(PlayerColor.YELLOW);
            var updated = view.getSessionSpec().players();
            assertEquals(List.of(PlayerColor.YELLOW, PlayerColor.RED, PlayerColor.GREEN, PlayerColor.BLUE),
                    updated.stream().map(PlayerSpec::color).toList());
            assertEquals(ids, updated.subList(1, 4).stream().map(PlayerSpec::profileId).toList());
            assertEquals(PlayerColor.RED, field(view, JComboBox.class, "Player 2 color").getSelectedItem());
        });
    }

    @Test void switchingBackToHumanRestoresProfileNameColorAndTopics() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = setup();
            var profile = new Profile(UUID.randomUUID(), "Blair", "fox", "ring", List.of(TopicId.REVIEWS));
            view.setProfileOptions(List.of(profile));
            var topics = new AtomicReference<>(List.<TopicId>of());
            var panel = new JPanel();
            view.setTopicPanel(1, panel, topics::get, topics::set);
            var chooser = field(view, JComboBox.class, "Player 2 profile");
            chooser.setSelectedItem(profile);
            var color = field(view, JComboBox.class, "Player 2 color");
            color.setSelectedItem(PlayerColor.BLUE);
            var type = field(view, JComboBox.class, "Player 2 type");
            var human = view.getSessionSpec().players().get(1);
            type.setSelectedItem(PlayerKind.BOT);
            var bot = view.getSessionSpec().players().get(1);
            assertNotEquals(profile.profileId(), bot.profileId());
            assertTrue(bot.preferredTopics().isEmpty());
            assertFalse(chooser.isEnabled());
            assertFalse(chooser.getParent().isVisible());
            assertFalse(panel.getParent().isVisible());
            type.setSelectedItem(PlayerKind.HUMAN);
            assertEquals(human, view.getSessionSpec().players().get(1));
            assertEquals("Blair", field(view, JTextField.class, "Player 2 name").getText());
            assertTrue(color.isEnabled());
            assertTrue(chooser.isEnabled());
            assertTrue(chooser.getParent().isVisible());
            assertTrue(panel.getParent().isVisible());
        });
    }
}
