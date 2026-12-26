package Controller;

import Model.*;
import Model.BonusContracts.*;
import View.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.CardLayout;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Exercises the production bonus window, not the legacy composition test hook. */
class MainBonusIntegrationTest {
    @TempDir Path root;

    @Test void desktopStartMenuLaunchesEngineAndDurableResume() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Desktop required");
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var bonus = new Main.DesktopBonus(questions, history, CourseCorpus.loadBundled(), root);
        var application = edt(() -> Main.openBonusApplication(questions, history, null, bonus));
        JFrame frame = application.frame();
        GameController controller = application.controller();
        try {
            edt(() -> {
                var start = find(frame, StartView.class);
                assertTrue(start.isShowing());
                button(start, "New Game").doClick(0);
                return null;
            });
            var setup = edt(() -> find(frame, GameSetupView.class));
            await(() -> setup.isShowing() && button(setup, "START GAME").isEnabled());
            edt(() -> {
                List<JTextField> names = descendants(setup, JTextField.class);
                assertTrue(names.size() >= 2);
                names.get(0).setText("Alice"); names.get(1).setText("Bob");
                button(setup, "START GAME").doClick(0);
                return null;
            });
            var game = edt(() -> find(frame, GameView.class));
            await(() -> controller.bonusSnapshot() != null && game.isShowing());
            UUID id = edt(() -> controller.bonusSnapshot().gameId());
            await(() -> bonus.saves.load(id).isPresent() && !game.isSavePending());
            edt(() -> {
                assertNull(controller.getGame());
                assertEquals(2, controller.bonusSnapshot().players().size());
                assertTrue(button(game, "Pause").isEnabled());
                button(game, "Pause").doClick(0);
                assertTrue(controller.bonusSnapshot().paused());
                return null;
            });
            await(() -> !game.isSavePending());
            edt(() -> { button(game, "Leave game").doClick(0); return null; });
            await(() -> controller.bonusSnapshot() == null && find(frame, StartView.class).isShowing());
            edt(() -> {
                var start = find(frame, StartView.class);
                button(start, "Resume Saved Game").doClick(0);
                return null;
            });
            var saved = edt(() -> find(frame, SavedGamesPanel.class));
            await(() -> saved.isShowing() && descendants(saved, JList.class).getFirst().getModel().getSize() == 1);
            edt(() -> { saved.selectGame(id); button(saved, "Resume").doClick(0); return null; });
            await(() -> controller.bonusSnapshot() != null && game.isShowing());
            edt(() -> {
                assertEquals(id, controller.bonusSnapshot().gameId());
                assertTrue(controller.bonusSnapshot().paused());
                assertTrue(button(game, "Resume").isEnabled());
                return null;
            });
        } finally {
            edt(() -> { bonus.close(); frame.dispose(); return null; });
        }
    }


    @Test void profileAccessibilityOpensForGuestAndPlayerWithoutSavingProfileDraft() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Desktop required");
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var bonus = new Main.DesktopBonus(questions, history, CourseCorpus.loadBundled(), root);
        var original = bonus.profiles.create("Alice", bonus.profiles.allowedAvatars().getFirst(),
                bonus.profiles.allowedTokenStyles().getFirst());
        var application = edt(() -> Main.openBonusApplication(questions, history, null, bonus));
        JFrame frame = application.frame();
        try {
            edt(() -> { button(find(frame, StartView.class), "Player Profile").doClick(0); return null; });
            var profile = edt(() -> find(frame, ProfilePanel.class));
            var name = edt(() -> named(profile, "profileName", JTextField.class));
            var selector = edt(() -> named(profile, "profileSelector", JComboBox.class));
            var accessibility = edt(() -> named(profile, "profileAccessibility", JButton.class));
            await(() -> profile.isShowing() && name.isEnabled() && "Alice".equals(name.getText()));
            edt(() -> {
                selector.setSelectedIndex(0); // Guest, not a saved profile.
                return null;
            });
            await(() -> !name.isEnabled());
            var before = bonus.preferences.current();
            edt(() -> {
                assertTrue(accessibility.isEnabled(), "Guests must be able to open accessibility");
                SwingUtilities.invokeLater(() -> accessibility.doClick(0));
                return null;
            });
            await(() -> dialog(frame, "Accessibility") != null);
            edt(() -> {
                var settings = dialog(frame, "Accessibility");
                named(settings, "textPercent", JComboBox.class).setSelectedItem(150);
                named(settings, "cancel", JButton.class).doClick(0);
                return null;
            });
            await(() -> dialog(frame, "Accessibility") == null);
            assertEquals(before, bonus.preferences.current(), "Cancel must not persist the draft");

            edt(() -> { selector.setSelectedIndex(1); return null; });
            await(() -> name.isEnabled() && "Alice".equals(name.getText()));
            edt(() -> {
                name.setText("Unsaved draft");
                assertTrue(accessibility.isEnabled());
                SwingUtilities.invokeLater(() -> accessibility.doClick(0));
                return null;
            });
            await(() -> dialog(frame, "Accessibility") != null);
            edt(() -> {
                var settings = dialog(frame, "Accessibility");
                named(settings, "textPercent", JComboBox.class).setSelectedItem(150);
                named(settings, "apply", JButton.class).doClick(0);
                return null;
            });
            await(() -> dialog(frame, "Accessibility") == null && bonus.preferences.current().textPercent() == 150);
            assertEquals(150, new AccessibilityPreferences(root.resolve("access.properties")).load().textPercent());
            assertEquals(original, bonus.profiles.find(original.profileId()).orElseThrow(),
                    "Applying accessibility must not save unrelated profile edits");
            edt(() -> {
                assertTrue(profile.isShowing());
                assertEquals("Unsaved draft", name.getText());
                return null;
            });
        } finally {
            edt(() -> {
                for (Window owned : frame.getOwnedWindows()) owned.dispose();
                bonus.close();
                frame.dispose();
                return null;
            });
            assertTrue(bonus.storage.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test void practiceNextClosesTutorAndDiscardsDelayedReply() throws Exception {
        practiceTutorTransition(false);
    }

    @Test void finishingPracticeClosesTutorAndDiscardsDelayedReply() throws Exception {
        practiceTutorTransition(true);
    }

    private void practiceTutorTransition(boolean finish) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Desktop required");
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var corpus = CourseCorpus.loadBundled();
        var delay = new DelayedClock();
        var tutor = new TutorService(new OfflineTutorProvider(corpus), delay);
        var bonus = new Main.DesktopBonus(questions, history, corpus, root, tutor);
        bonus.profiles.create("Alice", bonus.profiles.allowedAvatars().getFirst(),
                bonus.profiles.allowedTokenStyles().getFirst());
        var application = edt(() -> Main.openBonusApplication(questions, history, null, bonus));
        JFrame frame = application.frame();
        try {
            edt(() -> { button(find(frame, StartView.class), "Practice").doClick(0); return null; });
            await(() -> dialog(frame, "Player profile") != null);
            edt(() -> { button(dialog(frame, "Player profile"), "OK").doClick(0); return null; });
            var practice = edt(() -> find(frame, PracticePanel.class));
            await(() -> practice.isShowing() && named(practice, "practiceStart", JButton.class).isEnabled());
            edt(() -> {
                named(practice, "practiceDifficulty", JComboBox.class).setSelectedItem(Difficulty.EASY);
                named(practice, "practiceCount", JComboBox.class).setSelectedItem(5);
                named(practice, "practiceStart", JButton.class).doClick(0);
                return null;
            });
            for (int i = 1; i < (finish ? 5 : 1); i++) {
                answerPractice(practice);
                edt(() -> { named(practice, "practiceNext", JButton.class).doClick(0); return null; });
                await(() -> named(practice, "practiceOption0", JRadioButton.class).isEnabled()
                        && named(practice, "practiceOption0", JRadioButton.class).isShowing());
            }
            answerPractice(practice);
            var old = edt(() -> {
                named(practice, "practiceTutor", JButton.class).doClick(0);
                return Objects.requireNonNull(dialog(frame, "Ask Tutor"));
            });
            var oldTranscript = edt(() -> sendTutorQuestion(old));
            assertTrue(delay.started.await(5, TimeUnit.SECONDS), "Tutor request must be in flight");
            edt(() -> {
                named(practice, "practiceNext", JButton.class).doClick(0);
                assertFalse(old.isDisplayable(), "Next must close the previous tutor immediately");
                assertEquals("", oldTranscript.getText(), "Old conversation must be invalidated");
                return null;
            });
            if (finish) {
                await(() -> named(practice, "practiceResult", JTextArea.class).isShowing());
            } else {
                await(() -> named(practice, "practiceOption0", JRadioButton.class).isEnabled()
                        && named(practice, "practiceOption0", JRadioButton.class).isShowing());
            }
            delay.release.countDown();
            synchronized (tutor) { /* Wait for the real provider's delayed reply to finish. */ }
            edt(() -> {
                assertNull(dialog(frame, "Ask Tutor"));
                assertEquals("", oldTranscript.getText(), "Late reply must not update the closed panel");
                return null;
            });
            if (!finish) {
                answerPractice(practice);
                var next = edt(() -> {
                    named(practice, "practiceTutor", JButton.class).doClick(0);
                    return Objects.requireNonNull(dialog(frame, "Ask Tutor"));
                });
                var transcript = edt(() -> sendTutorQuestion(next));
                await(() -> transcript.getText().contains("Tutor: "));
                edt(() -> {
                    assertNotSame(old, next);
                    assertTrue(next.isShowing());
                    assertEquals("", oldTranscript.getText());
                    return null;
                });
            }
        } finally {
            delay.release.countDown();
            edt(() -> { bonus.close(); frame.dispose(); return null; });
            assertTrue(bonus.storage.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test void gameContinueClosesTutorWhenAnotherQuestionImmediatelyFollows() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Desktop required");
        var questions = new FileQuestionRepository();
        var history = new CsvGameHistoryRepository(root.resolve("history.csv"), ZoneOffset.UTC);
        var corpus = CourseCorpus.loadBundled();
        var delay = new DelayedClock();
        var tutor = new TutorService(new OfflineTutorProvider(corpus), delay);
        var bonus = new Main.DesktopBonus(questions, history, corpus, root, tutor);
        // Reconstruct a genuine seeded landing chain up to its first unanswered question.
        // In this fixture an ACK reveals a second question without changing lastAnswerEventId.
        var spec = new SessionSpec(GameMode.LOCAL, Difficulty.MEDIUM, List.of(
                new PlayerSpec(UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        "Alice", PlayerColor.RED, PlayerKind.HUMAN, null, List.of(), "default", "default"),
                new PlayerSpec(UUID.fromString("22222222-2222-2222-2222-222222222222"),
                        "Bob", PlayerColor.BLUE, PlayerKind.HUMAN, null, List.of(), "default", "default")));
        var fixture = bonus.factory.create(spec, 9);
        var random = new Random(9);
        Command answer = null;
        int prefix = -1;
        for (int step = 0; step < 250; step++) {
            var before = fixture.snapshot();
            if (before.phase() == TurnPhase.GAME_FINISHED) break;
            Command command = fixtureCommand(before, random);
            Result result = fixture.dispatch(command);
            assertTrue(result.accepted(), result.message());
            var after = result.snapshot();
            if (command.type() == CommandType.ANSWER) answer = command;
            if (command.type() == CommandType.ACK && before.pending().type() == PendingEventType.QUESTION
                    && after.pending() != null && after.pending().type() == PendingEventType.QUESTION
                    && !after.pending().requiresAck()
                    && Objects.equals(before.lastAnswerEventId(), after.lastAnswerEventId())) {
                assertNotNull(answer);
                prefix = Math.toIntExact(answer.expectedVersion());
                break;
            }
        }
        assertTrue(prefix >= 0, "Seeded chain must lead directly to another question");
        int choice = answer.value();
        var engine = bonus.factory.restore(fixture.journal().copyThrough(prefix));
        var application = edt(() -> Main.openBonusApplication(questions, history, null, bonus));
        JFrame frame = application.frame();
        var controller = application.controller();
        try {
            var game = edt(() -> {
                var view = find(frame, GameView.class);
                controller.installBonusGame(engine);
                ((CardLayout) view.getParent().getLayout()).show(view.getParent(), "game");
                return view;
            });
            edt(() -> {
                named(game, "question.answer." + choice, JButton.class).doClick(0);
                assertTrue(controller.bonusSnapshot().pending().requiresAck());
                return null;
            });
            UUID oldEvent = edt(() -> controller.bonusSnapshot().lastAnswerEventId());
            UUID oldOccurrence = edt(() -> controller.bonusSnapshot().pending().eventId());
            var old = edt(() -> {
                visibleButton(game, "Ask Tutor").doClick(0);
                return Objects.requireNonNull(dialog(frame, "Ask Tutor"));
            });
            var oldTranscript = edt(() -> sendTutorQuestion(old));
            assertTrue(delay.started.await(5, TimeUnit.SECONDS), "Tutor request must be in flight");
            edt(() -> {
                visibleButton(game, "Continue").doClick(0);
                var next = controller.bonusSnapshot();
                assertNotNull(next.pending());
                assertEquals(oldEvent, next.lastAnswerEventId(), "Reproduces the retained answer ID");
                assertNotEquals(oldOccurrence, next.pending().eventId());
                assertFalse(next.pending().requiresAck());
                assertFalse(old.isDisplayable(), "Continue must close the old tutor");
                assertEquals("", oldTranscript.getText());
                return null;
            });
            delay.release.countDown();
            synchronized (tutor) { /* Wait for the real provider's delayed reply to finish. */ }
            edt(() -> {
                assertEquals("", oldTranscript.getText());
                assertNull(dialog(frame, "Ask Tutor"));
                named(game, "question.answer.0", JButton.class).doClick(0);
                assertNotEquals(oldEvent, controller.bonusSnapshot().lastAnswerEventId());
                return null;
            });
            var next = edt(() -> {
                visibleButton(game, "Ask Tutor").doClick(0);
                return Objects.requireNonNull(dialog(frame, "Ask Tutor"));
            });
            var transcript = edt(() -> sendTutorQuestion(next));
            await(() -> transcript.getText().contains("Tutor: "));
            edt(() -> {
                assertNotSame(old, next);
                assertTrue(next.isShowing());
                assertEquals("", oldTranscript.getText(), "A delayed reply never enters the new conversation");
                return null;
            });
        } finally {
            delay.release.countDown();
            edt(() -> { bonus.close(); frame.dispose(); return null; });
            assertTrue(bonus.storage.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private static Command fixtureCommand(GameSnapshot snapshot, Random random) {
        var type = snapshot.allowedCommands().stream()
                .filter(c -> c != CommandType.PAUSE && c != CommandType.RESUME && c != CommandType.ABANDON)
                .sorted().findFirst().orElseThrow();
        Integer value = switch (type) {
            case ANSWER -> random.nextInt(4);
            case SELECT_TOKEN -> snapshot.legalMoves().get(random.nextInt(snapshot.legalMoves().size())).tokenId();
            case SELECT_OPPONENT_TOKEN -> snapshot.pending().eligibleTokenIds().getFirst();
            default -> null;
        };
        PlayerColor target = type == CommandType.SELECT_OPPONENT
                ? snapshot.pending().opponents().getFirst() : null;
        return new Command(UUID.randomUUID(), snapshot.version(),
                snapshot.pending() == null ? snapshot.activePlayer() : snapshot.pending().actor(), type, value, target);
    }

    private static void answerPractice(PracticePanel practice) throws Exception {
        await(() -> named(practice, "practiceOption0", JRadioButton.class).isEnabled()
                && named(practice, "practiceOption0", JRadioButton.class).isShowing());
        edt(() -> {
            named(practice, "practiceOption0", JRadioButton.class).doClick(0);
            named(practice, "practiceSubmit", JButton.class).doClick(0);
            return null;
        });
        await(() -> named(practice, "practiceTutor", JButton.class).isEnabled());
    }

    private static JTextArea sendTutorQuestion(JDialog dialog) {
        named(dialog, "tutorPrompt", JTextField.class).setText("Why?");
        named(dialog, "tutorSend", JButton.class).doClick(0);
        return named(dialog, "tutorTranscript", JTextArea.class);
    }

    private static JDialog dialog(JFrame frame, String title) {
        return Arrays.stream(frame.getOwnedWindows()).filter(JDialog.class::isInstance).map(JDialog.class::cast)
                .filter(window -> window.isShowing() && title.equals(window.getTitle())).findFirst().orElse(null);
    }

    private static <T extends Component> T named(Container root, String name, Class<T> type) {
        return descendants(root, type).stream().filter(component -> name.equals(component.getName()))
                .findFirst().orElseThrow(() -> new AssertionError("Missing component: " + name));
    }

    /** Holds an actual tutor request in flight, even when the SwingWorker is cancelled. */
    private static final class DelayedClock extends Clock {
        final CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() {
            started.countDown();
            // Simulate a non-interruptible provider: closing the UI must not depend on cancellation.
            boolean interrupted = false;
            try {
                while (true) {
                    try {
                        if (!release.await(15, TimeUnit.SECONDS)) throw new AssertionError("Timed out delaying reply");
                        return Instant.EPOCH;
                    } catch (InterruptedException ignored) { interrupted = true; }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static JButton visibleButton(Container root, String label) {
        return descendants(root, JButton.class).stream().filter(b -> label.equals(b.getText()) && b.isShowing() && b.isEnabled()).findFirst().orElseThrow();
    }
    private static JButton button(Container root, String label) {
        return descendants(root, JButton.class).stream().filter(b -> label.equals(b.getText())).findFirst().orElseThrow();
    }
    private static <T extends Component> T find(Container root, Class<T> type) {
        return descendants(root, type).stream().findFirst().orElseThrow();
    }
    private static <T extends Component> List<T> descendants(Container root, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component component : root.getComponents()) {
            if (type.isInstance(component)) result.add(type.cast(component));
            if (component instanceof Container nested) result.addAll(descendants(nested, type));
        }
        return result;
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (edt(condition::getAsBoolean)) return;
            Thread.sleep(25);
        }
        fail("UI did not reach expected state");
    }
    private static <T> T edt(Callable<T> action) throws Exception {
        return GameControllerBonusTest.edt(action);
    }
}
