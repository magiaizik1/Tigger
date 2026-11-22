package Controller;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import Model.*;
import View.OpponentSelectionView;
import View.QuestionView;

/**
 * Coordinates one game's landing-event interface on the Swing EDT.
 *
 * opponentRoll is an injected model operation, for example:
 * () -> dice.roll(Difficulty.EASY).getRegularValue()
 *
 * That operation must not register a turn.
 *
 * This controller is the single owner of continueChain().
 * GameController executes normal moves, registers special rolls
 * and completes turns.
 *
 * Callback contracts:
 *
 * onStateChanged:
 *   Idempotent view/Observer refresh of the current model snapshot.
 *   It must not move tokens, continue chains or complete turns.
 *
 * onChainCompleted:
 *   One terminal notification after feedback/notices are acknowledged.
 *   GameController calls completeSpecialEvents exactly once.
 *
 * onSpecialSelection:
 *   Idempotently enables token selection for an already registered
 *   special roll. It must not roll the dice.
 *
 * onAbortGame:
 *   Idempotently discards the game and returns to setup.
 */
public final class QuestionController {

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

    private Game game;
    private long generation;

    private LandingResolution displayed;
    private QuestionView feedbackView;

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

        this.onStateChanged =
                Objects.requireNonNull(onStateChanged);

        this.onChainCompleted =
                Objects.requireNonNull(onChainCompleted);

        this.onSpecialSelection =
                Objects.requireNonNull(onSpecialSelection);

        this.onError =
                Objects.requireNonNull(onError);

        this.onAbortGame =
                Objects.requireNonNull(onAbortGame);
    }

    public void present(
            Game game,
            LandingResolution resolution) {

        requireEdt();

        Objects.requireNonNull(game);
        Objects.requireNonNull(resolution);

        if (this.game != null && this.game != game) {
            throw new IllegalStateException(
                    "Reset between games.");
        }

        if (!resolver.isCurrentResolution(game, resolution)) {
            throw new IllegalStateException(
                    "Stale landing resolution.");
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
            throw new IllegalStateException(
                    "Stale landing resolution.");
        }

        displayed = resolution;
        feedbackView = question;
        generation++;

        publishAndRender(resolution);
    }

    private void publishAndRender(
            LandingResolution resolution) {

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

        // The callback may reset the game or replace its resolution.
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

    private void renderFeedbackOrState(
            LandingResolution resolution) {

        if (!isCurrent(resolution)) {
            return;
        }

        if (resolution.getAnswerResult() != null) {

            boolean correct =
                    resolution.getAnswerResult().isCorrect();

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

        } else {

            acknowledge(resolution);
        }
    }

    private void acknowledge(
            LandingResolution resolution) {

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

    private void displayState(
            LandingResolution resolution) {

        if (!isCurrent(resolution)) {
            return;
        }

        switch (resolution.getStatus()) {

            case CONTINUE_CHAIN ->
                    scheduleContinuation(resolution);

            case WAITING_FOR_INPUT ->
                    displayWaiting(
                            resolution.getPendingEvent());

            case NO_EVENT, CHAIN_COMPLETED ->
                    completeChain(resolution);
        }
    }

    private void scheduleContinuation(
            LandingResolution resolution) {

        Game bound = game;
        long expected = ++generation;

        install(
                new EventPanel(
                        "Resolving the next landing..."));

        SwingUtilities.invokeLater(() -> {

            if (expected != generation
                    || bound != game
                    || !isCurrent(resolution)) {

                return;
            }

            try {

                LandingResolution next =
                        resolver.continueChain(
                                bound,
                                resolution);

                accept(next, null);

            } catch (RuntimeException failure) {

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
                                    game,
                                    event),
                            null);

                    return;
                }

                install(
                        new OpponentSelectionView(
                                "Choose an opponent",
                                choices,
                                player ->
                                        player.getName()
                                                + " ("
                                                + player.getColor()
                                                + ")",
                                player -> runInput(
                                        event,
                                        () -> resolver.submitOpponentChoice(
                                                game,
                                                event,
                                                player),
                                        null),
                                guarded(() -> runInput(
                                        event,
                                        () -> resolver.recoverOpponentSelection(
                                                game,
                                                event),
                                        null))));
            }

            case OPPONENT_ROLL -> {

                if (resolver.getEligibleOpponentTokens(
                        game,
                        event.getSelectedOpponent()).isEmpty()) {

                    runInput(
                            event,
                            () -> resolver.recoverOpponentSelection(
                                    game,
                                    event),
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
                        resolver.getEligibleOpponentTokens(
                                game,
                                event);

                if (choices.isEmpty()) {

                    runInput(
                            event,
                            () -> resolver.recoverOpponentSelection(
                                    game,
                                    event),
                            null);

                    return;
                }

                install(
                        new OpponentSelectionView(
                                "Roll: "
                                        + event.getOpponentRoll()
                                        + " — choose an opponent token",
                                choices,
                                token ->
                                        "Token "
                                                + token.getId()
                                                + " ("
                                                + token.getOwner().getName()
                                                + ")",
                                token -> runInput(
                                        event,
                                        () -> resolver.submitOpponentTokenChoice(
                                                game,
                                                event,
                                                token),
                                        null),
                                guarded(() -> runInput(
                                        event,
                                        () -> resolver.recoverOpponentSelection(
                                                game,
                                                event),
                                        null))));
            }

            case SPECIAL_TURN -> {

                install(
                        new EventPanel(
                                "Choose a legal token on the board "
                                        + "for the special UltraBoost move."));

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
                () -> resolver.submitAnswer(
                        game,
                        event,
                        index),
                holder[0]));

        holder[0].showQuestion(
                event.getQuestion().getText(),
                event.getQuestion().getOptions());

        install(holder[0]);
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

        InputStamp before = snapshotInput(event);
        LandingResolution beforeResult = displayed;

        LandingResolution result;

        try {

            result = action.get();

        } catch (RuntimeException failure) {

            report(failure);

            if (bound != game
                    || expectedGeneration != generation) {

                return;
            }

            /*
             * Offer input again only if both observable game state
             * and event state stayed unchanged.
             */
            if (isCurrent(event)
                    && before.equals(snapshotInput(event))) {

                showRecovery(
                        "The input was rejected "
                                + "without changing the game.",
                        () -> displayWaiting(event));

            } else {

                recoverTransition(
                        failure,
                        beforeResult,
                        false);
            }

            return;
        }

        if (bound != game
                || expectedGeneration != generation) {

            return;
        }

        // The effect completed. Later recovery must be display-only.
        try {

            accept(result, question);

        } catch (RuntimeException failure) {

            recoverTransition(
                    failure,
                    beforeResult);
        }
    }

    private void recoverTransition(
            RuntimeException failure,
            LandingResolution previous) {

        recoverTransition(
                failure,
                previous,
                true);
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
                resolver.getCurrentResolution(game)
                        .orElse(null);

        if (latest != null && latest != previous) {

            // Resume presentation, never the completed model operation.
            showRecovery(
                    "The effect completed, "
                            + "but presentation was interrupted.",
                    () -> accept(latest, null));

        } else if (latest == previous
                && previous != null
                && previous.getStatus()
                        == LandingStatus.CONTINUE_CHAIN) {

            /*
             * Retry rechecks continuation identity and token state.
             * It does not repeat the movement that produced the result.
             */
            showRecovery(
                    "The next landing could not be processed.",
                    () -> displayState(previous));

        } else {

            showRecovery(
                    "The operation could not be completed safely. "
                            + "End this game to avoid repeating an effect.",
                    null);
        }
    }

    private void completeChain(
            LandingResolution resolution) {

        if (!completed.add(resolution)) {
            return;
        }

        /*
         * Consume before calling out. A callback may advance the turn
         * successfully and then fail while refreshing the display.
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

        if (expected == generation
                && displayed == resolution) {

            clearHost();
        }
    }

    private boolean isCurrent(
            LandingResolution resolution) {

        return game != null
                && displayed == resolution
                && resolver.isCurrentResolution(
                        game,
                        resolution);
    }

    private boolean isCurrent(PendingEvent event) {

        return game != null
                && event != null
                && game.getCurrentPlayer()
                        == event.getActingPlayer()
                && resolver.getPendingEvent().orElse(null)
                        == event
                && event.getPhase()
                        == PendingEventPhase.WAITING_FOR_INPUT;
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

                recoverTransition(
                        failure,
                        displayed);
            }
        };
    }

    private void showAction(
            String message,
            String label,
            Runnable action) {

        EventPanel panel = new EventPanel(message);

        panel.addAction(
                label,
                guarded(action));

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

        try {

            onAbortGame.run();

        } catch (RuntimeException failure) {

            report(failure);

            EventPanel panel = new EventPanel(
                    "The game was discarded. "
                            + "Return to the start screen.");

            panel.addAction(
                    "Return to start",
                    () -> {

                        try {
                            onAbortGame.run();

                        } catch (RuntimeException retryFailure) {
                            report(retryFailure);
                        }
                    });

            install(panel);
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

        game = null;
        displayed = null;
        feedbackView = null;

        completed.clear();
        resolver.reset();

        clearHost();
    }

    private record TokenStamp(
            int id,
            TokenState state,
            BoardPosition position) {
    }

    private record InputStamp(
            List<TokenStamp> tokens,
            Player player,
            TurnPhase phase,
            DiceRollResult roll,
            int sixes,
            boolean extra,
            boolean specialActive,
            boolean specialPending,
            PendingEventPhase eventPhase,
            Player opponent,
            Integer opponentRoll) {
    }

    private InputStamp snapshotInput(PendingEvent event) {

        TurnManager turns = game.getTurnManager();

        List<TokenStamp> tokens =
                game.getPlayers()
                        .stream()
                        .flatMap(player ->
                                player.getTokens().stream())
                        .map(token ->
                                new TokenStamp(
                                        token.getId(),
                                        token.getState(),
                                        token.getPosition()))
                        .toList();

        return new InputStamp(
                tokens,
                game.getCurrentPlayer(),
                turns.getPhase(),
                game.getCurrentRoll(),
                turns.getConsecutiveSixes(),
                turns.hasExtraRoll(),
                turns.isSpecialTurnActive(),
                turns.isSpecialTurnPending(),
                event.getPhase(),
                event.getSelectedOpponent(),
                event.getOpponentRoll());
    }

    private static final Color BACKGROUND =
            new Color(22, 28, 46);

    private static final Color CARD =
            new Color(35, 44, 65);

    private static final Color TEXT =
            new Color(250, 245, 232);

    private static final Color MUTED =
            new Color(185, 195, 213);

    private static final Color GOLD =
            new Color(238, 185, 94);

    private static final Color BORDER =
            new Color(139, 111, 66);

    /**
     * Private presentation detail matching the existing event palette.
     */
    private static final class EventPanel extends JPanel {

        private static final long serialVersionUID = 1L;

        private final JPanel actions =
                new JPanel(new GridLayout(0, 1, 6, 6));

        EventPanel(String value) {

            super(new BorderLayout(0, 12));

            setBackground(CARD);

            setBorder(
                    BorderFactory.createCompoundBorder(
                            BorderFactory.createLineBorder(BORDER),
                            BorderFactory.createEmptyBorder(
                                    12, 14, 12, 14)));

            JTextArea text = new JTextArea(
                    Objects.requireNonNull(value));

            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setFocusable(false);
            text.setOpaque(false);
            text.setForeground(TEXT);

            text.setFont(
                    new Font(
                            Font.SANS_SERIF,
                            Font.BOLD,
                            16));

            add(text, BorderLayout.CENTER);

            actions.setOpaque(false);
            add(actions, BorderLayout.SOUTH);
        }

        void addAction(
                String label,
                Runnable action) {

            Objects.requireNonNull(action);

            JButton button = new JButton(label);

            button.setOpaque(true);
            button.setBackground(GOLD);

            button.setForeground(
                    new Color(55, 32, 17));

            button.setFont(
                    new Font(
                            Font.SANS_SERIF,
                            Font.BOLD,
                            14));

            button.setBorder(
                    BorderFactory.createCompoundBorder(
                            BorderFactory.createLineBorder(BORDER),
                            BorderFactory.createEmptyBorder(
                                    10, 14, 10, 14)));

            button.addActionListener(event -> {

                if (!button.isEnabled()) {
                    return;
                }

                for (java.awt.Component component
                        : actions.getComponents()) {

                    if (component instanceof JButton other) {

                        other.setEnabled(false);

                        other.setBackground(
                                new Color(65, 74, 94));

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
            throw new IllegalStateException(
                    "Use the Swing EDT.");
        }
    }
}