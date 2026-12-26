package Controller;

import Model.BonusContracts.*;
import Model.Difficulty;
import Model.EngineFactory;
import Model.ExtraContracts.TutorialState;
import Model.ExtraContracts.TutorialStep;
import Model.GameEngine;
import Model.GameJournal;
import Model.LearningAnalyticsService;
import Model.PlayerColor;
import Model.Question;
import Model.QuestionRepository;
import Model.TokenState;
import Model.TurnPhase;
import View.TutorialPanel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static Model.BonusContracts.CommandType.*;
import static Model.ExtraContracts.TutorialStep.SETUP;
import static Model.ExtraContracts.TutorialStep.CHOOSE_TOKEN;
import static Model.ExtraContracts.TutorialStep.MOVE;
import static Model.ExtraContracts.TutorialStep.QUESTION;
import static Model.ExtraContracts.TutorialStep.SURPRISE;
import static Model.ExtraContracts.TutorialStep.BLOCK_CAPTURE;
import static Model.ExtraContracts.TutorialStep.FINISH;
import static Model.ExtraContracts.TutorialStep.ACCESSIBILITY;
import static org.junit.jupiter.api.Assertions.*;

class TutorialControllerTest {
    @TempDir Path directory;
    private EngineFactory factory;
    private LearningAnalyticsService analytics;
    private TutorialController tutorial;

    @BeforeEach
    void setUp() {
        analytics = new LearningAnalyticsService(directory.resolve("learning.sqlite"));
        QuestionRepository forbidden = new QuestionRepository() {
            @Override public List<Question> loadAll() {
                throw new AssertionError("Tutorial must not load the real question bank");
            }
            @Override public void saveAll(List<Question> questions) {
                throw new AssertionError("Tutorial must not write the real question bank");
            }
        };
        factory = new EngineFactory(forbidden, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                () -> 0L, analytics);
        tutorial = new TutorialController(factory);
    }

    @Test
    void backThenSkipDiscardsPendingFeedbackAndRejectsItsLateAcknowledgement() {
        toQuestion();
        assertStep(QUESTION, act(ANSWER, 2));
        Command stale = command(ACK, null);
        assertStep(MOVE, tutorial.back());
        assertNull(tutorial.demoSnapshot().lastAnswer());
        assertTrue(tutorial.skip().completed());
        assertNull(tutorial.demoSnapshot());

        toQuestion();
        assertStep(QUESTION, act(ANSWER, 0));
        var feedback = tutorial.demoSnapshot();
        assertStep(QUESTION, tutorial.advance(stale));
        assertEquals(feedback, tutorial.demoSnapshot());
        assertStep(SURPRISE, act(ACK, null));
        tutorial.skip();
        assertTrue(new LearningAnalyticsService(directory.resolve("learning.sqlite")).aggregate().isEmpty());
    }

    @Test
    void startCreatesARealIndependentDemoAndRestartReplacesIt() {
        assertNull(tutorial.demoSnapshot());
        assertThrows(IllegalStateException.class, () -> tutorial.advance(null));
        assertThrows(IllegalStateException.class, tutorial::back);
        assertThrows(IllegalStateException.class, tutorial::skip);

        assertStep(SETUP, tutorial.start());
        GameSnapshot first = tutorial.demoSnapshot();
        assertEquals(0, first.version());
        assertEquals(2, first.players().size());
        assertEquals(8, first.tokens().size());
        assertTrue(first.tokens().stream().allMatch(t -> t.state() == TokenState.CASTLE));
        assertFalse(first.cells().isEmpty());
        assertStep(TutorialStep.ROLL, tutorial.advance(null));
        assertStep(CHOOSE_TOKEN, act(ROLL, null));
        assertStep(SETUP, tutorial.start());
        GameSnapshot second = tutorial.demoSnapshot();
        assertNotEquals(first.gameId(), second.gameId());
        assertTrue(second.version() > first.version());
        assertEquals(first.cells(), second.cells());
        assertTrue(second.tokens().stream().allMatch(t -> t.state() == TokenState.CASTLE));
    }

    @Test
    void invalidNavigationWrongActorAndStaleCommandsCannotAdvanceOrMutateTheDemo() {
        tutorial.start();
        GameSnapshot setup = tutorial.demoSnapshot();
        assertStep(SETUP, act(ROLL, null));
        assertEquals(setup, tutorial.demoSnapshot());
        assertStep(TutorialStep.ROLL, tutorial.advance(null));
        GameSnapshot before = tutorial.demoSnapshot();

        assertStep(TutorialStep.ROLL, tutorial.advance(null));
        assertStep(TutorialStep.ROLL, tutorial.advance(new Command(UUID.randomUUID(), before.version() + 1,
                before.activePlayer(), ROLL, null, null)));
        assertStep(TutorialStep.ROLL, tutorial.advance(new Command(UUID.randomUUID(), before.version(),
                PlayerColor.BLUE, ROLL, null, null)));
        assertStep(TutorialStep.ROLL, tutorial.advance(new Command(UUID.randomUUID(), before.version(),
                null, ABANDON, null, null)));
        assertEquals(before, tutorial.demoSnapshot());

        assertStep(CHOOSE_TOKEN, act(ROLL, null));
        assertEquals(6, tutorial.demoSnapshot().roll().regular());
        GameSnapshot choosing = tutorial.demoSnapshot();
        assertStep(CHOOSE_TOKEN, tutorial.advance(null));
        assertStep(CHOOSE_TOKEN, act(SELECT_TOKEN, 999));
        assertStep(CHOOSE_TOKEN, act(ANSWER, 0));
        assertEquals(choosing, tutorial.demoSnapshot());
        assertStep(MOVE, act(SELECT_TOKEN, 2));
        assertEquals(TokenState.COMMON_PATH, token(tutorial.demoSnapshot(), 2).state());
        assertStep(MOVE, tutorial.advance(null));
        assertStep(MOVE, act(ROLL, null));
        assertStep(QUESTION, act(SELECT_TOKEN, 2));
    }

    @Test
    void replayedCommandDoesNotPerformAnotherActionEvenAfterBack() {
        tutorial.start();
        tutorial.advance(null);
        Command roll = command(ROLL, null);
        assertStep(CHOOSE_TOKEN, tutorial.advance(roll));
        GameSnapshot afterRoll = tutorial.demoSnapshot();
        assertStep(CHOOSE_TOKEN, tutorial.advance(roll));
        assertEquals(afterRoll, tutorial.demoSnapshot());

        assertStep(TutorialStep.ROLL, tutorial.back());
        GameSnapshot beforeRoll = tutorial.demoSnapshot();
        assertStep(TutorialStep.ROLL, tutorial.advance(roll));
        assertEquals(beforeRoll, tutorial.demoSnapshot());
        assertStep(CHOOSE_TOKEN, act(ROLL, null));
        assertEquals(6, tutorial.demoSnapshot().roll().regular());
    }

    @Test
    void neverAcceptedRollFromOldCheckpointIsRejectedAfterBackAndRestart() {
        tutorial.start();
        tutorial.advance(null);
        Command delayedBeforeBack = command(ROLL, null);
        assertStep(CHOOSE_TOKEN, act(ROLL, null));
        assertStep(TutorialStep.ROLL, tutorial.back());
        GameSnapshot afterBack = tutorial.demoSnapshot();
        assertNotEquals(delayedBeforeBack.expectedVersion(), afterBack.version());
        assertStep(TutorialStep.ROLL, tutorial.advance(delayedBeforeBack));
        assertEquals(afterBack, tutorial.demoSnapshot());

        Command delayedBeforeRestart = command(ROLL, null);
        tutorial.start();
        tutorial.advance(null);
        GameSnapshot afterRestart = tutorial.demoSnapshot();
        assertNotEquals(delayedBeforeRestart.expectedVersion(), afterRestart.version());
        assertStep(TutorialStep.ROLL, tutorial.advance(delayedBeforeRestart));
        assertEquals(afterRestart, tutorial.demoSnapshot());
        assertStep(CHOOSE_TOKEN, act(ROLL, null));
    }

    @Test
    void backRestoresAnExactCheckpointAndAllowsDifferentLegalChoices() {
        tutorial.start();
        tutorial.advance(null);
        act(ROLL, null);
        GameSnapshot choose = tutorial.demoSnapshot();
        act(SELECT_TOKEN, 1);
        assertStep(QUESTION, moveToQuestion(1));

        assertStep(MOVE, tutorial.back());
        assertEquals(TokenState.COMMON_PATH, token(tutorial.demoSnapshot(), 1).state());
        assertTrue(tutorial.demoSnapshot().version() > choose.version());
        assertStep(CHOOSE_TOKEN, tutorial.back());
        assertTrue(tutorial.demoSnapshot().version() > choose.version());
        assertEquals(choose, TutorialController.withVersion(tutorial.demoSnapshot(), choose.version()));

        assertStep(MOVE, act(SELECT_TOKEN, 4));
        assertEquals(TokenState.CASTLE, token(tutorial.demoSnapshot(), 1).state());
        assertEquals(TokenState.COMMON_PATH, token(tutorial.demoSnapshot(), 4).state());
        assertStep(QUESTION, moveToQuestion(4));
    }

    @Test
    void allFourQuestionOptionsHaveRealFeedbackAndRequireAcknowledgement() {
        for (int selected = 0; selected < 4; selected++) {
            toQuestion();
            GameSnapshot before = tutorial.demoSnapshot();
            assertNull(before.lastAnswer());
            assertNotNull(before.pending().question());
            assertStep(QUESTION, tutorial.advance(null));
            assertStep(QUESTION, act(ACK, null));
            assertEquals(before, tutorial.demoSnapshot());
            assertStep(QUESTION, act(ANSWER, selected));

            GameSnapshot feedback = tutorial.demoSnapshot();
            assertNotNull(feedback.lastAnswerEventId());
            assertTrue(feedback.pending().requiresAck());
            assertEquals(selected, feedback.lastAnswer().selectedIndex());
            assertEquals(2, feedback.lastAnswer().correctIndex());
            assertEquals(selected == 2, feedback.lastAnswer().correct());
            assertStep(QUESTION, tutorial.advance(null));
            assertStep(SURPRISE, act(ACK, null));
        }
    }

    @Test
    void surpriseShowsTheActualEffectAndWaitsForTheEntireAcknowledgementChain() {
        toSurprise();
        GameSnapshot before = tutorial.demoSnapshot();
        assertStep(SURPRISE, act(SELECT_TOKEN, 1));
        GameSnapshot landed = tutorial.demoSnapshot();
        assertEquals(10, token(landed, 1).index());
        assertTrue(landed.notice().contains("backward"));
        assertTrue(landed.allowedCommands().contains(ACK));
        assertStep(SURPRISE, tutorial.advance(null));
        assertStep(SURPRISE, act(ACK, null));

        GameSnapshot moved = tutorial.demoSnapshot();
        assertEquals(7, token(moved, 1).index());
        assertTrue(moved.allowedCommands().contains(ACK));
        assertStep(BLOCK_CAPTURE, act(ACK, null));
        assertNotEquals(before.gameId(), tutorial.demoSnapshot().gameId());
    }

    @Test
    void doubleBlockAndCaptureScenarioRejectsUnrelatedActionsAndRequiresActualCapture() {
        toBlock();
        GameSnapshot before = tutorial.demoSnapshot();
        TokenDto r1 = token(before, 1);
        TokenDto r2 = token(before, 2);
        assertEquals(PlayerColor.RED, r1.owner());
        assertEquals(r1.pathId(), r2.pathId());
        assertEquals(r1.index(), r2.index());
        assertEquals(PlayerColor.BLUE, before.activePlayer());
        assertEquals(19, token(before, 3).index());
        assertTrue(before.legalMoves().stream().anyMatch(m -> m.tokenId() == 6));
        assertStep(BLOCK_CAPTURE, act(ROLL, null));
        assertStep(BLOCK_CAPTURE, act(SELECT_TOKEN, 1));
        assertStep(BLOCK_CAPTURE, tutorial.advance(null));
        assertEquals(before, tutorial.demoSnapshot());

        TutorialState next = act(SELECT_TOKEN, 6);
        assertStep(FINISH, next);
        assertTrue(next.instruction().contains("Captured!"));
        assertNotEquals(before.gameId(), tutorial.demoSnapshot().gameId());
        assertStep(BLOCK_CAPTURE, tutorial.back());
        assertTrue(tutorial.demoSnapshot().version() > before.version());
        assertEquals(before, TutorialController.withVersion(tutorial.demoSnapshot(), before.version()));
    }

    @Test
    void allNineStepsEndWithARealGameWinnerButNoLearningWrites() {
        TutorialController other = new TutorialController(factory);
        other.start();
        GameSnapshot untouched = other.demoSnapshot();

        toFinish();
        GameSnapshot ending = tutorial.demoSnapshot();
        assertEquals(TurnPhase.WAITING_FOR_SELECTION, ending.phase());
        assertEquals(3, ending.players().stream().filter(p -> p.color() == PlayerColor.BLUE)
                .findFirst().orElseThrow().finishedTokens());
        assertEquals(TokenState.HOME_PATH, token(ending, 8).state());
        assertStep(FINISH, tutorial.advance(null));
        assertEquals(ending, tutorial.demoSnapshot());

        TutorialState access = act(SELECT_TOKEN, 8);
        assertStep(ACCESSIBILITY, access);
        GameSnapshot finalFrame = tutorial.demoSnapshot();
        assertEquals(TurnPhase.GAME_FINISHED, finalFrame.phase());
        assertEquals(List.of(PlayerColor.BLUE, PlayerColor.RED), finalFrame.ranking());
        assertEquals(TokenState.FINISHED, token(finalFrame, 8).state());
        assertTrue(access.instruction().contains("wins"));
        assertTrue(access.instruction().contains("narration"));
        assertFalse(access.completed());

        TutorialState done = tutorial.advance(null);
        assertEquals(ACCESSIBILITY, done.step());
        assertTrue(done.completed());
        assertEquals(finalFrame, tutorial.demoSnapshot());
        assertEquals(done, tutorial.advance(null));
        assertEquals(done, tutorial.back());
        assertEquals(done, tutorial.skip());
        assertEquals(untouched, other.demoSnapshot());
        assertTrue(analytics.aggregate().isEmpty());
    }

    @Test
    void skipDiscardsDemoWithoutCreatingAFinishedGameAndStartWorksAgain() {
        toQuestion();
        TutorialState skipped = tutorial.skip();
        assertTrue(skipped.completed());
        assertTrue(skipped.instruction().contains("skipped"));
        assertNull(tutorial.demoSnapshot());
        assertEquals(skipped, tutorial.advance(null));
        assertEquals(skipped, tutorial.back());
        assertEquals(skipped, tutorial.skip());
        assertTrue(analytics.aggregate().isEmpty());
        assertStep(SETUP, tutorial.start());
        assertNotNull(tutorial.demoSnapshot());
    }

    @Test
    void anotherRealEngineIsUnaffectedByTutorialProgress() {
        SessionSpec spec = new SessionSpec(GameMode.LOCAL, Difficulty.EASY, List.of(
                seat("Real red", PlayerColor.RED), seat("Real blue", PlayerColor.BLUE)));
        GameEngine live = factory.restore(new GameJournal(EngineFactory.RULES_VERSION, UUID.randomUUID(),
                Instant.EPOCH, 0, spec, List.of(), Map.of()));
        GameSnapshot original = live.snapshot();
        tutorial.start();
        tutorial.advance(null);
        act(ROLL, null);
        act(SELECT_TOKEN, 1);
        tutorial.skip();
        assertEquals(original, live.snapshot());
        assertTrue(live.journal().entries().isEmpty());
        assertTrue(live.finalResult().isEmpty());
        assertTrue(analytics.aggregate().isEmpty());
    }

    @Test
    void existingTutorialPanelCanDriveTheCompleteTutorialThroughCallbacks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TutorialPanel panel = new TutorialPanel();
            AtomicBoolean returned = new AtomicBoolean();
            panel.setAction(command -> panel.render(tutorial.advance(command), tutorial.demoSnapshot()));
            panel.setBackAction(() -> panel.render(tutorial.back(), tutorial.demoSnapshot()));
            panel.setSkipAction(() -> panel.render(tutorial.skip(), tutorial.demoSnapshot()));
            panel.setReturnAction(() -> returned.set(true));
            panel.render(tutorial.start(), tutorial.demoSnapshot());

            click(panel, "tutorialNext");
            assertFalse(button(panel, "tutorialNext").isEnabled());
            click(panel, "tutorialROLL");
            click(panel, "tutorialSELECT_TOKEN2");
            click(panel, "tutorialROLL");
            click(panel, "tutorialSELECT_TOKEN2");
            click(panel, "tutorialANSWER2");
            click(panel, "tutorialNext");
            click(panel, "tutorialSELECT_TOKEN1");
            click(panel, "tutorialNext");
            click(panel, "tutorialNext");
            click(panel, "tutorialSELECT_TOKEN6");
            click(panel, "tutorialSELECT_TOKEN8");
            assertEquals(TurnPhase.GAME_FINISHED, tutorial.demoSnapshot().phase());
            assertFalse(returned.get());
            click(panel, "tutorialNext");
            assertFalse(returned.get());
            click(panel, "tutorialNext");
            assertTrue(returned.get());
        });
        assertTrue(analytics.aggregate().isEmpty());
    }

    private void toQuestion() {
        tutorial.start();
        assertStep(TutorialStep.ROLL, tutorial.advance(null));
        assertStep(CHOOSE_TOKEN, act(ROLL, null));
        assertStep(MOVE, act(SELECT_TOKEN, 1));
        assertStep(QUESTION, moveToQuestion(1));
    }

    private TutorialState moveToQuestion(int id) {
        assertStep(MOVE, act(ROLL, null));
        return act(SELECT_TOKEN, id);
    }

    private void toSurprise() {
        toQuestion();
        assertStep(QUESTION, act(ANSWER, 2));
        assertStep(SURPRISE, act(ACK, null));
    }

    private void toBlock() {
        toSurprise();
        assertStep(SURPRISE, act(SELECT_TOKEN, 1));
        assertStep(SURPRISE, act(ACK, null));
        assertStep(BLOCK_CAPTURE, act(ACK, null));
    }

    private void toFinish() {
        toBlock();
        assertStep(FINISH, act(SELECT_TOKEN, 6));
    }

    private TutorialState act(CommandType type, Integer value) {
        return tutorial.advance(command(type, value));
    }

    private Command command(CommandType type, Integer value) {
        GameSnapshot s = tutorial.demoSnapshot();
        return new Command(UUID.randomUUID(), s.version(),
                s.pending() == null ? s.activePlayer() : s.pending().actor(), type, value, null);
    }

    private static TokenDto token(GameSnapshot snapshot, int id) {
        return snapshot.tokens().stream().filter(t -> t.tokenId() == id).findFirst().orElseThrow();
    }

    private static void assertStep(TutorialStep expected, TutorialState state) {
        assertEquals(expected, state.step(), state.instruction());
        assertFalse(state.completed());
    }

    private static PlayerSpec seat(String name, PlayerColor color) {
        return new PlayerSpec(UUID.randomUUID(), name, color, PlayerKind.HUMAN,
                null, List.of(), "default", "default");
    }

    private static void click(Container root, String name) {
        JButton b = button(root, name);
        assertTrue(b.isEnabled(), name + " must be enabled");
        b.doClick(0);
    }

    private static JButton button(Container root, String name) {
        JButton found = find(root, name);
        assertNotNull(found, "Missing button " + name);
        return found;
    }

    private static JButton find(Container root, String name) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton b && name.equals(b.getName())) return b;
            if (child instanceof Container c) {
                JButton result = find(c, name);
                if (result != null) return result;
            }
        }
        return null;
    }
}
