package Controller;

import Model.BonusContracts.*;
import Model.BoardPosition;
import Model.Difficulty;
import Model.EngineFactory;
import Model.ExtraContracts.TutorialState;
import Model.ExtraContracts.TutorialStep;
import Model.GameEngine;
import Model.GameJournal;
import Model.PlayerColor;
import Model.Question;
import Model.SquareType;
import Model.TokenState;
import Model.TurnPhase;

import java.time.Instant;
import java.util.*;

/**
 * Runs one isolated, interactive tutorial. Gameplay is performed by a real
 * GameEngine using deterministic demo scenarios, never by the view.
 *
 * Create one controller per tutorial session. Do not attach the application's
 * history/learning/achievement coordinator to its demo engine. The engine is
 * deliberately private and only immutable snapshots are exposed.
 */
public final class TutorialController {
    private static final List<TutorialStep> STEPS = List.of(TutorialStep.values());

    // Tutorial-only questions. These are not added to the course question bank.
    private static final List<Question> DEMO_BANK = List.of(
            new Question(1, "What should you do when a question appears?",
                    List.of("Roll again", "Choose one answer", "Move an opponent", "Skip the question"),
                    1, Difficulty.EASY),
            new Question(2, "Why do players answer questions during a game?",
                    List.of("To change the board layout", "To delete their opponent",
                            "To practice knowledge and affect movement", "To choose a new player"),
                    2, Difficulty.MEDIUM),
            new Question(3, "How should you respond to a difficult question?",
                    List.of("Read the question and select the best answer", "Move before answering",
                            "Press roll again", "Select another player's token"),
                    0, Difficulty.HARD));

    private record Scenario(Difficulty difficulty, long seed, String commands) {}

    // r = ordinary roll, tN = select token N, aN = answer N, k = ACK.
    // Each prefix consists only of accepted actions in the real engine; the
    // learner performs the final action. No mutable board/token state is edited.
    private static final Scenario START = new Scenario(Difficulty.MEDIUM, 0L, "");
    private static final Scenario QUESTION = new Scenario(Difficulty.MEDIUM, 7L,
            "r r r r r r t5 r t5");
    private static final Scenario SURPRISE = new Scenario(Difficulty.MEDIUM, 16L,
            "r r r t1 r");
    private static final Scenario BLOCK_CAPTURE = new Scenario(Difficulty.MEDIUM, 2L, """
            r t3 r t1 r r r t1 r r t3 r r t4 r t4 r t6 r r r t5 r t5 r r t5 r t4 r r r r r t6 r t3 r t6 r t1 r r
            t3 r t5 r t2 r t4 r t6 r t3 k r t6 r t6 r r t5 r t2 r r t5 r r t5 r t1 r t4 k r r r t4 r t5 r t2 r
            t6 r t2 r t6 k k r t3 r r t1 r r t2 r
            """);
    private static final Scenario FINISH = new Scenario(Difficulty.EASY, 11L, """
            r r t5 r t5 r r t5 r t5 r t5 r r t5 r r t5 r r t5 r r t5 r r t5 r t5 r r t5 r r t5 r r t5 r t5 r r r
            r r t1 r t1 r r t1 r r t1 r r t1 r r t1 r r t1 r t6 r t6 r t1 r t6 r t1 r t6 r t1 r t6 r t1 r t6 r
            t1 r t6 r t1 r t6 r t1 r t6 r t1 r t6 r t1 r t6 r t1 r t6 r r t6 r r t6 r t2 r t1 r t6 r t2 r t6 r
            t6 r t2 r r t2 r t2 r t7 r t6 r t2 r t7 r t7 r t7 r t2 r t2 r t7 r t2 r t7 r t2 r t7 r t2 r t2 r r
            t7 r t2 r t7 r t2 r t7 r t2 r t7 r t2 r t7 r r t7 r t3 r t2 r t7 r t7 r t3 r t8 r t7 r t2 r t8 r t3
            r t3 r t8 r t3 r t8 r t8 r t6 r t3 r t8 r t3 r t8 r t3 r t8 r t3 r t3 r t8 r t8 r t8 r t3 r t8 r t8
            r t3 r t8 r t3 r r r t3 r r
            """);

    private final EngineFactory factory;
    private final EnumMap<TutorialStep, Checkpoint> checkpoints = new EnumMap<>(TutorialStep.class);
    // Bound the recent ID cache; version and actor validation still apply after
    // eviction. This also prevents an ACK retry from advancing a second lesson.
    private final Set<UUID> acceptedIds = new LinkedHashSet<>();
    private static final int RECENT_ID_LIMIT = 512;
    private GameEngine demoEngine;
    private TutorialState state;
    private String instruction;
    private boolean complete;
    // Public tutorial version identifies a presentation/checkpoint, NOT the
    // private engine journal version. Never reuse it after back or restart.
    private long tutorialVersion = -1;

    private record Checkpoint(GameJournal journal, String instruction) {}

    public TutorialController(EngineFactory factory) {
        this.factory = Objects.requireNonNull(factory, "Engine factory is required.");
    }

    /** Start a fresh tutorial without reading or writing the player's saved game. */
    public synchronized TutorialState start() {
        GameEngine fresh = prepare(START);
        requireScenario(fresh.snapshot().allowedCommands().contains(CommandType.ROLL),
                "initial roll");
        checkpoints.clear();
        complete = false;
        demoEngine = fresh;
        return enter(TutorialStep.SETUP,
                "This is a separate demo game for two players. Each player has four tokens. "
                + "A real game can have two to four players and Easy, Medium or Hard difficulty. "
                + "Press Next to begin. Nothing you do here changes your real game.");
    }

    /**
     * Submit the selected demo action. Null is instructional Next only (setup
     * or accessibility). A rejected action never changes the step or game.
     */
    public synchronized TutorialState advance(Command completedAction) {
        requireStarted();
        if (complete) return state;
        TutorialStep step = state.step();

        if (completedAction == null) {
            return switch (step) {
                case SETUP -> enter(TutorialStep.ROLL,
                        "Roll the dice. In this seeded example, a six lets a token leave its castle.");
                case ACCESSIBILITY -> finish(false);
                default -> reject("Complete the highlighted game action before continuing.");
            };
        }

        // The controller also validates navigation; valid but unrelated game
        // commands (for example PAUSE or ABANDON) are not tutorial actions.
        if (acceptedIds.contains(completedAction.commandId())) return state;
        GameSnapshot before = demoEngine.snapshot();
        if (completedAction.expectedVersion() != tutorialVersion)
            return reject("That action is no longer current. Use the displayed demo.");
        if (!allowedForStep(step, completedAction.type(), before))
            return reject("Complete the action described in the instruction.");
        if (step == TutorialStep.SURPRISE && completedAction.type() == CommandType.SELECT_TOKEN
                && !landsOnSurprise(before, completedAction.value()))
            return reject("Choose the token that lands on the surprise square.");
        if (step == TutorialStep.BLOCK_CAPTURE && completedAction.value() != 6)
            return reject("Choose the move that captures the single opponent token.");
        if (step == TutorialStep.FINISH && before.legalMoves().stream().noneMatch(
                m -> m.tokenId() == completedAction.value() && m.destinationState() == TokenState.FINISHED))
            return reject("Choose the token that can reach the finish.");

        // Only translate after validating the tutorial checkpoint. The engine
        // still validates its own version, actor, command and legal action.
        Command engineAction = new Command(completedAction.commandId(), before.version(),
                completedAction.actor(), completedAction.type(), completedAction.value(),
                completedAction.targetColor());
        Result result = demoEngine.dispatch(engineAction);
        if (!result.accepted()) return reject(result.message());
        remember(completedAction.commandId());

        GameSnapshot after = result.snapshot();
        return switch (step) {
            case ROLL -> {
                requireScenario(after.allowedCommands().contains(CommandType.SELECT_TOKEN),
                        "token selection after the opening roll");
                yield enter(TutorialStep.CHOOSE_TOKEN,
                        "A six! Choose any highlighted red token to move it out of the castle.");
            }
            case CHOOSE_TOKEN -> {
                requireScenario(hasEvent(result, EventKind.MOVE), "castle departure");
                yield enter(TutorialStep.MOVE,
                        "Well done! Your token is on the start square. A six grants another roll. "
                        + "Roll again, then select the highlighted token to move it along the path.");
            }
            case MOVE -> {
                if (completedAction.type() == CommandType.ROLL) {
                    requireScenario(after.allowedCommands().contains(CommandType.SELECT_TOKEN),
                            "second movement");
                    yield show("Choose the highlighted token. The engine has calculated the legal movement "
                            + "from the roll and the current difficulty.");
                }
                requireScenario(hasEvent(result, EventKind.MOVE), "completed movement");
                GameEngine question = prepare(QUESTION);
                requireScenario(question.snapshot().allowedCommands().contains(CommandType.ANSWER),
                        "question awaiting an answer");
                demoEngine = question;
                yield enter(TutorialStep.QUESTION,
                        "Good move! A new demo shows a question square. Select one answer, "
                        + "read your feedback, then press Next.");
            }
            case QUESTION -> {
                if (completedAction.type() == CommandType.ANSWER) {
                    requireScenario(hasEvent(result, EventKind.ANSWERED)
                            && after.lastAnswer() != null && after.allowedCommands().contains(CommandType.ACK),
                            "answer feedback");
                    yield show((after.lastAnswer().correct() ? "Correct! " : "Not quite. ")
                            + "The game has applied the answer's movement effect. "
                            + "Read the answer feedback and press Next.");
                }
                requireScenario(after.pending() == null, "completed question");
                GameEngine surprise = prepare(SURPRISE);
                requireScenario(surprise.snapshot().legalMoves().stream().anyMatch(
                        m -> landsOnSurprise(surprise.snapshot(), m.tokenId())), "surprise landing");
                demoEngine = surprise;
                yield enter(TutorialStep.SURPRISE,
                        "In this new example, choose the highlighted red token to land on a surprise square. "
                        + "Read the effect and press Next to resolve it.");
            }
            case SURPRISE -> {
                if (completedAction.type() == CommandType.SELECT_TOKEN) {
                    requireScenario(hasEvent(result, EventKind.SURPRISE)
                            && after.allowedCommands().contains(CommandType.ACK), "surprise feedback");
                    yield show("A surprise has been triggered. Read the effect and press Next to apply it.");
                }
                if (after.allowedCommands().contains(CommandType.ACK))
                    yield show("The surprise moved the token. Look at its new position and press Next.");
                requireScenario(after.pending() == null, "completed surprise chain");
                GameEngine capture = prepare(BLOCK_CAPTURE);
                GameSnapshot frame = capture.snapshot();
                requireScenario(hasIllustratedBlock(frame) && frame.legalMoves().stream()
                        .anyMatch(m -> m.tokenId() == 6), "double block and capture");
                demoEngine = capture;
                yield enter(TutorialStep.BLOCK_CAPTURE,
                        "Red tokens R1 and R2 share a square: this is a double block. An opponent cannot "
                        + "pass through or land on it. A single opponent on an unprotected square can be "
                        + "captured. Choose the highlighted blue token B2 to capture red token R3.");
            }
            case BLOCK_CAPTURE -> {
                requireScenario(result.events().stream().anyMatch(event -> event.kind() == EventKind.CAPTURE
                        && Objects.equals(event.tokenId(), 3)), "capture of red token R3");
                GameEngine finishing = prepare(FINISH);
                GameSnapshot frame = finishing.snapshot();
                requireScenario(frame.legalMoves().stream().anyMatch(
                        m -> m.destinationState() == TokenState.FINISHED)
                        && frame.players().stream().anyMatch(
                                p -> p.color() == frame.activePlayer() && p.finishedTokens() == 3),
                        "last token ready to finish");
                demoEngine = finishing;
                yield enter(TutorialStep.FINISH,
                        "Captured! The single red token returned to its castle. In this final demo "
                        + "three blue tokens have already finished. Select the highlighted last blue token "
                        + "to finish the game. A player must finish all four tokens.");
            }
            case FINISH -> {
                requireScenario(hasEvent(result, EventKind.FINISH_TOKEN)
                                && hasEvent(result, EventKind.GAME_FINISHED)
                                && after.phase() == TurnPhase.GAME_FINISHED && !after.ranking().isEmpty(),
                        "completed game");
                String winner = after.players().stream().filter(p -> p.color() == after.ranking().getFirst())
                        .map(PlayerDto::name).findFirst().orElseThrow();
                yield enter(TutorialStep.ACCESSIBILITY,
                        winner + " wins the demo! Use Tab and the keyboard shortcuts to navigate. "
                        + "In accessibility settings you can enlarge text and the board, use high contrast, "
                        + "choose accessible colors, reduce animations and enable narration. "
                        + "Try the Read aloud button, then press Next to complete the tutorial.");
            }
            default -> throw new IllegalStateException("Unexpected tutorial action.");
        };
    }

    /** Revisit the previous lesson at its exact entry checkpoint, not a new live game. */
    public synchronized TutorialState back() {
        requireStarted();
        if (complete || state.step() == TutorialStep.SETUP) return state;
        TutorialStep previous = STEPS.get(state.step().ordinal() - 1);
        Checkpoint saved = Objects.requireNonNull(checkpoints.get(previous), "Tutorial checkpoint is missing.");
        GameEngine restored = factory.restore(saved.journal());
        checkpoints.keySet().removeIf(step -> step.ordinal() > previous.ordinal());
        demoEngine = restored;
        tutorialVersion = Math.incrementExact(tutorialVersion);
        instruction = saved.instruction();
        state = new TutorialState(previous, instruction, false);
        return state;
    }

    /** Intentionally exit the entire tutorial. This is not a game win. */
    public synchronized TutorialState skip() {
        requireStarted();
        if (complete) return state;
        return finish(true);
    }

    /** Immutable demo state for Swing or Web. Never expose the engine or its journal. */
    public synchronized GameSnapshot demoSnapshot() {
        return demoEngine == null ? null : withVersion(demoEngine.snapshot(), tutorialVersion);
    }

    // Package-private for tests comparing checkpoint geometry/state without
    // conflating it with the unique presentation version.
    static GameSnapshot withVersion(GameSnapshot frame, long version) {
        return new GameSnapshot(frame.gameId(), version, frame.difficulty(), frame.players(),
                frame.cells(), frame.tokens(), frame.activePlayer(), frame.phase(), frame.roll(),
                frame.legalMoves(), frame.allowedCommands(), frame.pending(), frame.lastAnswer(),
                frame.lastAnswerEventId(), frame.ranking(), frame.paused(), frame.abandoned(),
                frame.elapsedMillis(), frame.notice(), frame.startedAt());
    }

    private TutorialState enter(TutorialStep step, String text) {
        tutorialVersion = Math.incrementExact(tutorialVersion);
        instruction = text;
        state = new TutorialState(step, text, false);
        checkpoints.put(step, new Checkpoint(demoEngine.journal(), text));
        return state;
    }

    private TutorialState show(String text) {
        tutorialVersion = Math.incrementExact(tutorialVersion);
        instruction = text;
        state = new TutorialState(state.step(), text, false);
        return state;
    }

    private TutorialState reject(String message) {
        state = new TutorialState(state.step(), instruction + "\n" + message, false);
        return state;
    }

    private TutorialState finish(boolean skipped) {
        complete = true;
        checkpoints.clear();
        // The finished frame is useful for a completed demo. A skipped lesson
        // discards its frame so it cannot look like a completed game.
        if (skipped) demoEngine = null;
        state = new TutorialState(state.step(), skipped
                ? "Tutorial skipped. Return to the start screen."
                : "Tutorial complete! You are ready to play.", true);
        return state;
    }

    private void requireStarted() {
        if (state == null) throw new IllegalStateException("Start the tutorial first.");
    }

    private void remember(UUID id) {
        acceptedIds.add(id);
        if (acceptedIds.size() > RECENT_ID_LIMIT) {
            Iterator<UUID> iterator = acceptedIds.iterator();
            iterator.next();
            iterator.remove();
        }
    }

    private static boolean allowedForStep(TutorialStep step, CommandType type, GameSnapshot before) {
        if (!before.allowedCommands().contains(type)) return false;
        return switch (step) {
            case ROLL -> type == CommandType.ROLL;
            case CHOOSE_TOKEN, BLOCK_CAPTURE, FINISH -> type == CommandType.SELECT_TOKEN;
            case MOVE -> type == CommandType.ROLL || type == CommandType.SELECT_TOKEN;
            case QUESTION -> type == CommandType.ANSWER || type == CommandType.ACK;
            case SURPRISE -> type == CommandType.SELECT_TOKEN || type == CommandType.ACK;
            case SETUP, ACCESSIBILITY -> false;
        };
    }

    private GameEngine prepare(Scenario scenario) {
        // EngineFactory.restore reconstructs from this frozen bank and empty
        // learning baseline, without reading the active question repository.
        // No coordinator/listeners are attached and the journal stays in memory.
        SessionSpec spec = new SessionSpec(GameMode.LOCAL, scenario.difficulty(), List.of(
                demoSeat("Demo Red", PlayerColor.RED), demoSeat("Demo Blue", PlayerColor.BLUE)));
        GameJournal journal = new GameJournal(EngineFactory.RULES_VERSION, UUID.randomUUID(),
                Instant.now(), scenario.seed(), spec, DEMO_BANK, Map.of());
        GameEngine engine = factory.restore(journal);
        if (!scenario.commands().isBlank()) {
            for (String item : scenario.commands().strip().split("\\s+")) {
                GameSnapshot frame = engine.snapshot();
                CommandType type = switch (item.charAt(0)) {
                    case 'r' -> CommandType.ROLL;
                    case 't' -> CommandType.SELECT_TOKEN;
                    case 'a' -> CommandType.ANSWER;
                    case 'k' -> CommandType.ACK;
                    default -> throw new IllegalStateException("Unknown tutorial setup command.");
                };
                Integer value = item.length() == 1 ? null : Integer.parseInt(item.substring(1));
                PlayerColor actor = frame.pending() == null ? frame.activePlayer() : frame.pending().actor();
                Result result = engine.dispatch(new Command(UUID.randomUUID(), frame.version(), actor,
                        type, value, null));
                requireScenario(result.accepted(), "setup action " + item + " (" + result.errorCode() + ")");
            }
        }
        return engine;
    }

    private static PlayerSpec demoSeat(String name, PlayerColor color) {
        return new PlayerSpec(UUID.randomUUID(), name, color, PlayerKind.HUMAN,
                null, List.of(), "default", "default");
    }

    private static boolean hasEvent(Result result, EventKind kind) {
        return result.events().stream().anyMatch(event -> event.kind() == kind);
    }

    private static void requireScenario(boolean condition, String scene) {
        if (!condition)
            throw new IllegalStateException("Tutorial scenario no longer matches the game engine: " + scene);
    }

    private static SquareType square(GameSnapshot snapshot, BoardPosition position) {
        if (position == null) return null;
        return snapshot.cells().stream().filter(c -> c.pathId().equals(position.pathId())
                        && c.index() == position.squareIndex())
                .map(CellDto::type).findFirst().orElse(null);
    }

    private static boolean landsOnSurprise(GameSnapshot snapshot, int id) {
        return snapshot.legalMoves().stream().anyMatch(
                m -> m.tokenId() == id && square(snapshot, m.destination()) == SquareType.SURPRISE);
    }

    /** Check the illustrated positions, not whether a hypothetical move is legal. */
    private static boolean hasIllustratedBlock(GameSnapshot snapshot) {
        TokenDto r1 = snapshot.tokens().stream().filter(t -> t.tokenId() == 1).findFirst().orElseThrow();
        TokenDto r2 = snapshot.tokens().stream().filter(t -> t.tokenId() == 2).findFirst().orElseThrow();
        return r1.owner() == PlayerColor.RED && r2.owner() == PlayerColor.RED
                && r1.state() == TokenState.COMMON_PATH && r2.state() == TokenState.COMMON_PATH
                && Objects.equals(r1.pathId(), r2.pathId()) && Objects.equals(r1.index(), r2.index())
                && snapshot.activePlayer() == PlayerColor.BLUE;
    }
}
