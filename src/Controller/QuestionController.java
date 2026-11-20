package Controller;

import Model.Game;
import Model.LandingResolution;
import Model.LandingResolver;
import Model.LandingStatus;
import Model.PendingEvent;
import Model.PendingEventPhase;

import View.OpponentSelectionView;
import View.QuestionView;

import java.awt.BorderLayout;
import java.util.Objects;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Coordinates question and opponent-selection views.
 *
 * Every input callback is associated with its pending event.
 * GameController handles special dice rolls and turn completion.
 */
public final class QuestionController {

    private final LandingResolver resolver;
    private final JPanel host;
    private final Random opponentDice;

    private final Consumer<LandingResolution> onResolution;
    private final Consumer<PendingEvent> onSpecialTurn;
    private final Consumer<RuntimeException> onError;

    private Game game;
    private long generation;
    private LandingResolution displayed;

    public QuestionController(
            LandingResolver resolver,
            JPanel host,
            Random opponentDice,
            Consumer<LandingResolution> onResolution,
            Consumer<PendingEvent> onSpecialTurn,
            Consumer<RuntimeException> onError) {

        this.resolver = Objects.requireNonNull(resolver);
        this.host = Objects.requireNonNull(host);
        this.opponentDice = Objects.requireNonNull(opponentDice);

        this.onResolution =
                Objects.requireNonNull(onResolution);

        this.onSpecialTurn =
                Objects.requireNonNull(onSpecialTurn);

        this.onError =
                Objects.requireNonNull(onError);
    }

    /**
     * Called on the Swing EDT after a landing or special
     * movement has been resolved.
     */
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

        accept(resolution);
    }

    private void accept(LandingResolution resolution) {
        if (!resolver.isCurrentResolution(game, resolution)) {
            throw new IllegalStateException(
                    "Stale landing resolution.");
        }

        displayed = resolution;
        generation++;

        if (!resolution.getNotices().isEmpty()) {
            showContinue(
                    String.join(" ", resolution.getNotices()),
                    () -> publishAndDisplay(resolution));

        } else {
            publishAndDisplay(resolution);
        }
    }

    private void publishAndDisplay(
            LandingResolution resolution) {

        onResolution.accept(resolution);

        // The callback may reset or close the game.
        if (displayed == resolution) {
            displayState(resolution);
        }
    }

    private void displayState(LandingResolution resolution) {
        if (resolution.getStatus()
                == LandingStatus.CONTINUE_CHAIN) {

            long expectedGeneration = generation;
            Game boundGame = game;

            clearHost();

            // Process the next event in a later EDT task.
            SwingUtilities.invokeLater(() -> {
                if (expectedGeneration != generation
                        || boundGame != game) {

                    return;
                }

                try {
                    accept(resolver.continueChain(
                            boundGame,
                            resolution));

                } catch (RuntimeException failure) {
                    onError.accept(failure);
                }
            });

            return;
        }

        PendingEvent event = resolution.getPendingEvent();

        if (event == null) {
            clearHost();
            return;
        }

        switch (event.getEventType()) {
            case QUESTION -> showQuestion(event);

            case OPPONENT_SELECTION ->
                install(new OpponentSelectionView(
                        "Choose an opponent",
                        resolver.getEligibleOpponents(game),
                        player ->
                                player.getName()
                                + " (" + player.getColor() + ")",
                        player -> act(
                                event,
                                () -> resolver.submitOpponentChoice(
                                        game,
                                        event,
                                        player))));

            case OPPONENT_ROLL ->
                showAction(
                        "Roll a regular die for the opponent's "
                                + "backward movement",
                        "Roll",
                        () -> act(
                                event,
                                () -> resolver.submitOpponentRoll(
                                        game,
                                        event,
                                        opponentDice.nextInt(6) + 1)));

            case OPPONENT_TOKEN_SELECTION ->
                install(new OpponentSelectionView(
                        "Roll: " + event.getOpponentRoll()
                                + " — choose an opponent token",
                        resolver.getEligibleOpponentTokens(
                                game,
                                event.getSelectedOpponent()),
                        token ->
                                "Token " + token.getId()
                                + " (" + token.getOwner().getName() + ")",
                        token -> act(
                                event,
                                () -> resolver.submitOpponentTokenChoice(
                                        game,
                                        event,
                                        token))));

            case SPECIAL_TURN ->
                showAction(
                        "Immediate UltraBoost turn",
                        "Roll UltraBoost",
                        () -> {
                            if (!isCurrent(event)) {
                                return;
                            }

                            try {
                                onSpecialTurn.accept(event);

                            } catch (RuntimeException failure) {
                                onError.accept(failure);

                                if (isCurrent(event)) {
                                    displayState(displayed);
                                }
                            }
                        });
        }
    }

    private void showQuestion(PendingEvent event) {
        final QuestionView[] holder = new QuestionView[1];

        QuestionView view = new QuestionView(index -> {
            if (!isCurrent(event)) {
                return;
            }

            try {
                LandingResolution result =
                        resolver.submitAnswer(
                                game,
                                event,
                                index);

                holder[0].showFeedback(
                        result.getAnswerResult().isCorrect());

                long expectedGeneration = generation;

                // Display feedback before continuing the chain.
                holder[0].showContinue(() -> {
                    if (expectedGeneration == generation
                            && game != null) {

                        accept(result);
                    }
                });

            } catch (RuntimeException failure) {
                onError.accept(failure);

                if (isCurrent(event)) {
                    showQuestion(event);
                }
            }
        });

        holder[0] = view;

        view.showQuestion(
                event.getQuestion().getText(),
                event.getQuestion().getOptions());

        install(view);
    }

    private boolean isCurrent(PendingEvent event) {
        return game != null
                && game.getCurrentPlayer() == event.getActingPlayer()
                && resolver.getPendingEvent() == event
                && event.getPhase()
                        == PendingEventPhase.WAITING_FOR_INPUT;
    }

    private void act(
            PendingEvent event,
            Supplier<LandingResolution> action) {

        if (!isCurrent(event)) {
            return;
        }

        try {
            accept(action.get());

        } catch (RuntimeException failure) {
            onError.accept(failure);

            if (isCurrent(event)) {
                displayState(displayed);
            }
        }
    }

    private void showContinue(String text, Runnable next) {
        showAction(text, "Continue", next);
    }

    private void showAction(
            String text,
            String buttonText,
            Runnable action) {

        long expectedGeneration = generation;

        JPanel panel = new JPanel(
                new BorderLayout(8, 8));

        panel.add(
                new JLabel(text),
                BorderLayout.CENTER);

        JButton button = new JButton(buttonText);

        button.addActionListener(event -> {
            if (!button.isEnabled()
                    || expectedGeneration != generation
                    || game == null) {

                return;
            }

            button.setEnabled(false);
            action.run();
        });

        panel.add(button, BorderLayout.SOUTH);

        install(panel);
    }

    private void install(JPanel panel) {
        host.removeAll();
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

        resolver.reset();
        clearHost();
    }

    private static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException(
                    "Use the Swing EDT.");
        }
    }
}