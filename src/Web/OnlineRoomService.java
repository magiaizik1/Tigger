package Web;

import Controller.BotTurnRunner;
import Controller.SessionEventCoordinator;
import Model.*;
import Model.BonusContracts.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Authorizes online actions and delegates gameplay to the shared engine. */
public final class OnlineRoomService implements AutoCloseable {
    public record LobbySpec(Difficulty difficulty, int seatCount, List<PlayerSpec> bots) {
        public LobbySpec {
            Objects.requireNonNull(difficulty);
            bots = List.copyOf(bots);
            if (seatCount < 2 || seatCount > 4 || bots.size() >= seatCount
                    || bots.stream().anyMatch(p -> p.kind() != PlayerKind.BOT)
                    || bots.stream().map(PlayerSpec::color).distinct().count() != bots.size()
                    || bots.stream().map(PlayerSpec::profileId).distinct().count() != bots.size())
                throw new IllegalArgumentException("Invalid lobby.");
        }
    }
    public record JoinReceipt(String code, String token, PlayerColor color, UUID profileId, RoomSnapshot room) {
        @Override public String toString() { return "JoinReceipt[code=" + code + ", color=" + color + ", token=REDACTED]"; }
    }
    public record RoomSnapshot(String code, long roomVersion, boolean started, LobbySpec lobby,
                               List<PlayerSpec> players, Set<PlayerColor> connected, Set<PlayerColor> ready,
                               Set<PlayerColor> pauseVotes, PlayerColor owner, GameSnapshot game,
                               List<GameEvent> recentEvents, String notice) {
        public RoomSnapshot {
            Objects.requireNonNull(code); Objects.requireNonNull(lobby); Objects.requireNonNull(owner);
            if (roomVersion < 0 || started != (game != null)) throw new IllegalArgumentException("Invalid room snapshot.");
            players = List.copyOf(players); connected = Set.copyOf(connected); ready = Set.copyOf(ready);
            pauseVotes = Set.copyOf(pauseVotes); recentEvents = List.copyOf(recentEvents);
        }
    }
    private record MatchBinding(UUID tournamentId, UUID matchId) {}
    private record Running(GameEngine engine, BotTurnRunner runner, Consumer<Result> listener) {}

    private final RoomRegistry registry;
    private final EngineFactory factory;
    private final RoomAuthenticator auth;
    private final SessionEventCoordinator coordinator;
    private final TournamentService tournaments;
    private final RoomPersistence persistence;
    private final Clock clock;
    private final ScheduledExecutorService botExecutor = Executors.newScheduledThreadPool(2, task -> {
        Thread thread = new Thread(task, "tigger-online-bot"); thread.setDaemon(true); return thread;
    });
    private final Map<String, Running> running = new ConcurrentHashMap<>();
    private final Map<String, MatchBinding> matches = new ConcurrentHashMap<>();
    private volatile RoomEventStream stream;

    public OnlineRoomService(RoomRegistry registry, EngineFactory factory, RoomAuthenticator auth,
                             SessionEventCoordinator coordinator, TournamentService tournaments,
                             RoomPersistence persistence) {
        this(registry, factory, auth, coordinator, tournaments, persistence, Clock.systemUTC());
    }

    OnlineRoomService(RoomRegistry registry, EngineFactory factory, RoomAuthenticator auth,
                      SessionEventCoordinator coordinator, TournamentService tournaments,
                      RoomPersistence persistence, Clock clock) {
        this.registry = Objects.requireNonNull(registry); this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth); this.coordinator = Objects.requireNonNull(coordinator);
        this.tournaments = Objects.requireNonNull(tournaments); this.persistence = Objects.requireNonNull(persistence);
        this.clock = Objects.requireNonNull(clock);
        botExecutor.scheduleWithFixedDelay(this::checkPresence, 10, 10, TimeUnit.SECONDS);
    }

    public synchronized void setEventStream(RoomEventStream stream) {
        if (this.stream != null) throw new IllegalStateException("Stream already configured.");
        this.stream = Objects.requireNonNull(stream);
    }

    public JoinReceipt createRoom(LobbySpec lobby, PlayerSpec owner) {
        String token = auth.newToken();
        OnlineRoom room = registry.create(owner, lobby, auth.hash(token));
        return new JoinReceipt(room.code(), token, owner.color(), owner.profileId(), room.snapshotFor(owner.profileId()));
    }

    public JoinReceipt join(String code, PlayerSpec player) {
        OnlineRoom room = room(code);
        synchronized (room) {
            present(room);
            MatchBinding binding = matches.get(room.code());
            if (binding != null && !tournaments.authorizeMatch(binding.tournamentId(), binding.matchId(), player.profileId()))
                throw new SecurityException("Match membership required.");
            String token = auth.newToken();
            room.addHuman(player, auth.hash(token), now());
            changed(room);
            return new JoinReceipt(room.code(), token, player.color(), player.profileId(), room.snapshotFor(player.profileId()));
        }
    }

    public RoomSnapshot get(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            return room.snapshotFor(id);
        }
    }

    public UUID profileId(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) { return member(room, token); }
    }

    public RoomSnapshot setReady(String code, String token, boolean ready) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            room.setReady(id, ready, now()); changed(room);
            return room.snapshotFor(id);
        }
    }

    public RoomSnapshot updateLobby(String code, String token, LobbySpec lobby) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            if (matches.containsKey(room.code())) throw new IllegalStateException("Tournament lobby is fixed.");
            room.updateLobby(id, lobby, now()); changed(room);
            return room.snapshotFor(id);
        }
    }

    public RoomSnapshot start(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            SessionSpec spec = room.sessionSpecForStart(id);
            GameEngine engine = factory.create(spec);
            MatchBinding binding = matches.get(room.code());
            if (binding != null) tournaments.bindGame(binding.tournamentId(), binding.matchId(), engine.snapshot().gameId());
            room.start(id, engine, now());
            attach(room);
            changed(room);
            return room.snapshotFor(id);
        }
    }

    public Result dispatch(String code, String token, Command command) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameEngine engine = engine(room);
            PlayerColor color = seat(room, id).player().color();
            Objects.requireNonNull(command);
            if (!seat(room, id).connected() || command.actor() != color
                    || EnumSet.of(CommandType.PAUSE, CommandType.RESUME, CommandType.ABANDON).contains(command.type()))
                return new Result(false, "UNAUTHORIZED", "Command is not permitted for this seat.", engine.snapshot(), List.of());
            return engine.dispatch(command);
        }
    }

    public RoomSnapshot votePause(String code, String token, boolean pause) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameEngine engine = engine(room);
            if (terminal(engine.snapshot())) return room.snapshotFor(id);
            boolean previous = room.pauseProfiles().contains(id);
            room.setPauseVote(id, pause, now());
            try {
                if (pause && room.allHumansVotedPause() && !engine.snapshot().paused()) system(engine, CommandType.PAUSE);
                if (!pause && room.allHumansVotedResume() && engine.snapshot().paused()) system(engine, CommandType.RESUME);
            } catch (RuntimeException failure) {
                room.setPauseVote(id, previous, now());
                changed(room);
                throw failure;
            }
            changed(room);
            return room.snapshotFor(id);
        }
    }

    public RoomSnapshot reconnect(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            room.setConnected(id, true, now());
            if (room.started()) {
                attach(room);
                GameEngine engine = engine(room);
                if (!terminal(engine.snapshot()) && engine.snapshot().paused() && room.allHumansVotedResume())
                    system(engine, CommandType.RESUME);
            }
            changed(room);
            return room.snapshotFor(id);
        }
    }

    public void leave(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            if (!room.started()) {
                if (room.isOwner(id)) { registry.remove(room.code()); matches.remove(room.code()); }
                else room.leaveLobby(id, now());
            } else {
                room.setConnected(id, false, now());
                GameEngine engine = engine(room);
                if (!terminal(engine.snapshot()) && !engine.snapshot().paused())
                    system(engine, CommandType.PAUSE);
            }
            changed(room);
        }
    }

    public RoomSnapshot save(String code, String token) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            engine(room);
            persistence.save(room);
            return room.snapshotFor(id);
        }
    }

    public Optional<Question> answeredQuestion(String code, String token, UUID eventId) {
        OnlineRoom room = room(code);
        synchronized (room) {
            UUID id = member(room, token);
            GameEngine engine = engine(room);
            PlayerColor color = seat(room, id).player().color();
            return engine.event(eventId).filter(event -> event.kind() == EventKind.ANSWERED
                    && event.actor() == color && event.answer() != null)
                    .flatMap(event -> engine.answeredQuestion(eventId));
        }
    }

    public JoinReceipt createMatchRoom(UUID tournamentId, UUID matchId, UUID host) {
        var tournament = tournaments.get(tournamentId);
        if (!Objects.equals(tournament.hostProfileId(), host))
            throw new SecurityException("Tournament host required.");
        SessionSpec spec = tournaments.matchSpec(tournamentId, matchId, GameMode.ONLINE);
        PlayerSpec owner = spec.players().stream().filter(p -> p.profileId().equals(host)).findFirst()
                .orElseThrow(() -> new IllegalStateException("The room owner must occupy a match seat."));
        synchronized (matches) {
            JoinReceipt receipt = createRoom(new LobbySpec(spec.difficulty(), 2, List.of()), owner);
            try {
                tournaments.bindOnlineRoom(tournamentId, matchId, receipt.code());
                matches.put(receipt.code(), new MatchBinding(tournamentId, matchId));
                return receipt;
            } catch (RuntimeException failure) {
                registry.remove(receipt.code());
                throw failure;
            }
        }
    }

    public void restoreSavedRooms() { registry.restoreSavedRooms(); }
    public void checkJoinAttempt(String clientKey) { auth.checkJoinAttempt(clientKey); }
    private void checkPresence() {
        try {
            Instant now = now();
            for (OnlineRoom room : registry.roomsSnapshot()) {
                synchronized (room) {
                    if (!registry.contains(room)) continue;
                    boolean disconnected = false;
                    for (OnlineRoom.Seat seat : room.seats()) {
                        if (seat.player().kind() == PlayerKind.HUMAN && seat.connected()
                                && seat.lastSeen().isBefore(now.minusSeconds(60))) {
                            room.setConnected(seat.profileId(), false, now);
                            disconnected = true;
                        }
                    }
                    if (disconnected) {
                        if (room.started() && !terminal(room.engine().snapshot()) && !room.engine().snapshot().paused())
                            system(room.engine(), CommandType.PAUSE);
                        changed(room);
                    }
                }
            }
            registry.expireEmptyRooms(java.time.Duration.ofMinutes(15));
            for (String code : List.copyOf(matches.keySet())) {
                if (registry.find(code).isEmpty()) { matches.remove(code); detach(code); }
            }
        } catch (RuntimeException failure) {
            System.getLogger(OnlineRoomService.class.getName()).log(System.Logger.Level.WARNING,
                    "Room presence check could not complete.");
        }
    }

    private void attach(OnlineRoom room) {
        GameEngine engine = engine(room);
        if (terminal(engine.snapshot()) || running.containsKey(room.code())) return;
        coordinator.attach(engine);
        BotTurnRunner runner = new BotTurnRunner(botExecutor, Map.of(BotLevel.EASY, new EasyBotPolicy(),
                BotLevel.MEDIUM, new TacticalBotPolicy(BotLevel.MEDIUM),
                BotLevel.HARD, new TacticalBotPolicy(BotLevel.HARD)), new Random());
        Consumer<Result> listener = result -> {
            synchronized (room) {
                room.acceptEngineResult(result, now());
                changed(room);
                if (terminal(result.snapshot())) detach(room.code());
                else runner.onResult(result);
            }
        };
        running.put(room.code(), new Running(engine, runner, listener));
        engine.addListener(listener);
        runner.start(engine);
    }

    private void detach(String code) {
        Running value = running.remove(code);
        if (value == null) return;
        value.runner().stop();
        value.engine().removeListener(value.listener());
        coordinator.detach(value.engine());
    }

    private static void system(GameEngine engine, CommandType action) {
        GameSnapshot snapshot = engine.snapshot();
        Result result = engine.dispatch(new Command(UUID.randomUUID(), snapshot.version(), null, action, null, null));
        if (!result.accepted()) throw new IllegalStateException("Could not change the pause state.");
    }

    private OnlineRoom room(String code) { return registry.find(code).orElseThrow(() -> new NoSuchElementException("Room not found.")); }
    private void present(OnlineRoom room) { if (!registry.contains(room)) throw new NoSuchElementException("Room not found."); }
    private UUID member(OnlineRoom room, String token) {
        present(room);
        UUID id = auth.requireRoomMember(room, token);
        if (seat(room,id).connected()) room.setConnected(id,true,now());
        return id;
    }
    private static GameEngine engine(OnlineRoom room) {
        GameEngine engine = room.engine();
        if (engine == null) throw new IllegalStateException("Game has not started.");
        return engine;
    }
    private static OnlineRoom.Seat seat(OnlineRoom room, UUID profileId) {
        return room.seats().stream().filter(s -> s.profileId().equals(profileId)).findFirst().orElseThrow(SecurityException::new);
    }
    private static boolean terminal(GameSnapshot game) { return game.abandoned() || game.phase() == TurnPhase.GAME_FINISHED; }
    private void changed(OnlineRoom room) { RoomEventStream value = stream; if (value != null) value.notifyChange(room.code()); }
    private Instant now() { return clock.instant(); }

    @Override public void close() {
        for (String code : List.copyOf(running.keySet())) detach(code);
        botExecutor.shutdownNow();
    }
}
