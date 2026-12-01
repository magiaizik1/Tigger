package Model;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Selects surprises according to FR-27 and dispatches
 * their effects through the Strategy interface.
 *
 * This service does not advance turns.
 */
public final class SurpriseService {

    private final Random random;
    private final MovementService movementService;
    private final Map<SurpriseType, SurpriseEffect> effects;

    public SurpriseService(
            Random random,
            MovementService movementService) {

        this.random = Objects.requireNonNull(
                random,
                "Random is required.");

        this.movementService = Objects.requireNonNull(
                movementService,
                "Movement service is required.");

        EnumMap<SurpriseType, SurpriseEffect> strategies =
                new EnumMap<>(SurpriseType.class);

        strategies.put(
                SurpriseType.DIRECT_FINISH,
                new DirectFinishEffect(movementService));

        strategies.put(
                SurpriseType.MOVE_OPPONENT_BACK,
                new MoveOpponentBackEffect());

        strategies.put(
                SurpriseType.RETURN_TO_CASTLE,
                new ReturnToCastleEffect(movementService));

        strategies.put(
                SurpriseType.MOVE_BACK_THREE,
                new MoveBackThreeEffect(movementService));

        strategies.put(
                SurpriseType.SKIP_NEXT_TURN,
                new SkipNextTurnEffect());

        strategies.put(
                SurpriseType.EXTRA_ULTRABOOST_ROLL,
                new ExtraUltraBoostRollEffect());

        effects = Map.copyOf(strategies);
    }

    public SurpriseType drawSurprise() {
        int value = random.nextInt(100);

        if (value < 10) {
            return SurpriseType.DIRECT_FINISH;
        }

        if (value < 20) {
            return SurpriseType.MOVE_OPPONENT_BACK;
        }

        if (value < 30) {
            return SurpriseType.RETURN_TO_CASTLE;
        }

        if (value < 60) {
            return SurpriseType.MOVE_BACK_THREE;
        }

        if (value < 90) {
            return SurpriseType.SKIP_NEXT_TURN;
        }

        return SurpriseType.EXTRA_ULTRABOOST_ROLL;
    }

    public SurpriseResult applySurprise(
            Game game,
            Token sourceToken,
            SurpriseType type) {

        requireGameToken(game, sourceToken);

        Objects.requireNonNull(
                type,
                "Surprise type is required.");

        return effects.get(type).apply(game, sourceToken);
    }

    public SurpriseResult resolveOpponentMove(
            Game game,
            Token opponentToken,
            int regularRoll) {

        requireGameToken(game, opponentToken);

        if (regularRoll < 1 || regularRoll > 6) {
            throw new IllegalArgumentException(
                    "Regular roll must be between 1 and 6.");
        }

        if (opponentToken.getOwner() == game.getCurrentPlayer()
                || opponentToken.isInCastle()
                || opponentToken.isFinished()) {

            throw new IllegalArgumentException(
                    "Select an opponent token on the board.");
        }

        int steps = (regularRoll + 1) / 2;

        MoveResult movement = movementService.executeEffectMove(
                game,
                opponentToken,
                -steps,
                MoveKind.SURPRISE_EFFECT);

        return new SurpriseResult(
                SurpriseType.MOVE_OPPONENT_BACK,
                false,
                movement);
    }

    /**
     * Shared validation for services and strategies
     * in the Model package.
     */
    static void requireGameToken(Game game, Token token) {
        Objects.requireNonNull(
                game,
                "Game is required.");

        Objects.requireNonNull(
                token,
                "Token is required.");

        Player owner = token.getOwner();

        if (!game.getPlayers().contains(owner)
                || !owner.ownsToken(token)) {

            throw new IllegalArgumentException(
                    "Token does not belong to this game.");
        }
    }
}