package Model;

import Model.BonusContracts.*;
import Model.LearningContracts.TopicStats;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

/**
 * One authoritative session, independent of the desktop and HTTP layers.
 * Only accepted commands change a game version; listeners receive committed
 * results in version order without holding the engine state monitor.
 */
public final class GameEngine {
    private final Game game;
    private final MovementService movement;
    private final LandingResolver landings;
    private final Dice dice;
    private final QuestionService questions;
    private final SessionSpec spec;
    private final ActiveGameClock clock;
    private final SnapshotMapper mapper;
    private final GameJournal journal;
    private final Map<UUID, Accepted> accepted = new HashMap<>();
    private final Map<UUID, GameEvent> eventsById = new HashMap<>();
    private final Map<UUID, Question> answered = new HashMap<>();
    private final Map<UUID, EnumMap<TopicId, TopicStats>> sessionStats = new HashMap<>();
    private final List<Consumer<Result>> listeners = new ArrayList<>();
    private final Deque<Publication> publications = new ArrayDeque<>();

    private long version;
    private int eventSequence;
    private PendingDto pending;
    private LandingResolution acknowledgement;
    private AnswerDto lastAnswer;
    private UUID lastAnswerEventId;
    private LastRoll lastRoll;
    private String notice = "";
    private boolean abandoned, publishing, replayOnly, damaged;
    private GameSnapshot committed;

    /**
     * Presentation-only result of the latest committed physical throw.
     * It is independent of Game.currentRoll, which remains exclusively a
     * movement-rule input and may be cleared while resolving the very same
     * command. The version and event ID identify the DICE event, not a later
     * frame refresh. Opponent throws use EASY (one regular die), even when
     * the session difficulty is MEDIUM or HARD.
     */
    public record LastRoll(UUID eventId, long version, PlayerColor actor,
                           CommandType commandType, Difficulty diceDifficulty, RollDto roll) {
        private LastRollDto presentation() {
            return new LastRollDto(eventId, version, actor, commandType, diceDifficulty, roll);
        }
    }

    private record Accepted(Command command, Result result) {}
    private record Publication(Result result, List<Consumer<Result>> listeners) {}

    GameEngine(Game game, MovementService movement, LandingResolver landings, Dice dice,
               QuestionService questions, SessionSpec spec, ActiveGameClock clock, GameJournal journal) {
        this.game = Objects.requireNonNull(game);
        this.movement = Objects.requireNonNull(movement);
        this.landings = Objects.requireNonNull(landings);
        this.dice = Objects.requireNonNull(dice);
        this.questions = Objects.requireNonNull(questions);
        this.spec = Objects.requireNonNull(spec);
        this.clock = Objects.requireNonNull(clock);
        this.journal = Objects.requireNonNull(journal);
        mapper = new SnapshotMapper(new BoardLayoutMapper(), movement, landings);
        committed = project();
    }

    public SessionSpec spec() { return spec; }
    public synchronized GameJournal journal() { return journal.copyThrough(journal.entries().size()); }
    public synchronized boolean live() { return !replayOnly; }
    public synchronized GameSnapshot snapshot() { return damaged ? committed : project(); }

    /**
     * Empty until the first accepted roll. Reconstructed by the same recorded
     * command path on Resume/Replay; no new journal fields or random draws.
     * Snapshots carry this same event independently of the legal roll used
     * for selecting or moving a token.
     */
    public synchronized Optional<LastRoll> lastRoll() { return Optional.ofNullable(lastRoll); }
    public synchronized Optional<GameEvent> event(UUID eventId) {
        return Optional.ofNullable(eventsById.get(Objects.requireNonNull(eventId)));
    }
    public synchronized Optional<Question> answeredQuestion(UUID eventId) {
        return Optional.ofNullable(answered.get(Objects.requireNonNull(eventId)));
    }
    public synchronized Optional<GameResult> finalResult() {
        if (!game.isFinished() || abandoned || damaged) return Optional.empty();
        return Optional.of(new GameResult(game.getGameId(), game.getDifficulty(), game.getStartTime(),
                game.getFinalRanking().stream().map(Player::getName).toList(), game.getDuration()));
    }
    public synchronized void addListener(Consumer<Result> listener) {
        Objects.requireNonNull(listener);
        if (replayOnly) return;
        if (!listeners.contains(listener)) listeners.add(listener);
    }
    public synchronized void removeListener(Consumer<Result> listener) { listeners.remove(listener); }

    private GameSnapshot project() {
        return project(lastRoll);
    }

    /**
     * Project the throw that belongs to this exact frame. During command
     * execution it may still be a candidate; never publish it before the
     * journal accepts the frame. The engine cannot certify durable storage,
     * so the save receipt is left to the persistence owner.
     */
    private GameSnapshot project(LastRoll rollForFrame) {
        return mapper.map(game, spec, version, clock, pending, lastAnswer, lastAnswerEventId,
                abandoned, notice, rollForFrame == null ? null : rollForFrame.presentation(), null);
    }

    /** Reject illegal/stale input before consuming randomness or moving a token. */
    public Result dispatch(Command command) {
        Objects.requireNonNull(command);
        Result result;
        boolean drain;
        synchronized (this) {
            if (replayOnly) return reject("REPLAY_ONLY", "A replay is read-only.");
            result = apply(command);
            drain = result.accepted() && !publishing && !publications.isEmpty();
            if (drain) publishing = true;
        }
        if (drain) publishQueued();
        return result;
    }

    private Result apply(Command command) {
        Accepted prior = accepted.get(command.commandId());
        if (prior != null) return prior.command().equals(command) ? prior.result()
                : reject("COMMAND_ID_CONFLICT", "This command ID was already used.");
        if (damaged) return reject("SESSION_ERROR", "The session cannot accept further actions.");
        GameSnapshot before = project();
        if (command.expectedVersion() != version) return reject("STALE_VERSION", "The game version changed.");
        if (before.abandoned() || before.phase() == TurnPhase.GAME_FINISHED)
            return reject("GAME_FINISHED", "The game has ended.");
        if (!before.allowedCommands().contains(command.type()))
            return reject("ILLEGAL_COMMAND", "This action is not available.");
        PlayerColor active = before.pending() == null ? before.activePlayer() : before.pending().actor();
        boolean global = command.type() == CommandType.PAUSE || command.type() == CommandType.RESUME
                || command.type() == CommandType.ABANDON;
        if ((!global && active != command.actor())
                || (global && command.actor() != null && spec.players().stream()
                    .noneMatch(seat -> seat.color() == command.actor())))
            return reject("WRONG_ACTOR", "This player cannot perform the action.");
        if (!legalChoice(before, command))
            return reject("ILLEGAL_CHOICE", "Choose an available token, opponent or answer.");

        eventSequence = 0;
        ArrayList<GameEvent> events = new ArrayList<>();
        if (!global) notice = "";
        PlayerColor oldActor = before.activePlayer();
        LastRoll rolledForDisplay = null;
        try {
            if (!global) activateLearner();
            switch (command.type()) {
                case ROLL, SPECIAL_ROLL -> rolledForDisplay = roll(command.type(), oldActor, events);
                case SELECT_TOKEN -> selectToken(command.value(), events);
                case ANSWER -> answer(command.value(), events);
                case SELECT_OPPONENT -> resolve(landings.submitOpponentChoice(game, actualPending(),
                        player(command.targetColor())), events);
                case OPPONENT_ROLL -> {
                    DiceRollResult rolled = dice.roll(Difficulty.EASY);
                    int value = rolled.getRegularValue();
                    rolledForDisplay = recordRoll(events, active, command.type(), rolled, "Opponent die: " + value);
                    resolve(landings.submitOpponentRoll(game, actualPending(), value), events);
                }
                case SELECT_OPPONENT_TOKEN -> resolve(landings.submitOpponentTokenChoice(game, actualPending(),
                        game.findTokenById(command.value())), events);
                case ACK -> acknowledge(events);
                case PAUSE -> {
                    clock.pause();
                    add(events, EventKind.PAUSED, command.actor(), null, null, "Game paused.", null);
                }
                case RESUME -> {
                    clock.resume();
                    add(events, EventKind.RESUMED, command.actor(), null, null, "Game resumed.", null);
                }
                case ABANDON -> {
                    abandoned = true;
                    clock.finish();
                    pending = null;
                    acknowledgement = null;
                    add(events, EventKind.ABANDONED, command.actor(), null, null, "Game abandoned.", null);
                }
            }
            if (game.isFinished()) {
                clock.finish();
                pending = null;
                acknowledgement = null;
                add(events, EventKind.GAME_FINISHED, null, null, null, "Game finished.", null);
            } else if (!abandoned && game.getCurrentPlayer().getColor() != oldActor) {
                add(events, EventKind.TURN_CHANGED, game.getCurrentPlayer().getColor(), null, null,
                        "Turn changed.", null);
            }

            version++;
            // A roll can end its own turn and clear Game.currentRoll before
            // projection. The accepted result must already contain its new
            // event; later non-roll commands retain the last committed event.
            LastRoll rollForFrame = rolledForDisplay != null ? rolledForDisplay : lastRoll;
            GameSnapshot state = project(rollForFrame);
            Result result = new Result(true, null, "", state, events);
            journal.append(command, state);

            // Commit the presentation and the gameplay frame together, under
            // the engine lock. Until append succeeds, lastRoll and committed
            // still describe the previous accepted command.
            lastRoll = rollForFrame;
            committed = state;
            accepted.put(command.commandId(), new Accepted(command, result));
            events.forEach(event -> eventsById.put(event.eventId(), event));
            publications.add(new Publication(result, List.copyOf(listeners)));
            return result;
        } catch (RuntimeException unexpected) {
            // Legal commands have already passed validation. A model/storage
            // invariant failure is not a normal rejection: fail closed instead
            // of allowing retries against partially mutated private state.
            damaged = true;
            throw new IllegalStateException("The session could not commit the action.", unexpected);
        }
    }

    private boolean legalChoice(GameSnapshot before, Command command) {
        return switch (command.type()) {
            case SELECT_TOKEN -> before.legalMoves().stream().anyMatch(move -> move.tokenId() == command.value());
            case SELECT_OPPONENT -> before.pending() != null && before.pending().opponents().contains(command.targetColor());
            case SELECT_OPPONENT_TOKEN -> before.pending() != null && before.pending().eligibleTokenIds().contains(command.value());
            case ANSWER -> before.pending() != null && before.pending().question() != null
                    && command.value() < before.pending().question().options().size();
            default -> true;
        };
    }

    private Result reject(String code, String message) {
        return new Result(false, code, message, damaged ? committed : project(), List.of());
    }

    private Player player(PlayerColor color) {
        return game.getPlayers().stream().filter(p -> p.getColor() == color).findFirst().orElseThrow();
    }
    private PlayerSpec seat(PlayerColor color) {
        return spec.players().stream().filter(p -> p.color() == color).findFirst().orElseThrow();
    }

    private void activateLearner() {
        PlayerSpec player = seat(game.getCurrentPlayer().getColor());
        var stats = sessionStats.get(player.profileId());
        questions.setActiveLearner(player, stats == null ? List.of() : List.copyOf(stats.values()));
    }

    private PendingEvent actualPending() { return landings.getPendingEvent().orElseThrow(); }

    private LastRoll roll(CommandType type, PlayerColor actor, List<GameEvent> events) {
        boolean special = type == CommandType.SPECIAL_ROLL;
        TurnManager turns = game.getTurnManager();
        DiceRollResult rolled = special ? dice.rollSpecial(game.getDifficulty()) : dice.roll(game.getDifficulty());
        TurnOutcome outcome = turns.registerRoll(game, rolled);
        LastRoll display = recordRoll(events, actor, type, rolled, "Dice: " + rolled.getRegularValue());
        if (special && outcome == TurnOutcome.WAIT_FOR_SELECTION) {
            resolve(landings.beginSpecialTurnSelection(game), events);
        } else if (special && outcome == TurnOutcome.WAIT_FOR_EVENT) {
            turns.completeSpecialTurn(game);
            turns.completeSpecialEvents(game);
        }
        if (outcome == TurnOutcome.THIRD_SIX_CANCELLED) notice = "Third consecutive six: turn cancelled.";
        return display;
    }

    private LastRoll recordRoll(List<GameEvent> events, PlayerColor actor, CommandType type,
                                DiceRollResult rolled, String message) {
        GameEvent event = add(events, EventKind.DICE, actor, null, null, message, null);
        RollDto value = new RollDto(rolled.getRegularValue(), rolled.getMultiplierValue(),
                rolled.getRollKind(), rolled.getCommonPathSteps(), rolled.getHomePathSteps());
        return new LastRoll(event.eventId(), version + 1, actor, type, rolled.getDifficulty(), value);
    }

    private void selectToken(int tokenId, List<GameEvent> events) {
        Move chosen = movement.getLegalMoves(game, game.getCurrentRoll()).stream()
                .filter(move -> move.getToken().getId() == tokenId).findFirst().orElseThrow();
        if (game.getTurnManager().isSpecialTurnActive()) {
            resolve(landings.resolveSpecialTurnMove(game, actualPending(), chosen), events);
        } else {
            MoveResult result = movement.executeMove(game, chosen);
            game.getTurnManager().registerCompletedMovement(game, result);
            recordMove(result, events);
            resolve(landings.resolveMovement(game, result), events);
        }
    }

    private void answer(int index, List<GameEvent> events) {
        PendingEvent event = actualPending();
        PendingDto occurrence = pending;
        Question question = event.getQuestion();
        LandingResolution result = landings.submitAnswer(game, event, index);
        QuestionAnswerResult answer = Objects.requireNonNull(result.getAnswerResult());
        lastAnswer = new AnswerDto(question.getId(), index, question.getCorrectOptionIndex(),
                answer.isCorrect(), answer.getMovementDelta());
        GameEvent message = add(events, EventKind.ANSWERED, event.getActingPlayer().getColor(),
                event.getSourceToken().getId(), question.getId(),
                answer.isCorrect() ? "Correct answer." : "Incorrect answer.", lastAnswer);
        lastAnswerEventId = message.eventId();
        answered.put(message.eventId(), question);
        UUID profile = seat(event.getActingPlayer().getColor()).profileId();
        var stats = sessionStats.computeIfAbsent(profile, ignored -> new EnumMap<>(TopicId.class));
        TopicStats old = stats.getOrDefault(question.getTopic(), new TopicStats(question.getTopic(), 0, 0));
        stats.put(question.getTopic(), new TopicStats(question.getTopic(),
                old.attempts() + 1, old.correct() + (answer.isCorrect() ? 1 : 0)));
        processMovesAndNotices(result, events);
        if (!game.isFinished()) {
            pending = new PendingDto(occurrence.eventId(), PendingEventType.QUESTION, occurrence.actor(),
                    dto(question), List.of(), List.of(), true);
            acknowledgement = result;
        }
    }

    private void resolve(LandingResolution resolution, List<GameEvent> events) {
        processMovesAndNotices(resolution, events);
        if (game.isFinished()) return;
        if (resolution.getStatus() == LandingStatus.CONTINUE_CHAIN || !resolution.getNotices().isEmpty()) {
            pending = new PendingDto(nextId(), null, game.getCurrentPlayer().getColor(),
                    null, List.of(), List.of(), true);
            acknowledgement = resolution;
        } else {
            advance(resolution, events);
        }
    }

    private void processMovesAndNotices(LandingResolution resolution, List<GameEvent> events) {
        for (MoveResult result : resolution.getMoveResults()) recordMove(result, events);
        if (!resolution.getNotices().isEmpty()) {
            notice = String.join("\n", resolution.getNotices());
            EventKind kind = resolution.getStatus() == LandingStatus.CONTINUE_CHAIN
                    && resolution.getMoveResults().isEmpty() && resolution.getAnswerResult() == null
                    ? EventKind.SURPRISE : EventKind.NOTICE;
            add(events, kind, game.getCurrentPlayer().getColor(), null, null, notice, null);
        }
    }

    private void acknowledge(List<GameEvent> events) {
        LandingResolution resolution = Objects.requireNonNull(acknowledgement);
        pending = null;
        acknowledgement = null;
        if (resolution.getStatus() == LandingStatus.CONTINUE_CHAIN)
            resolve(landings.continueChain(game, resolution), events);
        else advance(resolution, events);
    }

    private void advance(LandingResolution resolution, List<GameEvent> events) {
        pending = null;
        acknowledgement = null;
        switch (resolution.getStatus()) {
            case WAITING_FOR_INPUT -> {
                PendingEvent event = resolution.getPendingEvent();
                Question question = event.getQuestion();
                UUID id = nextId();
                PlayerColor actor = event.getActingPlayer().getColor();
                pending = new PendingDto(id, event.getEventType(), actor,
                        question == null ? null : dto(question), List.of(), List.of(), false);
                if (question != null) {
                    questions.recordPresented(seat(actor).profileId(), question.getId());
                    questions.selectionNotice().ifPresent(text -> notice = text);
                    events.add(new GameEvent(id, EventKind.QUESTION_SHOWN, actor,
                            event.getSourceToken().getId(), question.getId(), notice, null));
                }
            }
            case NO_EVENT, CHAIN_COMPLETED -> {
                if (!game.isFinished()) game.getTurnManager().completeSpecialEvents(game);
            }
            case CONTINUE_CHAIN -> throw new IllegalStateException("Continuation must be acknowledged.");
        }
    }

    private static QuestionDto dto(Question question) {
        return new QuestionDto(question.getId(), question.getTopic(), question.getDifficulty(),
                question.getText(), question.getOptions());
    }

    private void recordMove(MoveResult result, List<GameEvent> events) {
        Token token = result.getMove().getToken();
        PlayerColor actor = game.getCurrentPlayer().getColor();
        add(events, EventKind.MOVE, actor, token.getId(), null, "Token " + token.getId() + " moved.", null);
        for (Token captured : result.getCapturedTokens())
            add(events, EventKind.CAPTURE, actor, captured.getId(), null, "Token " + captured.getId() + " captured.", null);
        if (result.getResultingState() == TokenState.FINISHED)
            add(events, EventKind.FINISH_TOKEN, token.getOwner().getColor(), token.getId(), null, "Token finished.", null);
    }

    private UUID nextId() {
        return UUID.nameUUIDFromBytes((game.getGameId() + ":" + (version + 1) + ":" + eventSequence++)
                .getBytes(StandardCharsets.UTF_8));
    }

    private GameEvent add(List<GameEvent> list, EventKind kind, PlayerColor actor, Integer tokenId,
                          Integer questionId, String message, AnswerDto answer) {
        GameEvent event = new GameEvent(nextId(), kind, actor, tokenId, questionId, message, answer);
        list.add(event);
        return event;
    }

    private void publishQueued() {
        while (true) {
            Publication next;
            synchronized (this) {
                next = publications.pollFirst();
                if (next == null) { publishing = false; return; }
            }
            for (Consumer<Result> listener : next.listeners()) {
                try { listener.accept(next.result()); }
                catch (RuntimeException failure) {
                    System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                            "A session listener failed after commit.", failure);
                }
            }
        }
    }

    /** Factory-only deterministic application; replay time does not come from wall-clock delays. */
    synchronized GameSnapshot applyRecorded(GameJournal.Entry entry) {
        if (replayOnly || !listeners.isEmpty()) throw new IllegalStateException("Not a reconstruction.");
        clock.restore(entry.activeMillis(), clock.isPaused(), false);
        Result result = apply(entry.command());
        publications.clear();
        if (!result.accepted()) throw new IllegalStateException("Recorded command rejected: " + result.errorCode());
        return result.snapshot();
    }

    synchronized void sealReplay() {
        replayOnly = true;
        listeners.clear();
        publications.clear();
    }
}
