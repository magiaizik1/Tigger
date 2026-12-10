package Model;

/**
 * Requests an immediate special UltraBoost turn.
 *
 * LandingResolver schedules the requested special turn.
 * TurnManager tracks roll eligibility and completes the turn.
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