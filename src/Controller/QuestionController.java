package Controller;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import Model.*;
import Model.BonusContracts.*;
import Model.LearningContracts.TutorRequest;
import Model.LearningContracts.TutorReply;
import javax.swing.SwingWorker;
import java.util.UUID;
import java.util.function.Function;
import View.OpponentSelectionView;
import View.QuestionView;

/**
 * Coordinates the landing-event interface for one game on the Swing EDT.
 *
 * This controller owns continueChain processing. GameController executes
 * normal movement, registers special rolls and completes turns.
 *
 * Callback contracts:
 *
 * onStateChanged:
 * Publishes the current model snapshot and refreshes the views.
 * It must be idempotent because a failed display update may be retried.
 * It must not execute movement, continue chains or complete turns.
 *
 * onChainCompleted:
 * Receives one terminal notification after feedback and notices have
 * been acknowledged. GameController completes the event phase through
 * TurnManager exactly once.
 *
 * onSpecialSelection:
 * Idempotently enables token selection for an already registered
 * special roll. It must not roll the dice.
 *
 * opponentRoll:
 * Invokes a Model-level regular die operation without registering
 * a normal turn or changing the consecutive-six counter.
 *
 * onAbortGame:
 * Idempotently discards the game and returns to setup.
 */
public final class QuestionController {

    private static final Color BACKGROUND = new Color(22, 28, 46);
    private static final Color CARD = new Color(35, 44, 65);
    private static final Color TEXT = new Color(250, 245, 232);
    private static final Color MUTED = new Color(185, 195, 213);
    private static final Color GOLD = new Color(238, 185, 94);
    private static final Color BORDER = new Color(139, 111, 66);

    private final LandingResolver resolver;
    private final JPanel host;
    private final IntSupplier opponentRoll;

    private final Consumer<LandingResolution> onStateChanged;
    private final Consumer<LandingResolution> onChainCompleted;
    private final Consumer<PendingEvent> onSpecialSelection;
    private final Consumer<RuntimeException> onError;
    private final Runnable onAbortGame;

    private final Set<LandingResolution> completed =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private Function<Command, Result> dispatch;
    private Consumer<UUID> tutorAction;
    private GameSnapshot frame;
    private PendingDto observedQuestion;
    private UUID occurrenceAnswer;
    private final Set<UUID> seenAnswers = new HashSet<>();
    private boolean submitting;

    private UUID confirmedEvent;
    private SwingWorker<TutorReply, Void> tutorJob;

    /** Wire the tutor panel's close action here to invalidate in-flight replies. */
    public void closeTutor() {
        requireEdt();
        if (tutorJob != null) tutorJob.cancel(true);
        tutorJob = null;
    }

    /** Resolve the answered question through the live engine, never through form input. */
    public void askTutor(TutorRequest request, TutorService tutor,
                         Function<UUID, Optional<Question>> answeredQuestion,
                         Consumer<TutorReply> reply, Consumer<String> error) {
        requireEdt();
        if (confirmedEvent == null || !confirmedEvent.equals(request.eventId()))
            throw new IllegalStateException("No matching confirmed answer");
        if (tutorJob != null) throw new IllegalStateException("Tutor request already pending");
        var actor = frame.pending().actor();
        UUID profile = frame.players().stream().filter(p -> p.color() == actor && p.kind() == PlayerKind.HUMAN)
                .findFirst().orElseThrow().profileId();
        var answer = frame.lastAnswer();
        tutorJob = new SwingWorker<>() {
            @Override protected TutorReply doInBackground() {
                var question = answeredQuestion.apply(request.eventId()).orElseThrow();
                if (question.getId() != answer.questionId() || question.getCorrectOptionIndex() != answer.correctIndex())
                    throw new IllegalStateException("Answer no longer available");
                return tutor.ask(profile, question, request);
            }

            @Override protected void done() {
                if (tutorJob != this || isCancelled()) return;
                tutorJob = null;
                try {
                    reply.accept(get());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    error.accept("Tutor request interrupted.");
                } catch (java.util.concurrent.ExecutionException failure) {
                    error.accept("Could not load the explanation. Please try again.");
                }
            }
        };
        tutorJob.execute();
    }

    public void setDispatch(Function<Command, Result> action) {
        requireEdt();
        dispatch = action;
        if (frame != null) renderFrame();
    }

    /** The host opens the tutor with an ANSWERED event ID, never a pending ID. */
    public void setTutorAction(Consumer<UUID> action) {
        requireEdt();
        tutorAction = action;
        if (frame != null) renderFrame();
    }

    public void presentSnapshot(GameSnapshot snapshot) {
        requireEdt();
        Objects.requireNonNull(snapshot);
        if (game != null || frame != null && !frame.gameId().equals(snapshot.gameId()))
            throw new IllegalStateException("Reset between games.");
        if (frame != null && snapshot.version() <= frame.version()) return;
        // Track event identity once per version, independently of UI redraws.
        PendingDto next = snapshot.pending();
        UUID answerId = snapshot.lastAnswerEventId();
        boolean fresh = answerId != null && seenAnswers.add(answerId);
        if (observedQuestion != null && (next == null || next.type() != PendingEventType.QUESTION
                || !observedQuestion.eventId().equals(next.eventId())
                || observedQuestion.actor() != next.actor()
                || next.question() != null && !observedQuestion.question().equals(next.question()))) {
            observedQuestion = null;
            occurrenceAnswer = null;
        }
        if (next != null && next.type() == PendingEventType.QUESTION && !next.requiresAck()) {
            observedQuestion = next;
            occurrenceAnswer = null;
        } else if (observedQuestion != null && occurrenceAnswer == null && fresh
                && !answerId.equals(next.eventId()) && snapshot.lastAnswer() != null
                && snapshot.lastAnswer().questionId() == observedQuestion.question().id()) {
            occurrenceAnswer = answerId;
        }
        frame = snapshot;
        renderFrame();
    }

    private void renderFrame() {
        closeTutor();
        confirmedEvent = null;
        long ticket = ++generation;
        PendingDto pending = frame.pending();
        if (pending == null || frame.abandoned() || frame.phase() == TurnPhase.GAME_FINISHED) {
            clearHost();
            return;
        }
        if (frame.paused()) {
            install(new EventPanel("Game paused."));
            return;
        }
        boolean human = frame.players().stream().anyMatch(player ->
                player.color() == pending.actor() && player.kind() == PlayerKind.HUMAN);
        if (!human) {
            install(new EventPanel("Waiting for " + pending.actor() + "."));
            return;
        }
        var allowed = frame.allowedCommands();
        if (pending.requiresAck()) {
            var answer = frame.lastAnswer();
            if (answer != null && occurrenceAnswer != null && occurrenceAnswer.equals(frame.lastAnswerEventId())
                    && answer.questionId() == observedQuestion.question().id()) {
                showConfirmed(observedQuestion.question(), answer, occurrenceAnswer, ticket);
            } else {
                var notice = new EventPanel(frame.notice() == null ? "Continue game" : frame.notice());
                if (allowed.contains(CommandType.ACK) && dispatch != null)
                    notice.addAction("Continue", () -> send(ticket, CommandType.ACK, null, null));
                install(notice);
            }
            return;
        }

        QuestionDto lastQuestion = pending.question();
        if (lastQuestion != null) {
            var view = new QuestionView(index -> send(ticket, CommandType.ANSWER, index, null));
            view.setQuestionContext(lastQuestion.topic() + " · " + lastQuestion.difficulty());
            view.showQuestion(lastQuestion.text(), lastQuestion.options());
            if (!allowed.contains(CommandType.ANSWER) || dispatch == null) view.disableAnswers();
            install(view);
            return;
        }

        var panel = new EventPanel(frame.notice() == null ? "Choose an action" : frame.notice());
        if (dispatch != null && allowed.contains(CommandType.SELECT_OPPONENT)) {
            for (var target : pending.opponents())
                panel.addAction(target.name(), () -> send(ticket, CommandType.SELECT_OPPONENT, null, target));
        } else if (dispatch != null && allowed.contains(CommandType.OPPONENT_ROLL)) {
            panel.addAction("Roll for opponent", () -> send(ticket, CommandType.OPPONENT_ROLL, null, null));
        } else if (dispatch != null && allowed.contains(CommandType.SELECT_OPPONENT_TOKEN)) {
            for (int token : pending.eligibleTokenIds())
                panel.addAction("Token " + token, () -> send(ticket, CommandType.SELECT_OPPONENT_TOKEN, token, null));
        } else {
            clearHost(); // Special movement belongs to the board controls.
            return;
        }
        install(panel);
    }

    private void showConfirmed(QuestionDto question, AnswerDto answer, UUID eventId, long ticket) {
        confirmedEvent = eventId;
        var panel = new JPanel(new BorderLayout());
        var view = new QuestionView(index -> {});
        view.setQuestionContext(question.topic() + " · " + question.difficulty()
                + " · Your answer: " + (char) ('A' + answer.selectedIndex()));
        view.showQuestion(question.text(), question.options(), answer.correctIndex());
        view.showFeedback(answer.correct());
        if (dispatch != null && frame.allowedCommands().contains(CommandType.ACK))
            view.showContinue(() -> send(ticket, CommandType.ACK, null, null));
        panel.add(view, BorderLayout.CENTER);
        if (tutorAction != null) {
            JButton ask = new JButton("Ask Tutor");
            ask.addActionListener(e -> {
                if (ticket == generation && !submitting && eventId.equals(frame.lastAnswerEventId()))
                    tutorAction.accept(eventId);
            });
            panel.add(ask, BorderLayout.SOUTH);
        }
        install(panel);
    }

    private void send(long ticket, CommandType type, Integer value, PlayerColor target) {
        if (ticket != generation || submitting || dispatch == null || frame == null
                || frame.paused() || !frame.allowedCommands().contains(type)) return;
        var source = frame;
        var command = new Command(UUID.randomUUID(), source.version(), source.pending().actor(), type, value, target);
        submitting = true;
        try {
            var result = Objects.requireNonNull(dispatch.apply(command));
            if (ticket != generation) return; // A listener may have synchronously presented the new frame.
            var next = result.snapshot();
            if (next != null && source.gameId().equals(next.gameId()) && next.version() > source.version())
                presentSnapshot(next);
            else renderFrame();
            if (!result.accepted()) report(new IllegalStateException(result.message()));
        } catch (RuntimeException error) {
            if (ticket == generation) renderFrame();
            report(error);
        } finally {
            submitting = false;
        }
    }

    private Game game;
    private long generation;

    private LandingResolution displayed;
    private QuestionView feedbackView;

    /*
     * A failed model call may have partially changed state.
     * Old input remains blocked until a fresh published resolution
     * is accepted or the controller is reset.
     */
    private boolean modelRecoveryRequired;

    public QuestionController(
            LandingResolver resolver,
            JPanel host,
            IntSupplier opponentRoll,
            Consumer<LandingResolution> onStateChanged,
            Consumer<LandingResolution> onChainCompleted,
            Consumer<PendingEvent> onSpecialSelection,
            Consumer<RuntimeException> onError,
            Runnable onAbortGame) {

        this.resolver = Objects.requireNonNull(resolver);
        this.host = Objects.requireNonNull(host);
        this.opponentRoll = Objects.requireNonNull(opponentRoll);

        this.onStateChanged = Objects.requireNonNull(onStateChanged);
        this.onChainCompleted = Objects.requireNonNull(onChainCompleted);
        this.onSpecialSelection = Objects.requireNonNull(onSpecialSelection);
        this.onError = Objects.requireNonNull(onError);
        this.onAbortGame = Objects.requireNonNull(onAbortGame);
    }

    public void present(Game game, LandingResolution resolution) {
        requireEdt();

        Objects.requireNonNull(game);
        Objects.requireNonNull(resolution);

        if (frame != null || this.game != null && this.game != game) {
            throw new IllegalStateException("Reset between games.");
        }

        if (!resolver.isCurrentResolution(game, resolution)) {
            throw new IllegalStateException("Stale landing resolution.");
        }

        if (displayed == resolution) {
            return;
        }

        this.game = game;
        accept(resolution, null);
    }

    private void accept(
            LandingResolution resolution,
            QuestionView question) {

        if (!resolver.isCurrentResolution(game, resolution)) {
            throw new IllegalStateException("Stale landing resolution.");
        }

        displayed = resolution;
        feedbackView = question;
        modelRecoveryRequired = false;
        generation++;

        publishAndRender(resolution);
    }

    private void publishAndRender(LandingResolution resolution) {
        if (!isCurrent(resolution)) {
            return;
        }

        try {
            // Publish before waiting for feedback acknowledgement.
            onStateChanged.accept(resolution);

        } catch (RuntimeException failure) {
            report(failure);

            if (isCurrent(resolution)) {
                showRecovery(
                        "The game state changed, "
                                + "but its display could not be updated.",
                        () -> publishAndRender(resolution));
            }

            return;
        }

        // External callbacks may reset the controller or replace the result.
        if (!isCurrent(resolution)) {
            return;
        }

        try {
            renderFeedbackOrState(resolution);

        } catch (RuntimeException failure) {
            report(failure);

            if (isCurrent(resolution)) {
                showRecovery(
                        "The event could not be displayed. "
                                + "Its completed effect will not be repeated.",
                        () -> renderFeedbackOrState(resolution));
            }
        }
    }

    private void renderFeedbackOrState(LandingResolution resolution) {
        if (!isCurrent(resolution)) {
            return;
        }

        if (resolution.getAnswerResult() == null) {
            acknowledge(resolution);
            return;
        }

        boolean correct = resolution.getAnswerResult().isCorrect();

        if (feedbackView != null) {
            feedbackView.showFeedback(correct);

            feedbackView.showContinue(
                    guarded(() -> acknowledge(resolution)));

            install(feedbackView);

        } else {
            // Recovery may no longer have the original question view.
            showAction(
                    correct ? "Correct answer" : "Incorrect answer",
                    "Continue",
                    () -> acknowledge(resolution));
        }
    }

    private void acknowledge(LandingResolution resolution) {
        if (!isCurrent(resolution)) {
            return;
        }

        if (!resolution.getNotices().isEmpty()) {
            showAction(
                    String.join("\n", resolution.getNotices()),
                    "Continue",
                    () -> displayState(resolution));

        } else {
            displayState(resolution);
        }
    }

    private void displayState(LandingResolution resolution) {
        if (!isCurrent(resolution)) {
            return;
        }

        switch (resolution.getStatus()) {
            case CONTINUE_CHAIN ->
                    scheduleContinuation(resolution);

            case WAITING_FOR_INPUT ->
                    displayWaiting(resolution.getPendingEvent());

            case NO_EVENT, CHAIN_COMPLETED ->
                    completeChain(resolution);
        }
    }

    private void scheduleContinuation(LandingResolution resolution) {
        if (modelRecoveryRequired) {
            return;
        }

        Game bound = game;
        long expected = ++generation;

        install(new EventPanel("Resolving the next landing..."));

        SwingUtilities.invokeLater(() -> {
            if (expected != generation
                    || bound != game
                    || modelRecoveryRequired
                    || !isCurrent(resolution)) {

                return;
            }

            try {
                LandingResolution next =
                        resolver.continueChain(bound, resolution);

                accept(next, null);

            } catch (RuntimeException failure) {
                modelRecoveryRequired = true;
                recoverTransition(failure, resolution);
            }
        });
    }

    private void displayWaiting(PendingEvent event) {
        if (!isCurrent(event)) {
            return;
        }

        switch (event.getEventType()) {
            case QUESTION ->
                    showQuestion(event);

            case OPPONENT_SELECTION -> {
                List<Player> choices =
                        resolver.getEligibleOpponents(game);

                if (choices.isEmpty()) {
                    runInput(
                            event,
                            () -> resolver.recoverOpponentSelection(
                                    game, event),
                            null);

                    return;
                }

                install(new OpponentSelectionView(
                        "Choose an opponent",
                        choices,
                        // Keep the unique color visible even when Swing clips a long name.
                        player -> player.getColor() + " (" + player.getName() + ")",
                        player -> runInput(
                                event,
                                () -> resolver.submitOpponentChoice(
                                        game, event, player),
                                null),
                        guarded(() -> runInput(
                                event,
                                () -> resolver.recoverOpponentSelection(
                                        game, event),
                                null))));
            }

            case OPPONENT_ROLL -> {
                if (resolver.getEligibleOpponentTokens(
                        game, event.getSelectedOpponent()).isEmpty()) {

                    runInput(
                            event,
                            () -> resolver.recoverOpponentSelection(
                                    game, event),
                            null);

                    return;
                }

                showAction(
                        "Roll a regular die for the opponent's "
                                + "backward movement.",
                        "Roll",
                        () -> runInput(
                                event,
                                () -> resolver.submitOpponentRoll(
                                        game,
                                        event,
                                        opponentRoll.getAsInt()),
                                null));
            }

            case OPPONENT_TOKEN_SELECTION -> {
                List<Token> choices =
                        resolver.getEligibleOpponentTokens(game, event);

                if (choices.isEmpty()) {
                    runInput(
                            event,
                            () -> resolver.recoverOpponentSelection(
                                    game, event),
                            null);

                    return;
                }

                install(new OpponentSelectionView(
                        "Roll: " + event.getOpponentRoll()
                                + " — choose an opponent token",
                        choices,
                        token -> "Token "
                                + (token.getOwner().getTokens().indexOf(token) + 1)
                                + " (" + token.getOwner().getName() + ")",
                        token -> runInput(
                                event,
                                () -> resolver.submitOpponentTokenChoice(
                                        game, event, token),
                                null),
                        guarded(() -> runInput(
                                event,
                                () -> resolver.recoverOpponentSelection(
                                        game, event),
                                null))));
            }

            case SPECIAL_TURN -> {
                install(new EventPanel(
                        "Choose a legal token for the special UltraBoost move. "
                                + "A regular six also allows a token to leave its castle."));

                try {
                    onSpecialSelection.accept(event);

                } catch (RuntimeException failure) {
                    report(failure);

                    if (isCurrent(event)) {
                        showRecovery(
                                "Special token selection "
                                        + "could not be displayed.",
                                () -> displayWaiting(event));
                    }
                }
            }
        }
    }

    private void showQuestion(PendingEvent event) {
        QuestionView[] holder = new QuestionView[1];

        holder[0] = new QuestionView(index -> runInput(
                event,
                () -> resolver.submitAnswer(game, event, index),
                holder[0]));

        var token = event.getSourceToken();
        int tokenNumber = token.getOwner().getTokens().indexOf(token) + 1;
        holder[0].setQuestionContext("Player " + playerIdentity(event.getActingPlayer())
                + " answers — effect applies to " + playerIdentity(token.getOwner())
                + ", Token " + tokenNumber);

        holder[0].showQuestion(
                event.getQuestion().getText(),
                event.getQuestion().getOptions(),
                event.getQuestion().getCorrectOptionIndex());

        install(holder[0]);
    }

    private static String playerIdentity(Player player) {
        return player.getName() + " (" + player.getColor() + ")";
    }

    private void runInput(
            PendingEvent event,
            Supplier<LandingResolution> action,
            QuestionView question) {

        if (!isCurrent(event)) {
            return;
        }

        Game bound = game;
        long expectedGeneration = generation;

        LandingResolution beforeResult = displayed;
        LandingResolution result;

        try {
            result = action.get();

        } catch (RuntimeException failure) {
            /*
             * An exception does not establish that the operation left
             * the model unchanged. Do not offer the same input again
             * based on a partial snapshot of model state.
             */
            modelRecoveryRequired = true;
            report(failure);

            if (bound != game || expectedGeneration != generation) {
                return;
            }

            recoverTransition(failure, beforeResult, false);
            return;
        }

        if (bound != game || expectedGeneration != generation) {
            return;
        }

        // The model call returned. Recovery must use its published result.
        try {
            accept(result, question);

        } catch (RuntimeException failure) {
            recoverTransition(failure, beforeResult);
        }
    }

    private void recoverTransition(
            RuntimeException failure,
            LandingResolution previous) {

        recoverTransition(failure, previous, true);
    }

    private void recoverTransition(
            RuntimeException failure,
            LandingResolution previous,
            boolean notify) {

        if (notify) {
            report(failure);
        }

        if (game == null) {
            return;
        }

        LandingResolution latest =
                resolver.getCurrentResolution(game).orElse(null);

        if (latest != null && latest != previous) {
            /*
             * Resume from the resolver's fresh published result.
             * Never invoke the failed operation to reproduce that result.
             */
            showRecovery(
                    "The effect completed, "
                            + "but presentation was interrupted.",
                    () -> accept(latest, null));

        } else {
            /*
             * No fresh result establishes where the failed operation ended.
             * Retrying input or continueChain could repeat a partial effect.
             */
            showRecovery(
                    "The operation could not be completed safely. "
                            + "End this game to avoid repeating an effect.",
                    null);
        }
    }

    private void completeChain(LandingResolution resolution) {
        if (!completed.add(resolution)) {
            return;
        }

        /*
         * Consume before invoking external code. The callback may
         * advance the turn successfully and then fail during a refresh.
         */
        long expected = generation;

        try {
            onChainCompleted.accept(resolution);

        } catch (RuntimeException failure) {
            report(failure);

            if (expected == generation && game != null) {
                showRecovery(
                        "Turn completion failed. "
                                + "It will not be executed again; "
                                + "end this game safely.",
                        null);
            }

            return;
        }

        if (expected == generation && displayed == resolution) {
            clearHost();
        }
    }

    private boolean isCurrent(LandingResolution resolution) {
        return game != null
                && displayed == resolution
                && resolver.isCurrentResolution(game, resolution);
    }

    private boolean isCurrent(PendingEvent event) {
        return !modelRecoveryRequired
                && game != null
                && event != null
                && game.getCurrentPlayer() == event.getActingPlayer()
                && resolver.getPendingEvent().orElse(null) == event
                && event.getPhase() == PendingEventPhase.WAITING_FOR_INPUT;
    }

    private Runnable guarded(Runnable action) {
        Game bound = game;
        long expected = generation;

        return () -> {
            if (bound == null
                    || bound != game
                    || expected != generation) {

                return;
            }

            try {
                action.run();

            } catch (RuntimeException failure) {
                recoverTransition(failure, displayed);
            }
        };
    }

    private void showAction(
            String message,
            String label,
            Runnable action) {

        EventPanel panel = new EventPanel(message);
        panel.addAction(label, guarded(action));

        install(panel);
    }

    private void showRecovery(
            String message,
            Runnable retryDisplay) {

        generation++;

        EventPanel panel = new EventPanel(message);

        if (retryDisplay != null) {
            panel.addAction(
                    "Continue safely",
                    guarded(retryDisplay));
        }

        panel.addAction(
                "End game",
                guarded(this::abortGame));

        install(panel);
    }

    private void abortGame() {
        reset();
        returnToStart();
    }

    /**
     * Retries navigation only.
     * Effects belonging to the discarded game are never replayed.
     */
    private void returnToStart() {
        long expected = generation;

        try {
            onAbortGame.run();

        } catch (RuntimeException failure) {
            report(failure);

            // Error reporting may reset the controller or start another game.
            if (expected != generation || game != null) {
                return;
            }

            EventPanel panel = new EventPanel(
                    "The game was discarded. Return to the start screen.");

            panel.addAction("Return to start", () -> {
                if (expected == generation && game == null) {
                    // Rebuild recovery controls after every failed attempt.
                    returnToStart();
                }
            });

            install(panel);
            return;
        }

        if (expected == generation && game == null) {
            // Invalidate callbacks from the navigation recovery screen.
            generation++;
            clearHost();
        }
    }

    private void report(RuntimeException failure) {
        try {
            onError.accept(failure);

        } catch (RuntimeException reportingFailure) {
            if (reportingFailure != failure) {
                failure.addSuppressed(reportingFailure);
            }
        }
    }

    private void install(JPanel panel) {
        host.removeAll();
        host.setBackground(BACKGROUND);
        host.setLayout(new BorderLayout());
        host.add(panel, BorderLayout.CENTER);
        host.revalidate();
        host.repaint();
    }

    private void clearHost() {
        host.removeAll();
        host.revalidate();
        host.repaint();
    }

    public void reset() {
        requireEdt();

        generation++;

        closeTutor();
        confirmedEvent = null;
        frame = null;
        observedQuestion = null;
        occurrenceAnswer = null;
        seenAnswers.clear();
        game = null;
        displayed = null;
        feedbackView = null;
        modelRecoveryRequired = false;

        completed.clear();
        resolver.reset();

        clearHost();
    }

    /** Presentation detail matching the existing event-view palette. */
    private static final class EventPanel extends JPanel {

        private static final long serialVersionUID = 1L;

        private final JPanel actions =
                new JPanel(new GridLayout(0, 1, 6, 6));

        EventPanel(String value) {
            super(new BorderLayout(0, 12));

            setBackground(CARD);

            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(BORDER),
                    BorderFactory.createEmptyBorder(12, 14, 12, 14)));

            JTextArea text =
                    new JTextArea(Objects.requireNonNull(value));

            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setFocusable(false);
            text.setOpaque(false);
            text.setForeground(TEXT);
            text.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));

            add(text, BorderLayout.CENTER);

            actions.setOpaque(false);
            add(actions, BorderLayout.SOUTH);
        }

        void addAction(String label, Runnable action) {
            Objects.requireNonNull(action);

            JButton button = new JButton(label);

            button.setOpaque(true);
            button.setBackground(GOLD);
            button.setForeground(new Color(55, 32, 17));
            button.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));

            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(BORDER),
                    BorderFactory.createEmptyBorder(10, 14, 10, 14)));

            button.addActionListener(event -> {
                if (!button.isEnabled()) {
                    return;
                }

                // Lock all actions before invoking external code.
                for (java.awt.Component component : actions.getComponents()) {
                    if (component instanceof JButton other) {
                        other.setEnabled(false);
                        other.setBackground(new Color(65, 74, 94));
                        other.setForeground(MUTED);
                    }
                }

                action.run();
            });

            actions.add(button);
        }
    }

    private static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Use the Swing EDT.");
        }
    }
}
