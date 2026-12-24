package Model;

import Model.BonusContracts.Command;
import Model.BonusContracts.CommandType;
import Model.BonusContracts.GameSnapshot;
import Model.BonusContracts.MoveDto;
import Model.BonusContracts.PendingDto;
import Model.BonusContracts.PlayerKind;
import Model.BonusContracts.TokenDto;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Strategy for choosing one action for a computer-controlled seat.
 *
 * Policies receive only the immutable public snapshot, never the Game,
 * Dice, Question bank, or a mutable token. All actions remain proposals:
 * the engine independently validates their actor, version and legality.
 * Policy randomness is used to choose among actions, not to roll game dice.
 */
@FunctionalInterface
public interface BotPolicy {

    /**
     * Chooses a fresh command from the legal candidates for this snapshot.
     *
     * @throws IllegalStateException if the bot has no legal action (including
     *         when it is paused, finished, or not the authorized actor)
     * @throws NullPointerException if any argument is null
     */
    Command choose(GameSnapshot snapshot, PlayerColor bot, Random random);

    /**
     * Shared legal-action enumeration for every difficulty of computer player.
     *
     * Only the engine's allowedCommands, legalMoves, and pending input choices
     * authorize proposals. Phase/seat checks are additional safeguards.
     * Global pause/resume/abandon controls are never automated by a bot.
     * Inactive, human and unknown seats receive an empty list. A finished
     * computer seat may only acknowledge its own authorized pending feedback.
     *
     * Candidate order is deterministic and duplicate choices are eliminated;
     * command UUIDs are independent of strategy randomness. Callers choose one
     * candidate, then submit it without modifying its actor or expected version.
     */
    static List<Command> legalCommands(GameSnapshot snapshot, PlayerColor bot) {
        Objects.requireNonNull(snapshot, "Game snapshot is required");
        Objects.requireNonNull(bot, "Bot color is required");

        if (snapshot.paused() || snapshot.abandoned()
                || snapshot.phase() == TurnPhase.GAME_FINISHED
                || snapshot.activePlayer() == null) {
            return List.of();
        }

        var seat = snapshot.players().stream()
                .filter(player -> player.color() == bot && player.kind() == PlayerKind.BOT)
                .findFirst().orElse(null);
        if (seat == null) return List.of();

        PendingDto pending = snapshot.pending();
        PlayerColor actor = pending == null ? snapshot.activePlayer() : pending.actor();
        if (actor != bot) return List.of();

        List<Command> commands = new ArrayList<>();
        // Finishing the fourth token does not necessarily finish the whole
        // session. Feedback can still require the finishing player's ACK.
        if (seat.finishedTokens() >= Player.TOKEN_COUNT) {
            if (pending != null && pending.requiresAck()) {
                add(snapshot, bot, commands, CommandType.ACK, null, null);
            }
            return List.copyOf(commands);
        }
        if (pending != null) {
            if (pending.requiresAck()) {
                // Even when another input has been prepared, its feedback
                // gate must be acknowledged before the bot can use it.
                add(snapshot, bot, commands, CommandType.ACK, null, null);
            } else {
                pendingCommands(snapshot, bot, pending, commands);
            }
        } else {
            switch (snapshot.phase()) {
                case WAITING_FOR_ROLL -> {
                    add(snapshot, bot, commands, CommandType.ROLL, null, null);
                    add(snapshot, bot, commands, CommandType.SPECIAL_ROLL, null, null);
                }
                case WAITING_FOR_SELECTION -> tokenChoices(snapshot, bot, null, commands);
                case RESOLVING, WAITING_FOR_EVENT, GAME_FINISHED -> {
                    // No input unless a genuine pending event is published.
                }
            }
        }
        return List.copyOf(commands);
    }

    private static void pendingCommands(GameSnapshot snapshot, PlayerColor bot,
                                        PendingDto pending, List<Command> commands) {
        if (pending.type() == PendingEventType.SPECIAL_TURN) {
            if (snapshot.phase() == TurnPhase.WAITING_FOR_SELECTION) {
                tokenChoices(snapshot, bot, new HashSet<>(pending.eligibleTokenIds()), commands);
            }
            return;
        }
        if (snapshot.phase() != TurnPhase.WAITING_FOR_EVENT) return;

        switch (pending.type()) {
            case QUESTION -> {
                // All answer indexes are candidates. Nothing here inspects
                // previous feedback or tries to infer a hidden correct index.
                for (int i = 0; i < pending.question().options().size(); i++) {
                    add(snapshot, bot, commands, CommandType.ANSWER, i, null);
                }
            }
            case OPPONENT_SELECTION -> {
                Set<PlayerColor> included = new HashSet<>();
                for (PlayerColor opponent : pending.opponents()) {
                    if (opponent != bot && included.add(opponent)
                            && snapshot.players().stream().anyMatch(player ->
                                    player.color() == opponent)) {
                        add(snapshot, bot, commands, CommandType.SELECT_OPPONENT, null, opponent);
                    }
                }
            }
            case OPPONENT_ROLL -> add(snapshot, bot, commands, CommandType.OPPONENT_ROLL, null, null);
            case OPPONENT_TOKEN_SELECTION -> opponentTokenChoices(snapshot, bot, pending, commands);
            case SPECIAL_TURN -> {
                // Handled above: special movement has a selection phase.
            }
        }
    }

    private static void tokenChoices(GameSnapshot snapshot, PlayerColor bot,
                                     Set<Integer> eligible, List<Command> commands) {
        Set<Integer> included = new HashSet<>();
        for (MoveDto move : snapshot.legalMoves()) {
            int id = move.tokenId();
            if ((eligible == null || eligible.contains(id)) && included.add(id)
                    && snapshot.tokens().stream().anyMatch(token ->
                            token.tokenId() == id && token.owner() == bot
                                    && token.state() != TokenState.FINISHED)) {
                add(snapshot, bot, commands, CommandType.SELECT_TOKEN, id, null);
            }
        }
    }

    private static void opponentTokenChoices(GameSnapshot snapshot, PlayerColor bot,
                                             PendingDto pending, List<Command> commands) {
        Set<Integer> included = new HashSet<>();
        for (int id : pending.eligibleTokenIds()) {
            if (included.add(id) && snapshot.tokens().stream().anyMatch(token ->
                    token.tokenId() == id && token.owner() != bot && onPath(token)
                            && snapshot.players().stream().anyMatch(player ->
                                    player.color() == token.owner()))) {
                add(snapshot, bot, commands, CommandType.SELECT_OPPONENT_TOKEN, id, null);
            }
        }
    }

    private static boolean onPath(TokenDto token) {
        return token.state() == TokenState.COMMON_PATH || token.state() == TokenState.HOME_PATH;
    }

    private static void add(GameSnapshot snapshot, PlayerColor bot, List<Command> commands,
                            CommandType type, Integer value, PlayerColor target) {
        if (snapshot.allowedCommands().contains(type)) {
            commands.add(new Command(UUID.randomUUID(), snapshot.version(), bot, type, value, target));
        }
    }
}
