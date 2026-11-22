package Model;

/**
 * Requests an immediate special UltraBoost turn.
 *
 * LandingResolver opens the pending event.
 * The main controller and TurnManager coordinate the roll.
 */
public final class ExtraUltraBoostRollEffect
        implements SurpriseEffect {

    @Override
    public SurpriseResult apply(Game game, Token sourceToken) {
        SurpriseService.requireGameToken(game, sourceToken);

        return new SurpriseResult(
                SurpriseType.EXTRA_ULTRABOOST_ROLL,
                true,
                null);
    }
}