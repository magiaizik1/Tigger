package View;

import Model.Difficulty;
import Model.AccessProfile;
import Model.AccessibilityPreferences;
import Controller.AccessibilityCoordinator;
import Controller.SpeechService;
import Controller.SoundService;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Acceptance regressions for the approved shell, not for game rules. */
class DesktopShellStylingTest {
    @Test void artworkIsTheCompleteBundledImageAtPortraitAndLandscapeSizes() throws Exception {
        try (var input = StartView.class.getResourceAsStream("start-artwork.jpg")) {
            assertNotNull(input);
            var image = ImageIO.read(input);
            assertNotNull(image);
            for (Dimension area : List.of(new Dimension(200,355), new Dimension(480,200),
                    new Dimension(1050,730), new Dimension(150,480))) {
                Rectangle fit = StartView.artworkBounds(area.width, area.height, image.getWidth(), image.getHeight());
                assertTrue(new Rectangle(0,0,area.width,area.height).contains(fit));
                assertTrue(fit.width == area.width || fit.height == area.height);
                assertEquals((double)image.getWidth()/image.getHeight(), (double)fit.width/fit.height, .015);
            }
        }
    }

    @Test void mainMenuPrimaryActionsAreDistinctAndCallbacksAndGuideRemainAvailable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            StartView start = new StartView();
            AtomicInteger local = new AtomicInteger(), online = new AtomicInteger();
            start.setNewGameAction(local::incrementAndGet);
            start.setOnlineAction(online::incrementAndGet);
            JButton play = button(start, "New Game"), network = button(start,"Play Online");
            assertEquals(new Color(0xF5C35E), play.getBackground());
            assertEquals(new Color(0x245B82), network.getBackground());
            assertTrue(play.isFocusable() && network.isFocusable());
            play.doClick(0); network.doClick(0);
            assertEquals(1, local.get()); assertEquals(1, online.get());
            for (String label : List.of("Board legend", "Replay", "Player Profile", "Question Management")) {
                assertNotNull(button(start,label));
            }
        });
    }

    @Test void setupCardsShareCanonicalSelectionsAndCannotChangeThemWhileBusy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GameSetupView view = new GameSetupView();
            JToggleButton hard = toggle(view,"Hard"), medium = toggle(view,"Medium");
            JToggleButton four = toggle(view,"4 players"), two = toggle(view,"2 players");
            hard.doClick(0); four.doClick(0);
            assertEquals(Difficulty.HARD, view.getSelectedDifficulty());
            assertEquals(4, view.getSelectedPlayerCount());
            assertTrue(hard.isSelected() && four.isSelected());
            assertFalse(medium.isSelected() || two.isSelected());
            view.setBusy(true);
            assertFalse(medium.isEnabled()); assertFalse(two.isEnabled());
            medium.doClick(0); two.doClick(0);
            assertEquals(Difficulty.HARD, view.getSelectedDifficulty());
            assertEquals(4, view.getSelectedPlayerCount());
            view.setBusy(false);
            two.doClick(0); medium.doClick(0);
            assertEquals(2, view.getSelectedPlayerCount());
            assertEquals(Difficulty.MEDIUM, view.getSelectedDifficulty());
            assertTrue(two.isSelected() && medium.isSelected());
            // Programmatic selection still updates the visible cards.
            JComboBox<?> model = all(view).filter(JComboBox.class::isInstance)
                    .map(JComboBox.class::cast).filter(c -> c.getSelectedItem() instanceof Difficulty)
                    .findFirst().orElseThrow();
            model.setSelectedIndex(Difficulty.EASY.ordinal());
            assertTrue(toggle(view,"Easy").isSelected());
        });
    }

    @Test void roundedStyleRetainsEnabledStateAndExistingActionAcrossRestyling() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton action = new JButton("Return");
            AtomicInteger count = new AtomicInteger();
            action.addActionListener(e -> count.incrementAndGet());
            action.setMnemonic('R'); action.setEnabled(false);
            NavigationButtonStyle.shell(action);
            NavigationButtonStyle.primary(action);
            assertFalse(action.isEnabled());
            assertEquals('R', action.getMnemonic());
            assertEquals(1, action.getActionListeners().length);
            action.setEnabled(true);
            action.doClick(0);
            assertEquals(1, count.get());
            Font base = action.getFont();
            action.setFont(base.deriveFont(base.getSize2D()*2));
            assertTrue(action.getPreferredSize().height >= action.getFontMetrics(action.getFont()).getHeight() + 20);
        });
    }

    @Test void scaledSetupAndAdminFieldsRemainUsableAndRestorePalette(@TempDir Path dir) throws Exception {
        try (SpeechService speech = new SpeechService(); SoundService sound = new SoundService()) {
            AccessibilityCoordinator accessibility = new AccessibilityCoordinator(
                    new AccessibilityPreferences(dir.resolve("access.properties")), speech, sound);
            SwingUtilities.invokeAndWait(() -> {
                GameSetupView setup = new GameSetupView();
                setup.enableSessions();
                setup.setAccessibilityAction(() -> {});
                AdminLoginView admin = new AdminLoginView();
                JPasswordField password = all(admin).filter(JPasswordField.class::isInstance)
                        .map(JPasswordField.class::cast).findFirst().orElseThrow();
                JToggleButton hard = toggle(setup, "Hard");
                Font original = hard.getFont();
                Color background = hard.getBackground();
                for (int size : new int[]{100, 150, 200}) {
                    AccessProfile profile = new AccessProfile(size, 100, AccessProfile.ColorMode.STANDARD,
                            true, false, false, true, true, AccessProfile.TimingMode.STANDARD);
                    accessibility.applyTo(setup, profile);
                    accessibility.applyTo(admin, profile);
                    setup.setSize(760, 680);
                    admin.setSize(660, 540);
                    for (int i = 0; i < 5; i++) {
                        layout(setup);
                        layout(admin);
                    }
                    assertEquals(original.getSize2D() * size / 100f, hard.getFont().getSize2D());
                    assertEquals(Color.WHITE, hard.getForeground());
                    assertTrue(hard.getWidth() >= hard.getPreferredSize().width,
                            "Difficulty card clipped at " + size + "%");
                    assertTrue(password.getHeight() >= password.getFontMetrics(password.getFont()).getHeight()
                            + password.getInsets().top + password.getInsets().bottom,
                            "Password field clipped at " + size + "%");
                    assertTrue(hard.isFocusable() && password.isFocusable());
                }
                accessibility.applyTo(setup, AccessProfile.defaults());
                assertEquals(original, hard.getFont());
                assertEquals(background, hard.getBackground());
            });
        }
    }

    private static void layout(Component component) {
        if (component instanceof Container parent) {
            parent.doLayout();
            for (Component child : parent.getComponents()) layout(child);
        }
    }

    private static JButton button(Component c, String name) {
        return all(c).filter(JButton.class::isInstance).map(JButton.class::cast)
                .filter(b -> name.equals(b.getText())).findFirst().orElseThrow();
    }
    private static JToggleButton toggle(Component c, String name) {
        return all(c).filter(JToggleButton.class::isInstance).map(JToggleButton.class::cast)
                .filter(b -> name.equals(b.getText())).findFirst().orElseThrow();
    }
    private static Stream<Component> all(Component c) {
        return c instanceof Container parent ? Stream.concat(Stream.of(c),
                Arrays.stream(parent.getComponents()).flatMap(DesktopShellStylingTest::all)) : Stream.of(c);
    }
}
