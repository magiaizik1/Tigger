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
    @Test void tournamentLobbyLockIsPublishedByHttpAndSurvivesRestart() throws Exception {
        String code, bearer;
        try (Fixture fixture = new Fixture(dir, completeQuestionBank())) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            var entrants = new ArrayList<WebProfileSessionService.ProfileReceipt>();
            for (int i = 0; i < 4; i++) entrants.add(fixture.register(address, "Entrant " + i));
            var host = entrants.getFirst();
            UUID hostId = host.profile().profileId();
            UUID tournament = fixture.tournaments.createOnline(hostId, Difficulty.MEDIUM).tournamentId();
            String invitation = fixture.tournaments.inviteCode(tournament, hostId);
            for (var entrant : entrants) fixture.tournaments.join(tournament, invitation, entrant.profile());
            fixture.tournaments.start(tournament, hostId);
            var match = fixture.tournaments.nextMatch(tournament).orElseThrow();
            var response = send(address, "/api/tournaments/" + tournament + "/matches/" + match.matchId()
                    + "/room", "POST", "{}", host.token());
            assertEquals(200, response.statusCode(), response.body());
            var receipt = codec.decode(response.body(), OnlineRoomService.JoinReceipt.class);
            assertTrue(receipt.room().lobbyLocked());
            assertNotNull(receipt.token());
            code = receipt.code();
            bearer = receipt.token();
            String path = "/api/rooms/" + code;
            var other = entrants.stream().filter(e -> !e.profile().profileId().equals(hostId)
                    && match.profileIds().contains(e.profile().profileId())).findFirst().orElseThrow();
            var join = send(address, path + "/join", "POST",
                    codec.encode(new OnlineServer.JoinRoom(player(other.profile(), PlayerColor.BLUE))), other.token());
            assertEquals(200, join.statusCode(), join.body());
            var guest = codec.decode(join.body(), OnlineRoomService.JoinReceipt.class);
            assertTrue(guest.room().lobbyLocked());
            var get = send(address, path, "GET", null, bearer);
            assertEquals(200, get.statusCode());
            var snapshot = codec.decode(get.body(), OnlineRoomService.RoomSnapshot.class);
            assertTrue(snapshot.lobbyLocked());
            var poll = send(address, path + "/events?rv=" + receipt.room().roomVersion() + "&gv=0",
                    "GET", null, bearer);
            assertEquals(200, poll.statusCode(), poll.body());
            assertTrue(codec.decode(poll.body(), OnlineRoomService.RoomSnapshot.class).lobbyLocked());
            var update = new OnlineServer.LobbyUpdate(new OnlineRoomService.LobbySpec(Difficulty.HARD, 3, List.of()));
            assertEquals(409, send(address, path + "/lobby", "POST", codec.encode(update), bearer).statusCode());
            var reconnected = send(address, path + "/reconnect", "POST", "{}", bearer);
            assertEquals(200, reconnected.statusCode());
            assertTrue(codec.decode(reconnected.body(), OnlineRoomService.RoomSnapshot.class).lobbyLocked());
            fixture.rooms.setReady(code, bearer, true);
            fixture.rooms.setReady(code, guest.token(), true);
            assertTrue(fixture.rooms.start(code, bearer).lobbyLocked());
            fixture.rooms.leave(code, bearer);
            fixture.rooms.leave(code, guest.token());
            fixture.rooms.save(code, bearer);
        }
        try (Fixture restarted = new Fixture(dir)) {
            restarted.rooms.restoreSavedRooms();
            URI address = restarted.server.start(new InetSocketAddress("127.0.0.1", 0));
            var get = send(address, "/api/rooms/" + code, "GET", null, bearer);
            assertEquals(200, get.statusCode(), get.body());
            var snapshot = codec.decode(get.body(), OnlineRoomService.RoomSnapshot.class);
            assertTrue(snapshot.started());
            assertTrue(snapshot.lobbyLocked());
        }
    }

    @Test void replayRequiresSeatCredentialAndCommittedFinishedGame() throws Exception {
        String savedCode, savedBearer;
        GameSnapshot savedFinal;
        try (Fixture fixture = new Fixture(dir)) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            var owner = fixture.register(address, "Owner");
            var guest = fixture.register(address, "Guest");
            var seat = fixture.rooms.createRoom(
                    new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()),
                    player(owner.profile(), PlayerColor.RED));
            var other = fixture.rooms.join(seat.code(), player(guest.profile(), PlayerColor.BLUE));
            String path = "/api/rooms/" + seat.code() + "/replay";
            assertEquals(401, send(address, path, "GET", null, null).statusCode());
            assertEquals(403, send(address, path, "GET", null, owner.token()).statusCode());
            assertEquals(409, send(address, path, "GET", null, seat.token()).statusCode());
            fixture.rooms.setReady(seat.code(), seat.token(), true);
            fixture.rooms.setReady(seat.code(), other.token(), true);
            OnlineRoom room = fixture.registry.find(seat.code()).orElseThrow();
            GameEngine engine = fixture.factory.create(room.sessionSpecForStart(owner.profile().profileId()), 71L);
            room.start(owner.profile().profileId(), engine, Instant.now());
            assertEquals(409, send(address, path, "GET", null, seat.token()).statusCode());
            assertEquals(405, send(address, path, "POST", "{}", seat.token()).statusCode());
            assertEquals(400, send(address, path + "?index=-1", "GET", null, seat.token()).statusCode());
            var unrelated = fixture.rooms.createRoom(
                    new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()),
                    player(guest.profile(), PlayerColor.RED));
            assertEquals(403, send(address, path, "GET", null, unrelated.token()).statusCode());

            // Attach the actual service/coordinator to the seeded live engine.
            fixture.rooms.reconnect(seat.code(), seat.token());
            Path historyPath = dir.resolve("Game.csv");
            java.nio.file.Files.createDirectory(historyPath);
            finishGame(engine);
            fixture.io.submit(() -> {}).get(30, TimeUnit.SECONDS);
            GameSnapshot finished = engine.snapshot();
            assertEquals(TurnPhase.GAME_FINISHED, finished.phase());
            assertEquals(409, send(address, path, "GET", null, seat.token()).statusCode(), "Not saved yet");
            String savePath = "/api/rooms/" + seat.code() + "/save";
            assertEquals(409, send(address, savePath, "POST", "{}", seat.token()).statusCode());
            fixture.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            assertEquals(409, send(address, path, "GET", null, seat.token()).statusCode());
            var checkpoints = new SavedGameRepository(dir.resolve("checkpoints"));
            assertTrue(checkpoints.load(finished.gameId()).orElseThrow().hasPendingEffects());
            assertEquals(409, send(address, savePath, "POST", "{}", seat.token()).statusCode());
            fixture.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            java.nio.file.Files.delete(historyPath);
            // Even after history succeeds, an unfinished achievement effect
            // must keep the same final version unconfirmed.
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("learning.sqlite"));
                 var statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TRIGGER fail_finish BEFORE INSERT ON achievement_game_finishes "
                        + "BEGIN SELECT RAISE(ABORT, 'injected finish failure'); END");
            }
            assertEquals(409, send(address, savePath, "POST", "{}", seat.token()).statusCode());
            fixture.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            assertEquals(1, new CsvGameHistoryRepository(historyPath, ZoneOffset.UTC).loadAll().size());
            assertEquals(409, send(address, path, "GET", null, seat.token()).statusCode());
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("learning.sqlite"));
                 var statement = connection.createStatement()) {
                statement.executeUpdate("DROP TRIGGER fail_finish");
            }
            // Retry may finish concurrently with the HTTP response. Drain the actual
            // coordinator queue, then assert that the next save succeeds.
            var retry = send(address, savePath, "POST", "{}", seat.token());
            assertTrue(retry.statusCode() == 200 || retry.statusCode() == 409, retry.body());
            fixture.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            assertEquals(200, send(address, savePath, "POST", "{}", seat.token()).statusCode());
            assertEquals(finished.version(), checkpoints.load(finished.gameId()).orElseThrow().effectsConfirmedThrough());
            assertEquals(1, new CsvGameHistoryRepository(historyPath, ZoneOffset.UTC).loadAll().size());
            long roomVersion = room.roomVersion();
            Instant activity = room.lastActivity();
            var first = send(address, path, "GET", null, seat.token());
            assertEquals(200, first.statusCode(), first.body());
            var beginning = codec.decode(first.body(), OnlineRoomService.ReplayPage.class);
            assertEquals(0, beginning.frames().getFirst().version());
            assertEquals(finished.version() + 1, beginning.frameCount());
            var last = send(address, path + "?index=" + finished.version(), "GET", null, other.token());
            assertEquals(200, last.statusCode(), last.body());
            assertEquals(finished, codec.decode(last.body(), OnlineRoomService.ReplayPage.class).frames().getFirst());
            assertEquals(400, send(address, path + "?index=" + (finished.version()+1), "GET", null, seat.token()).statusCode());
            assertEquals(roomVersion, room.roomVersion());
            assertEquals(activity, room.lastActivity());
            assertEquals(finished, engine.snapshot());
            assertEquals(1, new CsvGameHistoryRepository(dir.resolve("Game.csv"), ZoneOffset.UTC).loadAll().size(),
                    "Replay must not duplicate history");
            savedCode = seat.code(); savedBearer = seat.token(); savedFinal = finished;
        }
        try (Fixture restarted = new Fixture(dir)) {
            restarted.rooms.restoreSavedRooms();
            URI address = restarted.server.start(new InetSocketAddress("127.0.0.1", 0));
            var response = send(address, "/api/rooms/" + savedCode + "/replay?index=" + savedFinal.version(),
                    "GET", null, savedBearer);
            assertEquals(200,response.statusCode(),response.body());
            assertEquals(savedFinal,codec.decode(response.body(), OnlineRoomService.ReplayPage.class).frames().getFirst());
            assertEquals(1, new CsvGameHistoryRepository(dir.resolve("Game.csv"), ZoneOffset.UTC).loadAll().size());
        }
    }

    @Test void pendingCompletionSurvivesRestartAndRequiresExplicitRetry() throws Exception {
        String code, bearer;
        long version;
        Path history = dir.resolve("Game.csv");
        try (Fixture fixture = new Fixture(dir)) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1", 0));
            var owner = fixture.register(address, "Owner");
            var guest = fixture.register(address, "Guest");
            var seat = fixture.rooms.createRoom(new OnlineRoomService.LobbySpec(Difficulty.EASY, 2, List.of()),
                    player(owner.profile(), PlayerColor.RED));
            var other = fixture.rooms.join(seat.code(), player(guest.profile(), PlayerColor.BLUE));
            fixture.rooms.setReady(seat.code(), seat.token(), true);
            fixture.rooms.setReady(seat.code(), other.token(), true);
            OnlineRoom room = fixture.registry.find(seat.code()).orElseThrow();
            GameEngine engine = fixture.factory.create(room.sessionSpecForStart(owner.profile().profileId()), 71L);
            room.start(owner.profile().profileId(), engine, Instant.now());
            finishGame(engine);
            code = seat.code(); bearer = seat.token(); version = engine.snapshot().version();
            java.nio.file.Files.createDirectory(history);
            assertEquals(409, send(address, "/api/rooms/" + code + "/save", "POST", "{}", bearer).statusCode());
            fixture.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            assertEquals(409, send(address, "/api/rooms/" + code + "/replay", "GET", null, bearer).statusCode());
        }
        try (Fixture restored = new Fixture(dir)) {
            restored.rooms.restoreSavedRooms();
            URI address = restored.server.start(new InetSocketAddress("127.0.0.1", 0));
            String path = "/api/rooms/" + code;
            assertEquals(409, send(address, path + "/replay", "GET", null, bearer).statusCode());
            restored.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            assertTrue(java.nio.file.Files.isDirectory(history), "Startup could not complete persistence");
            java.nio.file.Files.delete(history);
            assertEquals(409, send(address, path + "/replay", "GET", null, bearer).statusCode());
            assertFalse(java.nio.file.Files.exists(history), "Replay must not recover effects");
            var retry = send(address, path + "/save", "POST", "{}", bearer);
            assertTrue(retry.statusCode() == 200 || retry.statusCode() == 409, retry.body());
            restored.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            assertEquals(200, send(address, path + "/save", "POST", "{}", bearer).statusCode());
            assertEquals(200, send(address, path + "/replay?index=" + version, "GET", null, bearer).statusCode());
            assertEquals(1, new CsvGameHistoryRepository(history, ZoneOffset.UTC).loadAll().size());
        }
    }

    private static void finishGame(GameEngine engine) {
        // A real seeded game, not an injected finish or fabricated snapshot.
        Random choices = new Random(71);
        for (int i = 0; i < 5000 && engine.snapshot().phase() != TurnPhase.GAME_FINISHED; i++) {
            GameSnapshot state = engine.snapshot();
            PlayerColor actor = state.pending() == null ? state.activePlayer() : state.pending().actor();
            CommandType type = List.of(CommandType.ACK, CommandType.ANSWER, CommandType.SELECT_OPPONENT,
                    CommandType.OPPONENT_ROLL, CommandType.SELECT_OPPONENT_TOKEN, CommandType.SELECT_TOKEN,
                    CommandType.SPECIAL_ROLL, CommandType.ROLL).stream()
                    .filter(state.allowedCommands()::contains).findFirst().orElseThrow();
            Integer value = switch (type) {
                case ANSWER -> 0;
                case SELECT_TOKEN -> state.legalMoves().get(choices.nextInt(state.legalMoves().size())).tokenId();
                case SELECT_OPPONENT_TOKEN -> state.pending().eligibleTokenIds().getFirst();
                default -> null;
            };
            PlayerColor target = type == CommandType.SELECT_OPPONENT ? state.pending().opponents().getFirst() : null;
            Result result = engine.dispatch(new Command(UUID.randomUUID(), state.version(), actor, type, value, target));
            assertTrue(result.accepted(), result.message());
        }

        assertEquals(TurnPhase.GAME_FINISHED, engine.snapshot().phase());
    }

    @Test void avatarModuleAndImagesUseExplicitLocalRoutes() throws Exception {
        try (Fixture fixture = new Fixture(dir); HttpClient client = HttpClient.newHttpClient()) {
            URI address = fixture.server.start(new InetSocketAddress("127.0.0.1",0));
            var module = send(address,"/avatar.js","GET",null,null);
            assertEquals(200,module.statusCode());
            assertTrue(module.headers().firstValue("Content-Type").orElseThrow().startsWith("text/javascript"));
            for (String id : List.of("default","tiger","fox","owl","panda","rabbit","koala","cat")) {
                String path = "/avatars/" + id + ".png";
                var image = client.send(HttpRequest.newBuilder(address.resolve(path)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200,image.statusCode());
                assertEquals("image/png",image.headers().firstValue("Content-Type").orElseThrow());
                try (var resource = getClass().getResourceAsStream("/Web/static" + path)) {
                    assertNotNull(resource);
                    assertArrayEquals(resource.readAllBytes(),image.body());
                }
            }
            for (String path : List.of("/avatars/missing.png","/avatars/fox.svg","/avatars/private/data.png"))
                assertEquals(404,send(address,path,"GET",null,null).statusCode());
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

    static List<Question> completeQuestionBank() {
        var questions = new ArrayList<Question>();
        for (Difficulty difficulty : Difficulty.values())
            for (int i = 0; i < 12; i++) {
                int id = questions.size() + 1;
                questions.add(new Question(id, "Question " + id, List.of("A", "B", "C", "D"), 0, difficulty));
            }
        return List.copyOf(questions);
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
        final EngineFactory factory;
        final TournamentService tournaments;
        final OnlineJsonCodec codec=new OnlineJsonCodec();
        Fixture(Path dir) { this(dir, List.of()); }
        Fixture(Path dir, List<Question> bank) { this(dir, bank, new SecureRandom()); }
        Fixture(Path dir, List<Question> bank, SecureRandom random){
            this(dir, bank, random, () -> {});
        }
        Fixture(Path dir, List<Question> bank, SecureRandom random, Runnable beforePublish){
            this(dir, bank, random, beforePublish, null);
        }
        Fixture(Path dir, List<Question> bank, SecureRandom random, Runnable beforePublish, TutorProvider provider){
            Clock clock=Clock.systemUTC();
            QuestionRepository questions=new QuestionRepository(){
                public List<Question> loadAll(){return bank;}
                public void saveAll(List<Question> values){throw new UnsupportedOperationException();}
            };
            LearningAnalyticsService learning=new LearningAnalyticsService(dir.resolve("learning.sqlite"));
            AchievementService achievements=new AchievementService(dir.resolve("learning.sqlite"),clock);
            factory=new EngineFactory(questions,clock,System::nanoTime,learning);
            tournaments=new TournamentService(dir.resolve("tournaments"),factory,achievements);
            SavedGameRepository saves=new SavedGameRepository(dir.resolve("room-journals"));
            SavedGameRepository checkpoints=new SavedGameRepository(dir.resolve("checkpoints"));
            RoomPersistence persistence=new RoomPersistence(dir.resolve("rooms"),saves,factory,beforePublish);
            RoomAuthenticator auth=new RoomAuthenticator(random,clock);
            registry=new RoomRegistry(random,persistence);
            SessionEventCoordinator coordinator=new SessionEventCoordinator(learning,achievements,
                    new CsvGameHistoryRepository(dir.resolve("Game.csv"),ZoneOffset.UTC),checkpoints,WebLauncher.tournamentResults(tournaments),io);
            rooms=new OnlineRoomService(registry,factory,auth,coordinator,tournaments,persistence,checkpoints);
            RoomEventStream stream=new RoomEventStream(rooms);rooms.setEventStream(stream);
            WebProfileSessionService profiles=new WebProfileSessionService(new PlayerProfileRepository(dir.resolve("profiles"),clock),auth,dir.resolve("sessions.tsv"));
            CourseCorpus corpus=CourseCorpus.loadBundled();
            server=new OnlineServer(rooms,stream,codec,profiles,corpus.catalog(),new TutorService(provider == null ? new OfflineTutorProvider(corpus) : provider),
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
