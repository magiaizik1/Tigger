package Web;
import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineServerTest {
    @TempDir Path dir;
    private final OnlineJsonCodec codec=new OnlineJsonCodec();
    @Test void profileAndRoomRoutesAuthenticateAndRejectSpoofing() throws Exception {
        try(Fixture fixture=new Fixture(dir)){
            URI address=fixture.server.start(new InetSocketAddress("127.0.0.1",0));
            var owner=fixture.register(address,"Owner");
            var guest=fixture.register(address,"Guest");
            PlayerSpec ownerSpec=player(owner.profile(),PlayerColor.RED);
            var create=new OnlineServer.CreateRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of()),ownerSpec);
            assertEquals(403,send(address,"/api/rooms","POST",codec.encode(create),guest.token()).statusCode());
            var response=send(address,"/api/rooms","POST",codec.encode(create),owner.token());
            assertEquals(200,response.statusCode());
            var receipt=codec.decode(response.body(),OnlineRoomService.JoinReceipt.class);
            assertNotEquals(owner.token(),receipt.token());
            String path="/api/rooms/"+receipt.code();
            assertEquals(401,send(address,path,"GET",null,null).statusCode());
            assertEquals(403,send(address,path,"GET",null,guest.token()).statusCode());
            assertEquals(200,send(address,path,"GET",null,receipt.token()).statusCode());
            var joining=send(address,path+"/join","POST",codec.encode(new OnlineServer.JoinRoom(player(guest.profile(),PlayerColor.BLUE))),guest.token());
            assertEquals(200,joining.statusCode());
            var joined=codec.decode(joining.body(),OnlineRoomService.JoinReceipt.class);
            assertEquals(2,joined.room().players().size());
            assertNotEquals(receipt.token(),joined.token());
        }
    }
    @Test void staticAndMalformedRoutesHaveSafeResponses()throws Exception{
        try(Fixture fixture=new Fixture(dir)){
            URI address=fixture.server.start(new InetSocketAddress("127.0.0.1",0));
            assertEquals(200,send(address,"/","GET",null,null).statusCode());
            assertEquals(404,send(address,"/private/sessions.tsv","GET",null,null).statusCode());
            assertEquals(400,send(address,"/api/profile/register","POST","{\"name\":\"x\"}",null).statusCode());
            assertEquals(400,send(address,"/api/profile/register","POST"," ".repeat(1_048_577),null).statusCode());
            assertEquals(400,send(address,"/api/profile/register?token=secret","POST","{}",null).statusCode());
            fixture.server.stop();assertFalse(fixture.server.isRunning());
        }
    }
    @Test void botRoomStartsAndUnauthorizedActorGetsNoSnapshot() throws Exception {
        try(Fixture fixture=new Fixture(dir)){
            URI address=fixture.server.start(new InetSocketAddress("127.0.0.1",0));
            var owner=fixture.register(address,"Owner");
            var bot=new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.BLUE,PlayerKind.BOT,
                    BotLevel.EASY,List.of(),"default","default");
            var create=new OnlineServer.CreateRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of(bot)),
                    player(owner.profile(),PlayerColor.RED));
            var response=send(address,"/api/rooms","POST",codec.encode(create),owner.token());
            assertEquals(200,response.statusCode());
            var receipt=codec.decode(response.body(),OnlineRoomService.JoinReceipt.class);
            assertEquals(Set.of(PlayerColor.RED),receipt.room().connected());
            String path="/api/rooms/"+receipt.code();
            assertEquals(200,send(address,path+"/ready","POST",codec.encode(new OnlineServer.Ready(true)),receipt.token()).statusCode());
            var started=send(address,path+"/start","POST","{}",receipt.token());
            assertEquals(200,started.statusCode());
            var room=codec.decode(started.body(),OnlineRoomService.RoomSnapshot.class);
            var cmd=new Command(UUID.randomUUID(),room.game().version(),PlayerColor.BLUE,CommandType.ROLL,null,null);
            var rejected=send(address,path+"/commands","POST",codec.encode(cmd),receipt.token());
            assertEquals(403,rejected.statusCode());
            assertEquals("{\"errorCode\":\"UNAUTHORIZED\",\"message\":\"Authorization required.\",\"snapshot\":null}", rejected.body());
        }
    }
    private static PlayerSpec player(Profile p,PlayerColor color){
        return new PlayerSpec(p.profileId(),p.name(),color,PlayerKind.HUMAN,null,p.preferredTopics(),p.avatarId(),p.tokenStyle());
    }
    private static HttpResponse<String> send(URI uri,String path,String method,String json,String token)throws Exception{
        HttpRequest.Builder request=HttpRequest.newBuilder(uri.resolve(path)).timeout(Duration.ofSeconds(5));
        if(token!=null)request.header("Authorization","Bearer "+token);
        if(json!=null)request.header("Content-Type","application/json");
        return HttpClient.newHttpClient().send(request.method(method,json==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json)).build(),HttpResponse.BodyHandlers.ofString());
    }
    static final class Fixture implements AutoCloseable{
        final ExecutorService io=Executors.newSingleThreadExecutor();
        final OnlineServer server;
        final OnlineJsonCodec codec=new OnlineJsonCodec();
        Fixture(Path dir){
            Clock clock=Clock.systemUTC();
            QuestionRepository questions=new QuestionRepository(){
                public List<Question> loadAll(){return List.of();}
                public void saveAll(List<Question> values){throw new UnsupportedOperationException();}
            };
            LearningAnalyticsService learning=new LearningAnalyticsService(dir.resolve("learning.sqlite"));
            AchievementService achievements=new AchievementService(dir.resolve("learning.sqlite"),clock);
            EngineFactory factory=new EngineFactory(questions,clock,System::nanoTime,learning);
            TournamentService tournaments=new TournamentService(dir.resolve("tournaments"),factory,achievements);
            SavedGameRepository saves=new SavedGameRepository(dir.resolve("room-journals"));
            SavedGameRepository checkpoints=new SavedGameRepository(dir.resolve("checkpoints"));
            RoomPersistence persistence=new RoomPersistence(dir.resolve("rooms"),saves,factory);
            SecureRandom random=new SecureRandom();RoomAuthenticator auth=new RoomAuthenticator(random,clock);
            RoomRegistry registry=new RoomRegistry(random,persistence);
            SessionEventCoordinator coordinator=new SessionEventCoordinator(learning,achievements,
                    new CsvGameHistoryRepository(dir.resolve("Game.csv"),ZoneOffset.UTC),checkpoints,WebLauncher.tournamentResults(tournaments),io);
            OnlineRoomService rooms=new OnlineRoomService(registry,factory,auth,coordinator,tournaments,persistence);
            RoomEventStream stream=new RoomEventStream(rooms);rooms.setEventStream(stream);
            WebProfileSessionService profiles=new WebProfileSessionService(new PlayerProfileRepository(dir.resolve("profiles"),clock),auth,dir.resolve("sessions.tsv"));
            CourseCorpus corpus=CourseCorpus.loadBundled();
            server=new OnlineServer(rooms,stream,codec,profiles,corpus.catalog(),new TutorService(new OfflineTutorProvider(corpus)),
                    learning,achievements,tournaments,questions,factory,new ReplayService(factory,saves));
        }
        WebProfileSessionService.ProfileReceipt register(URI uri,String name)throws Exception{
            var request=new OnlineServer.RegisterProfile(name,"default","default");
            var response=send(uri,"/api/profile/register","POST",codec.encode(request),null);
            assertEquals(200,response.statusCode());
            return codec.decode(response.body(),WebProfileSessionService.ProfileReceipt.class);
        }
        public void close(){server.stop();io.shutdownNow();}
    }
}
