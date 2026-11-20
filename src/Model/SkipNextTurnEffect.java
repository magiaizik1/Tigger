package Model;

/**
 * Represents the skip-next-turn surprise.
 *
 * LandingResolver forwards the instruction to TurnManager.
 */
public final class SkipNextTurnEffect implements SurpriseEffect {

    @Override
    public SurpriseResult apply(Game game, Token sourceToken) {
        SurpriseService.requireGameToken(game, sourceToken);

        return new SurpriseResult(
                SurpriseType.SKIP_NEXT_TURN,
                false,
                null);
    }
}