package Controller;

import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.TutorRequest;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Container;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class QuestionControllerSnapshotTest {
    private final UUID game = UUID.randomUUID(), pending = UUID.randomUUID(), answered = UUID.randomUUID();
    private final JPanel host = new JPanel();
    private final List<Command> sent = new ArrayList<>();
    private final List<RuntimeException> errors = new ArrayList<>();
    private final QuestionDto question = new QuestionDto(7, TopicId.REVIEWS, Difficulty.HARD,
            "Choose a review", List.of("A", "B", "C", "D"));

    private QuestionController controller() {
        var movement = new MovementService(new RouteResolver(), new BlockService(), new CaptureService());
        var resolver = new LandingResolver(movement, new QuestionService(new QuestionRepository() {
            public List<Question> loadAll() { throw new AssertionError(); }
            public void saveAll(List<Question> q) { throw new AssertionError(); }
        }, new Random(1)), new SurpriseService(new Random(1), movement));
        return new QuestionController(resolver, host, () -> 1, r -> {}, r -> {}, e -> {}, errors::add, () -> {});
    }

    private GameSnapshot frame(long version, boolean feedback, boolean paused, PlayerKind kind) {
        return frame(version, feedback, paused, kind, pending, PlayerColor.RED, answered);
    }

    private GameSnapshot frame(long version, boolean feedback, boolean paused, PlayerKind kind,
                               UUID occurrence, PlayerColor actor, UUID event) {
        var seat = new PlayerDto(game, "Alex", actor, kind, "default", "default", 0);
        var gate = new PendingDto(occurrence, PendingEventType.QUESTION, actor,
                question, List.of(), List.of(), feedback);
        return new GameSnapshot(game, version, Difficulty.HARD, List.of(seat), List.of(), List.of(),
                actor, TurnPhase.WAITING_FOR_EVENT, null, List.of(),
                Set.of(feedback ? CommandType.ACK : CommandType.ANSWER), gate,
                feedback ? new AnswerDto(7, 1, 2, false, -3) : null, feedback ? event : null,
                List.of(), paused, false, 100, "", Instant.EPOCH);
    }

    private JButton find(Container parent, String value) {
        for (var c : parent.getComponents()) {
            if (c instanceof JButton b && b.isVisible() && (value.equals(b.getName()) || value.equals(b.getText()))) return b;
            if (c instanceof Container nested) {
                var found = find(nested, value);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test void tutorRequiresConfirmedAnswerAndAckUsesCurrentVersion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            var event = new AtomicReference<UUID>();
            controller.setTutorAction(event::set);
            controller.setDispatch(command -> {
                sent.add(command);
                return new Result(true, null, "", frame(command.expectedVersion()+1, true, false, PlayerKind.HUMAN), List.of());
            });
            controller.presentSnapshot(frame(1, false, false, PlayerKind.HUMAN));
            assertNull(find(host, "Ask Tutor"));
            find(host, "question.answer.1").doClick(0);
            assertEquals(CommandType.ANSWER, sent.getFirst().type());
            assertEquals(1, sent.getFirst().value());
            assertEquals(PlayerColor.RED, sent.getFirst().actor());
            var tutor = find(host, "Ask Tutor");
            tutor.doClick(0);
            assertEquals(answered, event.get());
            controller.presentSnapshot(frame(1, false, false, PlayerKind.HUMAN));
            find(host, "Continue").doClick(0);
            assertEquals(CommandType.ACK, sent.getLast().type());
            assertEquals(2, sent.getLast().expectedVersion());
            controller.reset();
            event.set(null);
            tutor.doClick(0);
            assertNull(event.get());
            assertTrue(errors.isEmpty());
        });
    }

    @Test void stalePausedAndBotInputCannotSubmit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            controller.setDispatch(command -> { fail("Unexpected dispatch"); return null; });
            controller.presentSnapshot(frame(1, false, false, PlayerKind.HUMAN));
            var stale = find(host, "question.answer.0");
            controller.presentSnapshot(frame(2, false, true, PlayerKind.HUMAN));
            stale.doClick(0);
            assertNull(find(host, "question.answer.0"));
            controller.presentSnapshot(frame(3, false, false, PlayerKind.BOT));
            assertNull(find(host, "question.answer.0"));
            controller.reset();
            stale.doClick(0);
        });
    }

    @Test void tutorIsScopedToAnsweredEventAndRunsOffTheEdt() throws Exception {
        var tutor = new TutorService(new OfflineTutorProvider(CourseCorpus.loadBundled()));
        var request = new TutorRequest(UUID.randomUUID(), answered, "Why?");
        var completed = new CompletableFuture<Boolean>();
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            controller.presentSnapshot(frame(1, false, false, PlayerKind.HUMAN));
            assertThrows(IllegalStateException.class, () ->
                    controller.askTutor(request, tutor, id -> Optional.empty(), r -> {}, e -> {}));
            controller.presentSnapshot(frame(2, true, false, PlayerKind.HUMAN));
            assertThrows(IllegalStateException.class, () -> controller.askTutor(
                    new TutorRequest(UUID.randomUUID(), pending, "Why?"), tutor,
                    id -> Optional.empty(), r -> {}, e -> {}));
            controller.askTutor(request, tutor, id -> {
                if (SwingUtilities.isEventDispatchThread() || !answered.equals(id)) return Optional.empty();
                return Optional.of(new Question(7, question.text(), question.options(), 2, Difficulty.HARD));
            }, r -> completed.complete(SwingUtilities.isEventDispatchThread()
                    && request.conversationId().equals(r.conversationId())), e -> completed.complete(false));
        });
        assertTrue(completed.get(5, TimeUnit.SECONDS));
    }

    @Test void feedbackMustMatchTheObservedOccurrenceAndActor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            controller.setTutorAction(id -> fail("Unexpected tutor"));
            controller.presentSnapshot(frame(1, true, false, PlayerKind.HUMAN));
            assertNull(find(host, "Ask Tutor"));
            controller.presentSnapshot(frame(2, false, false, PlayerKind.HUMAN));
            controller.presentSnapshot(frame(3, true, false, PlayerKind.HUMAN,
                    UUID.randomUUID(), PlayerColor.RED, UUID.randomUUID()));
            assertNull(find(host, "Ask Tutor"));
            controller.presentSnapshot(frame(4, false, false, PlayerKind.HUMAN));
            controller.presentSnapshot(frame(5, true, false, PlayerKind.HUMAN,
                    pending, PlayerColor.BLUE, UUID.randomUUID()));
            assertNull(find(host, "Ask Tutor"));
        });
    }

    @Test void repeatedQuestionRejectsHistoricalAnswerAndPinsFreshEventAcrossPause() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            var opened = new AtomicReference<UUID>();
            controller.setTutorAction(opened::set);
            controller.presentSnapshot(frame(1, false, false, PlayerKind.HUMAN));
            controller.presentSnapshot(frame(2, true, false, PlayerKind.HUMAN));
            assertNotNull(find(host, "Ask Tutor"));
            UUID next = UUID.randomUUID(), fresh = UUID.randomUUID();
            controller.presentSnapshot(frame(3, false, false, PlayerKind.HUMAN, next, PlayerColor.RED, null));
            controller.presentSnapshot(frame(4, true, false, PlayerKind.HUMAN, next, PlayerColor.RED, answered));
            assertNull(find(host, "Ask Tutor"));
            controller.presentSnapshot(frame(5, true, false, PlayerKind.HUMAN, next, PlayerColor.RED, fresh));
            controller.presentSnapshot(frame(6, true, true, PlayerKind.HUMAN, next, PlayerColor.RED, fresh));
            assertNull(find(host, "Ask Tutor"));
            controller.presentSnapshot(frame(7, true, false, PlayerKind.HUMAN, next, PlayerColor.RED, fresh));
            find(host, "Ask Tutor").doClick(0);
            assertEquals(fresh, opened.get());
            controller.presentSnapshot(frame(8, true, false, PlayerKind.HUMAN, next, PlayerColor.RED, UUID.randomUUID()));
            assertNull(find(host, "Ask Tutor"));
        });
    }

    @Test void rejectedAnswerAllowsRetryWithoutRevealingFeedback() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = controller();
            controller.setDispatch(command -> new Result(false, "STALE", "Retry", null, List.of()));
            controller.presentSnapshot(frame(1, false, false, PlayerKind.HUMAN));
            find(host, "question.answer.0").doClick(0);
            assertTrue(find(host, "question.answer.0").isEnabled());
            assertNull(find(host, "Ask Tutor"));
            assertEquals(1, errors.size());
        });
    }
}
