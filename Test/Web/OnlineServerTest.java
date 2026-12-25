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
            var error = codec.decode(rejected.body(), OnlineServer.ErrorResponse.class);
            assertEquals("UNAUTHORIZED", error.errorCode());
            assertEquals("Authorization required.", error.message());
            assertNull(error.snapshot());
        }
    }
    @Test void tournamentAndLearningRoutesRejectUnauthorizedOrRevokedProfiles() throws Exception {
        try (Fixture fixture = new Fixture(dir)) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            var host = fixture.register(address, "Host");
            var member = fixture.register(address, "Member");
            var outsider = fixture.register(address, "Outsider");
            UUID id = fixture.tournaments.createOnline(host.profile().profileId(), Difficulty.EASY).tournamentId();
            fixture.tournaments.join(id, fixture.tournaments.inviteCode(id, host.profile().profileId()), member.profile());
            String path = "/api/tournaments/" + id;
            assertEquals(403, send(address, path, "GET", null, outsider.token()).statusCode());
            assertEquals(200, send(address, path, "GET", null, member.token()).statusCode());
            assertEquals(403, send(address, path + "/start", "POST", "{}", member.token()).statusCode());
            assertEquals(200, send(address, "/api/profile/report", "GET", null, member.token()).statusCode());
            assertEquals(204, send(address, "/api/profile/session", "DELETE", null, member.token()).statusCode());
            assertEquals(403, send(address, "/api/profile/report", "GET", null, member.token()).statusCode());
            assertEquals(403, send(address, path, "GET", null, member.token()).statusCode());
        }
    }

    @Test void practiceRejectsDelayedAnswerAfterAdvancingOrReplacingSession() throws Exception {
        var bank = java.util.stream.IntStream.rangeClosed(1, 2).mapToObj(i ->
                new Question(i, "Question " + i, List.of("A", "B", "C", "D"), 1, Difficulty.EASY,
                        TopicId.REQUIREMENTS, List.of(new Model.LearningContracts.SourceRef("fixture.pdf", 1, "Fixture")))).toList();
        try (Fixture fixture = new Fixture(dir, bank)) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            String token = fixture.register(address, "Learner").token();
            String start = codec.encode(new OnlineServer.PracticeStart(List.of(TopicId.REQUIREMENTS), Difficulty.EASY, 5));
            var opened = send(address, "/api/practice", "POST", start, token);
            assertEquals(200, opened.statusCode());
            var first = codec.decode(opened.body(), PracticeSnapshot.class);
            String path = "/api/practice/" + first.sessionId();
            String answer = codec.encode(new OnlineServer.PracticeAnswer(1, first.questionNumber()));
            var answered = send(address, path + "/answer", "POST", answer, token);
            assertEquals(200, answered.statusCode());
            var feedback = codec.decode(answered.body(), PracticeSnapshot.class);
            assertEquals(409, send(address, path + "/answer", "POST", answer, token).statusCode());
            var advanced = send(address, path + "/next", "POST",
                    codec.encode(new OnlineServer.PracticeNext(feedback.lastAnswerEventId())), token);
            assertEquals(200, advanced.statusCode());
            assertEquals(409, send(address, path + "/answer", "POST", answer, token).statusCode());
            var current = codec.decode(send(address, path, "GET", null, token).body(), PracticeSnapshot.class);
            assertEquals(2, current.questionNumber());
            assertNull(current.lastAnswer());
            assertEquals(200, send(address, "/api/practice", "POST", start, token).statusCode());
            assertEquals(403, send(address, path + "/answer", "POST", answer, token).statusCode());
        }
    }

    @Test void archivedRoomRecoversThroughHttpWithOriginalCredentialAfterRestart() throws Exception {
        OnlineRoomService.JoinReceipt receipt;
        UUID gameId;
        try (Fixture first = new Fixture(dir)) {
            URI address = first.server.start(new InetSocketAddress("127.0.0.1", 0));
            var prof = first.register(address, "Owner");
            var bot = new PlayerSpec(UUID.randomUUID(),"Bot",PlayerColor.BLUE,PlayerKind.BOT,
                    BotLevel.EASY,List.of(),"default","default");
            var create = new OnlineServer.CreateRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY,2,List.of(bot)),
                    player(prof.profile(),PlayerColor.RED));
            var created = send(address,"/api/rooms","POST",codec.encode(create),prof.token());
            assertEquals(200,created.statusCode());
            receipt = codec.decode(created.body(), OnlineRoomService.JoinReceipt.class);
            String path = "/api/rooms/" + receipt.code();
            assertEquals(200,send(address,path+"/ready","POST",codec.encode(new OnlineServer.Ready(true)),receipt.token()).statusCode());
            var started = send(address,path+"/start","POST","{}",receipt.token());
            assertEquals(200,started.statusCode());
            gameId = codec.decode(started.body(),OnlineRoomService.RoomSnapshot.class).game().gameId();
            assertEquals(200,send(address,path+"/save","POST","{}",receipt.token()).statusCode());
        }
        try (Fixture second = new Fixture(dir)) {
            URI address = second.server.start(new InetSocketAddress("127.0.0.1", 0));
            String path = "/api/rooms/" + receipt.code();
            assertTrue(second.registry.find(receipt.code()).isEmpty());
            assertEquals(403,send(address,path+"/reconnect","POST","{}",new RoomAuthenticator(new SecureRandom(),Clock.systemUTC()).newToken()).statusCode());
            assertTrue(second.registry.find(receipt.code()).isEmpty());
            var restored = send(address,path+"/reconnect","POST","{}",receipt.token());
            assertEquals(200,restored.statusCode());
            var snapshot = codec.decode(restored.body(),OnlineRoomService.RoomSnapshot.class);
            assertEquals(gameId,snapshot.game().gameId());
            assertTrue(snapshot.connected().contains(receipt.color()));
        }
    }

    @Test void tutorialNavigationRejectsDuplicateBackSkipAndOldInstance() throws Exception {
        try (Fixture fixture = new Fixture(dir)) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            String token = fixture.register(address,"Learner").token();
            String start = "/api/tutorial/start", step = "/api/tutorial/step";
            var opened = send(address,start,"POST","{}",token);
            assertEquals(200,opened.statusCode());
            var setup = codec.decode(opened.body(),OnlineServer.TutorialReceipt.class);
            String next = codec.encode(new OnlineServer.TutorialStepRequest(null,"NEXT",setup.tutorialId(),setup.demoSnapshot().version()));
            var nextResponse = send(address,step,"POST",next,token);
            assertEquals(200,nextResponse.statusCode());
            var roll = codec.decode(nextResponse.body(),OnlineServer.TutorialReceipt.class);
            assertEquals(TutorialStep.ROLL,roll.state().step());
            assertEquals(409,send(address,step,"POST",next,token).statusCode());
            String back = codec.encode(new OnlineServer.TutorialStepRequest(null,"BACK",roll.tutorialId(),roll.demoSnapshot().version()));
            var backed = send(address,step,"POST",back,token);
            assertEquals(200,backed.statusCode());
            var again = codec.decode(backed.body(),OnlineServer.TutorialReceipt.class);
            assertEquals(TutorialStep.SETUP,again.state().step());
            assertEquals(409,send(address,step,"POST",back,token).statusCode());
            String skip = codec.encode(new OnlineServer.TutorialStepRequest(null,"SKIP",again.tutorialId(),again.demoSnapshot().version()));
            var skipped = send(address,step,"POST",skip,token);
            assertEquals(200,skipped.statusCode());
            var finished = codec.decode(skipped.body(),OnlineServer.TutorialReceipt.class);
            assertTrue(finished.state().completed());
            assertNull(finished.demoSnapshot());
            assertEquals(409,send(address,step,"POST",skip,token).statusCode());
            assertEquals(200,send(address,start,"POST","{}",token).statusCode());
            assertEquals(409,send(address,step,"POST",skip,token).statusCode());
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
        final OnlineRoomService rooms;
        final RoomRegistry registry;
        final TournamentService tournaments;
        final OnlineJsonCodec codec=new OnlineJsonCodec();
        Fixture(Path dir) { this(dir, List.of()); }
        Fixture(Path dir, List<Question> bank) { this(dir, bank, new SecureRandom()); }
        Fixture(Path dir, List<Question> bank, SecureRandom random){
            Clock clock=Clock.systemUTC();
            QuestionRepository questions=new QuestionRepository(){
                public List<Question> loadAll(){return bank;}
                public void saveAll(List<Question> values){throw new UnsupportedOperationException();}
            };
            LearningAnalyticsService learning=new LearningAnalyticsService(dir.resolve("learning.sqlite"));
            AchievementService achievements=new AchievementService(dir.resolve("learning.sqlite"),clock);
            EngineFactory factory=new EngineFactory(questions,clock,System::nanoTime,learning);
            tournaments=new TournamentService(dir.resolve("tournaments"),factory,achievements);
            SavedGameRepository saves=new SavedGameRepository(dir.resolve("room-journals"));
            SavedGameRepository checkpoints=new SavedGameRepository(dir.resolve("checkpoints"));
            RoomPersistence persistence=new RoomPersistence(dir.resolve("rooms"),saves,factory);
            RoomAuthenticator auth=new RoomAuthenticator(random,clock);
            registry=new RoomRegistry(random,persistence);
            SessionEventCoordinator coordinator=new SessionEventCoordinator(learning,achievements,
                    new CsvGameHistoryRepository(dir.resolve("Game.csv"),ZoneOffset.UTC),checkpoints,WebLauncher.tournamentResults(tournaments),io);
            rooms=new OnlineRoomService(registry,factory,auth,coordinator,tournaments,persistence);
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
        public void close(){try { server.stop(); } finally { io.shutdownNow(); }}
    }
}
