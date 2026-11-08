
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import Controller.GameController;
import Model.BoardGenerator;
import Model.Dice;
import Model.Difficulty;
import Model.Game;
import Model.GameSettings;
import Model.MockMoveAvailability;
import Model.Player;
import Model.PlayerColor;
import Model.PlayerConfig;
import Model.Token;
import Model.TurnPhase;

class GameControllerTest {

    private GameController controllerWithRoll(
            int regularValue, boolean moveAvailable) {

        Random fixedRandom = new Random() {
            private static final long serialVersionUID = 1L;

            @Override
            public int nextInt(int bound) {
                return regularValue - 1;
            }
        };

        return new GameController(
            new Dice(fixedRandom),
            new BoardGenerator(new Random(42)),
            new MockMoveAvailability(moveAvailable)
        );
    }

    private GameSettings settings(Difficulty difficulty) {
        return new GameSettings(
            List.of(
                new PlayerConfig("Adi", PlayerColor.RED),
                new PlayerConfig("Roni", PlayerColor.BLUE)
            ),
            difficulty
        );
    }

    @Test
    void constructorRejectsNullDependencies() {
        Dice dice = new Dice(new Random(1));
        BoardGenerator generator = new BoardGenerator(
            new Random(2)
        );
        MockMoveAvailability availability =
            new MockMoveAvailability(true);

        assertThrows(NullPointerException.class, () ->
            new GameController(null, generator, availability)
        );

        assertThrows(NullPointerException.class, () ->
            new GameController(dice, null, availability)
        );

        assertThrows(NullPointerException.class, () ->
            new GameController(dice, generator, null)
        );
    }

    @Test
    void gameIsInitiallyNull() {
        GameController controller =
            controllerWithRoll(3, true);

        assertNull(controller.getGame());
    }

    @Test
    void rejectsNullGameSettings() {
        GameController controller =
            controllerWithRoll(3, true);

        assertThrows(IllegalArgumentException.class, () ->
            controller.startGame(null)
        );

        assertNull(controller.getGame());
    }

    @Test
    void startsGameWithCorrectInitialState() {
        GameController controller =
            controllerWithRoll(3, true);

        controller.startGame(settings(Difficulty.EASY));

        Game game = controller.getGame();

        assertNotNull(game);
        assertEquals(Difficulty.EASY, game.getDifficulty());
        assertEquals(2, game.getPlayers().size());
        assertEquals(8, game.getPlayers().stream()
            .mapToInt(player -> player.getTokens().size())
            .sum());

        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            game.getTurnManager().getPhase()
        );

        assertNull(game.getCurrentRoll());
        assertSame(
            game.getPlayers().get(0),
            game.getCurrentPlayer()
        );
    }

    @Test
    void assignsUniqueTokenIdsAcrossPlayers() {
        GameController controller =
            controllerWithRoll(3, true);

        controller.startGame(settings(Difficulty.EASY));

        List<Player> players =
            controller.getGame().getPlayers();

        assertEquals(
            List.of(1, 2, 3, 4),
            players.get(0).getTokens().stream()
                .map(Token::getId).toList()
        );

        assertEquals(
            List.of(5, 6, 7, 8),
            players.get(1).getTokens().stream()
                .map(Token::getId).toList()
        );
    }

    @Test
    void supportsEveryDifficulty() {
        GameController controller =
            controllerWithRoll(3, true);

        for (Difficulty difficulty : Difficulty.values()) {
            controller.startGame(settings(difficulty));

            assertNotNull(controller.getGame());
            assertEquals(
                difficulty,
                controller.getGame().getDifficulty()
            );
            assertEquals(
                difficulty,
                controller.getGame().getBoard().getDifficulty()
            );
        }
    }

    @Test
    void startingNewGameReplacesPreviousGame() {
        GameController controller =
            controllerWithRoll(3, true);

        controller.startGame(settings(Difficulty.EASY));

        Game previousGame = controller.getGame();

        controller.startGame(settings(Difficulty.HARD));

        Game newGame = controller.getGame();

        assertNotSame(previousGame, newGame);
        assertEquals(Difficulty.HARD, newGame.getDifficulty());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            newGame.getTurnManager().getPhase()
        );
        assertNull(newGame.getCurrentRoll());
    }

    @Test
    void failedStartKeepsPreviousGame() {
        GameController controller =
            controllerWithRoll(3, true);

        controller.startGame(settings(Difficulty.EASY));

        Game previousGame = controller.getGame();

        assertThrows(IllegalArgumentException.class, () ->
            controller.startGame(null)
        );

        assertSame(previousGame, controller.getGame());
    }

    @Test
    void rollingBeforeGameStartDoesNotCreateGame() {
        GameController controller =
            controllerWithRoll(6, true);

        assertDoesNotThrow(controller::handleDiceRoll);
        assertNull(controller.getGame());
    }

    @Test
    void selectingTokenBeforeGameStartDoesNotCreateGame() {
        GameController controller =
            controllerWithRoll(6, true);

        assertDoesNotThrow(() ->
            controller.handleTokenSelection(1)
        );

        assertNull(controller.getGame());
    }

    @Test
    void sixAllowsTokenSelectionFromCastle() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        controller.handleDiceRoll();

        assertEquals(
            TurnPhase.WAITING_FOR_SELECTION,
            game.getTurnManager().getPhase()
        );

        assertNotNull(game.getCurrentRoll());
        assertEquals(6, game.getCurrentRoll().getRegularValue());

        Token token = game.getCurrentPlayer().getTokens().get(0);
        assertTrue(game.getTurnManager().canSelectToken(game, token));
    }

    @Test
    void validSelectionCompletesMockMoveAndAllowsExtraRoll() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        Player firstPlayer = game.getCurrentPlayer();
        Token token = firstPlayer.getTokens().get(0);

        controller.handleDiceRoll();
        controller.handleTokenSelection(token.getId());

        assertSame(firstPlayer, game.getCurrentPlayer());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            game.getTurnManager().getPhase()
        );
        assertTrue(game.getTurnManager().canRoll());
        assertNull(game.getCurrentRoll());

        // Iteration 1 completes a mock move without moving the token.
        assertTrue(token.isInCastle());
    }

    @Test
    void invalidTokenSelectionPreservesActiveRoll() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        controller.handleDiceRoll();

        Player firstPlayer = game.getCurrentPlayer();
        Token otherPlayersToken =
            game.getPlayers().get(1).getTokens().get(0);

        controller.handleTokenSelection(otherPlayersToken.getId());

        assertSame(firstPlayer, game.getCurrentPlayer());
        assertEquals(
            TurnPhase.WAITING_FOR_SELECTION,
            game.getTurnManager().getPhase()
        );
        assertNotNull(game.getCurrentRoll());
        assertEquals(6, game.getCurrentRoll().getRegularValue());
    }

    @Test
    void unknownTokenSelectionDoesNotChangeTurn() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        controller.handleDiceRoll();
        controller.handleTokenSelection(-1);

        assertEquals(
            TurnPhase.WAITING_FOR_SELECTION,
            game.getTurnManager().getPhase()
        );
        assertNotNull(game.getCurrentRoll());
        assertSame(
            game.getPlayers().get(0),
            game.getCurrentPlayer()
        );
    }

    @Test
    void secondRollIsIgnoredWhileWaitingForTokenSelection() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        controller.handleDiceRoll();

        assertEquals(1, game.getTurnManager().getConsecutiveSixes());

        controller.handleDiceRoll();

        assertEquals(1, game.getTurnManager().getConsecutiveSixes());
        assertEquals(
            TurnPhase.WAITING_FOR_SELECTION,
            game.getTurnManager().getPhase()
        );
        assertEquals(6, game.getCurrentRoll().getRegularValue());
    }

    @Test
    void nonSixWithoutLegalMoveAdvancesPlayer() {
        GameController controller =
            controllerWithRoll(3, false);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        controller.handleDiceRoll();

        assertSame(
            game.getPlayers().get(1),
            game.getCurrentPlayer()
        );
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            game.getTurnManager().getPhase()
        );
        assertNull(game.getCurrentRoll());
    }

    @Test
    void thirdConsecutiveSixAdvancesToNextPlayer() {
        GameController controller =
            controllerWithRoll(6, false);

        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();

        Player firstPlayer = game.getCurrentPlayer();

        controller.handleDiceRoll();
        assertSame(firstPlayer, game.getCurrentPlayer());
        assertEquals(1, game.getTurnManager().getConsecutiveSixes());

        controller.handleDiceRoll();
        assertSame(firstPlayer, game.getCurrentPlayer());
        assertEquals(2, game.getTurnManager().getConsecutiveSixes());

        controller.handleDiceRoll();

        assertSame(
            game.getPlayers().get(1),
            game.getCurrentPlayer()
        );
        assertEquals(0, game.getTurnManager().getConsecutiveSixes());
        assertNull(game.getCurrentRoll());
    }

    @Test
    void selectingTokenBeforeRollDoesNotChangeGameState() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));

        Game game = controller.getGame();
        Player firstPlayer = game.getCurrentPlayer();
        Token token = firstPlayer.getTokens().get(0);

        controller.handleTokenSelection(token.getId());

        assertSame(firstPlayer, game.getCurrentPlayer());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            game.getTurnManager().getPhase()
        );
        assertNull(game.getCurrentRoll());
        assertEquals(
            0,
            game.getTurnManager().getConsecutiveSixes()
        );
        assertTrue(token.isInCastle());
    }

    @Test
    void startingNewGameDuringActiveTurnResetsTurnState() {
        GameController controller =
            controllerWithRoll(6, true);

        controller.startGame(settings(Difficulty.EASY));

        Game previousGame = controller.getGame();

        controller.handleDiceRoll();

        assertEquals(
            TurnPhase.WAITING_FOR_SELECTION,
            previousGame.getTurnManager().getPhase()
        );
        assertNotNull(previousGame.getCurrentRoll());

        controller.startGame(settings(Difficulty.MEDIUM));

        Game newGame = controller.getGame();

        assertNotSame(previousGame, newGame);
        assertEquals(Difficulty.MEDIUM, newGame.getDifficulty());
        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            newGame.getTurnManager().getPhase()
        );
        assertEquals(
            0,
            newGame.getTurnManager().getConsecutiveSixes()
        );
        assertNull(newGame.getCurrentRoll());
        assertSame(
            newGame.getPlayers().get(0),
            newGame.getCurrentPlayer()
        );
    }
}
