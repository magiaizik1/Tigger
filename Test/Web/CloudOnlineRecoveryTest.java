package Web;

import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.Profile;
import Web.OnlineRoomService.*;
import Web.WebProfileSessionService.ProfileReceipt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CloudOnlineRecoveryTest {
    @TempDir Path data;
    private final OnlineJsonCodec codec = new OnlineJsonCodec();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test void sharedEndpointRequiresHttpsAndRejectsCredentials() {
        String key = "tigger.online.url";
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, "https://play.example.com/");
            assertEquals(URI.create("https://play.example.com/"), WebLauncher.sharedOnlineUri());
            for (String invalid : List.of("http://play.example.com", "https://me:secret@play.example.com/", "https://play.example.com/?token=x", "https://play.example.com/path", "https://localhost/", "https://127.0.0.1/")) {
                System.setProperty(key, invalid);
                assertThrows(IllegalArgumentException.class, WebLauncher::sharedOnlineUri);
            }
        } finally { if (previous == null) System.clearProperty(key); else System.setProperty(key, previous); }
    }

    @Test void twoAuthenticatedPlayersRecoverProfilesWaitingRoomAndStartedGameAfterRestart() throws Exception {
        ProfileReceipt owner, guest;
        JoinReceipt waitingOwner, waitingGuest, activeOwner, activeGuest;
        UUID gameId;
        long version;
        try (WebLauncher launcher = WebLauncher.forCloud(0, data)) {
            URI base = launcher.startLocal();
            owner = register(base, "Cloud owner");
            guest = register(base, "Cloud guest");
            waitingOwner = create(base, owner);
            waitingGuest = join(base, waitingOwner, guest);
            activeOwner = create(base, owner);
            activeGuest = join(base, activeOwner, guest);
            post(base, activeOwner, "/ready", new OnlineServer.Ready(true), RoomSnapshot.class);
            post(base, activeGuest, "/ready", new OnlineServer.Ready(true), RoomSnapshot.class);
            RoomSnapshot started = post(base, activeOwner, "/start", Map.of(), RoomSnapshot.class);
            assertTrue(started.started());
            assertTrue(Files.exists(data.resolve("rooms").resolve(activeOwner.code()+".room")));
            gameId = started.game().gameId();
            JoinReceipt turn = started.game().activePlayer() == PlayerColor.RED ? activeOwner : activeGuest;
            Result rolled = post(base, turn, "/commands", new Command(UUID.randomUUID(), started.game().version(),
                    started.game().activePlayer(), CommandType.ROLL, null, null), Result.class);
            assertTrue(rolled.accepted());
            version = rolled.snapshot().version();
            try (WebLauncher second = WebLauncher.forCloud(0, data)) {
                assertThrows(IllegalStateException.class, second::startLocal);
            }
        }
        try (WebLauncher launcher = WebLauncher.forCloud(0, data)) {
            URI base = launcher.startLocal();
            assertEquals(owner.profile().profileId(), request(base, "/api/profile", "GET", null, owner.token(), Profile.class).profileId());
            RoomSnapshot waiting = post(base, waitingOwner, "/reconnect", Map.of(), RoomSnapshot.class);
            assertFalse(waiting.started());
            assertEquals(2, waiting.players().size());
            assertTrue(waiting.ready().isEmpty());
            waiting = post(base, waitingGuest, "/reconnect", Map.of(), RoomSnapshot.class);
            assertEquals(Set.of(PlayerColor.RED, PlayerColor.BLUE), waiting.connected());
            RoomSnapshot active = post(base, activeOwner, "/reconnect", Map.of(), RoomSnapshot.class);
            assertEquals(gameId, active.game().gameId());
            assertTrue(active.game().version() >= version);
            active = post(base, activeGuest, "/reconnect", Map.of(), RoomSnapshot.class);
            assertEquals(Set.of(PlayerColor.RED, PlayerColor.BLUE), active.connected());
            assertEquals(gameId, active.game().gameId());
            assertFalse(active.game().paused());
            assertEquals(waitingOwner.code(), waiting.code());
        }
    }

    @Test void cloudStartFailureKeepsOriginalWaitingRoomAndAllowsRetry() throws Exception {
        var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
        try (var fixture = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank(),
                new java.security.SecureRandom(), () -> {
                    if (fail.get()) throw new StorageException("Injected initial manifest failure");
                })) {
            fixture.registry.enableDurableLobbies(data.resolve("lobbies"));
            var host = new PlayerSpec(UUID.randomUUID(),"Host",PlayerColor.RED,PlayerKind.HUMAN,null,List.of(),"default","default");
            var guest = new PlayerSpec(UUID.randomUUID(),"Guest",PlayerColor.BLUE,PlayerKind.HUMAN,null,List.of(),"default","default");
            var created = fixture.rooms.createRoom(new LobbySpec(Difficulty.EASY,2,List.of()),host);
            var joined = fixture.rooms.join(created.code(),guest);
            fixture.rooms.setReady(created.code(),created.token(),true);
            fixture.rooms.setReady(created.code(),joined.token(),true);
            assertThrows(StorageException.class, () -> fixture.rooms.start(created.code(),created.token()));
            assertFalse(fixture.rooms.get(created.code(),created.token()).started());
            assertTrue(Files.exists(data.resolve("lobbies").resolve(created.code()+".lobby")));
            fail.set(false);
            assertTrue(fixture.rooms.start(created.code(),created.token()).started());
            assertFalse(Files.exists(data.resolve("lobbies").resolve(created.code()+".lobby")));
        }
    }

    @Test void cloudTournamentWaitingRoomRetainsMatchBindingAndReservedOwnerAcrossRestart() throws Exception {
        UUID host = UUID.randomUUID(), tournament, match;
        PlayerSpec reserved;
        String code;
        try (var first = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            first.registry.enableDurableLobbies(data.resolve("lobbies"));
            tournament = first.tournaments.createOnline(host,Difficulty.EASY).tournamentId();
            String invite = first.tournaments.inviteCode(tournament,host);
            // Seed the host last so the first match is between other players.
            for(int i=0;i<4;i++) first.tournaments.join(tournament,invite,new Profile(
                    i==3?host:UUID.randomUUID(),"Entrant "+i,"default","default",List.of()));
            first.tournaments.start(tournament,host);
            match = first.tournaments.nextMatch(tournament).orElseThrow().matchId();
            var receipt = first.rooms.createMatchRoom(tournament,match,host);
            code=receipt.code();
            var room=first.registry.find(code).orElseThrow();
            reserved=room.seats().stream().filter(s -> s.profileId().equals(room.ownerProfile())).findFirst().orElseThrow().player();
            // Some bracket seed orders put the host in the first match; support both cases.
            assertEquals(!host.equals(reserved.profileId()),room.reservedOwner());
        }
        try (var next = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            next.registry.enableDurableLobbies(data.resolve("lobbies"));
            next.rooms.restoreSavedRooms();
            var room = next.registry.find(code).orElseThrow();
            assertEquals(code,next.tournaments.nextMatch(tournament).orElseThrow().roomCode());
            assertEquals(!host.equals(reserved.profileId()),room.reservedOwner());
            if (room.reservedOwner()) {
                var receipt=next.rooms.join(code,reserved);
                assertNotNull(receipt.token());
                assertTrue(receipt.room().lobbyLocked());
                assertFalse(room.reservedOwner());
            }
        }
    }

    /** Create a two-player match with an authenticated seat owner, independent of seeding. */
    private record WaitingMatch(UUID host, UUID tournament, UUID match, JoinReceipt owner, PlayerSpec guest) {}

    private WaitingMatch waitingMatch(OnlineServerTest.Fixture fixture) throws Exception {
        UUID host = UUID.randomUUID();
        UUID tournament = fixture.tournaments.createOnline(host, Difficulty.EASY).tournamentId();
        String invite = fixture.tournaments.inviteCode(tournament, host);
        for (int i = 0; i < 4; i++) {
            fixture.tournaments.join(tournament, invite, new Profile(i == 0 ? host : UUID.randomUUID(),
                    "Entrant " + i, "default", "default", List.of()));
        }
        fixture.tournaments.start(tournament, host);
        UUID match = fixture.tournaments.nextMatch(tournament).orElseThrow().matchId();
        List<PlayerSpec> participants = fixture.tournaments.matchSpec(tournament, match, GameMode.ONLINE).players();
        JoinReceipt created = fixture.rooms.createMatchRoom(tournament, match, host);
        JoinReceipt owner = created.token() != null ? created : fixture.rooms.join(created.code(), participants.getFirst());
        PlayerSpec guest = participants.stream().filter(p -> !p.profileId().equals(owner.profileId())).findFirst().orElseThrow();
        return new WaitingMatch(host, tournament, match, owner, guest);
    }

    private PlayerSpec outsider(PlayerSpec guest) {
        return new PlayerSpec(UUID.randomUUID(), "Outsider", guest.color(), PlayerKind.HUMAN, null,
                List.of(), "default", "default");
    }

    @Test void failedTournamentLobbyDeletionKeepsBindingAndRejectsOutsidersAfterRestart() throws Exception {
        WaitingMatch match;
        Path lobby;
        try (var first = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            first.registry.enableDurableLobbies(data.resolve("lobbies"));
            match = waitingMatch(first);
            String code = match.owner().code();
            lobby = data.resolve("lobbies").resolve(code + ".lobby");

            // Replace the file temporarily with a nonempty directory so the actual
            // Files.deleteIfExists call fails deterministically on any OS.
            Path backup = data.resolve("original-lobby.backup");
            Files.move(lobby, backup);
            try {
                Files.createDirectory(lobby);
                Files.writeString(lobby.resolve("blocked"), "inject deletion failure");
                assertThrows(StorageException.class, () -> first.rooms.leave(code, match.owner().token()));
                assertTrue(first.registry.find(code).isPresent());
                assertEquals(code, first.tournaments.nextMatch(match.tournament()).orElseThrow().roomCode(),
                        "A still-restorable room must retain its tournament binding");
                assertTrue(first.rooms.get(code, match.owner().token()).lobbyLocked());
                assertThrows(SecurityException.class, () -> first.rooms.join(code, outsider(match.guest())));
            } finally {
                Files.deleteIfExists(lobby.resolve("blocked"));
                Files.deleteIfExists(lobby);
                Files.move(backup, lobby);
            }
        }
        try (var restarted = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            restarted.registry.enableDurableLobbies(data.resolve("lobbies"));
            restarted.rooms.restoreSavedRooms();
            String code = match.owner().code();
            assertTrue(Files.isRegularFile(lobby));
            assertEquals(code, restarted.tournaments.nextMatch(match.tournament()).orElseThrow().roomCode());
            assertTrue(restarted.rooms.reconnect(code, match.owner().token()).lobbyLocked());
            assertThrows(SecurityException.class, () -> restarted.rooms.join(code, outsider(match.guest())));
            assertThrows(IllegalStateException.class, () -> restarted.rooms.updateLobby(code, match.owner().token(),
                    new LobbySpec(Difficulty.HARD, 3, List.of())));
            assertTrue(restarted.rooms.join(code, match.guest()).room().lobbyLocked());

            // Once storage is healthy, leave can be retried and the match reopened.
            restarted.rooms.leave(code, match.owner().token());
            assertFalse(Files.exists(lobby));
            assertTrue(restarted.registry.find(code).isEmpty());
            assertNull(restarted.tournaments.nextMatch(match.tournament()).orElseThrow().roomCode());
            assertNotNull(restarted.rooms.createMatchRoom(match.tournament(), match.match(), match.host()));
        }
    }

    @Test void failedTournamentUnbindAfterDeletionRecoversOnRestartWithoutReopeningRoom() throws Exception {
        WaitingMatch match;
        Path database = data.resolve("tournaments").resolve("tournaments.sqlite");
        try (var first = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            first.registry.enableDurableLobbies(data.resolve("lobbies"));
            match = waitingMatch(first);
            String code = match.owner().code();
            // Block the tournament transaction after the lobby is safely deleted.
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database);
                 var statement = connection.createStatement()) {
                statement.executeUpdate("""
                        CREATE TRIGGER fail_tournament_unbind BEFORE DELETE ON tournament_matches
                        WHEN OLD.room_code IS NOT NULL
                        BEGIN SELECT RAISE(ABORT, 'injected tournament unbind failure'); END
                        """);
            }
            first.rooms.leave(code, match.owner().token());
            assertTrue(first.registry.find(code).isEmpty());
            assertFalse(Files.exists(data.resolve("lobbies").resolve(code + ".lobby")));
            assertEquals(code, first.tournaments.nextMatch(match.tournament()).orElseThrow().roomCode());
            assertThrows(NoSuchElementException.class, () -> first.rooms.join(code, outsider(match.guest())));
        }
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("DROP TRIGGER fail_tournament_unbind");
        }
        try (var restarted = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            restarted.registry.enableDurableLobbies(data.resolve("lobbies"));
            restarted.rooms.restoreSavedRooms();
            assertTrue(restarted.registry.find(match.owner().code()).isEmpty());
            assertNull(restarted.tournaments.nextMatch(match.tournament()).orElseThrow().roomCode());
            assertThrows(NoSuchElementException.class, () -> restarted.rooms.reconnect(match.owner().code(), match.owner().token()));
            assertNotNull(restarted.rooms.createMatchRoom(match.tournament(), match.match(), match.host()));
        }
    }

    @Test void reconnectRestoresTournamentRestrictionsBeforePublishingWaitingRoom() throws Exception {
        WaitingMatch match;
        try (var first = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            first.registry.enableDurableLobbies(data.resolve("lobbies"));
            match = waitingMatch(first);
        }
        try (var restarted = new OnlineServerTest.Fixture(data, OnlineServerTest.completeQuestionBank())) {
            restarted.registry.enableDurableLobbies(data.resolve("lobbies"));
            // Model an on-demand restore: the manifest exists but is not indexed.
            assertTrue(restarted.registry.find(match.owner().code()).isEmpty());
            assertTrue(restarted.rooms.reconnect(match.owner().code(), match.owner().token()).lobbyLocked());
            assertThrows(SecurityException.class, () -> restarted.rooms.join(match.owner().code(), outsider(match.guest())));
            assertTrue(restarted.rooms.join(match.owner().code(), match.guest()).room().lobbyLocked());
        }
    }

    private ProfileReceipt register(URI uri, String name) throws Exception {
        return request(uri, "/api/profile/register", "POST", new OnlineServer.RegisterProfile(name,"default","default"), null, ProfileReceipt.class);
    }
    private PlayerSpec player(Profile p, PlayerColor color) {
        return new PlayerSpec(p.profileId(),p.name(),color,PlayerKind.HUMAN,null,p.preferredTopics(),p.avatarId(),p.tokenStyle());
    }
    private JoinReceipt create(URI uri, ProfileReceipt owner) throws Exception {
        return request(uri,"/api/rooms","POST",new OnlineServer.CreateRoom(new LobbySpec(Difficulty.EASY,2,List.of()),
                player(owner.profile(),PlayerColor.RED)),owner.token(),JoinReceipt.class);
    }
    private JoinReceipt join(URI uri, JoinReceipt room, ProfileReceipt guest) throws Exception {
        return request(uri,"/api/rooms/"+room.code()+"/join","POST",new OnlineServer.JoinRoom(player(guest.profile(),PlayerColor.BLUE)),guest.token(),JoinReceipt.class);
    }
    private <T> T post(URI uri, JoinReceipt seat, String action,Object body,Class<T> type) throws Exception {
        return request(uri,"/api/rooms/"+seat.code()+action,"POST",body,seat.token(),type);
    }
    private <T> T request(URI base,String path,String method,Object body,String token,Class<T> type) throws Exception {
        var builder=HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(15));
        if(token!=null)builder.header("Authorization","Bearer "+token);
        if(body==null)builder.method(method,HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(codec.encode(body)));
        var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,response.statusCode(),response.body());
        return codec.decode(response.body(),type);
    }
}
