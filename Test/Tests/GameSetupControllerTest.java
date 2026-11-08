
package Tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import Controller.GameController;
import Controller.GameSetupController;
import Model.BoardGenerator;
import Model.Dice;
import Model.Difficulty;
import Model.MockMoveAvailability;
import Model.PlayerColor;
import Model.PlayerConfig;
import View.GameSetupView;

class GameSetupControllerTest {

    private static class FakeSetupView extends GameSetupView {
    	private static final long serialVersionUID = 1L;

        private List<PlayerConfig> players = List.of(
            new PlayerConfig("Adi", PlayerColor.RED),
            new PlayerConfig("Roni", PlayerColor.BLUE)
        );

        private Difficulty difficulty = Difficulty.EASY;
        private String errorMessage;
        private boolean setupShown;
        private Runnable startAction;
        private boolean clearErrorCalledOnEdt;
        private boolean showViewCalledOnEdt;

        @Override
        public List<PlayerConfig> getPlayerConfigs() {
            return players;
        }

        @Override
        public Difficulty getSelectedDifficulty() {
            return difficulty;
        }

        @Override
        public void showValidationError(String message) {
            errorMessage = message;
        }

        @Override
        public void clearValidationError() {
            errorMessage = null;
            clearErrorCalledOnEdt = SwingUtilities.isEventDispatchThread();
        }

        @Override
        public void setStartAction(Runnable action) {
            startAction = action;
        }

        @Override
        public void setVisible(boolean visible) {
            super.setVisible(visible);

            if (visible) {
                setupShown = true;
                showViewCalledOnEdt = SwingUtilities.isEventDispatchThread();
            }
        }

        void clickStart() {
            if (startAction != null) {
                startAction.run();
            }
        }

        void setPlayers(List<PlayerConfig> players) {
            this.players = players;
        }

        void setDifficulty(Difficulty difficulty) {
            this.difficulty = difficulty;
        }

        String getErrorMessage() {
            return errorMessage;
        }
    }

    private GameController createGameController() {
        return new GameController(
            new Dice(new Random(1)),
            new BoardGenerator(new Random(2)),
            new MockMoveAvailability(true)
        );
    }

    @Test
    void constructorRejectsNullDependencies() {
        FakeSetupView view = new FakeSetupView();
        GameController controller = createGameController();

        assertThrows(IllegalArgumentException.class, () ->
            new GameSetupController(null, controller)
        );

        assertThrows(IllegalArgumentException.class, () ->
            new GameSetupController(view, null)
        );
    }

    @Test
    void constructorRegistersStartAction() {
        FakeSetupView view = new FakeSetupView();

        new GameSetupController(
            view,
            createGameController()
        );

        assertNotNull(view.startAction);
    }

    @Test
    void validSettingsStartGameAndInvokeCallback()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();
            GameController gameController =
                createGameController();

            GameSetupController setupController =
                new GameSetupController(view, gameController);

            AtomicInteger callbackCount =
                new AtomicInteger();

            setupController.setOnGameStarted(
                callbackCount::incrementAndGet
            );

            view.clickStart();

            assertNotNull(gameController.getGame());
            assertEquals(
                2,
                gameController.getGame().getPlayers().size()
            );
            assertEquals(
                Difficulty.EASY,
                gameController.getGame().getDifficulty()
            );
            assertEquals(1, callbackCount.get());
            assertNull(view.getErrorMessage());
        });
    }

    @Test
    void invalidSettingsDoNotStartGame()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();

            view.setPlayers(List.of(
                new PlayerConfig("Adi", PlayerColor.RED),
                new PlayerConfig("Roni", PlayerColor.RED)
            ));

            GameController gameController =
                createGameController();

            GameSetupController setupController =
                new GameSetupController(view, gameController);

            AtomicInteger callbackCount =
                new AtomicInteger();

            setupController.setOnGameStarted(
                callbackCount::incrementAndGet
            );

            view.clickStart();

            assertNull(gameController.getGame());
            assertNotNull(view.getErrorMessage());
            assertEquals(0, callbackCount.get());
        });
    }

    @Test
    void validSettingsWorkWithoutNavigationCallback()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();
            GameController gameController =
                createGameController();

            new GameSetupController(view, gameController);

            assertDoesNotThrow(view::clickStart);
            assertNotNull(gameController.getGame());
            assertNull(view.getErrorMessage());
        });
    }

    @Test
    void missingDifficultyShowsErrorAndDoesNotStartGame()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();
            view.setDifficulty(null);

            GameController gameController =
                createGameController();

            GameSetupController setupController =
                new GameSetupController(view, gameController);

            AtomicInteger callbackCount =
                new AtomicInteger();

            setupController.setOnGameStarted(
                callbackCount::incrementAndGet
            );

            view.clickStart();

            assertNull(gameController.getGame());
            assertEquals(
                "Difficulty must be selected.",
                view.getErrorMessage()
            );
            assertEquals(0, callbackCount.get());
        });
    }

    @Test
    void tooFewPlayersShowsErrorAndDoesNotStartGame()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();

            view.setPlayers(List.of(
                new PlayerConfig("Adi", PlayerColor.RED)
            ));

            GameController gameController =
                createGameController();

            GameSetupController setupController =
                new GameSetupController(view, gameController);

            AtomicInteger callbackCount =
                new AtomicInteger();

            setupController.setOnGameStarted(
                callbackCount::incrementAndGet
            );

            view.clickStart();

            assertNull(gameController.getGame());
            assertEquals(
                "The game must have between 2 and 4 players.",
                view.getErrorMessage()
            );
            assertEquals(0, callbackCount.get());
        });
    }

    @Test
    void correctingInvalidSettingsClearsErrorAndStartsGame()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();
            view.setDifficulty(null);

            GameController gameController =
                createGameController();

            GameSetupController setupController =
                new GameSetupController(view, gameController);

            AtomicInteger callbackCount =
                new AtomicInteger();

            setupController.setOnGameStarted(
                callbackCount::incrementAndGet
            );

            view.clickStart();

            assertNull(gameController.getGame());
            assertNotNull(view.getErrorMessage());
            assertEquals(0, callbackCount.get());

            view.setDifficulty(Difficulty.MEDIUM);
            view.clickStart();

            assertNotNull(gameController.getGame());
            assertEquals(
                Difficulty.MEDIUM,
                gameController.getGame().getDifficulty()
            );
            assertNull(view.getErrorMessage());
            assertEquals(1, callbackCount.get());
        });
    }
    

@Test
void invalidSettingsPreservePreviouslyEnteredSelections()
        throws Exception {

    SwingUtilities.invokeAndWait(() -> {
        FakeSetupView view = new FakeSetupView();

        List<PlayerConfig> originalPlayers = List.of(
            new PlayerConfig("Adi", PlayerColor.RED),
            new PlayerConfig("Roni", PlayerColor.BLUE),
            new PlayerConfig("Magi", PlayerColor.GREEN)
        );

        view.setPlayers(originalPlayers);
        view.setDifficulty(null);

        GameController gameController =
            createGameController();

        new GameSetupController(view, gameController);

        view.clickStart();

        assertNull(gameController.getGame());
        assertNotNull(view.getErrorMessage());

        assertEquals(originalPlayers.size(),
                view.getPlayerConfigs().size());

        for (int i = 0; i < originalPlayers.size(); i++) {
            assertSame(originalPlayers.get(i),
                    view.getPlayerConfigs().get(i));
        }

        assertNull(view.getSelectedDifficulty());
    });
}

    @Test
    void invalidSetupPreservesExistingGame()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();
            GameController gameController =
                createGameController();

            GameSetupController setupController =
                new GameSetupController(view, gameController);

            AtomicInteger callbackCount =
                new AtomicInteger();

            setupController.setOnGameStarted(
                callbackCount::incrementAndGet
            );

            view.clickStart();

            Model.Game previousGame = gameController.getGame();

            assertNotNull(previousGame);
            assertEquals(1, callbackCount.get());

            view.setDifficulty(null);
            view.clickStart();

            assertSame(previousGame, gameController.getGame());
            assertNotNull(view.getErrorMessage());
            assertEquals(1, callbackCount.get());
        });
    }

    @Test
    void showSetupClearsPreviousErrorAndDisplaysView()
            throws Exception {

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();

            GameSetupController controller =
                new GameSetupController(
                    view,
                    createGameController()
                );

            view.showValidationError("Previous error");

            assertEquals(
                "Previous error",
                view.getErrorMessage()
            );

            controller.showSetup();

            assertNull(view.getErrorMessage());
            assertTrue(view.setupShown);
            assertTrue(view.isVisible());
        });
    }




@Test
void showSetupCalledOutsideEdtUpdatesViewOnEdt()
        throws Exception {

    java.util.concurrent.atomic.AtomicReference<FakeSetupView>
        viewRef = new java.util.concurrent.atomic.AtomicReference<>();

    java.util.concurrent.atomic.AtomicReference<GameSetupController>
        controllerRef = new java.util.concurrent.atomic.AtomicReference<>();

    SwingUtilities.invokeAndWait(() -> {
        FakeSetupView view = new FakeSetupView();
        view.showValidationError("Previous error");

        GameSetupController controller =
            new GameSetupController(
                view,
                createGameController()
            );

        viewRef.set(view);
        controllerRef.set(controller);
    });

    FakeSetupView view = viewRef.get();
    GameSetupController controller = controllerRef.get();

    assertFalse(SwingUtilities.isEventDispatchThread());

    controller.showSetup();

    SwingUtilities.invokeAndWait(() -> {
        assertNull(view.getErrorMessage());
        assertTrue(view.setupShown);
        assertTrue(view.isVisible());

        assertTrue(view.clearErrorCalledOnEdt,
                "Validation error must be cleared on the Swing EDT");

        assertTrue(view.showViewCalledOnEdt,
                "Setup view must be displayed on the Swing EDT");
    });
}

    @Test
    void handleStartGameCalledOutsideEdtStartsGameOnEdt()
            throws Exception {

        java.util.concurrent.atomic.AtomicReference<FakeSetupView>
            viewRef = new java.util.concurrent.atomic.AtomicReference<>();

        java.util.concurrent.atomic.AtomicReference<GameSetupController>
            controllerRef = new java.util.concurrent.atomic.AtomicReference<>();

        java.util.concurrent.atomic.AtomicReference<GameController>
            gameControllerRef = new java.util.concurrent.atomic.AtomicReference<>();

        AtomicInteger callbackCount = new AtomicInteger();

        java.util.concurrent.atomic.AtomicBoolean callbackOnEdt =
            new java.util.concurrent.atomic.AtomicBoolean(false);

        SwingUtilities.invokeAndWait(() -> {
            FakeSetupView view = new FakeSetupView();
            GameController gameController = createGameController();

            GameSetupController controller =
                new GameSetupController(view, gameController);

            controller.setOnGameStarted(() -> {
                callbackCount.incrementAndGet();
                callbackOnEdt.set(
                    SwingUtilities.isEventDispatchThread()
                );
            });

            viewRef.set(view);
            controllerRef.set(controller);
            gameControllerRef.set(gameController);
        });

        assertFalse(SwingUtilities.isEventDispatchThread());

        controllerRef.get().handleStartGame();

        SwingUtilities.invokeAndWait(() -> {
            assertNotNull(gameControllerRef.get().getGame());
            assertEquals(1, callbackCount.get());
            assertTrue(callbackOnEdt.get());
            assertNull(viewRef.get().getErrorMessage());
        });
    }
    

@Test
void realSetupViewPreservesSelectionsAfterValidationError()
        throws Exception {

    SwingUtilities.invokeAndWait(() -> {

        GameSetupView view = new GameSetupView();

        // Locate the actual Swing input components.
        java.util.List<javax.swing.JTextField> nameFields =
                new java.util.ArrayList<>();

        java.util.List<javax.swing.JComboBox<?>> combos =
                new java.util.ArrayList<>();

        java.util.function.Consumer<java.awt.Container> collect =
                new java.util.function.Consumer<>() {
                    @Override
                    public void accept(java.awt.Container container) {
                        for (java.awt.Component component :
                                container.getComponents()) {
                            if (component instanceof javax.swing.JTextField field) {
                                nameFields.add(field);
                            }
                            if (component instanceof javax.swing.JComboBox<?> combo) {
                                combos.add(combo);
                            }
                            if (component instanceof java.awt.Container child) {
                                accept(child);
                            }
                        }
                    }
                };

        collect.accept(view);

        assertEquals(2, nameFields.size());

        // Set names in the real text fields.
        nameFields.get(0).setText("Adi");
        nameFields.get(1).setText("Roni");

        // Identify difficulty and color selectors.
        javax.swing.JComboBox<?> difficultyCombo = null;
        java.util.List<javax.swing.JComboBox<?>> colorCombos =
                new java.util.ArrayList<>();

        for (javax.swing.JComboBox<?> combo : combos) {
            if (combo.getItemCount() > 0
                    && combo.getItemAt(0) instanceof Difficulty) {
                difficultyCombo = combo;
            } else if (combo.getItemCount() > 0
                    && combo.getItemAt(0) instanceof PlayerColor) {
                colorCombos.add(combo);
            }
        }

        assertNotNull(difficultyCombo);
        assertEquals(2, colorCombos.size());

        difficultyCombo.setSelectedItem(Difficulty.HARD);

        // Duplicate colors deliberately cause validation to fail.
        colorCombos.get(0).setSelectedItem(PlayerColor.RED);
        colorCombos.get(1).setSelectedItem(PlayerColor.RED);

        GameController gameController = createGameController();
        GameSetupController setupController =
                new GameSetupController(view, gameController);

        setupController.handleStartGame();

        // No game should start with duplicate player colors.
        assertNull(gameController.getGame());

        // Previously entered values must remain unchanged.
        assertEquals("Adi", nameFields.get(0).getText());
        assertEquals("Roni", nameFields.get(1).getText());

        assertEquals(PlayerColor.RED,
                colorCombos.get(0).getSelectedItem());
        assertEquals(PlayerColor.RED,
                colorCombos.get(1).getSelectedItem());

        assertEquals(Difficulty.HARD,
                view.getSelectedDifficulty());
        assertEquals(2, view.getSelectedPlayerCount());
    });
}

}
