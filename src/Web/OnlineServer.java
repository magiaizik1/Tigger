package Web;

import Controller.TutorialController;
import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.*;
import Model.LearningContracts.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Same-origin HTTP adapter. All game and learning decisions are delegated to their services. */
public final class OnlineServer implements AutoCloseable {
    private static final int MAX_BODY = 1_048_576;
    private static final Map<String,String> STATIC = Map.ofEntries(
            Map.entry("/", "text/html; charset=utf-8"), Map.entry("/index.html", "text/html; charset=utf-8"),
            Map.entry("/styles.css", "text/css; charset=utf-8"), Map.entry("/api.js", "text/javascript; charset=utf-8"),
            Map.entry("/lobby.js", "text/javascript; charset=utf-8"), Map.entry("/game.js", "text/javascript; charset=utf-8"),
            Map.entry("/accessibility.js", "text/javascript; charset=utf-8"),
            Map.entry("/board.js", "text/javascript; charset=utf-8"), Map.entry("/learning.js", "text/javascript; charset=utf-8"),
            Map.entry("/avatar.js", "text/javascript; charset=utf-8"),
            Map.entry("/avatars/default.png", "image/png"),
            Map.entry("/avatars/tiger.png", "image/png"),
            Map.entry("/avatars/fox.png", "image/png"),
            Map.entry("/avatars/owl.png", "image/png"),
            Map.entry("/avatars/panda.png", "image/png"),
            Map.entry("/avatars/rabbit.png", "image/png"),
            Map.entry("/avatars/koala.png", "image/png"),
            Map.entry("/avatars/cat.png", "image/png"),
            Map.entry("/extras.js", "text/javascript; charset=utf-8"));
    private final OnlineRoomService rooms;
    private boolean trustedLoopbackProxy;

    /** Enable only when the Java listener is private to the TLS proxy. */
    void trustLoopbackProxy() { trustedLoopbackProxy = true; }
    private final RoomEventStream stream;
    private final OnlineJsonCodec codec;
    private final WebProfileSessionService profiles;
    private final TopicCatalog catalog;
    private final TutorService tutor;
    private final LearningAnalyticsService learning;
    private final AchievementService achievements;
    private final TournamentService tournaments;
    private final QuestionRepository questions;
    private final EngineFactory factory;
    private final ReplayService replays;
    private final Map<UUID, OwnedTutorial> tutorials = new ConcurrentHashMap<>();
    private static final long SESSION_IDLE_NANOS = Duration.ofMinutes(30).toNanos();
    private final Map<UUID, Long> lastActivity = new ConcurrentHashMap<>();
    private final ScheduledExecutorService deadlines = Executors.newScheduledThreadPool(2, task -> {
        Thread thread = new Thread(task, "tigger-http-deadlines");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<UUID, OwnedPractice> practices = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> currentPractice = new ConcurrentHashMap<>();
    private final Object[] sessionLocks = new Object[64];
    { Arrays.setAll(sessionLocks, i -> new Object()); }
    private Object sessionLock(UUID owner) { return sessionLocks[Math.floorMod(owner.hashCode(), sessionLocks.length)]; }
    private final Semaphore pollSlots = new Semaphore(24);
    private HttpServer server;
    private ExecutorService workers;
    private URI uri;
    private boolean closed;

    public record CreateRoom(OnlineRoomService.LobbySpec lobby, PlayerSpec owner) {}
    public record JoinRoom(PlayerSpec player) {}
    public record Ready(boolean ready) {}
    public record LobbyUpdate(OnlineRoomService.LobbySpec lobby) {}
    public record Pause(boolean pause) {}
    public record RegisterProfile(String name, String avatarId, String tokenStyle) {}
    public record PracticeStart(List<TopicId> topics, Difficulty difficulty, int count) {}
    public record PracticeAnswer(int answerIndex, int questionNumber) {
        public PracticeAnswer(int answerIndex) { this(answerIndex, -1); }
    }
    public record PracticeNext(UUID answeredEventId) {}
    public record TutorialStepRequest(Command command, String navigation, UUID tutorialId, long expectedVersion) {
        public TutorialStepRequest(Command command, String navigation) { this(command, navigation, null, -1); }
        public TutorialStepRequest(Command command, String navigation, UUID tutorialId) {
            this(command, navigation, tutorialId, command == null ? -1 : command.expectedVersion());
        }
    }
    public record TutorialReceipt(UUID tutorialId, TutorialState state, GameSnapshot demoSnapshot) {}
    public record TournamentStart(Difficulty difficulty) {}
    public record TournamentJoin(String inviteCode) {}
    public record Empty() {}
    public record ErrorResponse(String errorCode, String message, GameSnapshot snapshot) {}
    private record OwnedPractice(UUID owner, PracticeSession session) {}
    private record OwnedTutorial(UUID id, TutorialController controller, boolean completed) {}

    public OnlineServer(OnlineRoomService rooms, RoomEventStream stream, OnlineJsonCodec codec,
                        WebProfileSessionService profiles, TopicCatalog catalog, TutorService tutor,
                        LearningAnalyticsService learning, AchievementService achievements,
                        TournamentService tournaments, QuestionRepository questions,
                        EngineFactory factory, ReplayService replays) {
        this.rooms=Objects.requireNonNull(rooms); this.stream=Objects.requireNonNull(stream);
        this.codec=Objects.requireNonNull(codec); this.profiles=Objects.requireNonNull(profiles);
        this.catalog=Objects.requireNonNull(catalog); this.tutor=Objects.requireNonNull(tutor);
        this.learning=Objects.requireNonNull(learning); this.achievements=Objects.requireNonNull(achievements);
        this.tournaments=Objects.requireNonNull(tournaments); this.questions=Objects.requireNonNull(questions);
        this.factory=Objects.requireNonNull(factory); this.replays=Objects.requireNonNull(replays);
        deadlines.scheduleWithFixedDelay(this::expireSessions, 1, 1, TimeUnit.MINUTES);
    }

    public synchronized URI start(InetSocketAddress address) {
        if(closed || server!=null) throw new IllegalStateException("Server already running or closed.");
        try {
            HttpServer created=HttpServer.create(address,64);
            ExecutorService executor=Executors.newFixedThreadPool(32,task -> {
                Thread t=new Thread(task,"tigger-http");t.setDaemon(true);return t;
            });
            try {
                created.setExecutor(executor);
                created.createContext("/",this::handle);
                InetSocketAddress actual=created.getAddress();
                String host=actual.getAddress().isAnyLocalAddress()?"localhost":actual.getAddress().getHostAddress();
                uri=new URI("http",null,host,actual.getPort(),"/",null,null);
                created.start(); workers=executor;server=created;
                return uri;
            } catch(RuntimeException|URISyntaxException failure) {
                created.stop(0);executor.shutdownNow();throw new IllegalStateException("Could not start server.",failure);
            }
        } catch(IOException failure){throw new IllegalStateException("Could not bind server address.",failure);}
    }
    public synchronized boolean isRunning(){return server!=null;}
    public synchronized URI baseUri(){if(uri==null)throw new IllegalStateException("Server is not running.");return uri;}
    public synchronized void stop(){
        if(closed)return;
        closed=true;
        deadlines.shutdownNow();
        try {
            stream.close();
            if (server != null) server.stop(0);
        } finally {
            if (workers != null) workers.shutdownNow();
            try { rooms.close(); }
            finally {
                tutorials.clear(); practices.clear(); currentPractice.clear(); lastActivity.clear();
                server = null; workers = null; uri = null;
            }
        }
    }
    @Override public void close(){stop();}

    private void handle(HttpExchange exchange) throws IOException {
        try(exchange) {
            try {
                exchange.getResponseHeaders().set("X-Content-Type-Options","nosniff");
                exchange.getResponseHeaders().set("Referrer-Policy","no-referrer");
                exchange.getResponseHeaders().set("Cache-Control","no-store");
                exchange.getResponseHeaders().set("Content-Security-Policy",
                        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'");
                String path=exchange.getRequestURI().getRawPath();
                if(path==null || path.contains("%") || path.contains("\\") || path.contains("//")
                        || Arrays.asList(path.split("/")).contains("..")) throw new HttpFailure(400,"INVALID_INPUT");
                if(!path.startsWith("/api/")) { staticFile(exchange,path);return; }
                if(exchange.getRequestURI().getRawQuery()!=null && !path.endsWith("/events") && !path.endsWith("/replay"))
                    throw new HttpFailure(400,"INVALID_INPUT");
                Object output=route(exchange,path.split("/"));
                if(output==null) exchange.sendResponseHeaders(204,-1);
                else if(output instanceof Result result) {
                    if (!result.accepted() && "UNAUTHORIZED".equals(result.errorCode()))
                        error(exchange,403,"UNAUTHORIZED");
                    else json(exchange,result.accepted()?200:409,result);
                }
                else json(exchange,200,output);
            } catch(HttpFailure e){error(exchange,e.status,e.code);}
            catch(RoomAuthenticator.RateLimitException e){exchange.getResponseHeaders().set("Retry-After","60");error(exchange,429,"RATE_LIMITED");}
            catch(SecurityException e){error(exchange,403,"UNAUTHORIZED");}
            catch(NoSuchElementException e){error(exchange,404,"NOT_FOUND");}
            catch(IllegalArgumentException | NullPointerException e){error(exchange,400,"INVALID_INPUT");}
            catch(IllegalStateException e){error(exchange,409,"INVALID_PHASE");}
            catch(Exception e){error(exchange,500,"INTERNAL_ERROR");}
        }
    }

    private Object route(HttpExchange x,String[] p) throws IOException {
        if(p.length<3)throw new HttpFailure(404,"NOT_FOUND");
        String method=x.getRequestMethod();
        switch(p[2]) {
            case "topics" -> {
                if(p.length!=3)throw new HttpFailure(404,"NOT_FOUND");requireMethod(method,"GET");
                return catalog.selectableTopics().stream().map(id -> Map.of("id",id,"label",catalog.label(id),"available",true)).toList();
            }
            case "rooms" -> {return roomRoute(x,p,method);}
            case "profile" -> {return profileRoute(x,p,method);}
            case "practice" -> {return practiceRoute(x,p,method);}
            case "tutorial" -> {return tutorialRoute(x,p,method);}
            case "tournaments" -> {return tournamentRoute(x,p,method);}
            default -> throw new HttpFailure(404,"NOT_FOUND");
        }
    }

    private Object roomRoute(HttpExchange x,String[] p,String method) throws IOException {
        if(p.length==3){
            requireMethod(method,"POST");Profile profile=profile(x);limit(x,"room-create");
            CreateRoom request=body(x,CreateRoom.class);
            return rooms.createRoom(request.lobby(),verifiedPlayer(profile,request.owner()));
        }
        String code=p[3].toUpperCase(Locale.ROOT);
        if(p.length==5 && p[4].equals("join")){
            requireMethod(method,"POST");Profile profile=profile(x);limit(x,"room-join");
            return rooms.join(code,verifiedPlayer(profile,body(x,JoinRoom.class).player()));
        }
        String token=bearer(x);
        if(p.length==4){requireMethod(method,"GET");return rooms.get(code,token);}
        if(p.length!=5)throw new HttpFailure(404,"NOT_FOUND");
        String action=p[4];
        if(action.equals("events")){
            requireMethod(method,"GET");
            long[] versions=versions(x.getRequestURI().getRawQuery());
            if(!pollSlots.tryAcquire())throw new HttpFailure(429,"RATE_LIMITED");
            try{return stream.awaitChange(code,token,versions[0],versions[1],Duration.ofSeconds(20));}
            finally{pollSlots.release();}
        }
        if(action.equals("replay")){
            requireMethod(method,"GET");
            String query=x.getRequestURI().getRawQuery();
            if(query!=null && !query.matches("index=(0|[1-9][0-9]{0,9})"))
                throw new HttpFailure(400,"INVALID_INPUT");
            int index=query==null?0:Integer.parseInt(query.substring(6));
            return rooms.replay(code,token,index,replays);
        }
        if(action.equals("learning-report")){requireMethod(method,"GET");return learning.report(rooms.profileId(code,token));}
        requireMethod(method,"POST");
        return switch(action){
            case "ready" -> rooms.setReady(code,token,body(x,Ready.class).ready());
            case "lobby" -> rooms.updateLobby(code,token,body(x,LobbyUpdate.class).lobby());
            case "start" -> {body(x,Empty.class);yield rooms.start(code,token);}
            case "commands" -> rooms.dispatch(code,token,body(x,Command.class));
            case "pause" -> rooms.votePause(code,token,body(x,Pause.class).pause());
            case "reconnect" -> {limit(x,"room-reconnect");body(x,Empty.class);yield rooms.reconnect(code,token);}
            case "save" -> {body(x,Empty.class);yield rooms.save(code,token);}
            case "leave" -> {body(x,Empty.class);rooms.leave(code,token);yield null;}
            case "tutor" -> {
                limit(x,"room-tutor");TutorRequest request=body(x,TutorRequest.class);
                Question answered=rooms.answeredQuestion(code,token,request.eventId()).orElseThrow(SecurityException::new);
                yield tutor.ask(rooms.profileId(code,token),answered,request);
            }
            default -> throw new HttpFailure(404,"NOT_FOUND");
        };
    }

    private Object profileRoute(HttpExchange x,String[] p,String method) throws IOException {
        if(p.length==4 && p[3].equals("register")){
            requireMethod(method,"POST");limit(x,"profile");RegisterProfile r=body(x,RegisterProfile.class);
            return profiles.register(r.name(),r.avatarId(),r.tokenStyle());
        }
        String token=bearer(x);Profile profile=profiles.requireProfile(token);
        if(p.length==3) {
            if(method.equals("GET"))return profile;
            requireMethod(method,"PUT");return profiles.update(token,body(x,Profile.class));
        }
        if(p.length!=4)throw new HttpFailure(404,"NOT_FOUND");
        if (p[3].equals("session")) {
            requireMethod(method, "DELETE");
            profiles.revoke(token);
            return null;
        }
        requireMethod(method,"GET");
        return switch(p[3]){
            case "achievements" -> achievements.list(profile.profileId());
            case "report" -> learning.report(profile.profileId());
            default -> throw new HttpFailure(404,"NOT_FOUND");
        };
    }

    private void expireSessions() {
        long now = System.nanoTime();
        for (var entry : lastActivity.entrySet()) {
            UUID owner = entry.getKey();
            synchronized (sessionLock(owner)) {
                Long touched = lastActivity.get(owner);
                if (touched == null || now - touched < SESSION_IDLE_NANOS) continue;
                UUID practiceId = currentPractice.remove(owner);
                if (practiceId != null) practices.remove(practiceId);
                tutorials.remove(owner);
                lastActivity.remove(owner);
            }
        }
    }

    private Object practiceRoute(HttpExchange x, String[] p, String method) throws IOException {
        UUID owner = profile(x).profileId();
        if (p.length == 3) {
            requireMethod(method, "POST");
            limit(x, "practice");
            PracticeStart request = body(x, PracticeStart.class);
            catalog.validatePreferences(request.topics());
            PracticeSession session = new PracticeSession(owner, request.topics(), request.difficulty(), request.count(),
                    questions, new Random(), learning, achievements);
            PracticeSnapshot snapshot = session.snapshot();
            synchronized (sessionLock(owner)) {
                UUID old = currentPractice.put(owner, snapshot.sessionId());
                if (old != null) practices.remove(old);
                practices.put(snapshot.sessionId(), new OwnedPractice(owner, session));
                lastActivity.put(owner, System.nanoTime());
            }
            return snapshot;
        }
        if (p.length != 4 && p.length != 5) throw new HttpFailure(404, "NOT_FOUND");
        UUID id = UUID.fromString(p[3]);
        if (p.length == 4) {
            requireMethod(method, "GET");
            synchronized (sessionLock(owner)) { return currentSession(owner, id).snapshot(); }
        }
        requireMethod(method, "POST");
        // Read and validate input before taking the per-profile lock.
        switch (p[4]) {
            case "answer": {
                PracticeAnswer request = body(x, PracticeAnswer.class);
                synchronized (sessionLock(owner)) {
                    PracticeSession session = currentSession(owner, id);
                    PracticeSnapshot state = session.snapshot();
                    if (state.finished() || state.lastAnswer() != null || state.questionNumber() != request.questionNumber())
                        throw new IllegalStateException("Practice question has changed.");
                    return session.submit(request.answerIndex());
                }
            }
            case "next": {
                PracticeNext request = body(x, PracticeNext.class);
                synchronized (sessionLock(owner)) {
                    PracticeSession session = currentSession(owner, id);
                    UUID answered = session.snapshot().lastAnswerEventId();
                    if (answered == null || !answered.equals(request.answeredEventId()))
                        throw new IllegalStateException("Practice answer has changed.");
                    return session.next();
                }
            }
            case "tutor": {
                limit(x, "practice-tutor");
                TutorRequest request = body(x, TutorRequest.class);
                Question answered;
                PracticeSession session;
                synchronized (sessionLock(owner)) {
                    session = currentSession(owner, id);
                    answered = session.answeredQuestion(request.eventId()).orElseThrow(SecurityException::new);
                }
                TutorReply reply = tutor.ask(owner, answered, request);
                synchronized (sessionLock(owner)) {
                    if (currentSession(owner, id) != session) throw new IllegalStateException("Practice replaced.");
                }
                return reply;
            }
            default: throw new HttpFailure(404, "NOT_FOUND");
        }
    }

    private PracticeSession currentSession(UUID owner, UUID id) {
        OwnedPractice owned = practices.get(id);
        if (owned == null || !owner.equals(owned.owner()) || !id.equals(currentPractice.get(owner)))
            throw new SecurityException("Practice ownership required.");
        lastActivity.put(owner, System.nanoTime());
        return owned.session();
    }

    private Object tutorialRoute(HttpExchange x, String[] p, String method) throws IOException {
        if (p.length != 4) throw new HttpFailure(404, "NOT_FOUND");
        requireMethod(method, "POST");
        UUID owner = profile(x).profileId();
        if (p[3].equals("start")) {
            body(x, Empty.class);
            TutorialController controller = new TutorialController(factory);
            TutorialState state = controller.start();
            OwnedTutorial instance = new OwnedTutorial(UUID.randomUUID(), controller, state.completed());
            synchronized (sessionLock(owner)) {
                tutorials.put(owner, instance);
                lastActivity.put(owner, System.nanoTime());
            }
            return new TutorialReceipt(instance.id(), state, controller.demoSnapshot());
        }
        if (!p[3].equals("step")) throw new HttpFailure(404, "NOT_FOUND");
        TutorialStepRequest request = body(x, TutorialStepRequest.class);
        synchronized (sessionLock(owner)) {
            OwnedTutorial instance = tutorials.get(owner);
            if (instance == null || !instance.id().equals(request.tutorialId()))
                throw new IllegalStateException("Tutorial replaced.");
            lastActivity.put(owner, System.nanoTime());
            TutorialController controller = instance.controller();
            GameSnapshot demo = controller.demoSnapshot();
            if (instance.completed() || demo == null || demo.version() != request.expectedVersion())
                throw new IllegalStateException("Tutorial step has changed.");
            TutorialState state;
            if (request.command() != null && request.navigation() == null) state = controller.advance(request.command());
            else if (request.command() == null && "NEXT".equals(request.navigation())) state = controller.advance(null);
            else if (request.command() == null && "BACK".equals(request.navigation())) state = controller.back();
            else if (request.command() == null && "SKIP".equals(request.navigation())) state = controller.skip();
            else throw new IllegalArgumentException();
            if (state.completed()) tutorials.put(owner, new OwnedTutorial(instance.id(), controller, true));
            return new TutorialReceipt(instance.id(), state, controller.demoSnapshot());
        }
    }

    private Object tournamentRoute(HttpExchange x,String[] p,String method)throws IOException{
        Profile profile=profile(x);UUID id=profile.profileId();
        if(p.length==3){
            requireMethod(method,"POST");limit(x,"tournament");
            TournamentSnapshot value=tournaments.createOnline(id,body(x,TournamentStart.class).difficulty());
            return Map.of("tournament",value,"inviteCode",tournaments.inviteCode(value.tournamentId(),id));
        }
        UUID tournamentId=UUID.fromString(p[3]);
        if(p.length==5 && p[4].equals("join")){
            requireMethod(method,"POST");limit(x,"tournament-join");
            return tournaments.join(tournamentId,body(x,TournamentJoin.class).inviteCode(),profile);
        }
        TournamentSnapshot tournament=tournaments.get(tournamentId);
        if(!id.equals(tournament.hostProfileId()) && tournament.entrants().stream().noneMatch(e->id.equals(e.profileId())))
            throw new SecurityException("Tournament membership required.");
        if(p.length==4){requireMethod(method,"GET");return tournament;}
        requireMethod(method,"POST");
        if(p.length==5&&p[4].equals("start")){body(x,Empty.class);return tournaments.start(tournamentId,id);}
        if(p.length==7&&p[4].equals("matches")&&p[6].equals("room")){
            body(x,Empty.class);return rooms.createMatchRoom(tournamentId,UUID.fromString(p[5]),id);
        }
        throw new HttpFailure(404,"NOT_FOUND");
    }
    private static PlayerSpec verifiedPlayer(Profile profile,PlayerSpec claim){
        if(claim==null||claim.kind()!=PlayerKind.HUMAN||!claim.profileId().equals(profile.profileId()))throw new SecurityException();
        return new PlayerSpec(profile.profileId(),profile.name(),claim.color(),PlayerKind.HUMAN,null,
                profile.preferredTopics(),profile.avatarId(),profile.tokenStyle());
    }
    private Profile profile(HttpExchange x){return profiles.requireProfile(bearer(x));}
    private void limit(HttpExchange x,String category){
        InetAddress peer = x.getRemoteAddress().getAddress();
        String client = peer.getHostAddress();
        // The bundled proxy overwrites X-Real-IP. Never trust direct client headers.
        if (trustedLoopbackProxy && peer.isLoopbackAddress()) {
            List<String> headers = x.getRequestHeaders().get("X-Real-IP");
            if (headers != null && headers.size() == 1) {
                String value = headers.getFirst();
                if (value.length() <= 45 && (value.matches("[0-9.]+") || value.matches("[0-9a-fA-F:.]+") && value.contains(":"))) {
                    try { client = InetAddress.getByName(value).getHostAddress(); }
                    catch (UnknownHostException invalid) { /* Retain the conservative peer bucket. */ }
                }
            }
        }
        rooms.checkJoinAttempt(category + ":" + client);
    }
    private String bearer(HttpExchange x){
        List<String> values=x.getRequestHeaders().get("Authorization");
        if(values==null||values.size()!=1||!values.getFirst().matches("Bearer [A-Za-z0-9_-]{43}"))
            throw new HttpFailure(401,"UNAUTHORIZED");
        return values.getFirst().substring(7);
    }
    private <T>T body(HttpExchange x,Class<T> type)throws IOException{
        String content=x.getRequestHeaders().getFirst("Content-Type");
        if(content==null||!content.toLowerCase(Locale.ROOT).matches("application/json(?:\\s*;.*)?"))throw new HttpFailure(400,"INVALID_INPUT");
        ScheduledFuture<?> timeout = deadlines.schedule(x::close, 10, TimeUnit.SECONDS);
        byte[] bytes;
        try { bytes = x.getRequestBody().readNBytes(MAX_BODY + 1); }
        finally { timeout.cancel(false); }
        if(bytes.length>MAX_BODY)throw new HttpFailure(400,"INVALID_INPUT");
        try {
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return Objects.requireNonNull(codec.decode(text,type));
        }catch(CharacterCodingException e){throw new HttpFailure(400,"INVALID_INPUT");}
    }
    private static long[] versions(String query){
        if(query==null)throw new IllegalArgumentException();
        Map<String,Long> map=new HashMap<>();
        for(String part:query.split("&")){
            String[] kv=part.split("=",-1);
            if(kv.length!=2||!Set.of("rv","gv").contains(kv[0])||!kv[1].matches("[0-9]{1,19}")
                    ||map.putIfAbsent(kv[0],Long.parseLong(kv[1]))!=null)throw new IllegalArgumentException();
        }
        if(map.size()!=2)throw new IllegalArgumentException();
        return new long[]{map.get("rv"),map.get("gv")};
    }
    private void staticFile(HttpExchange x,String path)throws IOException{
        requireMethod(x.getRequestMethod(),"GET");
        String type=STATIC.get(path);if(type==null)throw new HttpFailure(404,"NOT_FOUND");
        String name=path.equals("/")?"index.html":path.substring(1);
        try(InputStream resource=OnlineServer.class.getResourceAsStream("/Web/static/"+name)){
            if(resource==null)throw new HttpFailure(404,"NOT_FOUND");
            byte[] bytes=resource.readAllBytes();
            x.getResponseHeaders().set("Content-Type",type);x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);
        }
    }
    private void json(HttpExchange x,int status,Object data)throws IOException{
        byte[] bytes=codec.encode(data).getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        x.sendResponseHeaders(status,bytes.length);x.getResponseBody().write(bytes);
    }
    private void error(HttpExchange x,int status,String code)throws IOException{
        String message = switch(status){case 400->"Invalid request.";case 401,403->"Authorization required.";
            case 404->"Resource not found.";case 409->"Action is not currently available.";
            case 429->"Too many requests.";default->"Request could not be completed.";};
        json(x,status,new ErrorResponse(code,message,null));
    }
    private static void requireMethod(String actual,String expected){if(!actual.equals(expected))throw new HttpFailure(405,"INVALID_INPUT");}
    private static final class HttpFailure extends RuntimeException{
        final int status;final String code;
        HttpFailure(int status,String code){this.status=status;this.code=code;}
    }
}
