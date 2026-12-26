package Tests;

import Model.DiceRollResult;
import Model.Difficulty;
import Model.RollKind;
import Model.BonusContracts.RollDto;
import View.DiceAnimationPanel;

import javax.swing.JScrollPane;

import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** User-visible acceptance checks for authoritative dice rendering and animation. */
class DiceAnimationPanelTest {
    @Test
    void initialDisplayContainsNoInventedRoll() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            assertText(panel, "No roll yet", "Regular die: —", "Common path: —", "Home path: —");
            assertNull(findByAccessibleName(panel, "Boost face"));
            assertEquals("No roll yet.", panel.getAccessibleContext().getAccessibleDescription());
        });
    }

    @Test
    void everyRegularValueRendersTheActualNumberOfPips() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            for (int value = 1; value <= 6; value++) {
                show(panel, new DiceRollResult(Difficulty.EASY, value, null));
                assertText(panel, "Regular die: " + value, "Common path: " + value,
                        "Home path: " + value);
                JComponent face = requireFace(panel, "Regular die face");
                assertEquals(value, countPips(face), "Regular face " + value);
                assertNull(findByAccessibleName(panel, "Boost face"));
            }
        });
    }

    @Test
    void mediumRollsShowBoostAndExactModelMovement() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            for (int multiplier = 1; multiplier <= 3; multiplier++) {
                DiceRollResult result = new DiceRollResult(Difficulty.MEDIUM, 4, multiplier);
                show(panel, result);
                assertText(panel, "Regular die: 4", "Boost: " + multiplier,
                        "Common path: " + result.getCommonPathSteps(), "Home path: 4");
                assertEquals(multiplier, countPips(requireFace(panel, "Boost face")));
                assertNull(findByAccessibleName(panel, "UltraBoost face"));
            }
        });
    }

    @Test
    void hardRollsShowAllSixUltraBoostValuesIncludingZeroCommonMovement() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            for (int multiplier = 1; multiplier <= 6; multiplier++) {
                DiceRollResult result = new DiceRollResult(Difficulty.HARD, 6, multiplier);
                show(panel, result);
                assertText(panel, "UltraBoost: " + multiplier, "Common path: " + result.getCommonPathSteps(),
                        "Home path: 6");
                assertEquals(multiplier, countPips(requireFace(panel, "UltraBoost face")));
            }
            show(panel, new DiceRollResult(Difficulty.HARD, 6, 1));
            assertText(panel, "Common path: 0", "Home path: 6");
        });
    }

    @Test
    void specialRollsAlwaysShowUltraBoostRegardlessOfGameDifficulty() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            for (Difficulty difficulty : Difficulty.values()) {
                DiceRollResult result = new DiceRollResult(difficulty, 5, 6, RollKind.SPECIAL);
                show(panel, result);
                assertText(panel, "Special UltraBoost roll", "Regular die: 5", "UltraBoost: 6",
                        "Common path: 25", "Home path: 5");
                assertEquals(6, countPips(requireFace(panel, "UltraBoost face")));
                assertTrue(panel.getAccessibleContext().getAccessibleDescription().contains("Special roll"));
            }
        });
    }

    @Test
    void changingToEasyRemovesOldMultiplierAndAccessibleDescription() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            show(panel, new DiceRollResult(Difficulty.HARD, 6, 6));
            show(panel, new DiceRollResult(Difficulty.EASY, 2, null));
            assertText(panel, "Regular die: 2", "Common path: 2", "Home path: 2");
            assertNull(findByAccessibleName(panel, "UltraBoost face"));
            assertNull(findByAccessibleName(panel, "Boost face"));
            assertFalse(panel.getAccessibleContext().getAccessibleDescription().contains("Boost"));
        });
    }

    @Test
    void animationKeepsAuthoritativeValuesAndSettlesAutomatically() throws Exception {
        AtomicReference<DiceAnimationPanel> reference = new AtomicReference<>();
        CountDownLatch settled = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            reference.set(panel);
            JLabel status = findLabel(panel, "No roll yet");
            show(panel, new DiceRollResult(Difficulty.HARD, 3, 4));
            assertText(panel, "Showing roll...", "Regular die: 3", "UltraBoost: 4", "Common path: 9");
            status.addPropertyChangeListener("text", event -> {
                if ("Roll result".equals(event.getNewValue())) settled.countDown();
            });
        });
        assertTrue(settled.await(3, TimeUnit.SECONDS), "Animation should finish without user action");
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = reference.get();
            assertText(panel, "Roll result", "Regular die: 3", "UltraBoost: 4", "Common path: 9", "Home path: 3");
            assertEquals(3, countPips(requireFace(panel, "Regular die face")));
            assertEquals(4, countPips(requireFace(panel, "UltraBoost face")));
        });
    }

    @Test
    void reducedMotionStopsPendingAnimationAndDoesNotReplayOldRoll() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            RollDto result = new RollDto(6, null, RollKind.NORMAL, 6, 6);
            panel.showRoll(result, Difficulty.EASY);
            assertText(panel, "Showing roll...");
            panel.setReducedMotion(true);
            assertText(panel, "Roll result", "Regular die: 6");
            panel.setReducedMotion(false);
            panel.showRoll(result);
            assertText(panel, "Roll result", "Regular die: 6");
            panel.setReducedMotion(true);
            show(panel, new DiceRollResult(Difficulty.MEDIUM, 3, 2));
            assertText(panel, "Roll result", "Regular die: 3", "Boost: 2");
        });
    }

    @Test
    void resetCancelsAnimationAndNoDelayedResultReturns() throws Exception {
        AtomicReference<DiceAnimationPanel> reference = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            reference.set(panel);
            show(panel, new DiceRollResult(Difficulty.HARD, 6, 6));
            panel.reset();
            assertText(panel, "No roll yet", "Regular die: —", "Common path: —");
        });
        awaitEdtDelay();
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = reference.get();
            assertText(panel, "No roll yet", "Regular die: —", "Home path: —");
            assertNull(findByAccessibleName(panel, "UltraBoost face"));
            assertEquals(0, countPips(requireFace(panel, "Regular die face")));
        });
    }

    @Test
    void newRollReplacesAnAnimatingResultWithoutRestoringTheOldOne() throws Exception {
        AtomicReference<DiceAnimationPanel> reference = new AtomicReference<>();
        CountDownLatch settled = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            reference.set(panel);
            JLabel status = findLabel(panel, "No roll yet");
            show(panel, new DiceRollResult(Difficulty.HARD, 6, 6));
            show(panel, new DiceRollResult(Difficulty.EASY, 1, null));
            assertText(panel, "Showing roll...", "Regular die: 1", "Common path: 1");
            status.addPropertyChangeListener("text", event -> {
                if ("Roll result".equals(event.getNewValue())) settled.countDown();
            });
        });
        assertTrue(settled.await(3, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = reference.get();
            assertText(panel, "Roll result", "Regular die: 1", "Home path: 1");
            assertNull(findByAccessibleName(panel, "UltraBoost face"));
        });
    }

    @Test
    void leavingScreenStopsAnimationAndRetainsLastAuthoritativeResult() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            show(panel, new DiceRollResult(Difficulty.MEDIUM, 2, 3));
            assertText(panel, "Showing roll...");
            panel.removeNotify();
            assertText(panel, "Roll result", "Regular die: 2", "Boost: 3", "Common path: 4");
        });
    }

    @Test
    void backgroundUpdatesAreDispatchedOnEdtAndNullClearsResult() throws Exception {
        AtomicReference<DiceAnimationPanel> reference = new AtomicReference<>();
        AtomicBoolean changedOnEdt = new AtomicBoolean(false);
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            reference.set(panel);
            findLabel(panel, "Regular die: —").addPropertyChangeListener("text", event -> {
                if ("Regular die: 4".equals(event.getNewValue())) {
                    changedOnEdt.set(SwingUtilities.isEventDispatchThread());
                }
            });
        });
        show(reference.get(), new DiceRollResult(Difficulty.EASY, 4, null));
        SwingUtilities.invokeAndWait(() -> {
            assertText(reference.get(), "Roll result", "Regular die: 4");
            assertTrue(changedOnEdt.get());
        });
        reference.get().showRoll(null);
        SwingUtilities.invokeAndWait(() -> assertText(reference.get(), "No roll yet", "Regular die: —"));
    }

    @Test
    void narrowLayoutKeepsDiceAndTextVisibleAtDifferentSizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            show(panel, new DiceRollResult(Difficulty.HARD, 6, 6));
            for (Dimension size : List.of(new Dimension(230, 158), new Dimension(340, 192),
                    new Dimension(520, 240))) {
                panel.setSize(size);
                layoutRecursively(panel);
                JComponent first = requireFace(panel, "Regular die face");
                JComponent second = requireFace(panel, "UltraBoost face");
                Rectangle a = SwingUtilities.convertRectangle(first.getParent(), first.getBounds(), panel);
                Rectangle b = SwingUtilities.convertRectangle(second.getParent(), second.getBounds(), panel);
                assertTrue(a.width >= 44 && a.height >= 44, size.toString());
                assertTrue(b.width >= 44 && b.height >= 44, size.toString());
                assertTrue(a.x + a.width <= b.x, "Dice must not overlap");
                assertTrue(new Rectangle(0, 0, size.width, size.height).contains(a));
                assertTrue(new Rectangle(0, 0, size.width, size.height).contains(b));
                for (JLabel label : labels(panel)) {
                    assertTrue(label.getWidth() >= label.getPreferredSize().width,
                            size + ": clipped text: " + label.getText());
                }
            }
        });
    }

    @Test
    void sharedRollDtoUsesSessionDifficultyRatherThanGuessingFromMultiplier() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            RollDto same = new RollDto(4, 2, RollKind.NORMAL, 4, 4);
            panel.setDifficulty(Difficulty.MEDIUM);
            panel.showRoll(same);
            assertText(panel, "Boost: 2", "Common path: 4");
            assertNull(findByAccessibleName(panel, "UltraBoost face"));
            panel.showRoll(same, Difficulty.HARD);
            assertText(panel, "UltraBoost: 2", "Common path: 4");
            assertNull(findByAccessibleName(panel, "Boost face"));
            panel.showRoll(new RollDto(3, 2, RollKind.SPECIAL, 3, 3), Difficulty.MEDIUM);
            assertText(panel, "Special UltraBoost roll", "UltraBoost: 2");
            panel.reset();
            assertText(panel, "No roll yet", "Regular die: —");
            panel.showRoll(same);
            assertText(panel, "Boost: 2");
        });
    }

    @Test
    void doubleTextSizeStacksMovementAndKeepsAllDiceLabelsReachable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = steadyPanel();
            panel.showRoll(new RollDto(6, 6, RollKind.NORMAL, 30, 6), Difficulty.HARD);
            for (JLabel label : labels(panel)) label.setFont(label.getFont().deriveFont(label.getFont().getSize2D() * 2));
            for (Dimension size : List.of(new Dimension(340, 192), new Dimension(230, 158), new Dimension(520, 240))) {
                panel.setSize(size);
                for (int i = 0; i < 6; i++) layoutRecursively(panel);
                JLabel common = findLabel(panel, "Common path: 30");
                JLabel home = findLabel(panel, "Home path: 6");
                Rectangle parent = new Rectangle(0, 0, common.getParent().getWidth(), common.getParent().getHeight());
                assertTrue(parent.contains(common.getBounds()), size + " common bounds");
                assertTrue(parent.contains(home.getBounds()), size + " home bounds");
                assertFalse(common.getBounds().intersects(home.getBounds()), size + " overlapping movement labels");
                JScrollPane scroll = (JScrollPane) panel.getComponent(0);
                for (JLabel label : labels(panel)) {
                    assertTrue(label.getWidth() >= label.getPreferredSize().width, size + " clipped " + label.getText());
                    assertTrue(label.getHeight() >= label.getPreferredSize().height, size + " clipped height " + label.getText());
                    label.scrollRectToVisible(new Rectangle(0, 0, label.getWidth(), label.getHeight()));
                    Rectangle bounds = SwingUtilities.convertRectangle(label.getParent(), label.getBounds(), scroll.getViewport().getView());
                    assertTrue(scroll.getViewport().getViewRect().intersects(bounds), size + " inaccessible " + label.getText());
                }
            }
        });
    }

    @Test
    void eventIdentityDeduplicatesRetriesButAllowsEqualConsecutiveRollsAndRestore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DiceAnimationPanel panel = new DiceAnimationPanel();
            var first = java.util.UUID.randomUUID();
            var second = java.util.UUID.randomUUID();
            RollDto result = new RollDto(3, null, RollKind.NORMAL, 3, 3);
            panel.showSettledRoll(result, Difficulty.EASY, first);
            assertText(panel, "Roll result", "Regular die: 3");
            panel.showRoll(new RollDto(3, null, RollKind.NORMAL, 3, 3), Difficulty.EASY, first);
            assertText(panel, "Roll result");
            panel.showRoll(result, Difficulty.EASY, second);
            assertText(panel, "Showing roll...");
            panel.setReducedMotion(true);
            panel.showRoll(new RollDto(6, null, RollKind.NORMAL, 6, 6), Difficulty.EASY, first);
            assertText(panel, "Roll result", "Regular die: 3");
            panel.reset();
            panel.showRoll(new RollDto(6, null, RollKind.NORMAL, 6, 6), Difficulty.EASY, first);
            assertText(panel, "Roll result", "Regular die: 6");
        });
    }

    private static void show(DiceAnimationPanel panel, DiceRollResult result) {
        panel.showRoll(new RollDto(result.getRegularValue(), result.getMultiplierValue(), result.getRollKind(),
                result.getCommonPathSteps(), result.getHomePathSteps()), result.getDifficulty());
    }

    private static DiceAnimationPanel steadyPanel() {
        DiceAnimationPanel panel = new DiceAnimationPanel();
        panel.setReducedMotion(true);
        return panel;
    }

    private static void assertText(DiceAnimationPanel panel, String... expected) {
        for (String text : expected) assertNotNull(findLabel(panel, text), text);
    }

    private static JLabel findLabel(Container parent, String text) {
        return labels(parent).stream().filter(label -> text.equals(label.getText())).findFirst().orElse(null);
    }

    private static List<JLabel> labels(Container parent) {
        List<JLabel> result = new ArrayList<>();
        for (Component component : parent.getComponents()) {
            if (component instanceof JLabel label) result.add(label);
            if (component instanceof Container child) result.addAll(labels(child));
        }
        return result;
    }

    private static JComponent findByAccessibleName(Container parent, String name) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JComponent jc && jc.getAccessibleContext() != null
                    && name.equals(jc.getAccessibleContext().getAccessibleName())) return jc;
            if (component instanceof Container child) {
                JComponent result = findByAccessibleName(child, name);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static JComponent requireFace(DiceAnimationPanel panel, String name) {
        JComponent face = findByAccessibleName(panel, name);
        assertNotNull(face, name);
        return face;
    }

    /** Count the distinct opaque dark pip shapes in the painted face. */
    private static int countPips(JComponent face) {
        int size = 110;
        face.setSize(size, size);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { face.paint(graphics); } finally { graphics.dispose(); }
        boolean[][] dark = new boolean[size][size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int argb = image.getRGB(x, y);
                dark[y][x] = (argb >>> 24) >= 250 && ((argb >>> 16) & 255) < 65
                        && ((argb >>> 8) & 255) < 65 && (argb & 255) < 65;
            }
        }
        int count = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (!dark[y][x]) continue;
                ArrayDeque<Integer> queue = new ArrayDeque<>();
                queue.add(y * size + x);
                dark[y][x] = false;
                int pixels = 0;
                while (!queue.isEmpty()) {
                    int index = queue.removeFirst();
                    int row = index / size, col = index % size;
                    pixels++;
                    int[][] neighbours = {{row - 1, col}, {row + 1, col}, {row, col - 1}, {row, col + 1}};
                    for (int[] point : neighbours) {
                        int r = point[0], c = point[1];
                        if (r >= 0 && r < size && c >= 0 && c < size && dark[r][c]) {
                            dark[r][c] = false;
                            queue.add(r * size + c);
                        }
                    }
                }
                if (pixels >= 12) count++;
            }
        }
        return count;
    }

    private static void layoutRecursively(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested) layoutRecursively(nested);
        }
    }

    private static void awaitEdtDelay() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            Timer timer = new Timer(650, event -> done.countDown());
            timer.setRepeats(false);
            timer.start();
        });
        assertTrue(done.await(3, TimeUnit.SECONDS));
    }
}
