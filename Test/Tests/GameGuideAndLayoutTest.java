package Tests;

import static Tests.OfriTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import Model.*;
import View.GameView;
import View.OpponentSelectionView;
import View.QuestionView;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Timer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class GameGuideAndLayoutTest {
    @ParameterizedTest
    @EnumSource(Difficulty.class)
    void guideShowsMarkersForTheCurrentDifficulty(Difficulty difficulty) throws Exception {
        edt(() -> {
            GameView view = new GameView();
            view.setBoard(TestBoards.create(difficulty));
            JButton toggle = button(view, "Show rules");
            JButton legend = button(view, "Board legend");
            assertFalse(visibleWithin(legend, view));
            toggle.doClick(0);
            assertTrue(visibleWithin(legend, view));
            assertEquals("Hide rules", toggle.getText());
            toggle.doClick(0);
            assertFalse(visibleWithin(legend, view));
            toggle.doClick(0);
            BufferedImage safe = marker(view, "Safe square");
            assertEquals(difficulty == Difficulty.HARD
                    ? new Color(248, 243, 231).getRGB() : new Color(183, 224, 188).getRGB(),
                    safe.getRGB(3, 3));
            if (difficulty == Difficulty.HARD) {
                assertEquals(new Color(238, 185, 94).getRGB(), safe.getRGB(12, 12));
                assertEquals(new Color(202, 55, 65).getRGB(), marker(view, "RED arrow").getRGB(12, 12));
                assertEquals(new Color(49, 99, 202).getRGB(), marker(view, "BLUE arrow").getRGB(12, 12));
                assertEquals(new Color(35, 150, 83).getRGB(), marker(view, "GREEN arrow").getRGB(12, 12));
                assertEquals(new Color(224, 177, 24).getRGB(), marker(view, "YELLOW arrow").getRGB(12, 12));
                BufferedImage gift = marker(view, "Surprise");
                Color ribbon = new Color(gift.getRGB(12, 15));
                assertTrue(ribbon.getRed() > ribbon.getGreen() && ribbon.getGreen() > ribbon.getBlue(),
                        "The HARD gift has a warm ribbon through its center");
            }
            assertNotNull(findMarker(view, "Start"));
            assertNotNull(findMarker(view, "Home lane"));
            boolean hasSpecialSquares = difficulty != Difficulty.EASY;
            for (String label : List.of("Surprise", "Easy question", "Medium question", "Hard question")) {
                assertEquals(hasSpecialSquares, findMarker(view, label) != null, label);
            }
            assertEquals(hasSpecialSquares, find(view, JTextArea.class,
                    area -> area.getText().contains("N is the multiplier die value")) != null);
        });
    }

    @Test
    void activePlayerAnimationsStopWhenHiddenAndWhenTheGameEnds() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Field beaconTimer = timerField(GameView.class, "turnPulse");
        Field boardTimer = timerField(View.BoardView.class, "activePlayerTimer");
        edt(() -> {
            GameView view = new GameView();
            Timer beacon = (Timer) beaconTimer.get(view);
            Timer castle = (Timer) boardTimer.get(view.getBoardView());
            Player red = new Player("Dana", PlayerColor.RED, 1);
            Player blue = new Player("Dana", PlayerColor.BLUE, 5);
            Game game = new Game(List.of(red, blue), TestBoards.create(Difficulty.EASY),
                    Difficulty.EASY, (state, roll) -> false);
            JFrame frame = new JFrame();
            try {
                frame.setContentPane(view);
                frame.setSize(900, 680);
                frame.setVisible(true);
                view.getBoardView().onGameStateChanged(game);
                view.onGameStateChanged(game);
                assertTrue(beacon.isRunning());
                assertTrue(castle.isRunning());

                view.setVisible(false);
                assertFalse(beacon.isRunning());
                assertFalse(castle.isRunning());
                view.setVisible(true);
                assertTrue(beacon.isRunning());
                assertTrue(castle.isRunning());

                red.getTokens().forEach(Token::finish);
                game.registerFinishedPlayer(red);
                game.getTurnManager().markGameFinished(game);
                view.getBoardView().onGameStateChanged(game);
                view.onGameStateChanged(game);
                assertFalse(beacon.isRunning());
                assertFalse(castle.isRunning());
            } finally {
                frame.dispose();
            }
            return null;
        });
    }

    @Test
    void compactGameKeepsTheGuideAnswersEventControlsAndHardTokenButtonsReachable() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        edt(() -> {
            JPanel events = new JPanel(new BorderLayout());
            GameView view = new GameView(events);
            Player red = new Player("Dana", PlayerColor.RED, 1);
            AtomicInteger tokenId = new AtomicInteger();
            AtomicInteger answer = new AtomicInteger(-1);
            AtomicInteger eventChoice = new AtomicInteger();
            view.setBoard(TestBoards.create(Difficulty.HARD));
            view.setCurrentPlayer(red);
            view.setTokenSelectionAction(tokenId::set);
            view.setTokenSelectionEnabled(true);
            JFrame frame = new JFrame();
            List<String> answers = List.of("First answer", "Second answer", "Third answer",
                    "A long fourth answer that needs to wrap when the window is narrow. ".repeat(6));
            QuestionView question = new QuestionView(answer::set);
            try {
                frame.setContentPane(view);
                frame.setSize(950, 680);
                frame.setVisible(true);
                events.add(question, BorderLayout.CENTER);
                question.showQuestion("Which answer remains readable?", answers);
                frame.validate();
                assertFalse(compactDockVisible(view));

                frame.setSize(680, 680);
                frame.validate();
                assertTrue(view.getWidth() < 740);
                assertTrue(compactDockVisible(view));
                for (String text : answers) assertReachable(button(question, text));
                button(question, answers.getLast()).doClick(0);
                assertEquals(3, answer.get());
                question.showContinue(() -> eventChoice.set(1));
                JButton next = button(question, "Continue");
                frame.validate();
                assertReachable(next);
                next.doClick(0);
                assertEquals(1, eventChoice.get());

                button(view, "Show rules").doClick(0);
                frame.validate();
                JButton legend = button(view, "Board legend");
                assertReachable(legend);
                legend.doClick(0);
                events.removeAll();
                events.add(new OpponentSelectionView("Select a token", List.of(1, 2, 3, 4),
                        n -> "Opponent token " + n, eventChoice::set), BorderLayout.CENTER);
                view.revalidate();
                frame.validate();
                JButton opponent = button(events, "Opponent token 4");
                assertReachable(opponent);
                opponent.doClick(0);
                assertEquals(4, eventChoice.get());

                for (int i = 1; i <= 4; i++) assertReachable(button(view, Integer.toString(i)));
                button(view, "4").doClick(0);
                assertEquals(red.getTokens().getLast().getId(), tokenId.get());
                frame.setSize(950, 680);
                frame.validate();
                assertFalse(compactDockVisible(view));
                assertReachable(button(view, "Board legend"));
            } finally {
                frame.dispose();
            }
        });
    }

    @Test void rulesReopenAtBeginningAndLegendRemainsReachableAtEnlargedText() throws Exception {
        GameView view = edt(() -> {
            GameView result = new GameView();
            result.setBoard(TestBoards.create(Difficulty.HARD));
            result.setAccessProfile(AccessProfile.defaults().withTextPercent(200));
            result.setSize(660,680);
            button(result,"Show rules").doClick(0);
            layoutTree(result);
            layoutTree(result);
            return result;
        });
        edt(() -> {
            JScrollPane rules = find(view,JScrollPane.class, pane ->
                    "Game rules and board legend".equals(pane.getAccessibleContext().getAccessibleName()));
            assertNotNull(rules);
            assertEquals(0,rules.getVerticalScrollBar().getValue());
            button(view,"Board legend").doClick(0);
            assertTrue(rules.getVerticalScrollBar().getValue() > 0);
            button(view,"Hide rules").doClick(0);
            button(view,"Show rules").doClick(0);
            layoutTree(view);
        });
        edt(() -> {
            JScrollPane rules = find(view,JScrollPane.class, pane ->
                    "Game rules and board legend".equals(pane.getAccessibleContext().getAccessibleName()));
            assertEquals(0,rules.getVerticalScrollBar().getValue());
            JLabel first = find(view,JLabel.class, label -> "Take your turn".equals(label.getText()));
            assertEquals(30f,first.getFont().getSize2D());
            view.setAccessProfile(AccessProfile.defaults());
            assertEquals(15f,first.getFont().getSize2D());
        });
    }

    private static void layoutTree(java.awt.Container container) {
        container.doLayout();
        for (java.awt.Component child : container.getComponents())
            if (child instanceof java.awt.Container nested) layoutTree(nested);
    }

    private static void assertReachable(JButton button) {
        Rectangle bounds = new Rectangle(0, 0, button.getWidth(), button.getHeight());
        assertTrue(button.isShowing() && !bounds.isEmpty(), button.getText());
        button.scrollRectToVisible(bounds);
        Rectangle visible = button.getVisibleRect();
        assertTrue(visible.contains(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2),
                () -> button.getText() + " is clipped: " + visible + " in " + bounds);
    }

    private static boolean compactDockVisible(GameView view) {
        return find(view, JScrollPane.class, pane -> pane.isShowing()
                && "Game controls and guide".equals(pane.getAccessibleContext().getAccessibleName())) != null;
    }

    private static Field timerField(Class<?> view, String name) throws ReflectiveOperationException {
        Field field = view.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static JLabel findMarker(GameView view, String name) {
        return find(view, JLabel.class, label -> name.equals(label.getAccessibleContext().getAccessibleName()));
    }

    private static BufferedImage marker(GameView view, String name) {
        JLabel label = findMarker(view, name);
        assertNotNull(label, name);
        var icon = label.getIcon();
        assertNotNull(icon, name);
        BufferedImage image = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            icon.paintIcon(label, graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static boolean visibleWithin(java.awt.Component item, GameView view) {
        while (item != view) {
            if (item == null || !item.isVisible()) return false;
            item = item.getParent();
        }
        return true;
    }
}
