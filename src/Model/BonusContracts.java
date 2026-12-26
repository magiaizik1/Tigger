package Model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Shared immutable data for the engine, desktop, web and computer players. */
public final class BonusContracts {
    private BonusContracts() {}

    public enum GameMode { LOCAL, ONLINE }
    public enum PlayerKind { HUMAN, BOT }
    public enum BotLevel { EASY, MEDIUM, HARD }
    public enum CommandType {
        ROLL, SPECIAL_ROLL, SELECT_TOKEN, ANSWER, SELECT_OPPONENT,
        OPPONENT_ROLL, SELECT_OPPONENT_TOKEN, ACK, PAUSE, RESUME, ABANDON
    }
    public enum EventKind {
        TURN_CHANGED, DICE, MOVE, CAPTURE, QUESTION_SHOWN, ANSWERED,
        SURPRISE, FINISH_TOKEN, GAME_FINISHED, PAUSED, RESUMED, ABANDONED, NOTICE
    }

    public record PlayerSpec(UUID profileId, String name, PlayerColor color,
                             PlayerKind kind, BotLevel botLevel, List<TopicId> preferredTopics,
                             String avatarId, String tokenStyle) {
        public PlayerSpec {
            required(profileId, "Profile ID");
            visible(name, "Player name");
            required(color, "Player color");
            required(kind, "Player kind");
            if ((kind == PlayerKind.BOT) != (botLevel != null)) {
                throw new IllegalArgumentException("Only a bot has a bot level.");
            }
            preferredTopics = immutableList(preferredTopics, "Preferred topics");
            if (preferredTopics.size() > 3 || preferredTopics.contains(TopicId.UNCLASSIFIED)
                    || preferredTopics.stream().distinct().count() != preferredTopics.size()) {
                throw new IllegalArgumentException("Choose up to three distinct classified topics.");
            }
            visible(avatarId, "Avatar ID");
            visible(tokenStyle, "Token style");
        }
    }

    public record SessionSpec(GameMode mode, Difficulty difficulty, List<PlayerSpec> players) {
        public SessionSpec {
            required(mode, "Game mode");
            required(difficulty, "Difficulty");
            players = immutableList(players, "Players");
            if (players.size() < 2 || players.size() > 4) {
                throw new IllegalArgumentException("A session requires two to four players.");
            }
            if (players.stream().map(PlayerSpec::color).distinct().count() != players.size()
                    || players.stream().map(PlayerSpec::profileId).distinct().count() != players.size()) {
                throw new IllegalArgumentException("Each seat needs a unique color and profile ID.");
            }
        }
    }

    public record Command(UUID commandId, long expectedVersion, PlayerColor actor,
                          CommandType type, Integer value, PlayerColor targetColor) {
        public Command {
            required(commandId, "Command ID");
            nonnegative(expectedVersion, "Expected version");
            required(type, "Command type");
            if (actor == null && type != CommandType.PAUSE && type != CommandType.RESUME
                    && type != CommandType.ABANDON) {
                throw new IllegalArgumentException("Only an internal system command may omit its actor.");
            }
            boolean needsValue = type == CommandType.SELECT_TOKEN || type == CommandType.ANSWER
                    || type == CommandType.SELECT_OPPONENT_TOKEN;
            if (needsValue != (value != null)) {
                throw new IllegalArgumentException("Unexpected or missing command value.");
            }
            if (value != null) {
                if (type == CommandType.ANSWER) answerIndex(value);
                else nonnegative(value, "Token ID");
            }
            if ((type == CommandType.SELECT_OPPONENT) != (targetColor != null)) {
                throw new IllegalArgumentException("Only opponent selection carries a target color.");
            }
        }
    }

    public record Result(boolean accepted, String errorCode, String message,
                         GameSnapshot snapshot, List<GameEvent> events) {
        public Result {
            if (accepted) {
                if (errorCode != null) throw new IllegalArgumentException("Accepted commands have no error.");
                required(snapshot, "Accepted snapshot");
            } else {
                visible(errorCode, "Error code");
            }
            required(message, "Message");
            events = immutableList(events, "Events");
        }
    }

    /** Geometry is relative to the board; ownership and question difficulty may be absent. */
    public record CellDto(String pathId, int index, SquareType type, PlayerColor owner,
                          Difficulty questionDifficulty, double x, double y, double w, double h) {
        public CellDto {
            visible(pathId, "Path ID");
            nonnegative(index, "Cell index");
            required(type, "Square type");
            unit(x, "Cell x"); unit(y, "Cell y"); unit(w, "Cell width"); unit(h, "Cell height");
            if (w == 0 || h == 0 || x + w > 1.000000001 || y + h > 1.000000001) {
                throw new IllegalArgumentException("Cell geometry exceeds the board.");
            }
            if ((type == SquareType.QUESTION) != (questionDifficulty != null)) {
                throw new IllegalArgumentException("Only a question square has a question difficulty.");
            }
        }
    }

    public record TokenDto(int tokenId, PlayerColor owner, TokenState state,
                           String pathId, Integer index, double x, double y) {
        public TokenDto {
            nonnegative(tokenId, "Token ID"); required(owner, "Token owner"); required(state, "Token state");
            unit(x, "Token x"); unit(y, "Token y");
            boolean onPath = onPath(state);
            if (onPath != (pathId != null) || onPath != (index != null)) {
                throw new IllegalArgumentException("Only tokens on a path have a logical position.");
            }
            if (onPath) { visible(pathId, "Path ID"); nonnegative(index, "Token index"); }
        }
    }

    public record PlayerDto(UUID profileId, String name, PlayerColor color, PlayerKind kind,
                            String avatarId, String tokenStyle, int finishedTokens) {
        public PlayerDto {
            required(profileId, "Profile ID"); visible(name, "Player name");
            required(color, "Color"); required(kind, "Player kind");
            visible(avatarId, "Avatar ID"); visible(tokenStyle, "Token style");
            if (finishedTokens < 0 || finishedTokens > 4) throw new IllegalArgumentException("Invalid finish count.");
        }
    }

    /** A result already calculated by the engine. Session difficulty stays in GameSnapshot. */
    public record RollDto(int regular, Integer multiplier, RollKind kind, int commonSteps, int homeSteps) {
        public RollDto {
            die(regular); required(kind, "Roll kind");
            if (multiplier != null) die(multiplier);
            if (kind == RollKind.SPECIAL && multiplier == null) {
                throw new IllegalArgumentException("A special roll requires UltraBoost.");
            }
            nonnegative(commonSteps, "Common path steps");
            nonnegative(homeSteps, "Home path steps");
        }
    }

    /**
     * Latest committed physical throw, independent of the roll used for legal movement.
     * Its version is the version at which the DICE event happened, not the version
     * of a subsequent snapshot. In particular, an opponent throw uses its own EASY
     * dice difficulty even in a MEDIUM or HARD session.
     */
    public record LastRollDto(UUID eventId, long version, PlayerColor actor,
                              CommandType commandType, Difficulty diceDifficulty, RollDto roll) {
        public LastRollDto {
            required(eventId, "Dice event ID");
            if (version <= 0) throw new IllegalArgumentException("Dice event version must be positive.");
            required(actor, "Dice actor");
            required(commandType, "Dice command");
            required(diceDifficulty, "Dice difficulty");
            required(roll, "Dice result");
            switch (commandType) {
                case ROLL -> {
                    if (roll.kind() != RollKind.NORMAL)
                        throw new IllegalArgumentException("A regular roll requires normal dice.");
                }
                case SPECIAL_ROLL -> {
                    if (roll.kind() != RollKind.SPECIAL)
                        throw new IllegalArgumentException("A special roll requires UltraBoost.");
                }
                case OPPONENT_ROLL -> {
                    if (roll.kind() != RollKind.NORMAL || diceDifficulty != Difficulty.EASY)
                        throw new IllegalArgumentException("An opponent roll uses only the regular die.");
                }
                default -> throw new IllegalArgumentException("Only a dice command can produce a dice event.");
            }
            // Validate against the existing model instead of duplicating its dice rules.
            // No RNG or game state is involved, and the original RollDto is retained.
            DiceRollResult model = new DiceRollResult(diceDifficulty, roll.regular(), roll.multiplier(), roll.kind());
            if (roll.commonSteps() != model.getCommonPathSteps() || roll.homeSteps() != model.getHomePathSteps()) {
                throw new IllegalArgumentException("Dice movement values do not match the model result.");
            }
        }
    }

    public enum SaveState { PENDING, ERROR, SUCCESS }

    /**
     * Evidence reported by the persistence layer for exactly one game/version.
     * No file paths, credentials, or internal exception details are transported.
     * A missing receipt is unconfirmed; game completion alone proves nothing.
     */
    public record SaveStatusDto(UUID gameId, long version, SaveState state) {
        public SaveStatusDto {
            required(gameId, "Save game ID");
            nonnegative(version, "Save version");
            required(state, "Save state");
        }

        public boolean matches(UUID id, long expectedVersion) {
            return gameId.equals(id) && version == expectedVersion;
        }

        public boolean confirmedFor(UUID id, long expectedVersion) {
            return state == SaveState.SUCCESS && matches(id, expectedVersion);
        }
    }

    public record MoveDto(int tokenId, List<BoardPosition> path, BoardPosition destination,
                          TokenState destinationState) {
        public MoveDto {
            nonnegative(tokenId, "Token ID");
            path = immutableList(path, "Move path");
            required(destinationState, "Destination state");
            if (onPath(destinationState) != (destination != null)) {
                throw new IllegalArgumentException("Destination position must match token state.");
            }
            if (destination != null && !path.isEmpty() && !destination.equals(path.getLast())) {
                throw new IllegalArgumentException("Destination must match the last path position.");
            }
        }
    }

    /** The pre-answer payload deliberately has no correct-answer field. */
    public record QuestionDto(int id, TopicId topic, Difficulty difficulty, String text, List<String> options) {
        public QuestionDto {
            positive(id, "Question ID"); required(topic, "Topic"); required(difficulty, "Difficulty");
            visible(text, "Question text"); options = immutableList(options, "Options");
            if (options.size() != 4 || options.stream().anyMatch(s -> !TextValidation.hasVisibleContent(s))
                    || options.stream().map(TextValidation::comparisonKey).distinct().count() != 4) {
                throw new IllegalArgumentException("Exactly four different visible answers are required.");
            }
        }
    }

    public record AnswerDto(int questionId, int selectedIndex, int correctIndex, boolean correct, int movementDelta) {
        public AnswerDto {
            positive(questionId, "Question ID"); answerIndex(selectedIndex); answerIndex(correctIndex);
            if (correct != (selectedIndex == correctIndex)) throw new IllegalArgumentException("Answer result is inconsistent.");
        }
    }

    public record PendingDto(UUID eventId, PendingEventType type, PlayerColor actor,
                             QuestionDto question, List<PlayerColor> opponents,
                             List<Integer> eligibleTokenIds, boolean requiresAck) {
        public PendingDto {
            required(eventId, "Pending event ID"); required(actor, "Pending actor");
            if (type == null && !requiresAck) throw new IllegalArgumentException("An untyped pending event requires ACK.");
            if ((question != null && type != PendingEventType.QUESTION)
                    || (type == PendingEventType.QUESTION && question == null && !requiresAck)) {
                throw new IllegalArgumentException("Only a question event contains an unanswered question.");
            }
            opponents = immutableList(opponents, "Opponents");
            eligibleTokenIds = immutableList(eligibleTokenIds, "Eligible tokens");
            eligibleTokenIds.forEach(id -> nonnegative(id, "Eligible token ID"));
        }
    }

    public record GameEvent(UUID eventId, EventKind kind, PlayerColor actor, Integer tokenId,
                            Integer questionId, String message, AnswerDto answer) {
        public GameEvent {
            required(eventId, "Event ID"); required(kind, "Event kind"); required(message, "Event message");
            if (tokenId != null) nonnegative(tokenId, "Token ID");
            if (questionId != null) positive(questionId, "Question ID");
            if ((kind == EventKind.ANSWERED) != (answer != null)) {
                throw new IllegalArgumentException("Only an ANSWERED event carries answer feedback.");
            }
            if (answer != null && questionId != null && answer.questionId() != questionId) {
                throw new IllegalArgumentException("Answer question ID does not match the event.");
            }
        }
    }

    public record GameSnapshot(UUID gameId, long version, Difficulty difficulty, List<PlayerDto> players,
                               List<CellDto> cells, List<TokenDto> tokens, PlayerColor activePlayer,
                               TurnPhase phase, RollDto roll, List<MoveDto> legalMoves,
                               Set<CommandType> allowedCommands, PendingDto pending, AnswerDto lastAnswer,
                               UUID lastAnswerEventId, List<PlayerColor> ranking, boolean paused,
                               boolean abandoned, long elapsedMillis, String notice, Instant startedAt,
                               LastRollDto lastRoll, SaveStatusDto saveStatus) {
        /**
         * Source-compatible constructor for existing producers and fixtures.
         * Missing presentation data is never inferred from a legal roll or a final phase.
         */
        public GameSnapshot(UUID gameId, long version, Difficulty difficulty, List<PlayerDto> players,
                            List<CellDto> cells, List<TokenDto> tokens, PlayerColor activePlayer,
                            TurnPhase phase, RollDto roll, List<MoveDto> legalMoves,
                            Set<CommandType> allowedCommands, PendingDto pending, AnswerDto lastAnswer,
                            UUID lastAnswerEventId, List<PlayerColor> ranking, boolean paused,
                            boolean abandoned, long elapsedMillis, String notice, Instant startedAt) {
            this(gameId, version, difficulty, players, cells, tokens, activePlayer, phase, roll,
                    legalMoves, allowedCommands, pending, lastAnswer, lastAnswerEventId, ranking,
                    paused, abandoned, elapsedMillis, notice, startedAt, null, null);
        }

        public GameSnapshot {
            required(gameId, "Game ID"); nonnegative(version, "Version"); required(difficulty, "Difficulty");
            required(phase, "Turn phase"); required(startedAt, "Start time");
            nonnegative(elapsedMillis, "Elapsed time");
            players = immutableList(players, "Players"); cells = immutableList(cells, "Cells");
            tokens = immutableList(tokens, "Tokens"); legalMoves = immutableList(legalMoves, "Legal moves");
            required(allowedCommands, "Allowed commands");
            if (allowedCommands.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Null allowed command.");
            allowedCommands = Set.copyOf(allowedCommands);
            ranking = immutableList(ranking, "Ranking");
            if ((lastAnswer == null) != (lastAnswerEventId == null)) {
                throw new IllegalArgumentException("Answer feedback requires its stable event ID.");
            }
            if (lastRoll != null) {
                if (lastRoll.version() > version)
                    throw new IllegalArgumentException("Dice event cannot be newer than its snapshot.");
                if (lastRoll.commandType() != CommandType.OPPONENT_ROLL && lastRoll.diceDifficulty() != difficulty)
                    throw new IllegalArgumentException("Dice difficulty must match the session for a turn roll.");
                PlayerColor diceActor = lastRoll.actor();
                if (players.stream().noneMatch(player -> player.color() == diceActor))
                    throw new IllegalArgumentException("Dice actor must be a session participant.");
            }
            if (saveStatus != null && !saveStatus.matches(gameId, version))
                throw new IllegalArgumentException("Save status must identify this exact game version.");
        }

        /** Attach only current, authoritative storage evidence without changing game state. */
        public GameSnapshot withSaveStatus(SaveStatusDto status) {
            return new GameSnapshot(gameId, version, difficulty, players, cells, tokens, activePlayer,
                    phase, roll, legalMoves, allowedCommands, pending, lastAnswer, lastAnswerEventId,
                    ranking, paused, abandoned, elapsedMillis, notice, startedAt, lastRoll, status);
        }
    }

    private static boolean onPath(TokenState state) {
        return state == TokenState.COMMON_PATH || state == TokenState.HOME_PATH;
    }

    private static <T> T required(T value, String field) {
        if (value == null) throw new IllegalArgumentException(field + " is required.");
        return value;
    }

    private static <T> List<T> immutableList(List<T> value, String field) {
        required(value, field);
        if (value.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException(field + " cannot contain null.");
        return List.copyOf(value);
    }

    private static void visible(String value, String field) {
        if (!TextValidation.hasVisibleContent(value)) throw new IllegalArgumentException(field + " is required.");
    }

    private static void nonnegative(long value, String field) {
        if (value < 0) throw new IllegalArgumentException(field + " must be non-negative.");
    }

    private static void positive(int value, String field) {
        if (value <= 0) throw new IllegalArgumentException(field + " must be positive.");
    }

    private static void unit(double value, String field) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException(field + " must be in [0, 1].");
        }
    }

    private static void die(int value) {
        if (value < 1 || value > 6) throw new IllegalArgumentException("Dice value must be between 1 and 6.");
    }

    private static void answerIndex(int value) {
        if (value < 0 || value > 3) throw new IllegalArgumentException("Answer index must be between 0 and 3.");
    }
}
