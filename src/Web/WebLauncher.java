package Web;

import Controller.SessionEventCoordinator;
import Model.*;
import java.net.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Properties;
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
    private Path cloudData;
    private java.nio.channels.FileChannel cloudLockChannel;
    private java.nio.channels.FileLock cloudLock;

    public WebLauncher() { this(8080); }
    public WebLauncher(int port) {
        if(port<0||port>65535)throw new IllegalArgumentException("Invalid port.");
        defaultPort=port;
    }
    public WebLauncher(OnlineServer server) { this();this.server=Objects.requireNonNull(server); }

    static WebLauncher forCloud(int port, Path directory) throws java.io.IOException {
        Objects.requireNonNull(directory);
        if (!directory.isAbsolute()) throw new IllegalArgumentException("Cloud data directory must be absolute.");
        Files.createDirectories(directory);
        if (!Files.isWritable(directory)) throw new IllegalArgumentException("Cloud data directory is not writable.");
        WebLauncher launcher = new WebLauncher(port);
        launcher.cloudData = directory.toRealPath();
        return launcher;
    }

    public synchronized URI startLocal() { return start(new InetSocketAddress(InetAddress.getLoopbackAddress(),defaultPort)); }

    public synchronized URI start(InetSocketAddress address) {
        Objects.requireNonNull(address);
        if (closed) throw new IllegalStateException("Launcher has been closed.");
        InetAddress bind=address.getAddress();
        if(bind==null || !(bind.isLoopbackAddress()||bind.isSiteLocalAddress()
                || cloudData != null && bind.isAnyLocalAddress()))
            throw new IllegalArgumentException("Bind to localhost or a private LAN address.");
        if(server!=null && server.isRunning())return server.baseUri();
        try {
            if (cloudData != null) {
                cloudLockChannel = java.nio.channels.FileChannel.open(cloudData.resolve(".server.lock"),
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
                cloudLock = cloudLockChannel.tryLock();
                if (cloudLock == null) throw new IllegalStateException("Another TIGGER server already uses this data directory.");
            }
            if(server==null)compose();
            if (cloudData != null && bind.isLoopbackAddress()
                    && "true".equalsIgnoreCase(System.getenv("TIGGER_TRUST_LOOPBACK_PROXY"))) server.trustLoopbackProxy();
            return server.start(address);
        } catch (java.io.IOException failure) {
            try { stop(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not lock the persistent data directory.", failure);
        }
        catch(RuntimeException failure){
            try { stop(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private void compose(){
        Path root=cloudData != null ? cloudData : Path.of(System.getProperty("user.home"),".tigger","web");
        Clock clock=Clock.systemUTC();
        QuestionRepository questions=cloudData == null ? DefaultQuestionRepository.getInstance()
                : DefaultQuestionRepository.forDirectory(root.resolve("questions"));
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
        if (cloudData != null) registry.enableDurableLobbies(root.resolve("lobbies"));
        io=Executors.newSingleThreadExecutor(task->{Thread t=new Thread(task,"tigger-web-storage");t.setDaemon(true);return t;});
        // Match the desktop launcher: both intentionally use the working-directory
        // history file (README, data storage). Separate working dirs remain isolated.
        SessionEventCoordinator coordinator=new SessionEventCoordinator(learning,achievements,
                new CsvGameHistoryRepository(cloudData == null ? Path.of("Game.csv") : root.resolve("Game.csv"),ZoneOffset.UTC),checkpoints,tournamentResults(tournaments),io);
        OnlineRoomService rooms=new OnlineRoomService(registry,factory,auth,coordinator,tournaments,persistence,checkpoints);
        try{
            // Import terminal manifests before scheduling coordinator recovery.
            // Starting recovery earlier could schedule only an older checkpoint.
            rooms.restoreSavedRooms();
            RoomEventStream stream=new RoomEventStream(rooms);rooms.setEventStream(stream);
            WebProfileSessionService profiles=new WebProfileSessionService(
                    new PlayerProfileRepository(root.resolve("profiles"),clock),auth,root.resolve("profile-sessions.tsv"));
            server=new OnlineServer(rooms,stream,new OnlineJsonCodec(),profiles,corpus.catalog(),
                    new TutorService(GroqTutorProvider.fromEnvironment(corpus)),learning,achievements,tournaments,questions,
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
        return tournaments::confirmGameResult;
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
            releaseCloudLock();
        }
    }
    private void releaseCloudLock() {
        try { if (cloudLock != null) cloudLock.release(); }
        catch (java.io.IOException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Could not release server lock."); }
        finally {
            try { if (cloudLockChannel != null) cloudLockChannel.close(); }
            catch (java.io.IOException ignored) {}
            cloudLock = null; cloudLockChannel = null;
        }
    }
    @Override public void close(){stop();}

    /** Resolve the published endpoint; never silently start a private server. */
    public static URI sharedOnlineUri() {
        String configured = System.getProperty("tigger.online.url");
        if (configured == null || configured.isBlank()) configured = System.getenv("TIGGER_ONLINE_URL");
        if (configured == null || configured.isBlank()) {
            Properties defaults = new Properties();
            try (var in = WebLauncher.class.getResourceAsStream("/Web/online.properties")) {
                if (in != null) defaults.load(in);
            } catch (java.io.IOException e) { throw new IllegalStateException("Could not read online configuration.", e); }
            configured = defaults.getProperty("online.url", "");
        }
        if (configured.isBlank()) throw new IllegalStateException(
                "Online play is not configured yet. Set TIGGER_ONLINE_URL or tigger.online.url to the shared HTTPS server.");
        URI uri;
        try { uri = URI.create(configured.strip()); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid shared online HTTPS address.", invalid); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/")))
            throw new IllegalArgumentException("Online address must be the HTTPS server root, without credentials or query.");
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        if (host.equals("localhost") || host.equals("localhost.") || host.startsWith("127.")
                || host.equals("0.0.0.0") || host.equals("[::1]") || host.equals("[::]"))
            throw new IllegalArgumentException("Use the shared server address, not localhost.");
        return uri;
    }

    public static void main(String[] args){
        int port=8080;String host="127.0.0.1"; boolean cloud=false, explicitPort=false;
        try{
            for(int i=0;i<args.length;i++){
                switch(args[i]){
                    case "--port" -> { port=Integer.parseInt(args[++i]); explicitPort=true; }
                    case "--host" -> host=args[++i];
                    case "--cloud" -> cloud=true;
                    default -> throw new IllegalArgumentException("Usage: WebLauncher [--cloud] [--port 8080] [--host 127.0.0.1]");
                }
            }
            if (cloud) {
                if (!explicitPort && System.getenv("PORT") != null) port=Integer.parseInt(System.getenv("PORT"));
            }
            InetAddress bind=InetAddress.getByName(host);
            WebLauncher launcher=new WebLauncher(port);
            if (cloud) {
                String data=System.getenv("TIGGER_DATA_DIR");
                if (data == null || data.isBlank()) throw new IllegalArgumentException("Cloud mode requires TIGGER_DATA_DIR on a persistent volume.");
                launcher=forCloud(port, Path.of(data));
            }
            WebLauncher running = launcher;
            Runtime.getRuntime().addShutdownHook(new Thread(running::stop,"tigger-web-shutdown"));
            URI address=launcher.start(new InetSocketAddress(bind,port));
            System.out.println("TIGGER online: "+address);
        }catch(Exception failure){
            System.err.println("Unable to start TIGGER online. Check the port, data and configuration: " + failure.getMessage());
            System.exit(1);
        }
    }
}
