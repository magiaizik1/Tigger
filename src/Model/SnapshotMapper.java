package Model;

import Model.BonusContracts.AnswerDto;
import Model.BonusContracts.CommandType;
import Model.BonusContracts.GameSnapshot;
import Model.BonusContracts.LastRollDto;
import Model.BonusContracts.MoveDto;
import Model.BonusContracts.PendingDto;
import Model.BonusContracts.PlayerDto;
import Model.BonusContracts.PlayerSpec;
import Model.BonusContracts.QuestionDto;
import Model.BonusContracts.RollDto;
import Model.BonusContracts.SaveStatusDto;
import Model.BonusContracts.SessionSpec;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Read-only projection of a single game's state into the shared bonus DTOs.
 *
 * The engine owns command authorization, state transitions and stable event
 * IDs. The mapper derives gameplay affordances from the actual turn manager,
 * movement service and pending landing event, rather than predicting moves,
 * rolling dice or changing the model. Call from the engine's session lock.
 * Online seat permissions and pause votes remain the room service's concern.
 */
public final class SnapshotMapper {

    private final BoardLayoutMapper layout;
    private final MovementService movement;
    private final LandingResolver landings;

    public SnapshotMapper(BoardLayoutMapper layout, MovementService movement,
                          LandingResolver landings) {
        this.layout = Objects.requireNonNull(layout, "Board layout mapper is required");
        this.movement = Objects.requireNonNull(movement, "Movement service is required");
        this.landings = Objects.requireNonNull(landings, "Landing resolver is required");
    }

    /**
     * Maps the committed game version. The supplied pending DTO contributes
     * the engine-owned event ID and ACK gate; its selectable IDs and question
     * content are rebuilt from the actual pending event. A pending event
     * without its stable engine ID is an integration error, never a reason
     * to generate a random presentation ID.
     */
    public GameSnapshot map(Game game, SessionSpec spec, long version,
                            ActiveGameClock clock, PendingDto pending, AnswerDto answer,
                            UUID lastAnswerEventId, boolean abandoned, String notice) {
        return map(game, spec, version, clock, pending, answer, lastAnswerEventId, abandoned,
                notice, null, null);
    }

    /**
     * Same authoritative gameplay projection, enriched with optional presentation
     * evidence. The engine supplies the committed (or candidate) dice event,
     * independently of Game.currentRoll. Only the persistence owner may supply
     * a save receipt for this exact game/version. Missing evidence stays absent,
     * including on terminal, restored and replayed frames.
     *
     * Neither value influences the legal move or command projection. GameSnapshot
     * validates their identity, version and scope.
     */
    public GameSnapshot map(Game game, SessionSpec spec, long version,
                            ActiveGameClock clock, PendingDto pending, AnswerDto answer,
                            UUID lastAnswerEventId, boolean abandoned, String notice,
                            LastRollDto lastRoll, SaveStatusDto saveStatus) {
        Objects.requireNonNull(game, "Game is required");
        Objects.requireNonNull(spec, "Session specification is required");
        Objects.requireNonNull(clock, "Active clock is required");
        if (version < 0) throw new IllegalArgumentException("Version cannot be negative");
        if ((answer == null) != (lastAnswerEventId == null)) {
            throw new IllegalArgumentException("Answer feedback requires its accepted event ID");
        }

        Map<PlayerColor, PlayerSpec> seats = matchSeats(game, spec);
        TurnManager turns = game.getTurnManager();
        TurnPhase phase = turns.getPhase();
        boolean terminal = game.isFinished() || abandoned || phase == TurnPhase.GAME_FINISHED;
        boolean paused;
        long elapsed;
        // Observe pause state and elapsed time together under the clock monitor.
        // The elapsed getter only accounts for time; it never changes game rules.
        synchronized (clock) {
            paused = !terminal && clock.isPaused();
            elapsed = game.isFinished()
                    ? game.getDuration().toMillis() : clock.elapsedMillis();
        }

        List<PlayerDto> players = game.getPlayers().stream()
                .map(player -> playerDto(player, seats.get(player.getColor())))
                .toList();

        InputProjection input = terminal
                ? InputProjection.none()
                : projectInput(game, pending, paused, answer);

        // A question may legitimately recur. Do not reveal the previous answer
        // to the same question while it is awaiting a new answer.
        AnswerDto feedback = answer;
        UUID feedbackId = lastAnswerEventId;
        if (feedback != null && input.pending() != null && !input.pending().requiresAck()
                && input.pending().question() != null
                && input.pending().question().id() == feedback.questionId()) {
            feedback = null;
            feedbackId = null;
        }

        List<PlayerColor> ranking = (game.isFinished()
                ? game.getFinalRanking() : game.getFinishedPlayers()).stream()
                .map(Player::getColor)
                .toList();

        return new GameSnapshot(game.getGameId(), version, game.getDifficulty(), players,
                layout.cells(game.getBoard()), layout.tokens(game.getBoard(), game.getPlayers()),
                terminal ? null : game.getCurrentPlayer().getColor(), phase,
                rollDto(game.getCurrentRoll()), input.moves(),
                input.commands(), input.pending(), feedback, feedbackId, ranking, paused,
                abandoned, elapsed, notice, game.getStartTime(), lastRoll, saveStatus);
    }

    /** Match metadata by color, never by editable names or collection index. */
    private static Map<PlayerColor, PlayerSpec> matchSeats(Game game, SessionSpec spec) {
        if (spec.difficulty() != game.getDifficulty()
                || spec.players().size() != game.getPlayers().size()) {
            throw new IllegalArgumentException("Session specification does not match the game");
        }
        Map<PlayerColor, PlayerSpec> seats = new EnumMap<>(PlayerColor.class);
        for (PlayerSpec seat : spec.players()) {
            seats.put(seat.color(), seat);
        }
        for (Player player : game.getPlayers()) {
            if (!seats.containsKey(player.getColor())) {
                throw new IllegalArgumentException("Missing session seat for " + player.getColor());
            }
        }
        return seats;
    }

    private static PlayerDto playerDto(Player player, PlayerSpec seat) {
        int finished = (int) player.getTokens().stream().filter(Token::isFinished).count();
        return new PlayerDto(seat.profileId(), player.getName(), player.getColor(),
                seat.kind(), seat.avatarId(), seat.tokenStyle(), finished);
    }

    private static RollDto rollDto(DiceRollResult result) {
        if (result == null) return null;
        return new RollDto(result.getRegularValue(), result.getMultiplierValue(),
                result.getRollKind(), result.getCommonPathSteps(), result.getHomePathSteps());
    }

    private InputProjection projectInput(Game game, PendingDto supplied, boolean paused,
                                         AnswerDto answer) {
        TurnManager turns = game.getTurnManager();
        TurnPhase phase = turns.getPhase();

        // The resolver may serve only its bound game. This read also guards
        // against accidentally reusing a mapper for another active session.
        landings.getCurrentResolution(game);
        PendingEvent actual = landings.getPendingEvent().orElse(null);

        EnumSet<CommandType> allowed = EnumSet.of(CommandType.ABANDON,
                paused ? CommandType.RESUME : CommandType.PAUSE);

        if (supplied != null && !isSeat(game, supplied.actor())) {
            throw new IllegalArgumentException("Pending event actor is not a game participant");
        }

        // Explicit acknowledgement takes precedence over underlying turn
        // phases, even if a subsequent input event is already prepared.
        if (supplied != null && supplied.requiresAck()) {
            if (!paused) allowed.add(CommandType.ACK);
            // Keep an already answered question available for feedback/reconnect,
            // but never expose a future question through an acknowledgement gate.
            QuestionDto answeredQuestion = supplied.question() != null && answer != null
                    && supplied.question().id() == answer.questionId()
                    ? supplied.question() : null;
            PendingDto gate = new PendingDto(supplied.eventId(), supplied.type(),
                    supplied.actor(), answeredQuestion, List.of(), List.of(), true);
            return new InputProjection(gate, List.of(), allowed);
        }

        if (actual != null || supplied != null) {
            validatePending(game, actual, supplied);
            return projectPending(game, actual, supplied, allowed, paused);
        }

        // The engine must finish a queued landing continuation or publish an
        // ACK gate before normal input can resume. Do not guess from a phase.
        if (paused || game.isReadyToFinish() || landings.hasActiveChain()) {
            return new InputProjection(null, List.of(), allowed);
        }

        List<MoveDto> moves = List.of();
        switch (phase) {
            case WAITING_FOR_ROLL -> {
                if (turns.canRoll()) allowed.add(turns.isSpecialTurnActive()
                        ? CommandType.SPECIAL_ROLL : CommandType.ROLL);
            }
            case WAITING_FOR_SELECTION -> {
                moves = legalMoves(game);
                if (!moves.isEmpty()) allowed.add(CommandType.SELECT_TOKEN);
            }
            case RESOLVING, WAITING_FOR_EVENT, GAME_FINISHED -> {
                // No roll, selection or answer outside a legal input boundary.
            }
        }
        return new InputProjection(null, moves, allowed);
    }

    private static boolean isSeat(Game game, PlayerColor color) {
        return game.getPlayers().stream().anyMatch(player -> player.getColor() == color);
    }

    private static void validatePending(Game game, PendingEvent actual, PendingDto supplied) {
        if (actual == null || supplied == null) {
            throw new IllegalArgumentException("Pending DTO must identify the active landing event");
        }
        if (actual.getPhase() != PendingEventPhase.WAITING_FOR_INPUT
                || actual.getEventType() != supplied.type()
                || actual.getActingPlayer() != game.getCurrentPlayer()
                || actual.getActingPlayer().getColor() != supplied.actor()) {
            throw new IllegalArgumentException("Pending DTO does not match the active landing input");
        }
        TurnPhase expected = actual.getEventType() == PendingEventType.SPECIAL_TURN
                ? TurnPhase.WAITING_FOR_SELECTION : TurnPhase.WAITING_FOR_EVENT;
        if (game.getTurnManager().getPhase() != expected) {
            throw new IllegalArgumentException("Pending input does not match the turn phase");
        }
    }

    private InputProjection projectPending(Game game, PendingEvent event, PendingDto supplied,
                                           EnumSet<CommandType> allowed, boolean paused) {
        PendingEventType type = event.getEventType();
        QuestionDto question = null;
        List<PlayerColor> opponents = List.of();
        List<Integer> eligible = List.of();
        List<MoveDto> moves = List.of();

        switch (type) {
            case QUESTION -> {
                question = questionDto(event.getQuestion());
                if (!paused) allowed.add(CommandType.ANSWER);
            }
            case OPPONENT_SELECTION -> {
                if (!paused) {
                    opponents = landings.getEligibleOpponents(game).stream()
                            .map(Player::getColor).toList();
                    if (!opponents.isEmpty()) allowed.add(CommandType.SELECT_OPPONENT);
                }
            }
            case OPPONENT_ROLL -> {
                if (!paused && !landings.getEligibleOpponentTokens(game, event.getSelectedOpponent()).isEmpty()) {
                    allowed.add(CommandType.OPPONENT_ROLL);
                }
            }
            case OPPONENT_TOKEN_SELECTION -> {
                if (!paused) {
                    eligible = landings.getEligibleOpponentTokens(game, event).stream()
                            .map(Token::getId).toList();
                    if (!eligible.isEmpty()) allowed.add(CommandType.SELECT_OPPONENT_TOKEN);
                }
            }
            case SPECIAL_TURN -> {
                if (!paused) {
                    moves = legalMoves(game);
                    eligible = moves.stream().map(MoveDto::tokenId).distinct().toList();
                    if (!eligible.isEmpty()) allowed.add(CommandType.SELECT_TOKEN);
                }
            }
        }

        PendingDto projected = new PendingDto(supplied.eventId(), type,
                event.getActingPlayer().getColor(), question, opponents, eligible, false);
        return new InputProjection(projected, moves, allowed);
    }

    private static QuestionDto questionDto(Question question) {
        // Deliberately exclude the correct option index and private model data.
        return new QuestionDto(question.getId(), question.getTopic(), question.getDifficulty(),
                question.getText(), question.getOptions());
    }

    private List<MoveDto> legalMoves(Game game) {
        TurnManager turns = game.getTurnManager();
        DiceRollResult roll = game.getCurrentRoll();
        if (turns.getPhase() != TurnPhase.WAITING_FOR_SELECTION || roll == null
                || game.isReadyToFinish() || roll.isSpecialRoll() != turns.isSpecialTurnActive()) {
            return List.of();
        }

        return movement.getLegalMoves(game, roll).stream()
                .filter(move -> turns.canSelectToken(game, move.getToken()))
                .map(SnapshotMapper::moveDto)
                .toList();
    }

    private static MoveDto moveDto(Move move) {
        MovePath path = move.getPath();
        return new MoveDto(move.getToken().getId(), path.getTraversedPositions(),
                path.getDestinationPosition(), path.getDestinationState());
    }

    private record InputProjection(PendingDto pending, List<MoveDto> moves, Set<CommandType> commands) {
        private InputProjection {
            moves = List.copyOf(moves);
            commands = Set.copyOf(commands);
        }

        private static InputProjection none() {
            return new InputProjection(null, List.of(), Set.of());
        }
    }
}
