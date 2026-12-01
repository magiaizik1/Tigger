package SystemTests;

import static SystemTests.SystemTestSupport.edt;
import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicInteger;

import Controller.GameController;
import Controller.Main;
import Model.Difficulty;
import Model.GameStateListener;
import Model.Token;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Exercises the application publication wiring without opening a desktop window. */
@Tag("system")
@Tag("iteration2")
class ObserverRecoverySystemTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedObserverRefreshDoesNotRepeatCompletedMovement(boolean retryAlsoFails) {
        try (var fixture = new SystemTestSupport.Fixture(Difficulty.EASY)) {
            fixture.start();
            fixture.common(fixture.redToken(), 41);
            Token victim = fixture.blueToken();
            fixture.common(victim, 45);
            fixture.roll(4, null);

            AtomicInteger failingAttempts = new AtomicInteger();
            AtomicInteger successfulRefreshes = new AtomicInteger();
            AtomicInteger healthyUpdates = new AtomicInteger();

            // Isolate the completed-turn publication from earlier event feedback.
            GameStateListener failingView = game -> {
                if (game.getCurrentPlayer() != fixture.blue()) {
                    return;
                }
                int attempt = failingAttempts.incrementAndGet();
                if (attempt == 1 || retryAlsoFails) {
                    throw new IllegalStateException("Simulated observer refresh failure");
                }
                assertSame(fixture.game(), game);
                fixture.assertPosition(fixture.redToken(), 45);
                assertTrue(victim.isInCastle());
                successfulRefreshes.incrementAndGet();
            };
            GameStateListener healthyView = game -> {
                fixture.view.getBoardView().onGameStateChanged(game);
                fixture.view.onGameStateChanged(game);
                if (game.getCurrentPlayer() == fixture.blue()) {
                    healthyUpdates.incrementAndGet();
                }
            };
            edt(() -> {
                fixture.controller.setStateChangedAction(
                        applicationPublication(fixture.controller, failingView, healthyView));
                return null;
            });

            fixture.select(fixture.redToken());
            fixture.acknowledge();

            assertEquals(2, failingAttempts.get(), "One initial notification and one retry");
            assertEquals(1, healthyUpdates.get(), "The healthy observer is not retried");
            assertEquals(retryAlsoFails ? 0 : 1, successfulRefreshes.get());
            fixture.assertPosition(fixture.redToken(), 45);
            assertTrue(victim.isInCastle());
            assertNull(fixture.game().getCurrentRoll());
            fixture.assertBlueTurn();
            fixture.assertHealthy();
        }
    }

    /** Binds the private composition-root adapter without copying its retry logic. */
    private static Runnable applicationPublication(GameController controller,
            GameStateListener failing, GameStateListener healthy) throws ReflectiveOperationException {
        Class<?> type = Class.forName(Main.class.getName() + "$GamePublication");
        var constructor = type.getDeclaredConstructor(
                GameController.class, GameStateListener.class, GameStateListener.class);
        constructor.setAccessible(true);
        Object publication = constructor.newInstance(controller, failing, healthy);
        var publish = type.getDeclaredMethod("publish");
        publish.setAccessible(true);
        return () -> {
            try {
                publish.invoke(publication);
            } catch (InvocationTargetException failure) {
                throw new AssertionError("Application publication failed", failure.getCause());
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("Could not invoke application publication", failure);
            }
        };
    }
}
