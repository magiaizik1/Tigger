package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Model.*;

/** Strategy contract: selecting an opponent is a multi-step event, never an immediate move. */
class MoveOpponentBackEffectTest {

    private static Game game() {
        return new Game(List.of(
                new Player("Red", PlayerColor.RED, 0),
                new Player("Blue", PlayerColor.BLUE, 4)),
                new BoardGenerator(new Random(7)).createBoard(Difficulty.MEDIUM),
                Difficulty.MEDIUM, new MockMoveAvailability(true));
    }

    @Test
    void opensOpponentSelectionWithoutMovingEitherPlayersTokens() {
        Game game = game();
        Token source = game.getPlayers().get(0).getTokens().get(0);
        source.enterCommonPath(game.getBoard().getStartPosition(PlayerColor.RED));
        BoardPosition initial = source.getPosition();
        SurpriseEffect effect = new MoveOpponentBackEffect();
        SurpriseResult result = effect.apply(game, source);
        assertEquals(SurpriseType.MOVE_OPPONENT_BACK, result.getType());
        assertTrue(result.requiresInput());
        assertNull(result.getMovementResult());
        assertEquals(initial, source.getPosition());
        assertTrue(game.getPlayers().get(1).getTokens().stream().allMatch(Token::isInCastle));
    }

    @Test
    void rejectsTokenThatBelongsToAnotherGameEvenIfItsIdMatches() {
        Game first = game();
        Game second = game();
        Token foreign = second.getPlayers().get(0).getTokens().get(0);
        assertThrows(IllegalArgumentException.class,
                () -> new MoveOpponentBackEffect().apply(first, foreign));
    }

    @Test
    void rejectsMissingGameAndToken() {
        Game game = game();
        Token source = game.getPlayers().get(0).getTokens().get(0);
        assertThrows(NullPointerException.class,
                () -> new MoveOpponentBackEffect().apply(null, source));
        assertThrows(NullPointerException.class,
                () -> new MoveOpponentBackEffect().apply(game, null));
    }
}
