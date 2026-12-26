package Web;

import Controller.SessionEventCoordinator;
import Model.*;
import java.net.*;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.*;

/** Headless composition root for the web edition. Localhost is the default. */
public final class WebLauncher implements AutoCloseable {
    private OnlineServer server;
    private ExecutorService io;
    private final int defaultPort;
    private boolean closed;

    public WebLauncher() { this(8080); }
    public WebLauncher(int port) {
        if(port<0||port>65535)throw new IllegalArgumentException("Invalid port.");
        defaultPort=port;
    }
    public WebLauncher(OnlineServer server) { this();this.server=Objects.requireNonNull(server); }

    public synchronized URI startLocal() { return start(new InetSocketAddress(InetAddress.getLoopbackAddress(),defaultPort)); }

    public synchronized URI start(InetSocketAddress address) {
        Objects.requireNonNull(address);
        if (closed) throw new IllegalStateException("Launcher has been closed.");
        InetAddress bind=address.getAddress();
        if(bind==null || !(bind.isLoopbackAddress()||bind.isSiteLocalAddress()))
            throw new IllegalArgumentException("Bind to localhost or a private LAN address.");
        if(server!=null && server.isRunning())return server.baseUri();
        try{if(server==null)compose();return server.start(address);}
        catch(RuntimeException failure){
            try { stop(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private void compose(){
        Path root=Path.of(System.getProperty("user.home"),".tigger","web");
        Clock clock=Clock.systemUTC();
        QuestionRepository questions=DefaultQuestionRepository.getInstance();
        CourseCorpus corpus=CourseCorpus.loadBundled();
        LearningAnalyticsService learning=new LearningAnalyticsService(root.resolve("learning.sqlite"));
        AchievementService achievements=new AchievementService(root.resolve("learning.sqlite"),clock);
        EngineFactory factory=new EngineFactory(questions,clock,System::nanoTime,learning);
        TournamentService tournaments=new TournamentService(root.resolve("tournaments"),factory,achievements);
        // Explicit room saves and coordinator checkpoints have separate repositories
        // so a background checkpoint cannot overwrite a manifest's matching journal.
        SavedGameRepository journals=new SavedGameRepository(root.resolve("room-journals"));
        SavedGameRepository checkpoints=new SavedGameRepository(root.resolve("checkpoints"));
        RoomPersistence persistence=new RoomPersistence(root.resolve("rooms"),journals,factory);
        SecureRandom random=new SecureRandom();
        RoomAuthenticator auth=new RoomAuthenticator(random,clock);
        RoomRegistry registry=new RoomRegistry(random,persistence);
        io=Executors.newSingleThreadExecutor(task->{Thread t=new Thread(task,"tigger-web-storage");t.setDaemon(true);return t;});
        // Match the desktop launcher: both intentionally use the working-directory
        // history file (README, data storage). Separate working dirs remain isolated.
        SessionEventCoordinator coordinator=new SessionEventCoordinator(learning,achievements,
                new CsvGameHistoryRepository(Path.of("Game.csv"),ZoneOffset.UTC),checkpoints,tournamentResults(tournaments),io);
        OnlineRoomService rooms=new OnlineRoomService(registry,factory,auth,coordinator,tournaments,persistence,checkpoints);
        try{
            rooms.restoreSavedRooms();
            RoomEventStream stream=new RoomEventStream(rooms);rooms.setEventStream(stream);
            WebProfileSessionService profiles=new WebProfileSessionService(
                    new PlayerProfileRepository(root.resolve("profiles"),clock),auth,root.resolve("profile-sessions.tsv"));
            server=new OnlineServer(rooms,stream,new OnlineJsonCodec(),profiles,corpus.catalog(),
                    new TutorService(new OfflineTutorProvider(corpus)),learning,achievements,tournaments,questions,
                    factory,new ReplayService(factory,journals));
        } catch (RuntimeException failure) {
            try { rooms.close(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            finally {
                try { io.shutdownNow(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                io = null;
            }
            throw failure;
        }
    }

    /**
     * Resolve completed games against durable match bindings. Normal games
     * have no tournament binding; a repeated completion is idempotent in
     * TournamentService, including after a server restart.
     */
    static SessionEventCoordinator.TournamentResults tournamentResults(TournamentService tournaments) {
        Objects.requireNonNull(tournaments);
        return (gameId, rankedProfiles) -> {
            for (var tournament : tournaments.list()) {
                for (var match : tournament.matches()) {
                    if (gameId.equals(match.gameId())) {
                        tournaments.recordResult(tournament.tournamentId(), match.matchId(),
                                gameId, rankedProfiles);
                        return;
                    }
                }
            }
        };
    }

    public synchronized void stop(){
        if (closed) return;
        closed = true;
        OnlineServer current = server;
        server = null;
        try {
            if (current != null) current.stop();
        } finally {
            ExecutorService storage = io;
            io = null;
            if (storage != null) {
                storage.shutdown();
                try {
                    if (!storage.awaitTermination(5, TimeUnit.SECONDS)) {
                        storage.shutdownNow();
                        System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                                "Storage shutdown timed out; pending work may not have completed.");
                    }
                } catch (InterruptedException e) {
                    storage.shutdownNow();
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
    @Override public void close(){stop();}

    public static void main(String[] args){
        int port=8080;String host="127.0.0.1";
        try{
            for(int i=0;i<args.length;i++){
                switch(args[i]){
                    case "--port" -> port=Integer.parseInt(args[++i]);
                    case "--host" -> host=args[++i];
                    default -> throw new IllegalArgumentException("Usage: WebLauncher [--port 8080] [--host 127.0.0.1]");
                }
            }
            InetAddress bind=InetAddress.getByName(host);
            if(!(bind.isLoopbackAddress()||bind.isSiteLocalAddress()))
                throw new IllegalArgumentException("Bind to localhost or a private LAN address; use a secure HTTPS proxy for external access.");
            WebLauncher launcher=new WebLauncher(port);
            Runtime.getRuntime().addShutdownHook(new Thread(launcher::stop,"tigger-web-shutdown"));
            URI address=launcher.start(new InetSocketAddress(bind,port));
            System.out.println("TIGGER online: "+address);
        }catch(Exception failure){
            System.err.println("Unable to start TIGGER online. Check the port, local data and configuration.");
            System.exit(1);
        }
    }
}
