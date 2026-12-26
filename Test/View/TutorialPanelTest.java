package View;

import Model.AccessProfile;
import Model.BoardPosition;
import Model.BonusContracts.*;
import Model.Difficulty;
import Model.ExtraContracts.TutorialState;
import Model.ExtraContracts.TutorialStep;
import Model.PendingEventType;
import Model.PlayerColor;
import Model.RollKind;
import Model.SquareType;
import Model.TokenState;
import Model.TopicId;
import Model.TurnPhase;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TutorialPanelTest {
    private static final UUID GAME = UUID.randomUUID();
    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID ANSWER_EVENT = UUID.randomUUID();
    private static final PlayerColor RED = PlayerColor.RED;
    private static final PlayerColor BLUE = PlayerColor.BLUE;
    private static final BoardPosition DESTINATION = new BoardPosition("route", 1);
    private static final QuestionDto QUESTION = new QuestionDto(21, TopicId.REVIEWS,
            Difficulty.EASY, "What is the purpose of a peer review?",
            List.of("Find defects", "Increase waiting time", "Remove tests", "Skip design"));
    private static final TokenDto RED_TOKEN = new TokenDto(8, RED, TokenState.CASTLE,
            null, null, .25, .25);
    private static final TokenDto BLUE_TOKEN = new TokenDto(19, BLUE, TokenState.CASTLE,
            null, null, .75, .75);

    @Test
    void skippingAnUnansweredQuestionLocksChoicesWithoutSubmitting() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new TutorialPanel();
            var skips = new AtomicInteger();
            panel.setAction(command -> fail("Skipping must not answer the question"));
            panel.setSkipAction(skips::incrementAndGet);
            var pending = new PendingDto(EVENT, PendingEventType.QUESTION, BLUE, QUESTION,
                    List.of(), List.of(), false);
            panel.render(state(TutorialStep.QUESTION),
                    frame(8, Set.of(CommandType.ANSWER), pending, null, false, false));
            assertTrue(button(panel, "tutorialANSWER2").isEnabled());
            click(panel, "tutorialSkip");
            click(panel, "tutorialSkip");
            assertEquals(1, skips.get());
            assertFalse(button(panel, "tutorialANSWER2").isEnabled());
            assertFalse(raw(panel, "tutorialFeedback").contains("Correct answer:"));
        });
    }

    @Test
    void allNineStagesDisplayAuthoritativeInstructionsWithoutIssuingCommands() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            List<Command> commands = new ArrayList<>();
            panel.setAction(commands::add);
            for (TutorialStep step : TutorialStep.values()) {
                String instruction = "Instruction for " + step;
                panel.render(new TutorialState(step, instruction, false), frame(1, Set.of(CommandType.ROLL)));
                assertTrue(raw(panel, "tutorialProgress").contains(
                        "Step " + (step.ordinal() + 1) + " of 9"));
                assertEquals(instruction, raw(panel, "tutorialInstruction"));
                assertTrue(find(panel, "tutorialBoardScroll", JScrollPane.class).isVisible());
            }
            assertTrue(commands.isEmpty());
        });
    }

    @Test
    void instructionalNextUsesControllerNavigationAndNeverSendsAnInventedEngineCommand() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            List<Command> commands = new ArrayList<>();
            panel.setAction(commands::add);
            panel.render(state(TutorialStep.SETUP), frame(2, Set.of(CommandType.ROLL)));
            assertNull(findOrNull(panel, "tutorialROLL", JButton.class));
            assertFalse(button(panel, "tutorialBack").isEnabled());
            click(panel, "tutorialNext");
            assertEquals(1, commands.size());
            assertNull(commands.getFirst());
            assertFalse(button(panel, "tutorialNext").isEnabled());

            panel.render(state(TutorialStep.ACCESSIBILITY), null);
            AtomicInteger informational = new AtomicInteger();
            panel.setNextAction(informational::incrementAndGet);
            click(panel, "tutorialNext");
            assertEquals(1, informational.get());
            assertEquals(1, commands.size());
        });
    }

    @Test
    void rollDoesNotAllowNextToBypassRequiredActionAndLocksUntilRender() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            List<Command> commands = new ArrayList<>();
            panel.setAction(commands::add);
            panel.render(state(TutorialStep.ROLL), frame(7, Set.of(CommandType.ROLL,
                    CommandType.PAUSE, CommandType.ABANDON)));
            assertFalse(button(panel, "tutorialNext").isEnabled());
            assertNull(findOrNull(panel, "tutorialPAUSE", JButton.class));
            click(panel, "tutorialROLL");
            click(panel, "tutorialROLL");
            assertEquals(1, commands.size());
            Command first = commands.getFirst();
            assertEquals(CommandType.ROLL, first.type());
            assertEquals(RED, first.actor());
            assertEquals(7, first.expectedVersion());
            assertNull(first.value());
            assertFalse(button(panel, "tutorialROLL").isEnabled());
            panel.showError("Retry the roll.");
            assertEquals("Retry the roll.", raw(panel, "tutorialStatus"));
            assertTrue(button(panel, "tutorialROLL").isEnabled());
            click(panel, "tutorialROLL");
            assertNotEquals(first.commandId(), commands.getLast().commandId());
        });
    }

    @Test
    void onlyLegalTokensAreAvailableAndBoardKeyboardUsesSameCallback() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            AtomicReference<Command> command = new AtomicReference<>();
            panel.setAction(command::set);
            panel.render(state(TutorialStep.CHOOSE_TOKEN), frame(4, Set.of(CommandType.SELECT_TOKEN)));
            assertTrue(button(panel, "tutorialSELECT_TOKEN8").isEnabled());
            assertEquals("Choose Red token R1", button(panel, "tutorialSELECT_TOKEN8").getAccessibleContext().getAccessibleName());
            assertNull(findOrNull(panel, "tutorialSELECT_TOKEN19", JButton.class));
            assertFalse(button(panel, "tutorialNext").isEnabled());
            BoardView board = find(panel, "tutorialDemoBoard", BoardView.class);
            assertTrue(board.getAccessibleContext().getAccessibleDescription().contains("Legal token IDs: [8]"));
            board.getActionMap().get("nextSnapshotToken").actionPerformed(null);
            assertTrue(board.getAccessibleContext().getAccessibleDescription().contains("Preview token 8"));
            board.getActionMap().get("chooseSnapshotToken").actionPerformed(null);
            assertEquals(CommandType.SELECT_TOKEN, command.get().type());
            assertEquals(8, command.get().value());
            assertEquals(4, command.get().expectedVersion());
            assertFalse(board.isEnabled());
        });
    }

    @Test
    void questionsUsePendingActorAndDoNotExposeAnOldAnswerBeforeSubmission() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            AtomicReference<Command> sent = new AtomicReference<>();
            AtomicReference<String> spoken = new AtomicReference<>();
            panel.setAction(sent::set);
            panel.setReadAloudAction(spoken::set);
            PendingDto pending = new PendingDto(EVENT, PendingEventType.QUESTION, BLUE, QUESTION,
                    List.of(), List.of(), false);
            AnswerDto old = new AnswerDto(QUESTION.id(), 0, 0, true, 1);
            panel.render(state(TutorialStep.QUESTION),
                    frame(8, Set.of(CommandType.ANSWER), pending, old, false, false));
            assertEquals(QUESTION.text(), raw(panel, "tutorialQuestion"));
            assertFalse(raw(panel, "tutorialFeedback").contains("Correct"));
            assertFalse(button(panel, "tutorialNext").isEnabled());
            click(panel, "tutorialRead");
            assertTrue(spoken.get().contains("A. Find defects"));
            assertFalse(spoken.get().contains("Correct answer:"));
            click(panel, "tutorialANSWER2");
            assertEquals(CommandType.ANSWER, sent.get().type());
            assertEquals(BLUE, sent.get().actor());
            assertEquals(2, sent.get().value());
            assertEquals(8, sent.get().expectedVersion());

            var answered = new AnswerDto(QUESTION.id(), 2, 0, false, -1);
            var ack = new PendingDto(EVENT, PendingEventType.QUESTION, BLUE, QUESTION,
                    List.of(), List.of(), true);
            panel.render(state(TutorialStep.QUESTION),
                    frame(9, Set.of(CommandType.ACK), ack, answered, false, false));
            assertTrue(raw(panel, "tutorialFeedback").contains("Incorrect."));
            assertTrue(raw(panel, "tutorialFeedback").contains("Correct answer: Find defects"));
            assertNull(findOrNull(panel, "tutorialANSWER2", JButton.class));
            click(panel, "tutorialNext");
            assertEquals(CommandType.ACK, sent.get().type());
            assertEquals(BLUE, sent.get().actor());
            assertEquals(9, sent.get().expectedVersion());
        });
    }

    @Test
    void surpriseOpponentActionsUseOnlyEligibleTargetsAndTokens() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            AtomicReference<Command> sent = new AtomicReference<>();
            panel.setAction(sent::set);
            PendingDto choose = new PendingDto(EVENT, PendingEventType.OPPONENT_SELECTION,
                    RED, null, List.of(BLUE), List.of(), false);
            panel.render(state(TutorialStep.SURPRISE),
                    frame(10, Set.of(CommandType.SELECT_OPPONENT), choose, null, false, false));
            assertNull(findOrNull(panel, "tutorialSELECT_OPPONENTGREEN", JButton.class));
            click(panel, "tutorialSELECT_OPPONENTBLUE");
            assertEquals(CommandType.SELECT_OPPONENT, sent.get().type());
            assertEquals(BLUE, sent.get().targetColor());
            assertEquals(RED, sent.get().actor());

            PendingDto token = new PendingDto(EVENT, PendingEventType.OPPONENT_TOKEN_SELECTION,
                    RED, null, List.of(), List.of(19), false);
            panel.render(state(TutorialStep.SURPRISE),
                    frame(11, Set.of(CommandType.SELECT_OPPONENT_TOKEN), token, null, false, false));
            assertNull(findOrNull(panel, "tutorialSELECT_OPPONENT_TOKEN8", JButton.class));
            click(panel, "tutorialSELECT_OPPONENT_TOKEN19");
            assertEquals(CommandType.SELECT_OPPONENT_TOKEN, sent.get().type());
            assertEquals(19, sent.get().value());
            assertEquals(RED, sent.get().actor());
        });
    }

    @Test
    void backAndSkipAreSeparateCallbacksAndCompletionReturnsToStart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            AtomicInteger backs = new AtomicInteger();
            AtomicInteger skips = new AtomicInteger();
            AtomicInteger returns = new AtomicInteger();
            panel.setBackAction(backs::incrementAndGet);
            panel.setSkipAction(skips::incrementAndGet);
            panel.setReturnAction(returns::incrementAndGet);
            panel.setAction(command -> fail("Navigation must not issue a game command"));
            panel.render(state(TutorialStep.FINISH), terminal());
            click(panel, "tutorialBack");
            assertEquals(1, backs.get());
            // Back may legitimately render an earlier demo version.
            panel.render(state(TutorialStep.BLOCK_CAPTURE), frame(1, Set.of(CommandType.SELECT_TOKEN)));
            assertTrue(button(panel, "tutorialSELECT_TOKEN8").isEnabled());
            click(panel, "tutorialSkip");
            assertEquals(1, skips.get());
            panel.render(new TutorialState(TutorialStep.ACCESSIBILITY,
                    "You completed the tutorial.", true), terminal());
            assertEquals("Tutorial complete", raw(panel, "tutorialProgress"));
            assertEquals("Return to start", button(panel, "tutorialNext").getText());
            assertFalse(button(panel, "tutorialBack").isEnabled());
            assertFalse(button(panel, "tutorialSkip").isEnabled());
            click(panel, "tutorialNext");
            assertEquals(1, returns.get());
        });
    }

    @Test
    void callbackFailureKeepsStepAndPausedOrAbandonedFramesCannotDispatch() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            panel.setAction(command -> { throw new IllegalStateException("Rejected"); });
            panel.render(state(TutorialStep.ROLL), frame(3, Set.of(CommandType.ROLL)));
            click(panel, "tutorialROLL");
            assertTrue(button(panel, "tutorialROLL").isEnabled());
            assertTrue(raw(panel, "tutorialStatus").contains("Please try again."));
            assertTrue(raw(panel, "tutorialProgress").contains("Step 2 of 9"));
            for (boolean paused : List.of(true, false)) {
                panel.render(state(TutorialStep.ROLL), frame(3, Set.of(CommandType.ROLL),
                        null, null, paused, !paused));
                assertNull(findOrNull(panel, "tutorialROLL", JButton.class));
                assertFalse(button(panel, "tutorialNext").isEnabled());
            }
        });
    }

    @Test
    void accessibilityNarrationAndResizeRespectCurrentProfile() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            AtomicInteger narration = new AtomicInteger();
            panel.setReadAloudAction(text -> narration.incrementAndGet());
            panel.setAction(command -> {});
            AccessProfile profile = new AccessProfile(200, 200, AccessProfile.ColorMode.MONOCHROME,
                    true, true, false, true, true, AccessProfile.TimingMode.FLEXIBLE);
            panel.setAccessProfile(profile);
            panel.render(state(TutorialStep.MOVE), frame(2, Set.of(CommandType.SELECT_TOKEN)));
            assertEquals(1, narration.get());
            assertEquals(Color.BLACK, panel.getBackground());
            assertEquals(32, find(panel, "tutorialInstruction", JLabel.class).getFont().getSize());
            for (Dimension size : List.of(new Dimension(400, 480), new Dimension(950, 720))) {
                panel.setSize(size);
                layoutTree(panel);
                JScrollPane boardScroll = find(panel, "tutorialBoardScroll", JScrollPane.class);
                // Deliver resize synchronously; headless tests have no native window.
                for (var listener : boardScroll.getComponentListeners())
                    listener.componentResized(new java.awt.event.ComponentEvent(boardScroll,
                            java.awt.event.ComponentEvent.COMPONENT_RESIZED));
                layoutTree(panel);
                assertTrue(boardScroll.getWidth() <= panel.getWidth());
                JLabel instruction = find(panel, "tutorialInstruction", JLabel.class);
                assertTrue(instruction.getPreferredSize().width <= instruction.getWidth(),
                        "Instruction must reflow instead of clipping horizontally");
                assertTrue(boardScroll.getViewport().getView().getPreferredSize().width
                        >= Math.min(boardScroll.getWidth(), boardScroll.getHeight()));
                BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = image.createGraphics();
                try { panel.paint(graphics); } finally { graphics.dispose(); }
                assertNotEquals(0, image.getRGB(5, 5));
            }
            click(panel, "tutorialRead");
            assertEquals(2, narration.get());
        });
    }

    private static TutorialState state(TutorialStep step) {
        return new TutorialState(step, "Follow the instruction for " + step + ".", false);
    }

    private static GameSnapshot frame(long version, Set<CommandType> allowed) {
        return frame(version, allowed, null, null, false, false);
    }

    private static GameSnapshot frame(long version, Set<CommandType> allowed, PendingDto pending,
                                      AnswerDto answer, boolean paused, boolean abandoned) {
        return new GameSnapshot(GAME, version, Difficulty.EASY, List.of(), cells(),
                List.of(RED_TOKEN, BLUE_TOKEN), RED,
                pending != null ? TurnPhase.WAITING_FOR_EVENT : TurnPhase.WAITING_FOR_SELECTION,
                new RollDto(6, null, RollKind.NORMAL, 6, 6),
                List.of(new MoveDto(8, List.of(DESTINATION), DESTINATION, TokenState.COMMON_PATH)),
                allowed, pending, answer, answer == null ? null : ANSWER_EVENT,
                List.of(), paused, abandoned, 0, "", Instant.EPOCH);
    }

    private static GameSnapshot terminal() {
        return new GameSnapshot(GAME, 15, Difficulty.EASY, List.of(), cells(),
                List.of(RED_TOKEN, BLUE_TOKEN), null, TurnPhase.GAME_FINISHED, null,
                List.of(), Set.of(), null, null, null, List.of(RED, BLUE),
                false, false, 0, "", Instant.EPOCH);
    }

    private static List<CellDto> cells() {
        return List.of(new CellDto("route", 1, SquareType.NORMAL, null, null,
                .4, .4, .05, .05));
    }

    private static void layoutTree(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents())
            if (child instanceof Container container) layoutTree(container);
    }

    private static void click(TutorialPanel p, String name) { button(p, name).doClick(0); }

    private static JButton button(TutorialPanel p, String name) { return find(p, name, JButton.class); }

    private static String raw(TutorialPanel p, String name) {
        Object raw = find(p, name, JLabel.class).getClientProperty("rawText");
        return raw == null ? "" : raw.toString();
    }

    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        T match = findOrNull(root, name, type);
        assertNotNull(match, "Missing component " + name);
        return match;
    }

    private static <T extends Component> T findOrNull(Container root, String name, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (name.equals(child.getName()) && type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) {
                T match = findOrNull(container, name, type);
                if (match != null) return match;
            }
        }
        return null;
    }
}
