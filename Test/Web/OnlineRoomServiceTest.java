package Web;
import Model.*;
import Model.BonusContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineRoomServiceTest {
    @TempDir Path directory;

    @Test void engineSessionDelegatesLiveEventsAndRemovesTheSameListener() {
        Clock clock = Clock.systemUTC();
        QuestionRepository questions = new QuestionRepository() {
            @Override public List<Question> loadAll() { return List.of(); }
            @Override public void saveAll(List<Question> values) { throw new UnsupportedOperationException(); }
        };
        EngineFactory factory = new EngineFactory(questions, clock, System::nanoTime,
                new LearningAnalyticsService(directory.resolve("learning.sqlite")));
        PlayerSpec red = new PlayerSpec(UUID.randomUUID(), "Red", PlayerColor.RED,
                PlayerKind.HUMAN, null, List.of(), "default", "default");
        PlayerSpec blue = new PlayerSpec(UUID.randomUUID(), "Blue", PlayerColor.BLUE,
                PlayerKind.HUMAN, null, List.of(), "default", "default");
        GameEngine engine = factory.create(new SessionSpec(GameMode.ONLINE, Difficulty.EASY, List.of(red, blue)), 0L);
        var session = new OnlineRoomService.EngineSession(engine);
        assertTrue(session.live());
        assertEquals(engine.snapshot().gameId(), session.journal().gameId());
        assertTrue(session.answeredQuestion(UUID.randomUUID()).isEmpty());
        assertTrue(session.finalResult().isEmpty());

        AtomicInteger received = new AtomicInteger();
        Consumer<Result> listener = result -> received.incrementAndGet();
        session.addListener(listener);
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                engine.snapshot().activePlayer(), CommandType.ROLL, null, null)).accepted());
        assertEquals(1, received.get());
        session.removeListener(listener);
        assertTrue(engine.dispatch(new Command(UUID.randomUUID(), engine.snapshot().version(),
                null, CommandType.PAUSE, null, null)).accepted());
        assertEquals(1, received.get());
        assertEquals(engine.snapshot().version(), session.journal().entries().size());
    }

    @Test void lobbyRejectsImpossibleSeatCountAndNonBotEntries() {
        PlayerSpec human=new PlayerSpec(UUID.randomUUID(),"Player",PlayerColor.RED,PlayerKind.HUMAN,null,List.of(),"default","default");
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,1,List.of()));
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,5,List.of()));
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of(human)));
    }
    @Test void lobbyDefensivelyCopiesBotsAndRejectsDuplicateColors() {
        PlayerSpec bot=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.RED,PlayerKind.BOT,BotLevel.EASY,List.of(),"default","default");
        PlayerSpec other=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.RED,PlayerKind.BOT,BotLevel.HARD,List.of(),"default","default");
        var bots=new ArrayList<>(List.of(bot));
        var lobby=new OnlineRoomService.LobbySpec(Difficulty.HARD,3,bots);
        bots.clear();assertEquals(List.of(bot),lobby.bots());
        assertThrows(IllegalArgumentException.class,()->new OnlineRoomService.LobbySpec(Difficulty.HARD,3,List.of(bot,other)));
    }
}
