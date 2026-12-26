package Controller;

import Model.AccessProfile;
import Model.AccessibilityPreferences;
import Model.BonusContracts.*;
import Model.PendingEventType;
import Model.PlayerColor;
import Model.TurnPhase;
import View.*;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import java.util.List;

/** Applies local accessibility preferences and announces authoritative game events. */
public final class AccessibilityCoordinator {
    private static final String BUTTON_HINT = "Press Space to activate.";
    private static final String COMBO_HINT = "Use arrow keys to select an option.";
    private final Audio audio;
    private final Map<JComponent, Appearance> appearances = new WeakHashMap<>();
    private final Set<UUID> announcedEvents = new HashSet<>();
    private final Set<UUID> retiredGames = new HashSet<>();
    private volatile AccessProfile profile;
    private GameSnapshot lastSnapshot;
    private UUID confirmedFeedbackEvent;
    private JComponent cardRoot;
    private Component activeCard;
    private String activeScreen;
    private UUID boundGameId;
    private boolean explicitScreenTracking;
    private boolean currentGameNarration = true;
    private long navigationEpoch;

    /** The caller loads and saves preferences through AccessibilityPreferences. */
    public AccessibilityCoordinator(AccessibilityPreferences prefs, SpeechService speech, SoundService sound) {
        this(prefs, new ServiceAudio(speech, sound));
    }

    AccessibilityCoordinator(AccessibilityPreferences prefs, Audio audio) {
        this.profile = Objects.requireNonNull(prefs).current();
        this.audio = Objects.requireNonNull(audio);
        audio.configure(profile);
    }

    public AccessProfile current() { return profile; }

    /** Applies already-selected settings; never writes preferences or modifies game rules. */
    public void applyTo(JComponent root, AccessProfile value) {
        Objects.requireNonNull(root);
        Objects.requireNonNull(value);
        onEdt(() -> {
            synchronized (this) {
                observeCard(root);
                boolean enableNarration = !profile.narration() && value.narration();
                profile = value;
                audio.configure(value);
                if (enableNarration && currentGameNarration && lastSnapshot != null
                        && acceptsScreen(lastSnapshot) && audio.narrationAvailable()) {
                    List<String> current = new ArrayList<>();
                    addStateText(lastSnapshot, null, List.of(),
                            confirmedFeedbackEvent != null, current, true);
                    if (!current.isEmpty()) audio.speak(String.join(" ", current), true);
                }
            }
            applyVisuals(root, value);
        });
    }

    /** Applies the current settings when a question or other dynamic panel is mounted. */
    public void applyQuestionScale(JComponent root) {
        Objects.requireNonNull(root);
        onEdt(() -> {
            synchronized (this) { observeCard(root); }
            applyVisuals(root, profile);
        });
    }

    // Main already calls applyQuestionScale after CardLayout.show. Do not
    // interpret a refresh of a question or embedded panel as navigation.
    private void observeCard(JComponent root) {
        if (root.getLayout() instanceof CardLayout) cardRoot = root;
        if (cardRoot == null) return;
        Component visible = null;
        for (Component card : cardRoot.getComponents()) {
            if (card.isVisible()) { visible = card; break; }
        }
        if (activeCard != visible) {
            boolean changed = activeCard != null;
            boolean leavingGame = gameViewIn(activeCard) != null;
            activeCard = visible;
            navigationEpoch++;
            if (leavingGame || gameViewIn(visible) == null) {
                currentGameNarration = false;
                if (changed) audio.stop();
            }
        }
    }

    private static GameView gameViewIn(Component component) {
        if (component instanceof GameView game) return game;
        if (component instanceof Container container)
            for (Component child : container.getComponents()) {
                GameView found = gameViewIn(child);
                if (found != null) return found;
            }
        return null;
    }

    private boolean acceptsScreen(GameSnapshot state) {
        if (explicitScreenTracking && !state.gameId().equals(boundGameId)) return false;
        if (cardRoot == null) return true;
        GameView view = gameViewIn(activeCard);
        return view != null && view.isPresentingSnapshot(state);
    }

    /** Explicit navigation hook for callers that do not use CardLayout. */
    public synchronized void onScreenChanged(String screenName) {
        String name = Objects.requireNonNull(screenName).strip();
        if (name.isEmpty()) throw new IllegalArgumentException("Screen name is required.");
        if (name.equals(activeScreen) && boundGameId == null) return;
        explicitScreenTracking = true;
        activeScreen = name;
        boundGameId = null;
        navigationEpoch++;
        currentGameNarration = false;
        audio.stop();
    }

    /** Non-CardLayout callers explicitly bind the newly opened game session. */
    public synchronized void onGameScreenEntered(UUID gameId) {
        Objects.requireNonNull(gameId);
        if (explicitScreenTracking && gameId.equals(boundGameId)) return;
        resetGameTracking();
        explicitScreenTracking = true;
        activeScreen = null;
        boundGameId = gameId;
    }

    private void applyVisuals(JComponent root, AccessProfile value) {
        List<JComponent> ordinary = new ArrayList<>();
        List<JComponent> managed = new ArrayList<>();
        collect(root, ordinary, managed);
        // Capture every baseline before any setter propagates fonts to child components.
        ordinary.forEach(component -> appearances.computeIfAbsent(component, Appearance::new).prepare(component));
        for (JComponent component : managed) {
            if (component instanceof GameView game) game.setAccessProfile(value);
            else if (component instanceof BoardView board) board.setAccessProfile(value);
            else if (component instanceof GameFeedbackPanel feedback) feedback.setAccessProfile(value);
            else if (component instanceof SavedGamesPanel saved) saved.setAccessProfile(value);
            else if (component instanceof ProfilePanel profiles) profiles.setAccessProfile(value);
        }
        for (JComponent component : ordinary) {
            appearances.get(component).apply(component, value);
            if (component instanceof DiceAnimationPanel dice) dice.setReducedMotion(value.reducedMotion());
            if (component instanceof QuestionView question) {
                question.setKeyboardHints(value.keyboardHints());
            }
            if (component instanceof LearningReportPanel report)
                report.setVisualRefresh(() -> applyQuestionScale(report));
        }
        // Restore question-state colors after the generic baseline restoration.
        for (JComponent component : ordinary)
            if (component instanceof QuestionView question) question.setHighContrast(value.highContrast());
        root.revalidate();
        root.repaint();
    }

    private static void collect(Component component, List<JComponent> ordinary, List<JComponent> managed) {
        if (component instanceof GameView game) {
            managed.add(game);
            // GameView already scales its own children, board and dice. Only the
            // independently mounted learning/question panels need our generic handling.
            collectEmbedded(game, ordinary, managed);
            return;
        }
        if (component instanceof BoardView || component instanceof GameFeedbackPanel
                || component instanceof SavedGamesPanel || component instanceof ProfilePanel) {
            managed.add((JComponent) component);
            return;
        }
        if (component instanceof JComponent swing) ordinary.add(swing);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) collect(child, ordinary, managed);
        }
    }

    private static void collectEmbedded(Container parent, List<JComponent> ordinary, List<JComponent> managed) {
        for (Component child : parent.getComponents()) {
            if (child instanceof QuestionView || child instanceof TutorPanel
                    || child instanceof LearningReportPanel || child instanceof StudyTopicsPanel
                    || child instanceof AccessibilityPanel || child instanceof ProfilePanel) {
                collect(child, ordinary, managed);
            } else if (child instanceof Container nested) {
                collectEmbedded(nested, ordinary, managed);
            }
        }
    }

    /** Call for each accepted snapshot, not for each tick of a cosmetic timer. */
    public void onGameSnapshot(GameSnapshot state, List<GameEvent> events) {
        Objects.requireNonNull(state);
        List<GameEvent> received = List.copyOf(events);
        onEdt(() -> presentIfCurrent(state, received, true));
    }

    private synchronized void presentIfCurrent(GameSnapshot state, List<GameEvent> received, boolean defer) {
        if (cardRoot != null) observeCard(cardRoot);
        if (!acceptsScreen(state)) {
            // The desktop controller renders the initial snapshot just before it
            // switches the CardLayout to GAME. Retry once on the next EDT turn,
            // and only if that exact version is the one actually on display.
            GameView rendered = gameViewIn(cardRoot);
            if (defer && !explicitScreenTracking && rendered != null && rendered.isPresentingSnapshot(state)) {
                Component origin = activeCard;
                long ticket = navigationEpoch;
                SwingUtilities.invokeLater(() -> {
                    synchronized (this) {
                        if (navigationEpoch == ticket
                                || navigationEpoch == ticket + 1 && gameViewIn(activeCard) != null
                                   && activeCard != origin) presentIfCurrent(state, received, false);
                    }
                });
            }
            return;
        }
        if (retiredGames.contains(state.gameId())) return;
        GameSnapshot previous = lastSnapshot;
        boolean newGame = previous == null || !previous.gameId().equals(state.gameId());
        if (!newGame && state.version() < previous.version()) return;
        if (newGame) {
            if (previous != null) retiredGames.add(previous.gameId());
            announcedEvents.clear();
            confirmedFeedbackEvent = null;
            audio.stop();
            previous = null;
        }
        lastSnapshot = state;
        currentGameNarration = true;
        audio.configure(profile);

        boolean answerFeedback = currentAnswerFeedback(state, previous, received)
                || confirmedFeedbackEvent != null && confirmedFeedbackEvent.equals(state.lastAnswerEventId())
                && previous != null && previous.pending() != null && state.pending() != null
                && previous.pending().equals(state.pending())
                && received.stream().noneMatch(event -> event.eventId().equals(confirmedFeedbackEvent)
                    && (event.kind() != EventKind.ANSWERED || event.actor() != state.pending().actor()
                        || !Objects.equals(event.answer(), state.lastAnswer())));
        confirmedFeedbackEvent = answerFeedback ? state.lastAnswerEventId() : null;
        List<String> spoken = new ArrayList<>();
        List<GameEvent> fresh = new ArrayList<>();
        for (GameEvent event : received) {
            if (!announcedEvents.add(event.eventId())) continue;
            // Historical feedback must not reveal an answer to a newly pending question
            // with the very same question ID.
            if (event.answer() != null && (unanswered(state)
                    || !event.eventId().equals(state.lastAnswerEventId())
                    || (state.pending() != null && state.pending().requiresAck() && !answerFeedback))) continue;
            if (event.kind() == EventKind.TURN_CHANGED && event.actor() != state.activePlayer()) continue;
            fresh.add(event);
        }
        // A reconnect can carry a long recent-event window. Announce only the
        // most recent events, while marking the complete window as seen.
        int start = Math.max(0, fresh.size() - 8);
        for (GameEvent event : fresh.subList(start, fresh.size())) {
            String message = eventText(state, event);
            if (!message.isBlank() && !spoken.contains(message)) spoken.add(message);
        }

        addStateText(state, previous, fresh, answerFeedback, spoken, false);
        if (profile.narration() && audio.narrationAvailable()) {
            boolean replace = newGame || previous.activePlayer() != state.activePlayer()
                    || !Objects.equals(previous.pending(), state.pending())
                    || previous.phase() != state.phase() || previous.paused() != state.paused();
            if (!spoken.isEmpty()) audio.speak(String.join(" ", spoken), replace);
            else if (replace) audio.stop();
        } else if (profile.sound()) {
            for (GameEvent event : fresh) audio.play(event.kind(), event.answer() == null
                    ? null : event.answer().correct());
        }
    }

    private static boolean unanswered(GameSnapshot state) {
        return state.pending() != null && state.pending().question() != null && !state.pending().requiresAck();
    }

    /**
     * An ACK is also used for non-question actions. A snapshot's last answer
     * may belong to a previous player or question occurrence.
     */
    private static boolean currentAnswerFeedback(GameSnapshot state, GameSnapshot previous,
                                                 List<GameEvent> events) {
        PendingDto pending = state.pending();
        AnswerDto answer = state.lastAnswer();
        if (pending == null || !pending.requiresAck() || pending.type() != PendingEventType.QUESTION
                || answer == null) return false;

        // If the accepted answer event was supplied, its actor and payload must
        // agree with the acknowledgement gate.
        if (events.stream().anyMatch(event -> event.eventId().equals(state.lastAnswerEventId())
                && (event.kind() != EventKind.ANSWERED || event.actor() != pending.actor()
                || !answer.equals(event.answer())))) return false;

        PendingDto prior = previous == null ? null : previous.pending();
        boolean sameOccurrence = prior != null && prior.eventId().equals(pending.eventId());
        if (sameOccurrence && (prior.actor() != pending.actor() || prior.type() != PendingEventType.QUESTION
                || (prior.question() != null && prior.question().id() != answer.questionId()))) return false;

        // An old answer ID cannot be carried forward into a different gate or
        // become the result of a question we observed still awaiting input.
        if (previous != null && Objects.equals(previous.lastAnswerEventId(), state.lastAnswerEventId())
                && (!sameOccurrence || !prior.requiresAck())) return false;

        // SnapshotMapper can include the answered question on a restored gate.
        // Otherwise require an observed unanswered question with the same
        // occurrence, actor and question ID, rather than guessing on reconnect.
        if (pending.question() != null) return pending.question().id() == answer.questionId();
        return sameOccurrence && !prior.requiresAck() && prior.question() != null
                && prior.question().id() == answer.questionId();
    }

    private void addStateText(GameSnapshot state, GameSnapshot previous, List<GameEvent> events,
                              boolean answerFeedback, List<String> spoken, boolean repeatCurrentFeedback) {
        if (state.abandoned()) {
            if (previous == null || !previous.abandoned()) add(spoken, "Game abandoned.");
            return;
        }
        if (state.phase() == TurnPhase.GAME_FINISHED) {
            if (previous == null || previous.phase() != TurnPhase.GAME_FINISHED
                    || !state.ranking().equals(previous.ranking())) {
                add(spoken, "Game finished.");
                for (int i = 0; i < state.ranking().size(); i++)
                    add(spoken, "Place " + (i + 1) + ": " + player(state, state.ranking().get(i)) + ".");
                add(spoken, elapsed(state));
            }
            return;
        }
        if (state.paused()) {
            if (previous == null || !previous.paused()) {
                add(spoken, "Game paused.");
                add(spoken, elapsed(state));
            }
            return;
        }
        if (previous != null && previous.paused()) add(spoken, "Game resumed.");
        if (previous == null || previous.activePlayer() != state.activePlayer()) {
            if (state.activePlayer() != null)
                add(spoken, "Current player: " + player(state, state.activePlayer()) + ".");
        }
        if (state.roll() != null && (previous == null || !Objects.equals(previous.roll(), state.roll())
                || events.stream().anyMatch(e -> e.kind() == EventKind.DICE))) {
            RollDto roll = state.roll();
            add(spoken, "Dice: " + roll.regular() + (roll.multiplier() == null
                    ? "." : ", multiplier " + roll.multiplier() + "."));
        }
        if (unanswered(state) && (previous == null || !unanswered(previous)
                || !state.pending().eventId().equals(previous.pending().eventId()))) {
            add(spoken, questionText(state.pending().question()));
        }
        if (answerFeedback && (repeatCurrentFeedback || announcedEvents.add(state.lastAnswerEventId()))) {
            add(spoken, answerText(state.lastAnswer()));
        }
        if (previous == null || !state.allowedCommands().equals(previous.allowedCommands())
                || !Objects.equals(state.pending(), previous.pending())
                || !state.legalMoves().equals(previous.legalMoves())) {
            for (CommandType command : CommandType.values()) {
                if (!state.allowedCommands().contains(command)) continue;
                switch (command) {
                    case ROLL -> add(spoken, "Roll the dice.");
                    case SPECIAL_ROLL -> add(spoken, "Roll the special dice.");
                    case SELECT_TOKEN -> {
                        add(spoken, "Choose an available token. Use arrow keys and Enter.");
                        for (MoveDto move : state.legalMoves()) {
                            String destination = move.destination() == null ? move.destinationState().name()
                                    : move.destination().pathId() + ", square " + move.destination().squareIndex();
                            add(spoken, "Token " + move.tokenId() + ": " + destination + ".");
                        }
                    }
                    case ANSWER -> add(spoken, "Choose an answer using keys 1 to 4 or the answer buttons.");
                    case SELECT_OPPONENT -> add(spoken, "Choose an opponent.");
                    case OPPONENT_ROLL -> add(spoken, "Roll for the opponent.");
                    case SELECT_OPPONENT_TOKEN -> {
                        add(spoken, "Choose an opponent token.");
                        if (state.pending() != null)
                            add(spoken, "Available token IDs: " + state.pending().eligibleTokenIds() + ".");
                    }
                    case ACK -> add(spoken, "Continue.");
                    default -> { }
                }
            }
        }
        if (state.notice() != null && !state.notice().isBlank()
                && (previous == null || !Objects.equals(previous.notice(), state.notice())))
            add(spoken, state.notice());
        if (previous == null) add(spoken, elapsed(state));
    }

    private static String eventText(GameSnapshot state, GameEvent event) {
        return switch (event.kind()) {
            case TURN_CHANGED -> event.actor() == null ? "" : "Current player: " + player(state, event.actor()) + ".";
            case QUESTION_SHOWN, DICE, GAME_FINISHED, PAUSED, RESUMED, ABANDONED -> "";
            case ANSWERED -> answerText(event.answer());
            default -> event.message();
        };
    }

    private static String answerText(AnswerDto answer) {
        return (answer.correct() ? "Answer correct. " : "Answer incorrect. ")
                + "Correct option: " + (answer.correctIndex() + 1) + ".";
    }

    private static String questionText(QuestionDto question) {
        StringBuilder text = new StringBuilder(question.text());
        for (int i = 0; i < question.options().size(); i++)
            text.append(". Option ").append(i + 1).append(": ").append(question.options().get(i));
        return text.toString();
    }

    private static String player(GameSnapshot state, PlayerColor color) {
        return state.players().stream().filter(p -> p.color() == color).findFirst()
                .map(p -> p.name() + " (" + color.name() + ")").orElse(color.name());
    }

    private static String elapsed(GameSnapshot state) {
        long seconds = state.elapsedMillis() / 1000;
        return "Active time: " + seconds / 60 + " minutes " + seconds % 60 + " seconds.";
    }

    private static void add(List<String> messages, String value) {
        if (!messages.contains(value)) messages.add(value);
    }

    public synchronized void narrateQuestion(QuestionDto question) {
        narrateText(questionText(Objects.requireNonNull(question)));
    }

    public synchronized void narrateText(String text) {
        if (profile.narration() && audio.narrationAvailable() && text != null && !text.isBlank())
            audio.speak(text, true);
    }

    public synchronized void cancelNarration() { audio.stop(); }

    /** Call before entering a new session or replaying/resuming a previously opened game. */
    public synchronized void resetGameTracking() {
        lastSnapshot = null;
        boundGameId = null;
        navigationEpoch++;
        currentGameNarration = false;
        confirmedFeedbackEvent = null;
        announcedEvents.clear();
        retiredGames.clear();
        audio.stop();
    }

    private static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) action.run();
        else {
            try {
                SwingUtilities.invokeAndWait(action);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Accessibility update interrupted.", e);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("Could not apply accessibility settings.", e.getCause());
            }
        }
    }

    private static final class Appearance {
        private final Font font;
        private Color foreground, background, caret, selection, selectedText;
        private boolean contrasted;
        private String addedHint;
        Appearance(JComponent component) {
            font = component.getFont();
        }

        // Capture before parent setters can propagate colors to their children.
        void prepare(JComponent component) {
            if (!contrasted || !Color.WHITE.equals(component.getForeground())) foreground = component.getForeground();
            if (!contrasted || !Color.BLACK.equals(component.getBackground())) background = component.getBackground();
            if (component instanceof JTextComponent text) {
                if (!contrasted || !Color.WHITE.equals(text.getCaretColor())) caret = text.getCaretColor();
                if (!contrasted || !Color.WHITE.equals(text.getSelectionColor())) selection = text.getSelectionColor();
                if (!contrasted || !Color.BLACK.equals(text.getSelectedTextColor())) selectedText = text.getSelectedTextColor();
            }
        }

        void apply(JComponent component, AccessProfile value) {
            if (font != null) component.setFont(font.deriveFont(font.getSize2D() * value.textPercent() / 100f));
            if (value.highContrast()) {
                if (component instanceof JTextComponent text) {
                    text.setCaretColor(Color.WHITE);
                    text.setSelectionColor(Color.WHITE);
                    text.setSelectedTextColor(Color.BLACK);
                }
                component.setForeground(Color.WHITE);
                component.setBackground(Color.BLACK);
                contrasted = true;
            } else if (contrasted) {
                component.setForeground(foreground);
                component.setBackground(background);
                if (component instanceof JTextComponent text) {
                    text.setCaretColor(caret);
                    text.setSelectionColor(selection);
                    text.setSelectedTextColor(selectedText);
                }
                contrasted = false;
            }
            if (value.keyboardHints() && component.getToolTipText() == null) {
                String hint = component instanceof AbstractButton ? BUTTON_HINT
                        : component instanceof JComboBox<?> ? COMBO_HINT : null;
                if (hint != null) {
                    addedHint = hint;
                    component.setToolTipText(hint);
                }
            } else if (!value.keyboardHints() && addedHint != null) {
                if (addedHint.equals(component.getToolTipText())) component.setToolTipText(null);
                addedHint = null;
            }
        }
    }

    interface Audio {
        void configure(AccessProfile value);
        boolean narrationAvailable();
        void speak(String text, boolean replace);
        void play(EventKind kind, Boolean correct);
        void stop();
    }

    private static final class ServiceAudio implements Audio {
        private final SpeechService speech;
        private final SoundService sound;
        private long speechEpoch;
        private boolean narrationEnabled;
        private java.util.concurrent.CompletableFuture<Void> submissions =
                java.util.concurrent.CompletableFuture.completedFuture(null);
        ServiceAudio(SpeechService speech, SoundService sound) {
            this.speech = Objects.requireNonNull(speech);
            this.sound = Objects.requireNonNull(sound);
        }
        @Override public synchronized void configure(AccessProfile value) {
            if (narrationEnabled && !value.narration()) {
                speechEpoch++;
                submissions = java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            narrationEnabled = value.narration();
            speech.setEnabled(value.narration());
            sound.setEnabled(value.sound());
            // Narration takes priority while enabled and available. If it is
            // unavailable, the next snapshot automatically restores sound feedback.
            sound.setNarrationActive(value.narration() && speech.isAvailable());
        }
        @Override public boolean narrationAvailable() { return speech.isAvailable(); }
        @Override public synchronized void speak(String text, boolean replace) {
            if (!narrationEnabled) return;
            if (replace) {
                speechEpoch++;
                submissions = java.util.concurrent.CompletableFuture.completedFuture(null);
                speech.stop();
            }
            long ticket = speechEpoch;
            // A broken native audio driver must not keep narration waiting forever.
            // Timeout applies only to the handoff, not the sound service's idle state.
            var idle = sound.whenIdle().toCompletableFuture()
                    .completeOnTimeout(null, 2, java.util.concurrent.TimeUnit.SECONDS)
                    .handle((ignored, failure) -> (Void) null);
            // Appended requests retain order; a replacement invalidates the old chain.
            submissions = submissions.handle((ignored, failure) -> (Void) null)
                    .thenCompose(ignored -> idle)
                    .thenRunAsync(() -> submit(ticket, text, replace));
        }
        private synchronized void submit(long ticket, String text, boolean replace) {
            if (!narrationEnabled || ticket != speechEpoch) return;
            if (replace) speech.replaceWith(text); else speech.speak(text);
        }
        @Override public void play(EventKind kind, Boolean correct) {
            if (correct == null) sound.play(kind); else sound.play(kind, correct);
        }
        @Override public synchronized void stop() {
            speechEpoch++;
            submissions = java.util.concurrent.CompletableFuture.completedFuture(null);
            speech.stop();
            sound.stop();
        }
    }
}
