package Controller;

import Model.*;
import Model.BonusContracts.*;
import View.GameView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AccessibilityCoordinatorTest {
    @TempDir Path dir;
    private final RecordingAudio audio = new RecordingAudio();
    private static final UUID GAME = new UUID(0, 1);
    private static final PlayerDto RED = new PlayerDto(new UUID(0, 2), "Magi", PlayerColor.RED,
            PlayerKind.HUMAN, "avatar", "standard", 0);
    private static final PlayerDto BLUE = new PlayerDto(new UUID(0, 3), "Roni", PlayerColor.BLUE,
            PlayerKind.HUMAN, "avatar", "standard", 0);
    private static final QuestionDto QUESTION = new QuestionDto(7, TopicId.REQUIREMENTS,
            Difficulty.EASY, "Which requirement?", List.of("One", "Two", "Three", "Four"));

    private AccessibilityCoordinator coordinator() {
        return new AccessibilityCoordinator(new AccessibilityPreferences(dir.resolve("access.properties")), audio);
    }

    private static AccessProfile profile(int text, int board, boolean contrast, boolean narration,
                                         boolean sound, boolean hints) {
        return new AccessProfile(text, board, AccessProfile.ColorMode.STANDARD, contrast, narration,
                sound, true, hints, AccessProfile.TimingMode.STANDARD);
    }

    @Test void scalingUsesOriginalFontAndRestoresColorsAndHints() throws Exception {
        AccessibilityCoordinator c = coordinator();
        SwingUtilities.invokeAndWait(() -> {
            JPanel root = new JPanel();
            JButton button = new JButton("Next");
            button.setFont(new Font(Font.DIALOG, Font.BOLD, 16));
            button.setForeground(Color.BLUE);
            JTextField text = new JTextField("Question");
            text.setBackground(Color.YELLOW);
            text.setCaretColor(Color.BLUE);
            text.setToolTipText("Keep this");
            root.add(button); root.add(text);
            c.applyTo(root, profile(200, 100, true, false, false, true));
            assertEquals(32f, button.getFont().getSize2D());
            assertEquals(Color.WHITE, button.getForeground());
            assertEquals(Color.BLACK, text.getBackground());
            assertNotNull(button.getToolTipText());
            assertEquals("Keep this", text.getToolTipText());
            c.applyQuestionScale(root);
            assertEquals(32f, button.getFont().getSize2D());
            c.applyTo(root, profile(125, 100, true, false, false, true));
            assertEquals(20f, button.getFont().getSize2D());
            c.applyTo(root, AccessProfile.defaults());
            assertEquals(16f, button.getFont().getSize2D());
            assertEquals(Color.BLUE, button.getForeground());
            assertEquals(Color.YELLOW, text.getBackground());
            assertEquals(Color.BLUE, text.getCaretColor());
            assertNull(button.getToolTipText());
            assertEquals("Keep this", text.getToolTipText());
        });
    }

    @Test void newlyMountedPanelAndRealBoardReceiveTheCurrentProfile() throws Exception {
        AccessibilityCoordinator c = coordinator();
        SwingUtilities.invokeAndWait(() -> {
            GameView view = new GameView();
            c.applyTo(view, profile(200, 200, true, false, false, true));
            assertEquals(new Dimension(1280, 1280), view.getBoardView().getPreferredSize());
            assertEquals(Color.BLACK, view.getBoardView().getBackground());
            JPanel panel = new JPanel();
            JLabel label = new JLabel("New question");
            label.setFont(new Font(Font.DIALOG, Font.PLAIN, 14));
            panel.add(label);
            c.applyQuestionScale(panel);
            assertEquals(28f, label.getFont().getSize2D());
            c.applyTo(view, AccessProfile.defaults());
            c.applyQuestionScale(panel);
            assertEquals(new Dimension(640, 640), view.getBoardView().getPreferredSize());
            assertEquals(14f, label.getFont().getSize2D());
        });
    }

    @Test void announcesQuestionAndFourOptionsOnceAndNeverLeaksPreviousAnswer() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, true, false));
        PendingDto pending = pending(false);
        GameSnapshot asking = frame(GAME, 1, pending, null, null, false, false);
        c.onGameSnapshot(asking, List.of());
        assertEquals(1, audio.spoken.size());
        assertTrue(audio.last().contains("Magi (RED)"));
        for (int i = 0; i < 4; i++) assertTrue(audio.last().contains("Option " + (i + 1) + ": " + QUESTION.options().get(i)));
        assertFalse(audio.last().contains("Correct option"));
        c.onGameSnapshot(asking, List.of());
        assertEquals(1, audio.spoken.size());

        GameEvent answered = answerEvent(true);
        GameSnapshot feedback = frame(GAME, 2, new PendingDto(pending.eventId(), PendingEventType.QUESTION,
                PlayerColor.RED, null, List.of(), List.of(), true), answered.answer(), answered.eventId(), false, false);
        c.onGameSnapshot(feedback, List.of(answered));
        assertTrue(audio.last().contains("Answer correct. Correct option: 2."));
        assertEquals(2, audio.spoken.size());
        c.onGameSnapshot(feedback, List.of(answered));
        c.onGameSnapshot(asking, List.of());
        assertEquals(2, audio.spoken.size());
        // A repeated question may appear alongside recent historical feedback.
        GameSnapshot repeated = frame(GAME, 3, pending(false), answered.answer(), answered.eventId(), false, false);
        c.onGameSnapshot(repeated, List.of(answered, answerEvent(false)));
        assertEquals(3, audio.spoken.size());
        assertFalse(audio.last().contains("Correct option"));
        assertTrue(audio.sounds.isEmpty());
    }

    @Test void answerFeedbackFromSnapshotSurvivesMissingRecentEvents() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        GameEvent answered = answerEvent(false);
        GameSnapshot feedback = frame(GAME, 2, pending(true), answered.answer(), answered.eventId(), false, false);
        c.onGameSnapshot(feedback, List.of());
        assertTrue(audio.last().contains("Answer incorrect. Correct option: 2."));
        c.onGameSnapshot(feedback, List.of(answered));
        assertEquals(1, audio.spoken.size());
    }

    @Test void reenablingNarrationRepeatsOnlyCurrentlyConfirmedFeedback() {
        AccessibilityCoordinator c = coordinator();
        JPanel root = new JPanel();
        c.applyTo(root, profile(100, 100, false, false, true, false));
        PendingDto asking = pending(false);
        c.onGameSnapshot(frame(GAME, 1, asking, null, null, false, false), List.of());
        GameEvent answered = answerEvent(true);
        PendingDto ack = new PendingDto(asking.eventId(), PendingEventType.QUESTION,
                asking.actor(), null, List.of(), List.of(), true);
        GameSnapshot feedback = frame(GAME, 2, ack, answered.answer(), answered.eventId(), false, false);
        c.onGameSnapshot(feedback, List.of(answered));
        c.onGameSnapshot(feedback, List.of());
        c.applyTo(root, profile(100, 100, false, true, true, false));
        assertTrue(audio.last().contains("Answer correct. Correct option: 2."));
        c.applyTo(root, profile(100, 100, false, false, true, false));
        c.onGameSnapshot(frame(GAME, 3, pending(false), answered.answer(), answered.eventId(), false, false), List.of());
        c.applyTo(root, profile(100, 100, false, true, true, false));
        assertFalse(audio.last().contains("Correct option"));
    }

    @Test void unrelatedAcknowledgementNeverNarratesHistoricalFeedbackOnRestore() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        GameEvent old = answerEvent(false);
        PendingDto unrelated = new PendingDto(UUID.randomUUID(), PendingEventType.SPECIAL_TURN,
                PlayerColor.BLUE, null, List.of(), List.of(), true);
        GameSnapshot restored = frame(GAME, 9, unrelated, old.answer(), old.eventId(), false, false);
        c.onGameSnapshot(restored, List.of());
        assertTrue(audio.last().contains("Roni (BLUE)"));
        assertTrue(audio.last().contains("Continue."));
        assertFalse(audio.last().contains("Correct option"));
        c.resetGameTracking();
        c.onGameSnapshot(restored, List.of(old));
        assertFalse(audio.last().contains("Correct option"));
    }

    @Test void unrelatedAcknowledgementDoesNotPlayHistoricalAnswerSound() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, false, true, false));
        GameEvent old = answerEvent(true);
        PendingDto unrelated = new PendingDto(UUID.randomUUID(), PendingEventType.SPECIAL_TURN,
                PlayerColor.RED, null, List.of(), List.of(), true);
        c.onGameSnapshot(frame(GAME, 9, unrelated, old.answer(), old.eventId(), false, false), List.of(old));
        assertTrue(audio.sounds.isEmpty());
    }

    @Test void observedQuestionAcknowledgementAnnouncesNewAnswerWithoutRecentEvents() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        PendingDto asking = pending(false);
        c.onGameSnapshot(frame(GAME, 1, asking, null, null, false, false), List.of());
        GameEvent answered = answerEvent(true);
        PendingDto ack = new PendingDto(asking.eventId(), PendingEventType.QUESTION,
                asking.actor(), null, List.of(), List.of(), true);
        GameSnapshot feedback = frame(GAME, 2, ack, answered.answer(), answered.eventId(), false, false);
        c.onGameSnapshot(feedback, List.of());
        assertTrue(audio.last().contains("Answer correct. Correct option: 2."));
        int count = audio.spoken.size();
        c.onGameSnapshot(feedback, List.of(answered));
        assertEquals(count, audio.spoken.size());
    }

    @Test void unobservedQuestionAckWithoutQuestionOrActorEvidenceIsNotFeedback() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        GameEvent old = answerEvent(true);
        PendingDto ack = new PendingDto(UUID.randomUUID(), PendingEventType.QUESTION,
                PlayerColor.BLUE, null, List.of(), List.of(), true);
        c.onGameSnapshot(frame(GAME, 9, ack, old.answer(), old.eventId(), false, false), List.of(old));
        assertFalse(audio.last().contains("Correct option"));
    }

    @Test void aRepeatedQuestionCannotReuseItsPreviousAnswerEvent() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        GameEvent old = answerEvent(true);
        PendingDto asking = pending(false);
        c.onGameSnapshot(frame(GAME, 1, asking, old.answer(), old.eventId(), false, false), List.of());
        PendingDto ack = new PendingDto(asking.eventId(), PendingEventType.QUESTION,
                asking.actor(), QUESTION, List.of(), List.of(), true);
        c.onGameSnapshot(frame(GAME, 2, ack, old.answer(), old.eventId(), false, false), List.of(old));
        assertFalse(audio.last().contains("Correct option"));
    }

    @Test void answerEventForDifferentActorCannotOverrideMatchingQuestionPayload() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        GameEvent old = answerEvent(true);
        PendingDto ack = new PendingDto(UUID.randomUUID(), PendingEventType.QUESTION,
                PlayerColor.BLUE, QUESTION, List.of(), List.of(), true);
        c.onGameSnapshot(frame(GAME, 9, ack, old.answer(), old.eventId(), false, false), List.of(old));
        assertFalse(audio.last().contains("Correct option"));
    }

    @Test void soundsFallbackWhenNarrationUnavailableAndDoNotRepeat() {
        AccessibilityCoordinator c = coordinator();
        audio.available = false;
        c.applyTo(new JPanel(), profile(100, 100, false, true, true, false));
        GameEvent wrong = answerEvent(false);
        GameSnapshot feedback = frame(GAME, 2, pending(true), wrong.answer(), wrong.eventId(), false, false);
        c.onGameSnapshot(feedback, List.of(wrong));
        c.onGameSnapshot(feedback, List.of(wrong));
        assertEquals(List.of("ANSWERED:false"), audio.sounds);
        audio.available = true;
        GameEvent correct = answerEvent(true);
        c.onGameSnapshot(frame(GAME, 3, pending(true), correct.answer(), correct.eventId(), false, false), List.of(correct));
        assertEquals(1, audio.sounds.size());
        assertTrue(audio.last().contains("Answer correct"));
    }

    @Test void pauseResumeFinishAndRetiredGameAreAnnouncedOnlyOnChange() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        c.onGameSnapshot(frame(GAME, 1, null, null, null, true, false), List.of());
        assertTrue(audio.last().contains("Game paused."));
        assertTrue(audio.last().contains("Active time: 1 minutes 5 seconds."));
        c.onGameSnapshot(frame(GAME, 2, null, null, null, false, false), List.of());
        assertTrue(audio.last().contains("Game resumed."));
        c.onGameSnapshot(frame(GAME, 3, null, null, null, false, true), List.of());
        assertTrue(audio.last().contains("Place 1: Magi (RED)."));
        UUID other = UUID.randomUUID();
        c.onGameSnapshot(frame(other, 0, null, null, null, false, false), List.of());
        int count = audio.spoken.size();
        c.onGameSnapshot(frame(GAME, 4, null, null, null, false, false), List.of());
        assertEquals(count, audio.spoken.size());
        c.resetGameTracking();
        c.onGameSnapshot(frame(GAME, 4, null, null, null, false, false), List.of());
        assertEquals(count + 1, audio.spoken.size());
    }

    @Test void manualNarrationRespectsProfileAndCanBeCancelled() {
        AccessibilityCoordinator c = coordinator();
        c.narrateQuestion(QUESTION);
        assertTrue(audio.spoken.isEmpty());
        c.applyTo(new JPanel(), profile(100, 100, false, true, false, false));
        c.narrateQuestion(QUESTION);
        assertTrue(audio.last().contains("Option 4: Four"));
        c.narrateText("Accessibility settings");
        assertEquals("Accessibility settings", audio.last());
        assertTrue(audio.replace);
        int stops = audio.stops;
        c.cancelNarration();
        assertEquals(stops + 1, audio.stops);
    }

    @Test void screenNavigationCancelsNarrationWithoutRepeatingOnRefresh() throws Exception {
        AccessibilityCoordinator c = coordinator();
        SwingUtilities.invokeAndWait(() -> {
            JPanel root = new JPanel(new java.awt.CardLayout());
            GameView game = new GameView();
            root.add(game, "game");
            root.add(new JPanel(), "settings");
            c.applyTo(root, profile(100, 100, false, true, false, false));
            GameSnapshot initial = frame(GAME, 1, pending(false), null, null, false, false);
            game.renderSnapshot(initial, List.of());
            c.onGameSnapshot(initial, List.of());
            int stops = audio.stops;
            ((java.awt.CardLayout) root.getLayout()).show(root, "settings");
            c.applyQuestionScale(root);
            assertEquals(stops + 1, audio.stops);
            c.applyQuestionScale(root);
            assertEquals(stops + 1, audio.stops);
            int spoken = audio.spoken.size();
            c.applyTo(root, profile(100, 100, false, false, false, false));
            c.applyTo(root, profile(100, 100, false, true, false, false));
            assertEquals(spoken, audio.spoken.size(), "Settings must not repeat a departed question");
            c.onScreenChanged("help");
            c.onScreenChanged("help");
            assertEquals(stops + 2, audio.stops);
        });
    }

    @Test void delayedSnapshotsCannotNarrateOffScreenOrReplaceActiveSession() throws Exception {
        AccessibilityCoordinator c = coordinator();
        SwingUtilities.invokeAndWait(() -> {
            JPanel root = new JPanel(new java.awt.CardLayout());
            GameView game = new GameView();
            root.add(game, "game");
            root.add(new JPanel(), "settings");
            var cards = (java.awt.CardLayout) root.getLayout();
            c.applyTo(root, profile(100, 100, false, true, true, false));
            GameSnapshot old = frame(GAME, 1, null, null, null, false, false);
            game.renderSnapshot(old, List.of());
            c.onGameSnapshot(old, List.of());
            assertFalse(audio.spoken.isEmpty());
            cards.show(root, "settings"); // Main also has direct CardLayout transitions.
            int spoken = audio.spoken.size();
            int sounds = audio.sounds.size();
            int stopped = audio.stops;
            GameSnapshot delayed = frame(GAME, 2, pending(false), null, null, false, false);
            game.renderSnapshot(delayed, List.of());
            c.onGameSnapshot(delayed, List.of());
            assertEquals(spoken, audio.spoken.size());
            assertEquals(sounds, audio.sounds.size());
            assertTrue(audio.stops > stopped);
            c.applyTo(root, profile(100, 100, false, false, true, false));
            c.applyTo(root, profile(100, 100, false, true, true, false));
            assertEquals(spoken, audio.spoken.size());
            UUID next = UUID.randomUUID();
            GameSnapshot nextState = frame(next, 0, null, null, null, false, false);
            game.renderSnapshot(nextState, List.of());
            c.onGameSnapshot(nextState, List.of()); // controller renders before showing GAME
            cards.show(root, "game");
            c.applyQuestionScale(root);
            c.onGameSnapshot(delayed, List.of()); // foreign game must not overwrite the new one
            assertEquals(spoken, audio.spoken.size());
        });
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(2, audio.spoken.size());
            assertFalse(audio.last().contains("Option 4: Four"));
        });
    }

    @Test void explicitNavigationRequiresMatchingSessionBeforeNarrationCanResume() {
        AccessibilityCoordinator c = coordinator();
        c.applyTo(new JPanel(), profile(100, 100, false, true, true, false));
        c.onGameScreenEntered(GAME);
        c.onGameSnapshot(frame(GAME, 1, null, null, null, false, false), List.of());
        int spoken = audio.spoken.size();
        c.onScreenChanged("settings");
        c.onGameSnapshot(frame(GAME, 2, pending(false), null, null, false, false), List.of());
        assertEquals(spoken, audio.spoken.size());
        UUID other = UUID.randomUUID();
        c.onGameScreenEntered(other);
        c.onGameSnapshot(frame(GAME, 3, pending(false), null, null, false, false), List.of());
        assertEquals(spoken, audio.spoken.size());
        c.onGameSnapshot(frame(other, 0, null, null, null, false, false), List.of());
        assertEquals(spoken + 1, audio.spoken.size());
    }

    private static PendingDto pending(boolean ack) {
        return new PendingDto(UUID.randomUUID(), PendingEventType.QUESTION, PlayerColor.RED,
                QUESTION, List.of(), List.of(), ack);
    }

    private static GameEvent answerEvent(boolean correct) {
        return new GameEvent(UUID.randomUUID(), EventKind.ANSWERED, PlayerColor.RED, null, 7, "",
                new AnswerDto(7, correct ? 1 : 0, 1, correct, correct ? 1 : -1));
    }

    private static GameSnapshot frame(UUID game, long version, PendingDto pending, AnswerDto answer,
                                       UUID answerId, boolean paused, boolean finished) {
        TurnPhase phase = finished ? TurnPhase.GAME_FINISHED : pending != null
                ? TurnPhase.WAITING_FOR_EVENT : TurnPhase.WAITING_FOR_ROLL;
        Set<CommandType> commands = finished ? Set.of() : paused ? Set.of(CommandType.RESUME)
                : pending == null ? Set.of(CommandType.ROLL)
                : Set.of(pending.requiresAck() ? CommandType.ACK : CommandType.ANSWER);
        return new GameSnapshot(game, version, Difficulty.EASY, List.of(RED, BLUE), List.of(), List.of(),
                pending == null ? PlayerColor.RED : pending.actor(), phase, null, List.of(), commands, pending, answer, answerId,
                finished ? List.of(PlayerColor.RED) : List.of(), paused, false, 65000, "", Instant.EPOCH);
    }

    private static final class RecordingAudio implements AccessibilityCoordinator.Audio {
        final List<String> spoken = new ArrayList<>();
        final List<String> sounds = new ArrayList<>();
        boolean available = true, replace;
        int stops;
        @Override public void configure(AccessProfile value) {}
        @Override public boolean narrationAvailable() { return available; }
        @Override public void speak(String text, boolean replace) { spoken.add(text); this.replace = replace; }
        @Override public void play(EventKind kind, Boolean correct) { sounds.add(kind + ":" + correct); }
        @Override public void stop() { stops++; }
        String last() { return spoken.getLast(); }
    }
}
