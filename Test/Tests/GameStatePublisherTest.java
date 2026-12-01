package Tests;

import Model.*;
import java.util.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GameStatePublisherTest {

    @Test
    void publicationReportsOnlyFailedListeners() {
        GameStatePublisher publisher = new GameStatePublisher();
        Game game = game();
        List<Game> received = new ArrayList<>();
        GameStateListener failing = ignored -> {
            throw new IllegalStateException("Simulated view refresh failure");
        };
        publisher.addListener(failing);
        publisher.addListener(received::add);

        List<GameStateListener> failed = publisher.publishWithFailures(game);

        assertEquals(List.of(failing), failed);
        assertEquals(List.of(game), received);
        assertThrows(UnsupportedOperationException.class, () -> failed.clear());
    }

    @Test
    void listenerThatFailsOnceReceivesTheNextPublishedState() {
        GameStatePublisher publisher = new GameStatePublisher();
        Game previous = game();
        Game next = game();
        List<Game> healthyUpdates = new ArrayList<>();
        List<Game> recoveredUpdates = new ArrayList<>();
        GameStateListener recovering = game -> {
            if (game == previous) {
                throw new IllegalStateException("Simulated transient view failure");
            }
            recoveredUpdates.add(game);
        };
        publisher.addListener(recovering);
        publisher.addListener(healthyUpdates::add);

        assertEquals(List.of(recovering), publisher.publishWithFailures(previous));
        assertTrue(publisher.publishWithFailures(next).isEmpty());
        assertEquals(List.of(previous, next), healthyUpdates);
        assertEquals(List.of(next), recoveredUpdates);
    }

    @Test
    void publishingWithNoListenersSucceeds() {
        GameStatePublisher publisher = new GameStatePublisher();
        Game game = game();

        assertDoesNotThrow(() -> publisher.publish(game));
    }

    @Test
    void twoListenersReceiveEveryPublicationExactlyOnce() {
        GameStatePublisher publisher = new GameStatePublisher();

        List<Game> first = new ArrayList<>();
        List<Game> second = new ArrayList<>();

        publisher.addListener(first::add);
        publisher.addListener(second::add);

        Game game = game();

        publisher.publish(game);

        assertEquals(List.of(game), first);
        assertEquals(List.of(game), second);

        publisher.publish(game);

        assertEquals(List.of(game, game), first);
        assertEquals(List.of(game, game), second);

        assertSame(game, first.get(0));
        assertSame(game, second.get(0));
    }

    @Test
    void duplicateRegistrationDoesNotDuplicateUpdates() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        GameStateListener listener = received::add;

        publisher.addListener(listener);
        publisher.addListener(listener);
        publisher.addListener(listener);

        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void removingListenerKeepsOtherListenerActive() {
        GameStatePublisher publisher = new GameStatePublisher();

        List<Game> first = new ArrayList<>();
        List<Game> second = new ArrayList<>();

        GameStateListener listener = first::add;

        publisher.addListener(listener);
        publisher.addListener(second::add);

        Game game = game();

        publisher.publish(game);
        publisher.removeListener(listener);
        publisher.publish(game);

        assertEquals(1, first.size());
        assertEquals(2, second.size());
    }

    @Test
    void removedListenerCanBeRegisteredAgain() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        GameStateListener listener = received::add;

        publisher.addListener(listener);
        publisher.removeListener(listener);
        publisher.removeListener(listener);

        publisher.publish(game());

        assertTrue(received.isEmpty());

        publisher.addListener(listener);
        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void removingUnknownListenerDoesNotAffectRegisteredListeners() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        publisher.addListener(received::add);

        publisher.removeListener(
                g -> fail("Unregistered listener must not be called"));

        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void rejectsNullListenerWithoutDamagingExistingRegistration() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        publisher.addListener(received::add);

        assertThrows(
                NullPointerException.class,
                () -> publisher.addListener(null));

        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void rejectsNullGameBeforeNotifyingAnyone() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        publisher.addListener(received::add);

        assertThrows(
                NullPointerException.class,
                () -> publisher.publish(null));

        assertTrue(received.isEmpty());

        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void differentPublishersKeepIndependentRegistrations() {
        GameStatePublisher first = new GameStatePublisher();
        GameStatePublisher second = new GameStatePublisher();

        List<Game> firstReceived = new ArrayList<>();
        List<Game> secondReceived = new ArrayList<>();

        first.addListener(firstReceived::add);
        second.addListener(secondReceived::add);

        Game firstGame = game();
        Game secondGame = game();

        first.publish(firstGame);

        assertEquals(List.of(firstGame), firstReceived);
        assertTrue(secondReceived.isEmpty());

        second.publish(secondGame);

        assertEquals(List.of(firstGame), firstReceived);
        assertEquals(List.of(secondGame), secondReceived);
    }

    @Test
    void eachPublicationDeliversItsSuppliedGame() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        publisher.addListener(received::add);

        Game first = game();
        Game second = game();

        publisher.publish(first);
        publisher.publish(second);

        assertSame(first, received.get(0));
        assertSame(second, received.get(1));
    }

    // These tests document the current snapshot-of-listeners policy.

    @Test
    void listenerCanRemoveItselfDuringCallback() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        GameStateListener self = new GameStateListener() {
            @Override
            public void onGameStateChanged(Game game) {
                received.add(game);
                publisher.removeListener(this);
            }
        };

        publisher.addListener(self);

        publisher.publish(game());
        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void listenerAddedDuringPublicationStartsOnNextPublication() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        GameStateListener late = received::add;

        publisher.addListener(g -> publisher.addListener(late));

        publisher.publish(game());

        assertTrue(received.isEmpty());

        publisher.publish(game());

        assertEquals(1, received.size());

        publisher.publish(game());

        assertEquals(2, received.size());
    }

    @Test
    void removingAnotherListenerDuringPublicationAffectsNextPublication() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        GameStateListener removed = received::add;

        publisher.addListener(g -> publisher.removeListener(removed));
        publisher.addListener(removed);

        publisher.publish(game());

        assertEquals(1, received.size());

        publisher.publish(game());

        assertEquals(1, received.size());
    }

    @Test
    void failingListenerDoesNotPreventOtherListenersFromReceivingUpdates() {
        GameStatePublisher publisher = new GameStatePublisher();
        List<Game> received = new ArrayList<>();

        publisher.addListener(g -> {
            throw new RuntimeException("Listener failure");
        });

        publisher.addListener(received::add);

        Game game = game();

        assertDoesNotThrow(() -> publisher.publish(game));

        assertEquals(1, received.size());
        assertSame(game, received.get(0));
    }

    private static Game game() {
        return new Game(
                List.of(
                        new Player("Player 1", PlayerColor.GREEN, 0),
                        new Player("Player 2", PlayerColor.RED, 4)),
                new BoardGenerator(new Random(1))
                        .createBoard(Difficulty.EASY),
                Difficulty.EASY,
                (g, roll) -> true);
    }
}