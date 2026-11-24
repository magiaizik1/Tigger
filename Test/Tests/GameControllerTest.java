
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
import Model.MovementService;
import Model.RouteResolver;
import Model.BlockService;
import Model.CaptureService;
import Model.QuestionService;
import Model.DefaultQuestionRepository;
import Model.LandingResolver;
import Model.SurpriseService;

import javax.swing.SwingUtilities;
import View.GameView;
import Model.DiceRollResult;


class GameControllerTest {
	

    private static class TrackingGameView extends GameView {

        private static final long serialVersionUID = 1L;

        private boolean rollEnabled;
        private boolean tokenSelectionEnabled;
        private int boardUpdates;
        private int playerUpdates;
        private DiceRollResult lastDisplayedDiceResult;


        @Override
        public void setRollEnabled(boolean enabled) {
            super.setRollEnabled(enabled);
            rollEnabled = enabled;
        }  

		@Override
		public void showDiceResult(DiceRollResult result) {
		    super.showDiceResult(result);
		    lastDisplayedDiceResult = result;
		}


        @Override
        public void setTokenSelectionEnabled(boolean enabled) {
            super.setTokenSelectionEnabled(enabled);
            tokenSelectionEnabled = enabled;
        }

        @Override
        public void setBoard(Model.Board board) {
            super.setBoard(board);
            boardUpdates++;
        }

        @Override
        public void setCurrentPlayer(Player player) {
            super.setCurrentPlayer(player);
            playerUpdates++;
        }
    }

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

        assertThrows(NullPointerException.class, () ->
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
void initializesAllPlayerCountsAndDifficultiesWithUniqueTokens() {

    List<PlayerConfig> allConfigs = List.of(
        new PlayerConfig("Adi", PlayerColor.RED),
        new PlayerConfig("Roni", PlayerColor.BLUE),
        new PlayerConfig("Magi", PlayerColor.GREEN),
        new PlayerConfig("Ofri", PlayerColor.YELLOW)
    );

    for (int playerCount = 2; playerCount <= 4; playerCount++) {
        for (Difficulty difficulty : Difficulty.values()) {

            List<PlayerConfig> configs =
                allConfigs.subList(0, playerCount);

            GameController controller =
                controllerWithRoll(3, true);

            controller.startGame(
                new GameSettings(configs, difficulty)
            );

            Game game = controller.getGame();
            assertNotNull(game);

            assertEquals(difficulty, game.getDifficulty());
            assertEquals(difficulty, game.getBoard().getDifficulty());

            List<Player> players = game.getPlayers();
            assertEquals(playerCount, players.size());

            for (int i = 0; i < playerCount; i++) {
                Player player = players.get(i);
                PlayerConfig config = configs.get(i);

                assertEquals(config.getName(), player.getName());
                assertEquals(config.getColor(), player.getColor());
                assertEquals(4, player.getTokens().size());

                // Verify all four tokens start in the castle with no board position.
                for (Token token : player.getTokens()) {
                    assertSame(player, token.getOwner());
                    assertTrue(token.isInCastle());
                    assertNull(token.getPosition());
                }
            }

            List<Integer> tokenIds = players.stream()
                .flatMap(player -> player.getTokens().stream())
                .map(Token::getId)
                .toList();

            assertEquals(playerCount * 4, tokenIds.size());

            assertEquals(
                tokenIds.size(),
                tokenIds.stream().distinct().count(),
                "Token IDs must be unique for "
                    + playerCount + " players at " + difficulty
            );

            assertEquals(
                TurnPhase.WAITING_FOR_ROLL,
                game.getTurnManager().getPhase()
            );

            assertSame(players.get(0), game.getCurrentPlayer());
            assertNull(game.getCurrentRoll());
        }
    }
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
        GameController controller = controllerWithRoll(6, true);
        java.util.concurrent.atomic.AtomicInteger publications =
                new java.util.concurrent.atomic.AtomicInteger();
        controller.setStateChangedAction(publications::incrementAndGet);
        controller.startGame(settings(Difficulty.EASY));
        controller.handleDiceRoll();
        Game previousGame = controller.getGame();
        List<Player> previousPlayers = List.copyOf(previousGame.getPlayers());
        Player previousPlayer = previousGame.getCurrentPlayer();
        TurnPhase previousPhase = previousGame.getTurnManager().getPhase();
        DiceRollResult previousRoll = previousGame.getCurrentRoll();
        int previousSixes = previousGame.getTurnManager().getConsecutiveSixes();
        int previousPublications = publications.get();

        assertThrows(NullPointerException.class, () -> controller.startGame(null));

        assertSame(previousGame, controller.getGame());
        assertEquals(previousPlayers, previousGame.getPlayers());
        assertSame(previousPlayer, previousGame.getCurrentPlayer());
        assertEquals(previousPhase, previousGame.getTurnManager().getPhase());
        assertSame(previousRoll, previousGame.getCurrentRoll());
        assertEquals(previousSixes, previousGame.getTurnManager().getConsecutiveSixes());
        assertEquals(previousPublications, publications.get());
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
    void sixWithoutLegalMoveClearsRollAndAllowsAnotherRoll() {
        GameController controller =
            controllerWithRoll(6, false);

        controller.startGame(settings(Difficulty.EASY));

        Game game = controller.getGame();
        Player firstPlayer = game.getCurrentPlayer();

        controller.handleDiceRoll();

        assertSame(firstPlayer, game.getCurrentPlayer());
        assertNull(game.getCurrentRoll());

        assertEquals(
            TurnPhase.WAITING_FOR_ROLL,
            game.getTurnManager().getPhase()
        );

        assertTrue(game.getTurnManager().canRoll());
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

    @Test
    void attachingViewBeforeGameDisablesControls()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameController controller =
                controllerWithRoll(3, true);

            TrackingGameView view =
                new TrackingGameView();

            controller.setGameView(view);

            assertNull(controller.getGame());
            assertFalse(view.rollEnabled);
            assertFalse(view.tokenSelectionEnabled);

            controller.setGameView(null);
        });
    }

    @Test
    void startingGameWithAttachedViewRefreshesControls()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameController controller =
                controllerWithRoll(3, true);

            TrackingGameView view =
                new TrackingGameView();

            controller.setGameView(view);
            controller.startGame(settings(Difficulty.EASY));

            assertNotNull(controller.getGame());

            assertTrue(view.rollEnabled);
            assertFalse(view.tokenSelectionEnabled);

            assertTrue(view.boardUpdates > 0);
            assertTrue(view.playerUpdates > 0);

            controller.setGameView(null);
        });
    }

    @Test
    void detachedViewDoesNotPreventGameActions()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameController controller =
                controllerWithRoll(3, false);

            TrackingGameView view =
                new TrackingGameView();

            controller.setGameView(view);
            controller.startGame(settings(Difficulty.EASY));

            controller.setGameView(null);

            assertDoesNotThrow(controller::handleDiceRoll);

            assertSame(
                controller.getGame().getPlayers().get(1),
                controller.getGame().getCurrentPlayer()
            );
        });
    }

    @Test
    void diceRollRefreshesAttachedView()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            GameController controller =
                controllerWithRoll(6, true);

            TrackingGameView view =
                new TrackingGameView();

            controller.setGameView(view);
            controller.startGame(settings(Difficulty.EASY));

            int previousBoardUpdates = view.boardUpdates;
            int previousPlayerUpdates = view.playerUpdates;

            controller.handleDiceRoll();

            assertEquals(
                TurnPhase.WAITING_FOR_SELECTION,
                controller.getGame()
                    .getTurnManager().getPhase()
            );

            assertFalse(view.rollEnabled);
            assertTrue(view.tokenSelectionEnabled);

            assertTrue(
                view.boardUpdates > previousBoardUpdates
            );
            assertTrue(
                view.playerUpdates > previousPlayerUpdates
            );

            controller.setGameView(null);
        });
    }
    

@Test
void diceResultIsDisplayedEvenWhenCurrentRollIsCleared() throws Exception {

    SwingUtilities.invokeAndWait(() -> {

        GameController controller =
            controllerWithRoll(3, false);

        TrackingGameView view = new TrackingGameView();

        controller.setGameView(view);
        controller.startGame(settings(Difficulty.EASY));

        controller.handleDiceRoll();

        assertNull(
            controller.getGame().getCurrentRoll(),
            "Current roll should be cleared when no legal move exists"
        );

        assertNotNull(
            view.lastDisplayedDiceResult,
            "The view must still receive the rolled result"
        );

        assertEquals(
            3,
            view.lastDisplayedDiceResult.getRegularValue(),
            "The view must display the actual rolled value"
        );
    });
}


@Test
void replacingAttachedViewRefreshesNewView()
        throws Exception {

    SwingUtilities.invokeAndWait(() -> {
        GameController controller =
            controllerWithRoll(3, true);

        TrackingGameView firstView =
            new TrackingGameView();

        TrackingGameView secondView =
            new TrackingGameView();

        controller.setGameView(firstView);
        controller.startGame(settings(Difficulty.EASY));

        controller.setGameView(secondView);

        assertNotNull(controller.getGame());

        assertTrue(secondView.rollEnabled);
        assertFalse(secondView.tokenSelectionEnabled);

        assertTrue(secondView.boardUpdates > 0);
        assertTrue(secondView.playerUpdates > 0);

        controller.setGameView(null);
    });
}

    @Test
    void publishesEachStableStateChangeOnceAndIgnoresRejectedActions() {
        GameController controller = controllerWithRoll(6, true);
        java.util.List<Game> publications = new java.util.ArrayList<>();
        controller.setStateChangedAction(() -> publications.add(controller.getGame()));
        controller.startGame(settings(Difficulty.EASY));
        Game first = controller.getGame();
        assertEquals(1, publications.size());
        controller.handleDiceRoll();
        assertEquals(2, publications.size());
        controller.handleDiceRoll();
        controller.handleTokenSelection(first.getPlayers().get(1).getTokens().get(0).getId());
        assertEquals(2, publications.size());
        controller.handleTokenSelection(first.getCurrentPlayer().getTokens().get(0).getId());
        assertEquals(3, publications.size());
        controller.startGame(settings(Difficulty.EASY));
        assertEquals(4, publications.size());
        assertNotSame(first, publications.get(3));
        controller.abandonGame();
        assertEquals(5, publications.size());
        assertNull(publications.get(4));
    }

    @Test
    void publicationFailureDoesNotRepeatCompletedRoll() {
        GameController controller = controllerWithRoll(3, false);
        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();
        java.util.concurrent.atomic.AtomicInteger attempts =
                new java.util.concurrent.atomic.AtomicInteger();
        controller.setStateChangedAction(() -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("Simulated display failure");
        });
        assertDoesNotThrow(controller::handleDiceRoll);
        assertSame(game.getPlayers().get(1), game.getCurrentPlayer());
        assertEquals(1, attempts.get());
        assertNull(game.getCurrentRoll());
        assertEquals(TurnPhase.WAITING_FOR_ROLL, game.getTurnManager().getPhase());
    }
    
    @Test
    void specialRollRequestIsIgnoredWhenNoSpecialTurnIsActive() {
        GameController controller = controllerWithRoll(4, false);
        controller.handleSpecialRoll();
        assertNull(controller.getGame());
        controller.startGame(settings(Difficulty.EASY));
        Game game = controller.getGame();
        assertTrue(game.getTurnManager().canRoll());
        controller.handleSpecialRoll();
        assertSame(game, controller.getGame());
        assertNull(game.getCurrentRoll());
        assertSame(game.getPlayers().get(0), game.getCurrentPlayer());
    }
    
    @Test
    void iteration2ConfigurationRejectsNullServicesAndDifferentMovementInstance() {
        MovementService movement = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        MovementService other = new MovementService(
                new RouteResolver(), new BlockService(), new CaptureService());
        QuestionService questions = new QuestionService(
                DefaultQuestionRepository.getInstance(), new Random(8));
        LandingResolver landings = new LandingResolver(movement, questions,
                new SurpriseService(new Random(9), movement),
                new RouteResolver(), new BlockService());
        GameController controller = new GameController(new Dice(new Random(1)),
                new BoardGenerator(new Random(2)), movement);
        assertThrows(NullPointerException.class, () ->
                controller.configureIteration2(null, landings, questions));
        assertThrows(NullPointerException.class, () ->
                controller.configureIteration2(movement, null, questions));
        assertThrows(NullPointerException.class, () ->
                controller.configureIteration2(movement, landings, null));
        assertThrows(IllegalArgumentException.class, () ->
                controller.configureIteration2(other, landings, questions));
        controller.configureIteration2(movement, landings, questions);
        assertNull(controller.getGame());
    }
}

