package Model;

import Model.BonusContracts.Command;
import Model.BonusContracts.GameSnapshot;

import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Stateless beginner strategy. Every distinct action authorized by the
 * current public snapshot has equal probability, including answer choices
 * and eligible opponent selections. No tactical scoring, concealed answer
 * data, game dice, or model mutations are involved.
 */
public final class EasyBotPolicy implements BotPolicy {

    /**
     * Selects a legal action using the supplied strategy random generator.
     * A forced action such as ACK or rolling needs no random draw.
     *
     * @throws IllegalStateException when the bot cannot currently act
     * @throws NullPointerException if any argument is null
     */
    @Override
    public Command choose(GameSnapshot snapshot, PlayerColor bot, Random random) {
        Objects.requireNonNull(random, "Strategy random generator is required");
        List<Command> candidates = BotPolicy.legalCommands(snapshot, bot);

        if (candidates.isEmpty()) {
            throw new IllegalStateException("No legal action is available for this bot");
        }
        if (candidates.size() == 1) {
            return candidates.getFirst();
        }
        return candidates.get(random.nextInt(candidates.size()));
    }
}
